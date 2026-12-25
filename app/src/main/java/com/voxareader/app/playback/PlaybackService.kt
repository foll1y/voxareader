package com.voxareader.app.playback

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
import com.voxareader.app.data.db.DocumentEntity
import com.voxareader.app.data.db.ParagraphEntity
import com.voxareader.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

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
    val errorMessage: String? = null,
    val sleepTimerOption: SleepTimerOption = SleepTimerOption.OFF,
    val sleepSecondsRemaining: Long? = null,
)

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var app: VoxaReaderApp
    private lateinit var player: ExoPlayer
    private var mediaSession: MediaSession? = null

    private var currentDocument: DocumentEntity? = null
    private var paragraphs: List<ParagraphEntity> = emptyList()
    private var currentIndex: Int = 0
    private var currentSpeed: Float = 1.0f

    private var playJob: Job? = null
    private var prefetchJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var endOfChapterStopIndex: Int? = null

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            updateState { it.copy(isPlaying = isPlaying) }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED && currentDocument != null) {
                serviceScope.launch {
                    handleParagraphCompleted()
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            updateState {
                it.copy(
                    isPlaying = false,
                    isLoading = false,
                    errorMessage = "Ошибка воспроизведения: ${error.localizedMessage ?: error.errorCodeName}",
                )
            }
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

        serviceScope.launch {
            val settings = app.settingsRepository.currentSettings()
            currentSpeed = settings.playbackSpeed
            player.playbackParameters = PlaybackParameters(currentSpeed)
            updateState { it.copy(speed = currentSpeed) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_PLAY_DOCUMENT -> {
                val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                } else {
                    0
                }
                ServiceCompat.startForeground(this, NOTIFICATION_ID, buildLoadingNotification(), fgType)
                val docId = intent.getLongExtra(EXTRA_DOCUMENT_ID, -1L)
                val startIdx = intent.getIntExtra(EXTRA_PARAGRAPH_INDEX, 0)
                if (docId > 0L) {
                    serviceScope.launch { startDocument(docId, startIdx) }
                }
            }
            ACTION_TOGGLE_PLAY -> {
                if (player.isPlaying) {
                    player.pause()
                } else if (player.mediaItemCount > 0 && player.playbackState != Player.STATE_ENDED) {
                    player.play()
                } else {
                    if (currentDocument?.id == null) return START_STICKY
                    playParagraph(currentIndex)
                }
            }
            ACTION_PAUSE -> player.pause()
            ACTION_NEXT -> skipBy(+1)
            ACTION_PREV -> skipBy(-1)
            ACTION_SET_SPEED -> {
                val speed = intent.getFloatExtra(EXTRA_SPEED, 1.0f).coerceIn(0.6f, 2.5f)
                setSpeed(speed)
            }
            ACTION_SET_SLEEP_TIMER -> {
                val optionName = intent.getStringExtra(EXTRA_SLEEP_TIMER_OPTION)
                val option = optionName?.let { runCatching { SleepTimerOption.valueOf(it) }.getOrNull() }
                    ?: SleepTimerOption.OFF
                setSleepTimer(option)
            }
            ACTION_STOP -> {
                stopPlayback()
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        playJob?.cancel()
        prefetchJob?.cancel()
        sleepTimerJob?.cancel()
        player.removeListener(playerListener)
        mediaSession?.release()
        mediaSession = null
        player.release()
        serviceScope.cancel()
        app.supertonicOfflineTtsEngine.releaseBlocking()
        super.onDestroy()
    }

    private suspend fun startDocument(docId: Long, requestedIndex: Int) {
        val doc = app.database.documentDao().getDocument(docId) ?: return
        val docParagraphs = app.database.documentDao().getParagraphs(docId)
        if (docParagraphs.isEmpty()) return

        currentDocument = doc
        paragraphs = docParagraphs
        val clamped = requestedIndex.coerceIn(0, docParagraphs.lastIndex)
        currentIndex = clamped
        endOfChapterStopIndex = null

        val settings = app.settingsRepository.currentSettings()
        currentSpeed = settings.playbackSpeed
        player.playbackParameters = PlaybackParameters(currentSpeed)

        playParagraph(clamped)
    }

    private fun playParagraph(index: Int) {
        val doc = currentDocument ?: return
        if (paragraphs.isEmpty()) return
        val clamped = index.coerceIn(0, paragraphs.lastIndex)
        currentIndex = clamped
        val paragraph = paragraphs[clamped]

        playJob?.cancel()
        prefetchJob?.cancel()

        updateState {
            it.copy(
                documentId = doc.id,
                documentTitle = doc.title,
                chapterIndex = paragraph.chapterIndex,
                paragraphIndex = clamped,
                totalParagraphs = paragraphs.size,
                isLoading = true,
                errorMessage = null,
            )
        }

        serviceScope.launch(Dispatchers.IO) {
            app.database.documentDao().updateProgress(
                documentId = doc.id,
                paragraphIndex = clamped,
                chapterIndex = paragraph.chapterIndex,
            )
        }

        playJob = serviceScope.launch {
            val result = app.ttsOrchestrator.getOrSynthesize(
                docId = doc.id,
                paragraphIndex = clamped,
                rawText = paragraph.text,
                language = doc.language,
            )
            result.onSuccess { synth ->
                val metadata = MediaMetadata.Builder()
                    .setTitle(doc.title)
                    .setArtist("Абзац ${clamped + 1} из ${paragraphs.size} • ${synth.badgeLabel}")
                    .setAlbumTitle(doc.author.ifBlank { "VoxaReader" })
                    .build()
                val mediaItem = MediaItem.Builder()
                    .setMediaId("${doc.id}:$clamped")
                    .setUri(Uri.fromFile(synth.file))
                    .setMediaMetadata(metadata)
                    .build()

                player.volume = 1.0f
                player.setMediaItem(mediaItem)
                player.playbackParameters = PlaybackParameters(currentSpeed)
                player.prepare()
                player.play()

                updateState {
                    it.copy(
                        isLoading = false,
                        isPlaying = true,
                        engineBadge = synth.badgeLabel,
                        errorMessage = null,
                    )
                }

                // Refresh cached count in background
                serviceScope.launch(Dispatchers.IO) {
                    val count = app.audioCacheManager.countCachedParagraphs(doc.id)
                    app.database.documentDao().updateAudioCachedCount(doc.id, count)
                }

                schedulePrefetch(doc, clamped)
            }.onFailure { err ->
                updateState {
                    it.copy(
                        isLoading = false,
                        isPlaying = false,
                        errorMessage = err.message ?: "Не удалось озвучить абзац",
                    )
                }
            }
        }
    }

    private fun schedulePrefetch(doc: DocumentEntity, fromIndex: Int) {
        prefetchJob?.cancel()
        prefetchJob = serviceScope.launch(Dispatchers.IO) {
            val prefetchCount = app.settingsRepository.currentSettings().prefetchCount
            for (offset in 1..prefetchCount) {
                val nextIdx = fromIndex + offset
                if (nextIdx >= paragraphs.size) break
                val nextParagraph = paragraphs[nextIdx]
                app.ttsOrchestrator.getOrSynthesize(
                    docId = doc.id,
                    paragraphIndex = nextIdx,
                    rawText = nextParagraph.text,
                    language = doc.language,
                )
            }
        }
    }

    private suspend fun handleParagraphCompleted() {
        val doc = currentDocument ?: return
        val stopChapterIdx = endOfChapterStopIndex
        val currentParagraph = paragraphs.getOrNull(currentIndex)
        val nextIndex = currentIndex + 1

        if (nextIndex >= paragraphs.size) {
            updateState { it.copy(isPlaying = false, sleepTimerOption = SleepTimerOption.OFF, sleepSecondsRemaining = null) }
            endOfChapterStopIndex = null
            return
        }
        val nextParagraph = paragraphs[nextIndex]
        if (stopChapterIdx != null && currentParagraph != null && nextParagraph.chapterIndex != stopChapterIdx) {
            endOfChapterStopIndex = null
            updateState { it.copy(isPlaying = false, sleepTimerOption = SleepTimerOption.OFF, sleepSecondsRemaining = null) }
            return
        }
        playParagraph(nextIndex)
    }

    private fun skipBy(delta: Int) {
        if (paragraphs.isEmpty()) return
        val target = (currentIndex + delta).coerceIn(0, paragraphs.lastIndex)
        playParagraph(target)
    }

    private fun setSpeed(speed: Float) {
        currentSpeed = speed
        player.playbackParameters = PlaybackParameters(speed)
        serviceScope.launch { app.settingsRepository.setPlaybackSpeed(speed) }
        updateState { it.copy(speed = speed) }
    }

    private fun setSleepTimer(option: SleepTimerOption) {
        sleepTimerJob?.cancel()
        endOfChapterStopIndex = null

        when (option) {
            SleepTimerOption.OFF -> {
                player.volume = 1.0f
                updateState { it.copy(sleepTimerOption = option, sleepSecondsRemaining = null) }
            }
            SleepTimerOption.END_OF_CHAPTER -> {
                val chapterIdx = paragraphs.getOrNull(currentIndex)?.chapterIndex
                endOfChapterStopIndex = chapterIdx
                player.volume = 1.0f
                updateState { it.copy(sleepTimerOption = option, sleepSecondsRemaining = null) }
            }
            else -> {
                val totalSeconds = (option.minutes ?: 0) * 60L
                updateState { it.copy(sleepTimerOption = option, sleepSecondsRemaining = totalSeconds) }
                sleepTimerJob = serviceScope.launch {
                    var remaining = totalSeconds
                    while (remaining > 0) {
                        delay(1000L)
                        remaining--
                        if (remaining in 1..5 && player.isPlaying) {
                            player.volume = (remaining / 5f).coerceIn(0.05f, 1.0f)
                        }
                        updateState { it.copy(sleepSecondsRemaining = remaining) }
                    }
                    player.pause()
                    player.volume = 1.0f
                    updateState {
                        it.copy(
                            isPlaying = false,
                            sleepTimerOption = SleepTimerOption.OFF,
                            sleepSecondsRemaining = null,
                        )
                    }
                }
            }
        }
    }

    private fun stopPlayback() {
        playJob?.cancel()
        prefetchJob?.cancel()
        sleepTimerJob?.cancel()
        player.stop()
        player.clearMediaItems()
        updateState {
            PlaybackUiState(speed = currentSpeed)
        }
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

    private inner class ReaderForwardingPlayer(base: ExoPlayer) : androidx.media3.common.ForwardingPlayer(base) {
        override fun getAvailableCommands(): Player.Commands {
            return super.getAvailableCommands().buildUpon()
                .add(Player.COMMAND_SEEK_TO_NEXT)
                .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .build()
        }

        override fun seekToNext() {
            skipBy(+1)
        }

        override fun seekToNextMediaItem() {
            skipBy(+1)
        }

        override fun seekToPrevious() {
            skipBy(-1)
        }

        override fun seekToPreviousMediaItem() {
            skipBy(-1)
        }

        override fun hasNextMediaItem(): Boolean = currentIndex < paragraphs.lastIndex
        override fun hasPreviousMediaItem(): Boolean = currentIndex > 0
    }

    companion object {
        const val NOTIFICATION_ID = 1001
        const val CHANNEL_ID = "voxareader_playback"
        const val ACTION_PLAY_DOCUMENT = "com.voxareader.app.action.PLAY_DOCUMENT"
        const val ACTION_TOGGLE_PLAY = "com.voxareader.app.action.TOGGLE_PLAY"
        const val ACTION_PAUSE = "com.voxareader.app.action.PAUSE"
        const val ACTION_NEXT = "com.voxareader.app.action.NEXT"
        const val ACTION_PREV = "com.voxareader.app.action.PREV"
        const val ACTION_SET_SPEED = "com.voxareader.app.action.SET_SPEED"
        const val ACTION_SET_SLEEP_TIMER = "com.voxareader.app.action.SET_SLEEP_TIMER"
        const val ACTION_STOP = "com.voxareader.app.action.STOP"

        const val EXTRA_DOCUMENT_ID = "extra_document_id"
        const val EXTRA_PARAGRAPH_INDEX = "extra_paragraph_index"
        const val EXTRA_SPEED = "extra_speed"
        const val EXTRA_SLEEP_TIMER_OPTION = "extra_sleep_timer_option"

        private val _playbackState = MutableStateFlow(PlaybackUiState())
        val playbackState: StateFlow<PlaybackUiState> = _playbackState.asStateFlow()

        private fun updateState(transform: (PlaybackUiState) -> PlaybackUiState) {
            _playbackState.value = transform(_playbackState.value)
        }
    }
}
