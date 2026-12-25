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
import com.voxareader.app.data.db.DocumentEntity
import com.voxareader.app.data.db.ParagraphEntity
import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.data.prefs.ParagraphPausePreset
import com.voxareader.app.data.prefs.TtsEngineChoice
import com.voxareader.app.tts.SynthesisPriority
import com.voxareader.app.tts.WavWriter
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
import kotlinx.coroutines.withContext
import java.io.File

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
    private var mediaSession: MediaSession? = null

    private var currentDocument: DocumentEntity? = null
    private var paragraphs: List<ParagraphEntity> = emptyList()
    private var currentIndex: Int = 0
    private var currentSpeed: Float = 1.0f
    private var currentPauseMs: Int = ParagraphPausePreset.SEAMLESS.ms
    private var isInForeground: Boolean = false

    private var queueGeneration: Long = 0L
    private var activeFillGen: Long = -1L
    private var activeDiskFillGen: Long = -1L
    private var queuedUpToIndex: Int = -1
    private var diskBufferedUpToIndex: Int = -1
    private var isQueueFilling: Boolean = false
    private var isDiskPrefetching: Boolean = false
    private val queuedBadges = mutableMapOf<Int, String>()

    private var startJob: Job? = null
    private var playJob: Job? = null
    private var queueFillJob: Job? = null
    private var diskPrefetchJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var endOfChapterStopIndex: Int? = null

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            updateState { it.copy(isPlaying = isPlaying) }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val doc = currentDocument ?: return
            val parsed = parseParagraphMediaId(mediaItem?.mediaId) ?: return
            if (parsed.first != doc.id) return
            val newIndex = parsed.second.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0))
            val paragraph = paragraphs.getOrNull(newIndex) ?: return

            if (newIndex != currentIndex) {
                currentIndex = newIndex
                val buffered = (maxOf(queuedUpToIndex, diskBufferedUpToIndex) - newIndex).coerceAtLeast(0)
                updateState {
                    it.copy(
                        documentId = doc.id,
                        documentTitle = doc.title,
                        chapterIndex = paragraph.chapterIndex,
                        paragraphIndex = newIndex,
                        totalParagraphs = paragraphs.size,
                        isLoading = false,
                        engineBadge = queuedBadges[newIndex] ?: it.engineBadge,
                        bufferedAheadCount = buffered,
                        errorMessage = null,
                    )
                }
                serviceScope.launch(Dispatchers.IO) {
                    app.database.documentDao().updateProgress(
                        documentId = doc.id,
                        paragraphIndex = newIndex,
                        chapterIndex = paragraph.chapterIndex,
                    )
                }
            }

            // Trim old played items so ExoPlayer timeline stays small
            val curPos = player.currentMediaItemIndex
            if (curPos > 12) {
                player.removeMediaItems(0, curPos - 4)
            }
            ensureQueueFilled(queueGeneration)
            startDiskPrefetch(queueGeneration)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED && currentDocument != null) {
                handlePlaybackEnded()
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
            currentPauseMs = settings.paragraphPauseMs
            player.playbackParameters = PlaybackParameters(currentSpeed)
            updateState { it.copy(speed = currentSpeed) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val nonNullIntent = intent ?: return if (currentDocument != null || isInForeground) START_STICKY else START_NOT_STICKY
        val action = nonNullIntent.action
        if (action != null && action.startsWith(CUSTOM_ACTION_PREFIX)) {
            val token = nonNullIntent.getStringExtra(EXTRA_CALLER_TOKEN)
            if (token != INTERNAL_CALLER_TOKEN) {
                if (!isInForeground && currentDocument == null) {
                    stopSelf(startId)
                }
                return START_NOT_STICKY
            }
        }

        when (action) {
            ACTION_PLAY_DOCUMENT -> {
                val docId = nonNullIntent.getLongExtra(EXTRA_DOCUMENT_ID, -1L)
                val startIdx = nonNullIntent.getIntExtra(EXTRA_PARAGRAPH_INDEX, 0)
                if (!isInForeground || currentDocument?.id != docId) {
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
                if (currentDocument?.id == docId && paragraphs.isNotEmpty()) {
                    startJob?.cancel()
                    val clamped = startIdx.coerceIn(0, paragraphs.lastIndex)
                    if (!seekIfQueued(docId, clamped)) {
                        playFromParagraph(clamped)
                    }
                } else {
                    startJob?.cancel()
                    startJob = serviceScope.launch { startDocument(docId, startIdx) }
                }
            }
            ACTION_TOGGLE_PLAY -> {
                if (player.isPlaying) {
                    player.pause()
                } else if (player.mediaItemCount > 0 && player.playbackState != Player.STATE_ENDED) {
                    player.play()
                } else {
                    if (currentDocument?.id == null) return START_NOT_STICKY
                    playFromParagraph(currentIndex)
                }
            }
            ACTION_PAUSE -> player.pause()
            ACTION_NEXT -> skipBy(+1)
            ACTION_PREV -> skipBy(-1)
            ACTION_SET_SPEED -> {
                val speed = nonNullIntent.getFloatExtra(EXTRA_SPEED, 1.0f).coerceIn(0.6f, 2.5f)
                setSpeed(speed)
            }
            ACTION_SET_SLEEP_TIMER -> {
                val optionName = nonNullIntent.getStringExtra(EXTRA_SLEEP_TIMER_OPTION)
                val option = optionName?.let { runCatching { SleepTimerOption.valueOf(it) }.getOrNull() }
                    ?: SleepTimerOption.OFF
                setSleepTimer(option)
            }
            ACTION_REFRESH_QUEUE -> {
                val restartCurrent = nonNullIntent.getBooleanExtra(EXTRA_RESTART_CURRENT, false)
                refreshQueue(restartCurrent)
            }
            ACTION_STOP_IF_DOCUMENT -> {
                val docId = nonNullIntent.getLongExtra(EXTRA_DOCUMENT_ID, -1L)
                if (currentDocument?.id == docId) {
                    stopPlayback()
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    isInForeground = false
                    stopSelf()
                }
            }
            ACTION_STOP -> {
                stopPlayback()
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                isInForeground = false
                stopSelf()
            }
        }
        return if (currentDocument != null || isInForeground) START_STICKY else START_NOT_STICKY
    }

    private fun stopForegroundIfIdle(startId: Int? = null) {
        if (currentDocument == null) {
            if (isInForeground) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                isInForeground = false
            }
            if (startId != null) stopSelf(startId) else stopSelf()
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        queueGeneration++
        startJob?.cancel()
        playJob?.cancel()
        queueFillJob?.cancel()
        diskPrefetchJob?.cancel()
        sleepTimerJob?.cancel()
        queuedBadges.clear()
        queuedUpToIndex = -1
        diskBufferedUpToIndex = -1
        isQueueFilling = false
        isDiskPrefetching = false
        isInForeground = false
        player.removeListener(playerListener)
        mediaSession?.release()
        mediaSession = null
        player.release()
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun startDocument(docId: Long, requestedIndex: Int) {
        val doc = app.database.documentDao().getDocument(docId)
        if (doc == null) {
            stopForegroundIfIdle()
            return
        }
        val docParagraphs = app.database.documentDao().getParagraphs(docId)
        if (docParagraphs.isEmpty()) {
            stopForegroundIfIdle()
            return
        }

        currentDocument = doc
        paragraphs = docParagraphs
        val clamped = requestedIndex.coerceIn(0, docParagraphs.lastIndex)
        currentIndex = clamped
        endOfChapterStopIndex = null

        val settings = app.settingsRepository.currentSettings()
        currentSpeed = settings.playbackSpeed
        currentPauseMs = settings.paragraphPauseMs
        player.playbackParameters = PlaybackParameters(currentSpeed)

        playFromParagraph(clamped)
    }

    private fun playFromParagraph(index: Int, autoPlay: Boolean = true) {
        val doc = currentDocument ?: return
        if (paragraphs.isEmpty()) return
        val clamped = index.coerceIn(0, paragraphs.lastIndex)
        currentIndex = clamped
        val paragraph = paragraphs[clamped]

        playJob?.cancel()
        queueFillJob?.cancel()
        diskPrefetchJob?.cancel()
        queueGeneration++
        val gen = queueGeneration
        activeFillGen = -1L
        activeDiskFillGen = -1L
        queuedBadges.clear()
        queuedUpToIndex = -1
        diskBufferedUpToIndex = -1
        isQueueFilling = false
        isDiskPrefetching = false

        updateState {
            it.copy(
                documentId = doc.id,
                documentTitle = doc.title,
                chapterIndex = paragraph.chapterIndex,
                paragraphIndex = clamped,
                totalParagraphs = paragraphs.size,
                isLoading = true,
                bufferedAheadCount = 0,
                bufferTargetCount = 0,
                isBufferingAhead = false,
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
            val settings = app.settingsRepository.currentSettings()
            currentPauseMs = settings.paragraphPauseMs

            val result = app.ttsOrchestrator.getOrSynthesize(
                docId = doc.id,
                paragraphIndex = clamped,
                rawText = paragraph.text,
                language = doc.language,
                priority = SynthesisPriority.HIGH,
            )
            if (gen != queueGeneration) return@launch

            result.onSuccess { synth ->
                val mediaItem = buildParagraphMediaItem(doc, clamped, synth.badgeLabel, synth.file)
                queuedBadges[clamped] = synth.badgeLabel
                queuedUpToIndex = clamped
                diskBufferedUpToIndex = clamped

                player.volume = 1.0f
                player.setMediaItem(mediaItem)
                player.playbackParameters = PlaybackParameters(currentSpeed)
                player.prepare()
                if (autoPlay) {
                    player.play()
                }

                updateState {
                    it.copy(
                        isLoading = false,
                        isPlaying = player.isPlaying,
                        engineBadge = synth.badgeLabel,
                        bufferedAheadCount = 0,
                        errorMessage = null,
                    )
                }

                // Refresh cached count in background
                updateCachedCountAsync(doc.id)

                ensureQueueFilled(gen)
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

    private fun refreshBufferingFlag(gen: Long) {
        if (gen != queueGeneration) return
        updateState { it.copy(isBufferingAhead = isQueueFilling || isDiskPrefetching) }
    }

    private fun computeBufferTargetUpTo(settings: AppSettings): Int {
        if (paragraphs.isEmpty()) return -1
        var hardLimit = paragraphs.lastIndex
        val stopCh = endOfChapterStopIndex
        if (stopCh != null) {
            var stopEnd = currentIndex
            for (i in currentIndex..paragraphs.lastIndex) {
                if (paragraphs[i].chapterIndex == stopCh) {
                    stopEnd = i
                } else {
                    break
                }
            }
            hardLimit = stopEnd
        }
        return if (settings.ttsEngine == TtsEngineChoice.SUPERTONIC_OFFLINE &&
            app.supertonicModelManager.isModelReady()
        ) {
            if (settings.localPrefetchCount < 0) {
                val activeChapter = paragraphs.getOrNull(currentIndex)?.chapterIndex ?: return currentIndex
                var chapterEnd = currentIndex
                for (i in currentIndex..hardLimit) {
                    if (paragraphs[i].chapterIndex == activeChapter) {
                        chapterEnd = i
                    } else {
                        break
                    }
                }
                chapterEnd.coerceAtMost((currentIndex + CHAPTER_DISK_PREFETCH_CAP).coerceAtMost(hardLimit))
            } else {
                (currentIndex + settings.localPrefetchCount.coerceIn(3, 50)).coerceAtMost(hardLimit)
            }
        } else {
            (currentIndex + settings.prefetchCount.coerceIn(2, 6)).coerceAtMost(hardLimit)
        }
    }

    private fun computeBufferTargetCount(settings: AppSettings): Int {
        return (computeBufferTargetUpTo(settings) - currentIndex).coerceAtLeast(0)
    }

    private fun ensureQueueFilled(gen: Long) {
        val doc = currentDocument ?: return
        if (gen != queueGeneration) return
        if (queueFillJob?.isActive == true && activeFillGen == gen) return

        activeFillGen = gen
        queueFillJob = serviceScope.launch {
            try {
                while (gen == queueGeneration) {
                    val settings = app.settingsRepository.currentSettings()
                    currentPauseMs = settings.paragraphPauseMs
                    val fullTargetCount = computeBufferTargetCount(settings)
                    updateState { it.copy(bufferTargetCount = fullTargetCount) }

                    val lookAhead = if (settings.ttsEngine == TtsEngineChoice.SUPERTONIC_OFFLINE) {
                        EXO_QUEUE_WINDOW_LOCAL
                    } else {
                        settings.prefetchCount.coerceIn(2, 6)
                    }
                    val targetUpTo = (currentIndex + lookAhead).coerceAtMost(paragraphs.lastIndex)
                    val nextIdx = queuedUpToIndex + 1

                    if (nextIdx > targetUpTo || nextIdx >= paragraphs.size) break
                    val stopCh = endOfChapterStopIndex
                    if (stopCh != null && paragraphs[nextIdx].chapterIndex != stopCh) break

                    isQueueFilling = true
                    refreshBufferingFlag(gen)

                    val nextParagraph = paragraphs[nextIdx]
                    val priority = if (nextIdx == currentIndex + 1) {
                        SynthesisPriority.HIGH
                    } else {
                        SynthesisPriority.LOW
                    }
                    val result = app.ttsOrchestrator.getOrSynthesize(
                        docId = doc.id,
                        paragraphIndex = nextIdx,
                        rawText = nextParagraph.text,
                        language = doc.language,
                        priority = priority,
                    )
                    if (gen != queueGeneration) return@launch

                    val synth = result.getOrElse { err ->
                        if (player.playbackState == Player.STATE_ENDED && nextIdx == currentIndex + 1) {
                            updateState {
                                it.copy(
                                    isLoading = false,
                                    isPlaying = false,
                                    errorMessage = err.message ?: "Не удалось озвучить следующий абзац",
                                )
                            }
                        }
                        return@launch
                    }

                    // Append pause WAV only when user chooses SHORT/NORMAL; SEAMLESS (100ms) is pure 0ms transition
                    val extraPauseMs = (currentPauseMs - ParagraphPausePreset.SEAMLESS.ms).coerceAtLeast(0)
                    val wasWaitingAtEnd = player.playbackState == Player.STATE_ENDED && player.playWhenReady
                    if (extraPauseMs > 0) {
                        val pauseSampleRate = withContext(Dispatchers.IO) {
                            if (synth.file.extension.equals("wav", ignoreCase = true)) {
                                WavWriter.readWavSampleRate(synth.file)
                            } else {
                                null
                            } ?: if (synth.engineUsed == TtsEngineChoice.SUPERTONIC_OFFLINE) 22050 else 24000
                        }
                        val pauseFile = withContext(Dispatchers.IO) { getOrCreatePauseFile(extraPauseMs, pauseSampleRate) }
                        if (gen != queueGeneration) return@launch
                        val pauseItem = MediaItem.Builder()
                            .setMediaId(pauseMediaId(doc.id, nextIdx))
                            .setUri(Uri.fromFile(pauseFile))
                            .build()
                        player.addMediaItem(pauseItem)
                    }

                    val mediaItem = buildParagraphMediaItem(doc, nextIdx, synth.badgeLabel, synth.file)
                    queuedBadges[nextIdx] = synth.badgeLabel
                    val paragraphItemIndex = player.mediaItemCount
                    player.addMediaItem(mediaItem)
                    queuedUpToIndex = nextIdx
                    if (nextIdx > diskBufferedUpToIndex) {
                        diskBufferedUpToIndex = nextIdx
                    }
                    val buffered = (maxOf(queuedUpToIndex, diskBufferedUpToIndex) - currentIndex).coerceAtLeast(0)
                    updateState { it.copy(bufferedAheadCount = buffered) }

                    if (wasWaitingAtEnd) {
                        player.seekTo(paragraphItemIndex, 0L)
                        player.prepare()
                        player.play()
                    }

                    if (!synth.fromCache) {
                        updateCachedCountAsync(doc.id)
                    }
                }
                if (gen == queueGeneration) {
                    startDiskPrefetch(gen)
                }
            } finally {
                if (gen == queueGeneration) {
                    isQueueFilling = false
                    refreshBufferingFlag(gen)
                }
            }
        }
    }

    private fun startDiskPrefetch(gen: Long) {
        val doc = currentDocument ?: return
        if (gen != queueGeneration) return
        if (diskPrefetchJob?.isActive == true && activeDiskFillGen == gen) return

        activeDiskFillGen = gen
        diskPrefetchJob = serviceScope.launch {
            try {
                val settings = app.settingsRepository.currentSettings()
                val targetUpTo = computeBufferTargetUpTo(settings)
                val fullTargetCount = (targetUpTo - currentIndex).coerceAtLeast(0)
                updateState { it.copy(bufferTargetCount = fullTargetCount) }

                if (settings.ttsEngine != TtsEngineChoice.SUPERTONIC_OFFLINE ||
                    !app.supertonicModelManager.isModelReady() ||
                    paragraphs.isEmpty()
                ) {
                    return@launch
                }

                var idx = (maxOf(queuedUpToIndex, diskBufferedUpToIndex) + 1).coerceAtLeast(currentIndex + 1)
                while (gen == queueGeneration && idx <= targetUpTo && idx < paragraphs.size) {
                    val stopCh = endOfChapterStopIndex
                    if (stopCh != null && paragraphs[idx].chapterIndex != stopCh) break
                    if (isMemoryTight()) break

                    if (!isDiskPrefetching) {
                        isDiskPrefetching = true
                        refreshBufferingFlag(gen)
                    }

                    val nextParagraph = paragraphs[idx]
                    val result = app.ttsOrchestrator.getOrSynthesize(
                        docId = doc.id,
                        paragraphIndex = idx,
                        rawText = nextParagraph.text,
                        language = doc.language,
                        priority = SynthesisPriority.LOW,
                    )
                    if (gen != queueGeneration) return@launch

                    val synth = result.getOrNull() ?: break
                    if (idx > diskBufferedUpToIndex) {
                        diskBufferedUpToIndex = idx
                    }
                    val buffered = (maxOf(queuedUpToIndex, diskBufferedUpToIndex) - currentIndex).coerceAtLeast(0)
                    updateState { it.copy(bufferedAheadCount = buffered) }

                    if (!synth.fromCache) {
                        updateCachedCountAsync(doc.id)
                        delay(100L)
                    }
                    idx++
                }
            } finally {
                if (gen == queueGeneration) {
                    isDiskPrefetching = false
                    refreshBufferingFlag(gen)
                }
            }
        }
    }

    private fun isMemoryTight(): Boolean {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return mi.lowMemory || mi.availMem < LOW_MEMORY_PREFETCH_THRESHOLD_BYTES
    }

    private fun updateCachedCountAsync(docId: Long) {
        serviceScope.launch(Dispatchers.IO) {
            val count = app.audioCacheManager.countCachedParagraphs(docId)
            app.database.documentDao().updateAudioCachedCount(docId, count)
        }
    }

    private fun seekIfQueued(docId: Long, targetIndex: Int): Boolean {
        val targetMediaId = paragraphMediaId(docId, targetIndex)
        for (i in 0 until player.mediaItemCount) {
            if (player.getMediaItemAt(i).mediaId == targetMediaId) {
                player.seekTo(i, 0L)
                if (!player.isPlaying) {
                    player.play()
                }
                return true
            }
        }
        return false
    }

    private fun handlePlaybackEnded() {
        val stopChapterIdx = endOfChapterStopIndex
        val currentParagraph = paragraphs.getOrNull(currentIndex)
        val nextIndex = currentIndex + 1

        if (nextIndex >= paragraphs.size) {
            updateState {
                it.copy(
                    isPlaying = false,
                    isLoading = false,
                    sleepTimerOption = SleepTimerOption.OFF,
                    sleepSecondsRemaining = null,
                )
            }
            endOfChapterStopIndex = null
            return
        }
        val nextParagraph = paragraphs[nextIndex]
        if (stopChapterIdx != null && currentParagraph != null && nextParagraph.chapterIndex != stopChapterIdx) {
            endOfChapterStopIndex = null
            updateState {
                it.copy(
                    isPlaying = false,
                    isLoading = false,
                    sleepTimerOption = SleepTimerOption.OFF,
                    sleepSecondsRemaining = null,
                )
            }
            return
        }

        if (queueFillJob?.isActive == true) {
            updateState { it.copy(isLoading = true) }
        } else {
            playFromParagraph(nextIndex)
        }
    }

    private fun refreshQueue(restartCurrent: Boolean) {
        if (currentDocument == null || paragraphs.isEmpty()) return
        if (restartCurrent) {
            val shouldPlay = player.isPlaying || player.playWhenReady
            playFromParagraph(currentIndex, autoPlay = shouldPlay)
        } else {
            queueFillJob?.cancel()
            diskPrefetchJob?.cancel()
            queueGeneration++
            activeFillGen = -1L
            activeDiskFillGen = -1L
            val curPos = player.currentMediaItemIndex
            if (curPos >= 0 && curPos + 1 < player.mediaItemCount) {
                player.removeMediaItems(curPos + 1, player.mediaItemCount)
            }
            queuedBadges.keys.retainAll { it <= currentIndex }
            queuedUpToIndex = currentIndex
            diskBufferedUpToIndex = currentIndex
            isQueueFilling = false
            isDiskPrefetching = false
            updateState {
                it.copy(
                    bufferedAheadCount = 0,
                    bufferTargetCount = 0,
                    isBufferingAhead = false,
                )
            }
            ensureQueueFilled(queueGeneration)
        }
    }

    private fun buildParagraphMediaItem(
        doc: DocumentEntity,
        paragraphIndex: Int,
        badgeLabel: String,
        file: File,
    ): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(doc.title)
            .setArtist("Абзац ${paragraphIndex + 1} из ${paragraphs.size} • $badgeLabel")
            .setAlbumTitle(doc.author.ifBlank { "VoxaReader" })
            .build()
        return MediaItem.Builder()
            .setMediaId(paragraphMediaId(doc.id, paragraphIndex))
            .setUri(Uri.fromFile(file))
            .setMediaMetadata(metadata)
            .build()
    }

    private fun getOrCreatePauseFile(extraPauseMs: Int, sampleRate: Int): File {
        val clamped = extraPauseMs.coerceIn(50, 1000)
        val safeRate = sampleRate.coerceIn(8_000, 192_000)
        val file = File(cacheDir, "voxa_gap_${clamped}ms_${safeRate}hz.wav")
        if (!file.exists() || file.length() <= 44L) {
            val samples = FloatArray((safeRate * clamped) / 1000)
            WavWriter.writePcm16MonoWav(samples, safeRate, file)
        }
        return file
    }

    private fun skipBy(delta: Int) {
        val doc = currentDocument ?: return
        if (paragraphs.isEmpty()) return
        val target = (currentIndex + delta).coerceIn(0, paragraphs.lastIndex)
        if (!seekIfQueued(doc.id, target)) {
            playFromParagraph(target)
        }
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
                ensureQueueFilled(queueGeneration)
                startDiskPrefetch(queueGeneration)
            }
            SleepTimerOption.END_OF_CHAPTER -> {
                val chapterIdx = paragraphs.getOrNull(currentIndex)?.chapterIndex
                endOfChapterStopIndex = chapterIdx
                if (chapterIdx != null) {
                    trimQueuedItemsAfterChapter(chapterIdx)
                }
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

    private fun trimQueuedItemsAfterChapter(chapterIdx: Int) {
        val curPos = player.currentMediaItemIndex
        var removeFrom = -1
        for (i in (curPos + 1).coerceAtLeast(0) until player.mediaItemCount) {
            val id = player.getMediaItemAt(i).mediaId
            val nextIdx = parseParagraphMediaId(id)?.second
                ?: id.takeIf { it.startsWith("pause:") }?.substringAfterLast(':')?.toIntOrNull()
            if (nextIdx != null && paragraphs.getOrNull(nextIdx)?.chapterIndex != chapterIdx) {
                removeFrom = i
                break
            }
        }
        if (removeFrom >= 0) {
            player.removeMediaItems(removeFrom, player.mediaItemCount)
            var lastIdx = currentIndex
            for (i in 0 until player.mediaItemCount) {
                val p = parseParagraphMediaId(player.getMediaItemAt(i).mediaId)?.second
                if (p != null && p > lastIdx) lastIdx = p
            }
            queuedUpToIndex = lastIdx
            diskBufferedUpToIndex = minOf(diskBufferedUpToIndex, lastIdx)
            val buffered = (maxOf(queuedUpToIndex, diskBufferedUpToIndex) - currentIndex).coerceAtLeast(0)
            updateState { it.copy(bufferedAheadCount = buffered) }
        }
    }

    private fun stopPlayback() {
        queueGeneration++
        activeFillGen = -1L
        activeDiskFillGen = -1L
        startJob?.cancel()
        playJob?.cancel()
        queueFillJob?.cancel()
        diskPrefetchJob?.cancel()
        sleepTimerJob?.cancel()
        queuedBadges.clear()
        queuedUpToIndex = -1
        diskBufferedUpToIndex = -1
        isQueueFilling = false
        isDiskPrefetching = false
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
        private const val EXO_QUEUE_WINDOW_LOCAL = 4
        private const val CHAPTER_DISK_PREFETCH_CAP = 80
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
        const val ACTION_STOP_IF_DOCUMENT = "com.voxareader.app.action.STOP_IF_DOCUMENT"
        const val ACTION_STOP = "com.voxareader.app.action.STOP"

        const val EXTRA_CALLER_TOKEN = "extra_caller_token"
        internal val INTERNAL_CALLER_TOKEN: String = java.util.UUID.randomUUID().toString()
        const val EXTRA_DOCUMENT_ID = "extra_document_id"
        const val EXTRA_PARAGRAPH_INDEX = "extra_paragraph_index"
        const val EXTRA_SPEED = "extra_speed"
        const val EXTRA_SLEEP_TIMER_OPTION = "extra_sleep_timer_option"
        const val EXTRA_RESTART_CURRENT = "extra_restart_current"

        fun paragraphMediaId(docId: Long, paragraphIndex: Int): String = "p:$docId:$paragraphIndex"

        fun pauseMediaId(docId: Long, nextParagraphIndex: Int): String = "pause:$docId:$nextParagraphIndex"

        fun parseParagraphMediaId(mediaId: String?): Pair<Long, Int>? {
            if (mediaId == null || !mediaId.startsWith("p:")) return null
            val parts = mediaId.split(':')
            if (parts.size != 3) return null
            val docId = parts[1].toLongOrNull() ?: return null
            val paragraphIdx = parts[2].toIntOrNull() ?: return null
            if (docId < 0L || paragraphIdx < 0) return null
            return docId to paragraphIdx
        }

        private val _playbackState = MutableStateFlow(PlaybackUiState())
        val playbackState: StateFlow<PlaybackUiState> = _playbackState.asStateFlow()

        private fun updateState(transform: (PlaybackUiState) -> PlaybackUiState) {
            _playbackState.value = transform(_playbackState.value)
        }
    }
}
