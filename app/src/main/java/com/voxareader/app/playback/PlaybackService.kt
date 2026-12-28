package com.voxareader.app.playback

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.voxareader.app.R
import com.voxareader.app.VoxaReaderApp
import com.voxareader.app.data.prefs.TtsEngineChoice
import com.voxareader.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

enum class SleepTimerOption(val label: String, val minutes: Int?) {
    OFF("Выкл", null),
    MIN_10("10 мин", 10),
    MIN_15("15 мин", 15),
    MIN_30("30 мин", 30),
    MIN_45("45 мин", 45),
    MIN_60("60 мин", 60),
    END_OF_CHAPTER("До конца главы", -1),
}

data class PlaybackUiState(
    val documentId: Long? = null,
    val documentTitle: String = "",
    val chapterIndex: Int = 0,
    val paragraphIndex: Int = 0,
    val totalParagraphs: Int = 0,
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val speed: Float = 1.0f,
    val engineBadge: String = "",
    val activeEngine: TtsEngineChoice? = null,
    val activeVoiceLabel: String = "",
    val isFallbackEngine: Boolean = false,
    val bufferedAheadCount: Int = 0,
    val bufferTargetCount: Int = 0,
    val isBufferingAhead: Boolean = false,
    val errorMessage: String? = null,
    val sleepTimerOption: SleepTimerOption = SleepTimerOption.OFF,
    val sleepSecondsRemaining: Long? = null,
)

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var app: VoxaReaderApp
    private lateinit var player: ExoPlayer
    private lateinit var sessionController: PlaybackSessionController
    private var mediaSession: MediaSession? = null
    private var isInForeground: Boolean = false

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            sessionController.onIsPlayingChanged(isPlaying)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            sessionController.onMediaItemTransition(mediaItem?.mediaId)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                sessionController.onPlaybackEnded()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            sessionController.onPlayerError(error.localizedMessage ?: error.errorCodeName)
        }
    }

    override fun onCreate() {
        super.onCreate()
        app = application as VoxaReaderApp
        ensureNotificationChannel()

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()

        player = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        player.addListener(playerListener)

        val playerAdapter = ExoPlayerAdapter(player)
        val queueManager = PlaybackQueueManager()
        val cacheCoordinator = PlaybackCacheCoordinator(
            cacheManager = app.audioCacheManager,
            cacheDir = cacheDir,
            onUpdateCachedCount = { docId, count ->
                app.database.documentDao().updateAudioCachedCount(docId, count)
            },
        )
        var controllerDestroyed = false
        val prefetchCoordinator = PlaybackPrefetchCoordinator(
            scope = serviceScope,
            ioDispatcher = Dispatchers.IO,
            stateStore = sharedStateStore,
            queueManager = queueManager,
            cacheCoordinator = cacheCoordinator,
            ttsOrchestrator = app.ttsOrchestrator,
            player = playerAdapter,
            settingsProvider = { app.settingsRepository.currentSettings() },
            isSupertonicReady = { app.supertonicModelManager.isModelReady() },
            isMemoryTight = ::isMemoryTight,
            isDestroyed = { controllerDestroyed },
        )
        sessionController = PlaybackSessionController(
            stateStore = sharedStateStore,
            queueManager = queueManager,
            cacheCoordinator = cacheCoordinator,
            prefetchCoordinator = prefetchCoordinator,
            ttsOrchestrator = app.ttsOrchestrator,
            player = playerAdapter,
            scope = serviceScope,
            ioDispatcher = Dispatchers.IO,
            settingsProvider = { app.settingsRepository.currentSettings() },
            loadDocument = { docId -> app.database.documentDao().getDocument(docId) },
            loadParagraphs = { docId -> app.database.documentDao().getParagraphs(docId) },
            saveProgress = { docId, paragraphIdx, chapterIdx ->
                app.database.documentDao().updateProgress(docId, paragraphIdx, chapterIdx)
            },
            saveSpeed = { speed -> app.settingsRepository.setPlaybackSpeed(speed) },
            onIdleStopForeground = { stopForegroundIfIdle() },
            settingsFlow = app.settingsRepository.settingsFlow,
        )
        destroyFlagCallback = { controllerDestroyed = true }

        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val sessionPlayer = ReaderForwardingPlayer(player)
        mediaSession = MediaSession.Builder(this, sessionPlayer)
            .setSessionActivity(sessionActivity)
            .build()

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setNotificationId(NOTIFICATION_ID)
                .setChannelId(CHANNEL_ID)
                .setChannelName(R.string.playback_channel_name)
                .build(),
        )

        sessionController.initializeSettings()
    }

    private var destroyFlagCallback: (() -> Unit)? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val nonNullIntent = intent ?: return if (sessionController.hasActiveDocument() || isInForeground) {
            START_STICKY
        } else {
            START_NOT_STICKY
        }
        val action = nonNullIntent.action
        if (action != null && action.startsWith(CUSTOM_ACTION_PREFIX)) {
            val token = nonNullIntent.getStringExtra(EXTRA_CALLER_TOKEN)
            if (token != INTERNAL_CALLER_TOKEN) {
                if (!isInForeground && !sessionController.hasActiveDocument()) {
                    stopSelf(startId)
                }
                return START_NOT_STICKY
            }
        }

        when (action) {
            ACTION_PLAY_DOCUMENT -> {
                val docId = nonNullIntent.getLongExtra(EXTRA_DOCUMENT_ID, -1L)
                val startIdx = nonNullIntent.getIntExtra(EXTRA_PARAGRAPH_INDEX, 0)
                if (!isInForeground || sessionController.activeDocumentId() != docId) {
                    val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    } else {
                        0
                    }
                    ServiceCompat.startForeground(this, NOTIFICATION_ID, buildLoadingNotification(), fgType)
                    isInForeground = true
                }
                if (docId <= 0L) {
                    stopForegroundIfIdle(startId)
                    return START_NOT_STICKY
                }
                sessionController.playOrSeekDocument(docId, startIdx)
            }
            ACTION_TOGGLE_PLAY -> sessionController.togglePlayPause()
            ACTION_PAUSE -> sessionController.pause()
            ACTION_NEXT -> sessionController.skipBy(+1)
            ACTION_PREV -> sessionController.skipBy(-1)
            ACTION_SET_SPEED -> {
                val speed = nonNullIntent.getFloatExtra(EXTRA_SPEED, 1.0f).coerceIn(0.6f, 2.5f)
                sessionController.setSpeed(speed)
            }
            ACTION_SET_SLEEP_TIMER -> {
                val optionName = nonNullIntent.getStringExtra(EXTRA_SLEEP_TIMER_OPTION)
                val option = optionName?.let { runCatching { SleepTimerOption.valueOf(it) }.getOrNull() }
                    ?: SleepTimerOption.OFF
                sessionController.setSleepTimer(option)
            }
            ACTION_REFRESH_QUEUE -> {
                val restartCurrent = nonNullIntent.getBooleanExtra(EXTRA_RESTART_CURRENT, false)
                sessionController.refreshQueue(restartCurrent)
            }
            ACTION_RESET_TTS -> {
                val clearDocCache = nonNullIntent.getBooleanExtra(EXTRA_CLEAR_DOC_CACHE, false)
                sessionController.resetTtsSession(clearDocCache)
            }
            ACTION_STOP_IF_DOCUMENT -> {
                val docId = nonNullIntent.getLongExtra(EXTRA_DOCUMENT_ID, -1L)
                if (sessionController.stopIfDocument(docId)) {
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    isInForeground = false
                    stopSelf()
                }
            }
            ACTION_STOP -> {
                sessionController.stopPlayback()
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                isInForeground = false
                stopSelf()
            }
        }
        return if (sessionController.hasActiveDocument() || isInForeground) START_STICKY else START_NOT_STICKY
    }

    private fun stopForegroundIfIdle(startId: Int? = null) {
        if (!sessionController.hasActiveDocument()) {
            if (isInForeground) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                isInForeground = false
            }
            if (startId != null) stopSelf(startId) else stopSelf()
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        destroyFlagCallback?.invoke()
        if (::sessionController.isInitialized) {
            sessionController.destroy()
        }
        isInForeground = false
        if (::player.isInitialized) {
            player.removeListener(playerListener)
        }
        mediaSession?.release()
        mediaSession = null
        if (::player.isInitialized) {
            player.release()
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun isMemoryTight(): Boolean {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return mi.lowMemory || mi.availMem < LOW_MEMORY_PREFETCH_THRESHOLD_BYTES
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.playback_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.playback_channel_description)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildLoadingNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("VoxaReader")
            .setContentText("Подготовка озвучки…")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    private class ExoPlayerAdapter(private val exo: ExoPlayer) : PlaybackMediaPlayer {
        override val isPlaying: Boolean get() = exo.isPlaying
        override val playWhenReady: Boolean get() = exo.playWhenReady
        override val isEnded: Boolean get() = exo.playbackState == Player.STATE_ENDED
        override val mediaItemCount: Int get() = exo.mediaItemCount
        override val currentMediaItemIndex: Int get() = exo.currentMediaItemIndex

        override fun getMediaIdAt(index: Int): String? = exo.getMediaItemAt(index).mediaId

        override fun setMediaItem(item: QueuedAudioItem) {
            exo.setMediaItem(item.toMediaItem())
        }

        override fun addMediaItem(item: QueuedAudioItem) {
            exo.addMediaItem(item.toMediaItem())
        }

        override fun removeMediaItems(fromIndex: Int, toIndex: Int) {
            exo.removeMediaItems(fromIndex, toIndex)
        }

        override fun clearMediaItems() {
            exo.clearMediaItems()
        }

        override fun seekTo(itemIndex: Int, positionMs: Long) {
            exo.seekTo(itemIndex, positionMs)
        }

        override fun prepare() = exo.prepare()
        override fun play() = exo.play()
        override fun pause() = exo.pause()
        override fun stop() = exo.stop()
        override fun setSpeed(speed: Float) {
            exo.playbackParameters = PlaybackParameters(speed)
        }

        override fun setVolume(volume: Float) {
            exo.volume = volume
        }

        private fun QueuedAudioItem.toMediaItem(): MediaItem {
            val builder = MediaItem.Builder()
                .setMediaId(mediaId)
                .setUri(Uri.fromFile(file))
            if (artist.isNotEmpty() || title.isNotEmpty()) {
                builder.setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(title)
                        .setArtist(artist)
                        .setAlbumTitle(albumTitle)
                        .build(),
                )
            }
            return builder.build()
        }
    }

    private inner class ReaderForwardingPlayer(base: ExoPlayer) : androidx.media3.common.ForwardingPlayer(base) {
        override fun getAvailableCommands(): Player.Commands {
            return super.getAvailableCommands().buildUpon()
                .add(Player.COMMAND_SEEK_TO_NEXT)
                .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .build()
        }

        override fun seekToNext() = sessionController.skipBy(+1)
        override fun seekToNextMediaItem() = sessionController.skipBy(+1)
        override fun seekToPrevious() = sessionController.skipBy(-1)
        override fun seekToPreviousMediaItem() = sessionController.skipBy(-1)
        override fun hasNextMediaItem(): Boolean = sessionController.hasNext()
        override fun hasPreviousMediaItem(): Boolean = sessionController.hasPrevious()
    }

    companion object {
        const val NOTIFICATION_ID = 1001
        const val CHANNEL_ID = "voxareader_playback"
        private const val LOW_MEMORY_PREFETCH_THRESHOLD_BYTES = 250L * 1024L * 1024L

        private const val CUSTOM_ACTION_PREFIX = "com.voxareader.app.action."
        const val ACTION_PLAY_DOCUMENT = "com.voxareader.app.action.PLAY_DOCUMENT"
        const val ACTION_TOGGLE_PLAY = "com.voxareader.app.action.TOGGLE_PLAY"
        const val ACTION_PAUSE = "com.voxareader.app.action.PAUSE"
        const val ACTION_NEXT = "com.voxareader.app.action.NEXT"
        const val ACTION_PREV = "com.voxareader.app.action.PREV"
        const val ACTION_SET_SPEED = "com.voxareader.app.action.SET_SPEED"
        const val ACTION_SET_SLEEP_TIMER = "com.voxareader.app.action.SET_SLEEP_TIMER"
        const val ACTION_REFRESH_QUEUE = "com.voxareader.app.action.REFRESH_QUEUE"
        const val ACTION_RESET_TTS = "com.voxareader.app.action.RESET_TTS"
        const val ACTION_STOP_IF_DOCUMENT = "com.voxareader.app.action.STOP_IF_DOCUMENT"
        const val ACTION_STOP = "com.voxareader.app.action.STOP"

        const val EXTRA_CALLER_TOKEN = "extra_caller_token"
        internal val INTERNAL_CALLER_TOKEN: String = UUID.randomUUID().toString()
        const val EXTRA_DOCUMENT_ID = "extra_document_id"
        const val EXTRA_PARAGRAPH_INDEX = "extra_paragraph_index"
        const val EXTRA_SPEED = "extra_speed"
        const val EXTRA_SLEEP_TIMER_OPTION = "extra_sleep_timer_option"
        const val EXTRA_RESTART_CURRENT = "extra_restart_current"
        const val EXTRA_CLEAR_DOC_CACHE = "clear_doc_cache"

        fun paragraphMediaId(docId: Long, paragraphIndex: Int): String =
            PlaybackQueueManager.paragraphMediaId(docId, paragraphIndex)

        fun pauseMediaId(docId: Long, nextParagraphIndex: Int): String =
            PlaybackQueueManager.pauseMediaId(docId, nextParagraphIndex)

        fun parseParagraphMediaId(mediaId: String?): Pair<Long, Int>? =
            PlaybackQueueManager.parseParagraphMediaId(mediaId)

        private val sharedStateStore = PlaybackStateStore()
        val playbackState: StateFlow<PlaybackUiState> = sharedStateStore.state
    }
}
