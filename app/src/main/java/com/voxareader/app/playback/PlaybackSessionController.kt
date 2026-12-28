package com.voxareader.app.playback

import com.voxareader.app.data.db.DocumentEntity
import com.voxareader.app.data.db.ParagraphEntity
import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.data.prefs.ParagraphPausePreset
import com.voxareader.app.data.prefs.TtsEngineChoice
import com.voxareader.app.tts.SynthesisPriority
import com.voxareader.app.tts.TtsOrchestrator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class TtsConfigSignature(
    val ttsEngine: TtsEngineChoice,
    val edgeVoiceId: String,
    val googleVoiceId: String,
    val supertonicSpeakerId: Int,
    val supertonicSteps: Int,
)

fun AppSettings.toTtsConfigSignature(): TtsConfigSignature = TtsConfigSignature(
    ttsEngine = ttsEngine,
    edgeVoiceId = edgeVoiceId,
    googleVoiceId = googleVoiceId,
    supertonicSpeakerId = supertonicSpeakerId,
    supertonicSteps = supertonicSteps,
)

/**
 * Pure-Kotlin playback session coordinator encapsulating document loading, synthesis,
 * seeking, corrupt-audio recovery, sleep timer, and lifecycle cleanup.
 */
class PlaybackSessionController(
    private val stateStore: PlaybackStateStore,
    private val queueManager: PlaybackQueueManager,
    private val cacheCoordinator: PlaybackCacheCoordinator,
    private val prefetchCoordinator: PlaybackPrefetchCoordinator,
    private val ttsOrchestrator: TtsOrchestrator,
    private val player: PlaybackMediaPlayer,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val settingsProvider: suspend () -> AppSettings,
    private val loadDocument: suspend (Long) -> DocumentEntity?,
    private val loadParagraphs: suspend (Long) -> List<ParagraphEntity>,
    private val saveProgress: suspend (docId: Long, paragraphIndex: Int, chapterIndex: Int) -> Unit,
    private val saveSpeed: suspend (Float) -> Unit,
    private val onIdleStopForeground: () -> Unit = {},
    private val settingsFlow: Flow<AppSettings>? = null,
) {
    private var currentDocument: DocumentEntity? = null
    private var paragraphs: List<ParagraphEntity> = emptyList()
    private var currentIndex: Int = 0
    private var currentSpeed: Float = 1.0f
    private var currentPauseMs: Int = ParagraphPausePreset.SEAMLESS.ms
    private var endOfChapterStopIndex: Int? = null
    private var currentAudioFile: File? = null
    private var headerRetriedIndex: Int = -1
    private var playerErrorRetriedIndex: Int = -1
    @Volatile
    private var destroyed: Boolean = false

    private var startJob: Job? = null
    private var playJob: Job? = null
    private var resetJob: Job? = null
    private var settingsWatchJob: Job? = null
    private var sleepTimerJob: Job? = null

    fun activeDocumentId(): Long? = currentDocument?.id
    fun hasActiveDocument(): Boolean = currentDocument != null
    fun hasNext(): Boolean = currentIndex < paragraphs.lastIndex
    fun hasPrevious(): Boolean = currentIndex > 0

    fun initializeSettings() {
        scope.launch {
            val settings = settingsProvider()
            if (destroyed) return@launch
            currentSpeed = settings.playbackSpeed
            currentPauseMs = settings.paragraphPauseMs
            player.setSpeed(currentSpeed)
            stateStore.setSpeed(currentSpeed)
        }
        val flow = settingsFlow ?: return
        settingsWatchJob?.cancel()
        settingsWatchJob = scope.launch {
            flow
                .map { it.toTtsConfigSignature() }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    if (!destroyed && currentDocument != null) {
                        resetTtsSession(clearDocCache = false)
                    }
                }
        }
    }

    fun playOrSeekDocument(docId: Long, requestedIndex: Int) {
        if (destroyed) return
        if (currentDocument?.id == docId && paragraphs.isNotEmpty()) {
            startJob?.cancel()
            val clamped = requestedIndex.coerceIn(0, paragraphs.lastIndex)
            if (!queueManager.seekIfQueued(player, docId, clamped)) {
                playFromParagraph(clamped)
            }
        } else {
            val previousDocId = currentDocument?.id
            if (previousDocId != null && previousDocId != docId) {
                cancelDocumentWork(previousDocId)
            }
            startJob?.cancel()
            startJob = scope.launch { startDocument(docId, requestedIndex) }
        }
    }

    suspend fun startDocument(docId: Long, requestedIndex: Int) {
        if (destroyed) return
        val previousDocId = currentDocument?.id
        if (previousDocId != null && previousDocId != docId) {
            cancelDocumentWork(previousDocId, cancelStartJob = false)
        }

        val doc = withContext(ioDispatcher) { loadDocument(docId) }
        if (destroyed) return
        if (doc == null) {
            if (currentDocument == null) onIdleStopForeground()
            return
        }
        val docParagraphs = withContext(ioDispatcher) { loadParagraphs(docId) }
        if (destroyed) return
        if (docParagraphs.isEmpty()) {
            if (currentDocument == null) onIdleStopForeground()
            return
        }

        currentDocument = doc
        paragraphs = docParagraphs
        val clamped = requestedIndex.coerceIn(0, docParagraphs.lastIndex)
        currentIndex = clamped
        endOfChapterStopIndex = null
        headerRetriedIndex = -1
        playerErrorRetriedIndex = -1

        val settings = settingsProvider()
        if (destroyed) return
        currentSpeed = settings.playbackSpeed
        currentPauseMs = settings.paragraphPauseMs
        player.setSpeed(currentSpeed)
        stateStore.setSpeed(currentSpeed)

        playFromParagraph(clamped)
    }

    fun playFromParagraph(index: Int, autoPlay: Boolean = true) {
        if (destroyed) return
        val doc = currentDocument ?: return
        if (paragraphs.isEmpty()) return
        val clamped = index.coerceIn(0, paragraphs.lastIndex)
        if (clamped != headerRetriedIndex) {
            headerRetriedIndex = -1
        }
        if (clamped != playerErrorRetriedIndex) {
            playerErrorRetriedIndex = -1
        }
        currentIndex = clamped
        val paragraph = paragraphs[clamped]

        playJob?.cancel()
        prefetchCoordinator.cancelAll()
        val gen = queueManager.resetQueue()
        prefetchCoordinator.resetDiskBuffer(-1)

        stateStore.setLoadingParagraph(
            documentId = doc.id,
            documentTitle = doc.title,
            chapterIndex = paragraph.chapterIndex,
            paragraphIndex = clamped,
            totalParagraphs = paragraphs.size,
        )

        scope.launch(ioDispatcher) {
            if (!destroyed) {
                saveProgress(doc.id, clamped, paragraph.chapterIndex)
            }
        }

        playJob = scope.launch {
            try {
                val settings = settingsProvider()
                if (destroyed || gen != queueManager.queueGeneration) return@launch
                currentPauseMs = settings.paragraphPauseMs

                var result = ttsOrchestrator.getOrSynthesize(
                    docId = doc.id,
                    paragraphIndex = clamped,
                    rawText = paragraph.text,
                    language = doc.language,
                    priority = SynthesisPriority.HIGH,
                )
                if (destroyed || gen != queueManager.queueGeneration) return@launch

                // Detect corrupted cached audio (e.g. bad WAV header) and re-synthesize once
                val firstSynth = result.getOrNull()
                if (firstSynth != null && !cacheCoordinator.isUsableAudioFile(firstSynth.file)) {
                    if (headerRetriedIndex != clamped) {
                        headerRetriedIndex = clamped
                        withContext(ioDispatcher) {
                            cacheCoordinator.invalidateCorruptFile(firstSynth.file, doc.id)
                        }
                        if (destroyed || gen != queueManager.queueGeneration) return@launch
                        result = ttsOrchestrator.getOrSynthesize(
                            docId = doc.id,
                            paragraphIndex = clamped,
                            rawText = paragraph.text,
                            language = doc.language,
                            priority = SynthesisPriority.HIGH,
                        )
                        if (destroyed || gen != queueManager.queueGeneration) return@launch
                    }
                }

                result.onSuccess { synth ->
                    if (!cacheCoordinator.isUsableAudioFile(synth.file)) {
                        stateStore.setError("Повреждённый аудиофайл абзаца")
                        return@onSuccess
                    }
                    val mediaItem = queueManager.buildParagraphItem(
                        doc = doc,
                        totalParagraphs = paragraphs.size,
                        paragraphIndex = clamped,
                        badgeLabel = synth.badgeLabel,
                        file = synth.file,
                    )
                    currentAudioFile = synth.file
                    queueManager.replaceCurrentItem(
                        paragraphIndex = clamped,
                        badgeLabel = synth.badgeLabel,
                        file = synth.file,
                        engineUsed = synth.engineUsed,
                        voiceLabel = synth.voiceLabel,
                        isFallback = synth.isFallback,
                    )
                    prefetchCoordinator.resetDiskBuffer(clamped)

                    player.setVolume(1.0f)
                    player.setMediaItem(mediaItem)
                    player.setSpeed(currentSpeed)
                    player.prepare()
                    if (autoPlay) {
                        player.play()
                    }

                    stateStore.setParagraphReady(
                        isPlaying = player.isPlaying,
                        engineBadge = synth.badgeLabel,
                        activeEngine = synth.engineUsed,
                        activeVoiceLabel = synth.voiceLabel,
                        isFallbackEngine = synth.isFallback,
                    )

                    scope.launch(ioDispatcher) {
                        if (!destroyed) cacheCoordinator.refreshCachedCount(doc.id)
                    }
                    triggerQueueFill(gen)
                }.onFailure { err ->
                    if (err is CancellationException) return@onFailure
                    stateStore.setError(err.message ?: "Не удалось озвучить абзац")
                }
            } catch (_: CancellationException) {
                // Expected when superseded by seek, book switch, stop, or destroy
            }
        }
    }

    fun togglePlayPause() {
        if (destroyed) return
        if (player.isPlaying) {
            player.pause()
        } else if (player.mediaItemCount > 0 && !player.isEnded) {
            player.play()
        } else {
            if (currentDocument?.id == null) return
            playFromParagraph(currentIndex)
        }
    }

    fun pause() {
        if (!destroyed) player.pause()
    }

    fun skipBy(delta: Int) {
        if (destroyed) return
        val doc = currentDocument ?: return
        if (paragraphs.isEmpty()) return
        val target = (currentIndex + delta).coerceIn(0, paragraphs.lastIndex)
        if (!queueManager.seekIfQueued(player, doc.id, target)) {
            playFromParagraph(target)
        }
    }

    fun setSpeed(speed: Float) {
        if (destroyed) return
        val clamped = speed.coerceIn(0.6f, 2.5f)
        currentSpeed = clamped
        player.setSpeed(clamped)
        scope.launch { saveSpeed(clamped) }
        stateStore.setSpeed(clamped)
    }

    fun setSleepTimer(option: SleepTimerOption) {
        if (destroyed) return
        sleepTimerJob?.cancel()
        endOfChapterStopIndex = null

        when (option) {
            SleepTimerOption.OFF -> {
                player.setVolume(1.0f)
                stateStore.setSleepTimer(option, null)
                triggerQueueFill(queueManager.queueGeneration)
                triggerDiskPrefetch(queueManager.queueGeneration)
            }
            SleepTimerOption.END_OF_CHAPTER -> {
                val chapterIdx = paragraphs.getOrNull(currentIndex)?.chapterIndex
                endOfChapterStopIndex = chapterIdx
                if (chapterIdx != null) {
                    val lastIdx = queueManager.trimQueuedAfterChapter(player, paragraphs, currentIndex, chapterIdx)
                    prefetchCoordinator.clampDiskBuffer(lastIdx)
                    val buffered = (maxOf(lastIdx, prefetchCoordinator.diskBufferedUpToIndex) - currentIndex)
                        .coerceAtLeast(0)
                    stateStore.setBufferedAhead(buffered)
                }
                player.setVolume(1.0f)
                stateStore.setSleepTimer(option, null)
            }
            else -> {
                val totalSeconds = (option.minutes ?: 0) * 60L
                stateStore.setSleepTimer(option, totalSeconds)
                sleepTimerJob = scope.launch {
                    var remaining = totalSeconds
                    while (!destroyed && remaining > 0) {
                        delay(1000L)
                        remaining--
                        if (remaining in 1..5 && player.isPlaying) {
                            player.setVolume((remaining / 5f).coerceIn(0.05f, 1.0f))
                        }
                        stateStore.setSleepTimer(option, remaining)
                    }
                    if (!destroyed) {
                        player.pause()
                        player.setVolume(1.0f)
                        stateStore.setEndedAndClearSleepTimer()
                    }
                }
            }
        }
    }

    fun resetTtsSession(clearDocCache: Boolean = false) {
        if (destroyed) return
        val doc = currentDocument ?: return
        if (paragraphs.isEmpty()) return
        val targetIndex = currentIndex.coerceIn(0, paragraphs.lastIndex)
        val wasPlaying = player.isPlaying || player.playWhenReady

        resetJob?.cancel()
        playJob?.cancel()
        prefetchCoordinator.cancelAll()
        queueManager.resetQueue()
        prefetchCoordinator.resetDiskBuffer(-1)
        ttsOrchestrator.cancelForDocument(doc.id, includeRunning = true)
        headerRetriedIndex = -1
        playerErrorRetriedIndex = -1
        currentAudioFile = null

        player.stop()
        player.clearMediaItems()

        if (clearDocCache) {
            stateStore.setResetWaiting(isLoading = wasPlaying)
            resetJob = scope.launch {
                withContext(ioDispatcher) {
                    cacheCoordinator.clearDocumentCache(doc.id)
                }
                if (destroyed || currentDocument?.id != doc.id) return@launch
                if (wasPlaying) {
                    playFromParagraph(targetIndex, autoPlay = true)
                } else {
                    stateStore.setResetWaiting(isLoading = false)
                }
            }
        } else {
            if (wasPlaying) {
                playFromParagraph(targetIndex, autoPlay = true)
            } else {
                stateStore.setResetWaiting(isLoading = false)
            }
        }
    }

    fun refreshQueue(restartCurrent: Boolean) {
        if (destroyed || currentDocument == null || paragraphs.isEmpty()) return
        if (restartCurrent) {
            resetTtsSession(clearDocCache = false)
        } else {
            prefetchCoordinator.cancelAll()
            val gen = queueManager.clearUpcomingQueue(player, currentIndex)
            prefetchCoordinator.resetDiskBuffer(currentIndex)
            stateStore.clearBufferCounts()
            triggerQueueFill(gen)
        }
    }

    fun onIsPlayingChanged(isPlaying: Boolean) {
        if (!destroyed) {
            stateStore.setPlaying(isPlaying)
        }
    }

    fun onMediaItemTransition(mediaId: String?) {
        if (destroyed) return
        val doc = currentDocument ?: return
        val parsed = PlaybackQueueManager.parseParagraphMediaId(mediaId) ?: return
        if (parsed.first != doc.id) return
        val newIndex = parsed.second.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0))
        val paragraph = paragraphs.getOrNull(newIndex) ?: return

        if (newIndex != currentIndex) {
            currentIndex = newIndex
            headerRetriedIndex = -1
            playerErrorRetriedIndex = -1
            currentAudioFile = queueManager.fileFor(newIndex)
            val source = queueManager.sourceFor(newIndex)
            val buffered = (maxOf(queueManager.queuedUpToIndex, prefetchCoordinator.diskBufferedUpToIndex) - newIndex)
                .coerceAtLeast(0)
            stateStore.setParagraphTransition(
                documentId = doc.id,
                documentTitle = doc.title,
                chapterIndex = paragraph.chapterIndex,
                paragraphIndex = newIndex,
                totalParagraphs = paragraphs.size,
                engineBadge = source?.badgeLabel ?: queueManager.badgeFor(newIndex),
                bufferedAheadCount = buffered,
                activeEngine = source?.engineUsed,
                activeVoiceLabel = source?.voiceLabel.orEmpty(),
                isFallbackEngine = source?.isFallback ?: false,
            )
            scope.launch(ioDispatcher) {
                if (!destroyed) saveProgress(doc.id, newIndex, paragraph.chapterIndex)
            }
        }

        queueManager.trimPlayedItems(player)
        triggerQueueFill(queueManager.queueGeneration)
        triggerDiskPrefetch(queueManager.queueGeneration)
    }

    fun onPlaybackEnded() {
        if (destroyed) return
        if (currentDocument == null) return
        val stopChapterIdx = endOfChapterStopIndex
        val currentParagraph = paragraphs.getOrNull(currentIndex)
        val nextIndex = currentIndex + 1

        if (nextIndex >= paragraphs.size) {
            endOfChapterStopIndex = null
            stateStore.setEndedAndClearSleepTimer()
            return
        }
        val nextParagraph = paragraphs[nextIndex]
        if (stopChapterIdx != null && currentParagraph != null && nextParagraph.chapterIndex != stopChapterIdx) {
            endOfChapterStopIndex = null
            stateStore.setEndedAndClearSleepTimer()
            return
        }

        if (prefetchCoordinator.isQueueFillActive()) {
            stateStore.setWaitingForNextItem()
        } else {
            playFromParagraph(nextIndex)
        }
    }

    fun onPlayerError(message: String) {
        if (destroyed) return
        val doc = currentDocument
        val file = currentAudioFile
        if (doc != null && file != null && playerErrorRetriedIndex != currentIndex) {
            val retryIndex = currentIndex
            playerErrorRetriedIndex = retryIndex
            scope.launch {
                withContext(ioDispatcher) {
                    cacheCoordinator.invalidateCorruptFile(file, doc.id)
                }
                if (!destroyed && currentDocument?.id == doc.id) {
                    playFromParagraph(retryIndex, autoPlay = true)
                }
            }
            return
        }
        stateStore.setError("Ошибка воспроизведения: $message")
    }

    fun stopIfDocument(docId: Long): Boolean {
        if (currentDocument?.id == docId) {
            stopPlayback()
            return true
        }
        return false
    }

    fun stopPlayback() {
        val prevDocId = currentDocument?.id
        startJob?.cancel()
        resetJob?.cancel()
        playJob?.cancel()
        prefetchCoordinator.cancelAll()
        sleepTimerJob?.cancel()
        queueManager.resetQueue()
        prefetchCoordinator.resetDiskBuffer(-1)
        if (prevDocId != null) {
            ttsOrchestrator.cancelForDocument(prevDocId, includeRunning = true)
        }
        currentDocument = null
        paragraphs = emptyList()
        currentAudioFile = null
        headerRetriedIndex = -1
        playerErrorRetriedIndex = -1
        endOfChapterStopIndex = null
        player.stop()
        player.clearMediaItems()
        stateStore.resetToStopped(currentSpeed)
    }

    fun destroy() {
        destroyed = true
        val prevDocId = currentDocument?.id
        settingsWatchJob?.cancel()
        startJob?.cancel()
        resetJob?.cancel()
        playJob?.cancel()
        prefetchCoordinator.cancelAll()
        sleepTimerJob?.cancel()
        queueManager.resetQueue()
        prefetchCoordinator.resetDiskBuffer(-1)
        if (prevDocId != null) {
            ttsOrchestrator.cancelForDocument(prevDocId, includeRunning = true)
        }
        currentDocument = null
        paragraphs = emptyList()
        currentAudioFile = null
    }

    private fun cancelDocumentWork(docId: Long, cancelStartJob: Boolean = true) {
        if (cancelStartJob) {
            startJob?.cancel()
        }
        resetJob?.cancel()
        playJob?.cancel()
        prefetchCoordinator.cancelAll()
        queueManager.resetQueue()
        prefetchCoordinator.resetDiskBuffer(-1)
        ttsOrchestrator.cancelForDocument(docId, includeRunning = true)
    }

    private fun triggerQueueFill(gen: Long) {
        prefetchCoordinator.ensureQueueFilled(
            gen = gen,
            docProvider = { currentDocument },
            paragraphsProvider = { paragraphs },
            currentIndexProvider = { currentIndex },
            endOfChapterStopProvider = { endOfChapterStopIndex },
            onPauseMsUpdated = { currentPauseMs = it },
        )
    }

    private fun triggerDiskPrefetch(gen: Long) {
        prefetchCoordinator.startDiskPrefetch(
            gen = gen,
            docProvider = { currentDocument },
            paragraphsProvider = { paragraphs },
            currentIndexProvider = { currentIndex },
            endOfChapterStopProvider = { endOfChapterStopIndex },
        )
    }
}
