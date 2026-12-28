package com.voxareader.app.playback

import com.voxareader.app.data.db.DocumentEntity
import com.voxareader.app.data.db.ParagraphEntity
import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.data.prefs.ParagraphPausePreset
import com.voxareader.app.data.prefs.TtsEngineChoice
import com.voxareader.app.tts.SynthesisPriority
import com.voxareader.app.tts.TtsOrchestrator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates player look-ahead queue filling and deeper background disk prefetching
 * while respecting priorities, chapter stop boundaries, and low-memory pressure.
 */
class PlaybackPrefetchCoordinator(
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val stateStore: PlaybackStateStore,
    private val queueManager: PlaybackQueueManager,
    private val cacheCoordinator: PlaybackCacheCoordinator,
    private val ttsOrchestrator: TtsOrchestrator,
    private val player: PlaybackMediaPlayer,
    private val settingsProvider: suspend () -> AppSettings,
    private val isSupertonicReady: () -> Boolean,
    private val isMemoryTight: () -> Boolean,
    private val isDestroyed: () -> Boolean,
    private val diskPrefetchDelayMs: Long = 100L,
) {
    private var queueFillJob: Job? = null
    private var diskPrefetchJob: Job? = null
    private var activeFillGen: Long = -1L
    private var activeDiskFillGen: Long = -1L

    var diskBufferedUpToIndex: Int = -1
        private set
    var isQueueFilling: Boolean = false
        private set
    var isDiskPrefetching: Boolean = false
        private set

    fun isQueueFillActive(): Boolean = queueFillJob?.isActive == true

    fun resetDiskBuffer(index: Int = -1) {
        diskBufferedUpToIndex = index
    }

    fun clampDiskBuffer(maxIndex: Int) {
        diskBufferedUpToIndex = minOf(diskBufferedUpToIndex, maxIndex)
    }

    fun cancelAll() {
        queueFillJob?.cancel()
        diskPrefetchJob?.cancel()
        queueFillJob = null
        diskPrefetchJob = null
        activeFillGen = -1L
        activeDiskFillGen = -1L
        isQueueFilling = false
        isDiskPrefetching = false
    }

    fun computeBufferTargetUpTo(
        paragraphs: List<ParagraphEntity>,
        currentIndex: Int,
        endOfChapterStopIndex: Int?,
        settings: AppSettings,
    ): Int {
        if (paragraphs.isEmpty()) return -1
        var hardLimit = paragraphs.lastIndex
        if (endOfChapterStopIndex != null) {
            var stopEnd = currentIndex
            for (i in currentIndex..paragraphs.lastIndex) {
                if (paragraphs[i].chapterIndex == endOfChapterStopIndex) {
                    stopEnd = i
                } else {
                    break
                }
            }
            hardLimit = stopEnd
        }
        return if (settings.ttsEngine == TtsEngineChoice.SUPERTONIC_OFFLINE && isSupertonicReady()) {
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

    fun ensureQueueFilled(
        gen: Long,
        docProvider: () -> DocumentEntity?,
        paragraphsProvider: () -> List<ParagraphEntity>,
        currentIndexProvider: () -> Int,
        endOfChapterStopProvider: () -> Int?,
        onPauseMsUpdated: (Int) -> Unit,
    ) {
        if (isDestroyed() || gen != queueManager.queueGeneration) return
        if (docProvider() == null) return
        if (queueFillJob?.isActive == true && activeFillGen == gen) return

        activeFillGen = gen
        queueFillJob = scope.launch {
            try {
                while (!isDestroyed() && gen == queueManager.queueGeneration) {
                    val doc = docProvider() ?: break
                    val paragraphs = paragraphsProvider()
                    val currentIndex = currentIndexProvider()
                    val stopCh = endOfChapterStopProvider()
                    val settings = settingsProvider()
                    onPauseMsUpdated(settings.paragraphPauseMs)

                    val targetUpToAll = computeBufferTargetUpTo(paragraphs, currentIndex, stopCh, settings)
                    stateStore.setBufferTarget((targetUpToAll - currentIndex).coerceAtLeast(0))

                    val lookAhead = if (settings.ttsEngine == TtsEngineChoice.SUPERTONIC_OFFLINE) {
                        EXO_QUEUE_WINDOW_LOCAL
                    } else {
                        settings.prefetchCount.coerceIn(2, 6)
                    }
                    val targetUpTo = (currentIndex + lookAhead).coerceAtMost(paragraphs.lastIndex)
                    val nextIdx = queueManager.queuedUpToIndex + 1

                    if (nextIdx > targetUpTo || nextIdx >= paragraphs.size) break
                    if (stopCh != null && paragraphs[nextIdx].chapterIndex != stopCh) break

                    isQueueFilling = true
                    refreshBufferingFlag(gen)

                    val nextParagraph = paragraphs[nextIdx]
                    val priority = if (nextIdx == currentIndex + 1) {
                        SynthesisPriority.HIGH
                    } else {
                        SynthesisPriority.LOW
                    }
                    val result = ttsOrchestrator.getOrSynthesize(
                        docId = doc.id,
                        paragraphIndex = nextIdx,
                        rawText = nextParagraph.text,
                        language = doc.language,
                        priority = priority,
                    )
                    if (isDestroyed() || gen != queueManager.queueGeneration) return@launch

                    val synth = result.getOrElse { err ->
                        if (player.isEnded && nextIdx == currentIndexProvider() + 1) {
                            stateStore.setError(err.message ?: "Не удалось озвучить следующий абзац")
                        }
                        return@launch
                    }

                    val extraPauseMs = (settings.paragraphPauseMs - ParagraphPausePreset.SEAMLESS.ms).coerceAtLeast(0)
                    val wasWaitingAtEnd = player.isEnded && player.playWhenReady
                    val pauseFile = if (extraPauseMs > 0) {
                        withContext(ioDispatcher) {
                            val sampleRate = cacheCoordinator.resolvePauseSampleRate(synth.file, synth.engineUsed)
                            cacheCoordinator.getOrCreatePauseFile(extraPauseMs, sampleRate)
                        }
                    } else {
                        null
                    }
                    if (isDestroyed() || gen != queueManager.queueGeneration) return@launch

                    val paragraphItemIndex = queueManager.appendParagraph(
                        player = player,
                        doc = doc,
                        totalParagraphs = paragraphs.size,
                        paragraphIndex = nextIdx,
                        badgeLabel = synth.badgeLabel,
                        file = synth.file,
                        pauseFile = pauseFile,
                        engineUsed = synth.engineUsed,
                        voiceLabel = synth.voiceLabel,
                        isFallback = synth.isFallback,
                    )
                    if (nextIdx > diskBufferedUpToIndex) {
                        diskBufferedUpToIndex = nextIdx
                    }
                    val buffered = (maxOf(queueManager.queuedUpToIndex, diskBufferedUpToIndex) - currentIndexProvider())
                        .coerceAtLeast(0)
                    stateStore.setBufferedAhead(buffered)

                    if (wasWaitingAtEnd) {
                        player.seekTo(paragraphItemIndex, 0L)
                        player.prepare()
                        player.play()
                    }
                    if (!synth.fromCache) {
                        scope.launch(ioDispatcher) { cacheCoordinator.refreshCachedCount(doc.id) }
                    }
                }
                if (!isDestroyed() && gen == queueManager.queueGeneration) {
                    startDiskPrefetch(
                        gen = gen,
                        docProvider = docProvider,
                        paragraphsProvider = paragraphsProvider,
                        currentIndexProvider = currentIndexProvider,
                        endOfChapterStopProvider = endOfChapterStopProvider,
                    )
                }
            } finally {
                if (!isDestroyed() && gen == queueManager.queueGeneration) {
                    isQueueFilling = false
                    refreshBufferingFlag(gen)
                }
            }
        }
    }

    fun startDiskPrefetch(
        gen: Long,
        docProvider: () -> DocumentEntity?,
        paragraphsProvider: () -> List<ParagraphEntity>,
        currentIndexProvider: () -> Int,
        endOfChapterStopProvider: () -> Int?,
    ) {
        if (isDestroyed() || gen != queueManager.queueGeneration) return
        val doc = docProvider() ?: return
        if (diskPrefetchJob?.isActive == true && activeDiskFillGen == gen) return

        activeDiskFillGen = gen
        diskPrefetchJob = scope.launch {
            try {
                val settings = settingsProvider()
                val paragraphs = paragraphsProvider()
                val currentIndex = currentIndexProvider()
                val stopCh = endOfChapterStopProvider()
                val targetUpTo = computeBufferTargetUpTo(paragraphs, currentIndex, stopCh, settings)
                stateStore.setBufferTarget((targetUpTo - currentIndex).coerceAtLeast(0))

                if (settings.ttsEngine != TtsEngineChoice.SUPERTONIC_OFFLINE ||
                    !isSupertonicReady() ||
                    paragraphs.isEmpty()
                ) {
                    return@launch
                }

                var idx = (maxOf(queueManager.queuedUpToIndex, diskBufferedUpToIndex) + 1)
                    .coerceAtLeast(currentIndex + 1)
                while (!isDestroyed() && gen == queueManager.queueGeneration && idx <= targetUpTo && idx < paragraphs.size) {
                    if (stopCh != null && paragraphs[idx].chapterIndex != stopCh) break
                    if (isMemoryTight()) break

                    if (!isDiskPrefetching) {
                        isDiskPrefetching = true
                        refreshBufferingFlag(gen)
                    }

                    val nextParagraph = paragraphs[idx]
                    val result = ttsOrchestrator.getOrSynthesize(
                        docId = doc.id,
                        paragraphIndex = idx,
                        rawText = nextParagraph.text,
                        language = doc.language,
                        priority = SynthesisPriority.LOW,
                    )
                    if (isDestroyed() || gen != queueManager.queueGeneration) return@launch

                    val synth = result.getOrNull() ?: break
                    if (idx > diskBufferedUpToIndex) {
                        diskBufferedUpToIndex = idx
                    }
                    val buffered = (maxOf(queueManager.queuedUpToIndex, diskBufferedUpToIndex) - currentIndexProvider())
                        .coerceAtLeast(0)
                    stateStore.setBufferedAhead(buffered)

                    if (!synth.fromCache) {
                        scope.launch(ioDispatcher) { cacheCoordinator.refreshCachedCount(doc.id) }
                        if (diskPrefetchDelayMs > 0L) {
                            delay(diskPrefetchDelayMs)
                        }
                    }
                    idx++
                }
            } finally {
                if (!isDestroyed() && gen == queueManager.queueGeneration) {
                    isDiskPrefetching = false
                    refreshBufferingFlag(gen)
                }
            }
        }
    }

    private fun refreshBufferingFlag(gen: Long) {
        if (!isDestroyed() && gen == queueManager.queueGeneration) {
            stateStore.setBuffering(isQueueFilling || isDiskPrefetching)
        }
    }

    companion object {
        private const val EXO_QUEUE_WINDOW_LOCAL = 4
        private const val CHAPTER_DISK_PREFETCH_CAP = 80
    }
}
