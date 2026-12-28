package com.voxareader.app.playback

import com.voxareader.app.data.db.DocumentEntity
import com.voxareader.app.data.db.ParagraphEntity
import com.voxareader.app.data.db.SourceType
import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.data.prefs.ParagraphPausePreset
import com.voxareader.app.data.prefs.TtsEngineChoice
import com.voxareader.app.tts.AudioCacheManager
import com.voxareader.app.tts.PriorityAwareTtsEngine
import com.voxareader.app.tts.PriorityGate
import com.voxareader.app.tts.PriorityToken
import com.voxareader.app.tts.SynthesisPriority
import com.voxareader.app.tts.SynthesisTaskState
import com.voxareader.app.tts.TtsEngine
import com.voxareader.app.tts.TtsOrchestrator
import com.voxareader.app.tts.WavWriter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackSessionControllerTest {

    private class FakePlaybackMediaPlayer : PlaybackMediaPlayer {
        val items = mutableListOf<QueuedAudioItem>()
        override var isPlaying: Boolean = false
        override var playWhenReady: Boolean = false
        override var isEnded: Boolean = false
        override val mediaItemCount: Int get() = items.size
        override var currentMediaItemIndex: Int = 0
        var currentSpeed: Float = 1.0f
        var currentVolume: Float = 1.0f

        override fun getMediaIdAt(index: Int): String? = items.getOrNull(index)?.mediaId

        override fun setMediaItem(item: QueuedAudioItem) {
            items.clear()
            items.add(item)
            currentMediaItemIndex = 0
            isEnded = false
        }

        override fun addMediaItem(item: QueuedAudioItem) {
            items.add(item)
        }

        override fun removeMediaItems(fromIndex: Int, toIndex: Int) {
            val safeFrom = fromIndex.coerceIn(0, items.size)
            val safeTo = toIndex.coerceIn(safeFrom, items.size)
            items.subList(safeFrom, safeTo).clear()
            if (currentMediaItemIndex >= items.size) {
                currentMediaItemIndex = (items.size - 1).coerceAtLeast(0)
            }
        }

        override fun clearMediaItems() {
            items.clear()
            currentMediaItemIndex = 0
            isPlaying = false
            playWhenReady = false
            isEnded = false
        }

        override fun seekTo(itemIndex: Int, positionMs: Long) {
            currentMediaItemIndex = itemIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
            isEnded = false
        }

        override fun prepare() = Unit

        override fun play() {
            playWhenReady = true
            isPlaying = items.isNotEmpty()
            isEnded = false
        }

        override fun pause() {
            playWhenReady = false
            isPlaying = false
        }

        override fun stop() {
            playWhenReady = false
            isPlaying = false
        }

        override fun setSpeed(speed: Float) {
            currentSpeed = speed
        }

        override fun setVolume(volume: Float) {
            currentVolume = volume
        }
    }

    private class FakeTtsEngine(
        override val engineType: TtsEngineChoice,
        override val fileExtension: String,
        private val shouldFail: () -> Boolean = { false },
        private val gate: PriorityGate? = null,
        private val onSynth: (suspend (text: String, outputFile: File) -> Unit)? = null,
    ) : PriorityAwareTtsEngine {
        val calls = AtomicInteger(0)
        val texts = Collections.synchronizedList(mutableListOf<String>())

        override suspend fun synthesizeToFile(
            text: String,
            language: String,
            voiceId: String,
            outputFile: File,
        ): Result<File> = synthesizeToFile(text, language, voiceId, outputFile, PriorityToken(SynthesisPriority.HIGH)) {}

        override suspend fun synthesizeToFile(
            text: String,
            language: String,
            voiceId: String,
            outputFile: File,
            priorityToken: PriorityToken,
            onStateChanged: (SynthesisTaskState) -> Unit,
        ): Result<File> {
            val exec: suspend () -> Result<File> = {
                calls.incrementAndGet()
                texts.add(text)
                onSynth?.invoke(text, outputFile)
                if (shouldFail()) {
                    Result.failure(IOException("${engineType.name} failed"))
                } else {
                    if (fileExtension == "wav") {
                        WavWriter.writePcm16MonoWav(FloatArray(200) { 0.1f }, 22050, outputFile)
                    } else {
                        outputFile.parentFile?.mkdirs()
                        outputFile.writeBytes(ByteArray(256) { 1 })
                    }
                    Result.success(outputFile)
                }
            }
            return if (gate != null) {
                gate.withPermit(
                    priorityToken = priorityToken,
                    onWaiting = { onStateChanged(SynthesisTaskState.WaitingForPermit) },
                    onAcquired = { onStateChanged(SynthesisTaskState.Running) },
                    block = exec,
                )
            } else {
                onStateChanged(SynthesisTaskState.Running)
                exec()
            }
        }
    }

    private fun makeDoc(id: Long, title: String, count: Int, savedParagraph: Int = 0): DocumentEntity =
        DocumentEntity(
            id = id,
            title = title,
            sourceType = SourceType.BOOK_TXT,
            language = "ru",
            totalParagraphs = count,
            currentParagraphIndex = savedParagraph,
        )

    private fun makeParagraphs(docId: Long, count: Int, prefix: String = "Абзац"): List<ParagraphEntity> =
        (0 until count).map { i ->
            ParagraphEntity(
                id = docId * 1000L + i,
                documentId = docId,
                paragraphIndex = i,
                chapterIndex = i / 5,
                text = "$prefix $i",
            )
        }

    private class Harness(
        val dir: File,
        val dispatcher: kotlinx.coroutines.test.TestDispatcher,
        val scope: CoroutineScope,
        val docs: MutableMap<Long, DocumentEntity>,
        val paragraphsByDoc: MutableMap<Long, List<ParagraphEntity>>,
        var settings: AppSettings,
        var online: Boolean = true,
        var supertonicReady: Boolean = true,
        var memoryTight: Boolean = false,
        val settingsFlow: kotlinx.coroutines.flow.MutableStateFlow<AppSettings>? = null,
        edgeEngine: TtsEngine,
        googleEngine: TtsEngine,
        supertonicEngine: TtsEngine,
        systemEngine: TtsEngine,
    ) {
        val stateStore = PlaybackStateStore()
        val queueManager = PlaybackQueueManager()
        val cacheManager = AudioCacheManager(File(dir, "audio_cache"))
        val cacheDir = File(dir, "tmp_cache").apply { mkdirs() }
        val savedProgress = mutableListOf<Triple<Long, Int, Int>>()
        val cachedCounts = mutableMapOf<Long, Int>()
        val player = FakePlaybackMediaPlayer()
        var destroyed = false

        val cacheCoordinator = PlaybackCacheCoordinator(
            cacheManager = cacheManager,
            cacheDir = cacheDir,
            onUpdateCachedCount = { docId, count -> cachedCounts[docId] = count },
        )

        val orchestrator = TtsOrchestrator(
            cacheManager = cacheManager,
            edgeEngine = edgeEngine,
            googleEngine = googleEngine,
            systemEngine = systemEngine,
            supertonicEngine = supertonicEngine,
            isNetworkAvailable = { online },
            isSupertonicReady = { supertonicReady },
            settingsProvider = { settingsFlow?.value ?: settings },
            synthesisScope = scope,
        )

        val prefetchCoordinator = PlaybackPrefetchCoordinator(
            scope = scope,
            ioDispatcher = dispatcher,
            stateStore = stateStore,
            queueManager = queueManager,
            cacheCoordinator = cacheCoordinator,
            ttsOrchestrator = orchestrator,
            player = player,
            settingsProvider = { settingsFlow?.value ?: settings },
            isSupertonicReady = { supertonicReady },
            isMemoryTight = { memoryTight },
            isDestroyed = { destroyed },
            diskPrefetchDelayMs = 0L,
        )

        val controller = PlaybackSessionController(
            stateStore = stateStore,
            queueManager = queueManager,
            cacheCoordinator = cacheCoordinator,
            prefetchCoordinator = prefetchCoordinator,
            ttsOrchestrator = orchestrator,
            player = player,
            scope = scope,
            ioDispatcher = dispatcher,
            settingsProvider = { settingsFlow?.value ?: settings },
            loadDocument = { docs[it] },
            loadParagraphs = { paragraphsByDoc[it].orEmpty() },
            saveProgress = { d, p, c -> savedProgress.add(Triple(d, p, c)) },
            saveSpeed = { sp ->
                settings = settings.copy(playbackSpeed = sp)
                settingsFlow?.let { it.value = it.value.copy(playbackSpeed = sp) }
            },
            settingsFlow = settingsFlow,
        )

        fun destroyAll() {
            destroyed = true
            controller.destroy()
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    private fun buildHarness(
        dispatcher: kotlinx.coroutines.test.TestDispatcher,
        settings: AppSettings = AppSettings(
            ttsEngine = TtsEngineChoice.SUPERTONIC_OFFLINE,
            paragraphPauseMs = ParagraphPausePreset.SEAMLESS.ms,
            localPrefetchCount = 5,
            prefetchCount = 2,
        ),
        docCount: Int = 10,
        online: Boolean = true,
        supertonicReady: Boolean = true,
        settingsFlow: kotlinx.coroutines.flow.MutableStateFlow<AppSettings>? = null,
        edgeEngine: FakeTtsEngine = FakeTtsEngine(TtsEngineChoice.EDGE, "mp3"),
        googleEngine: FakeTtsEngine = FakeTtsEngine(TtsEngineChoice.GOOGLE_CLOUD, "mp3"),
        supertonicEngine: FakeTtsEngine = FakeTtsEngine(TtsEngineChoice.SUPERTONIC_OFFLINE, "wav"),
        systemEngine: FakeTtsEngine = FakeTtsEngine(TtsEngineChoice.SYSTEM_ANDROID, "wav"),
    ): Harness {
        val dir = Files.createTempDirectory("playback-ctrl-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val docs = mutableMapOf(1L to makeDoc(1L, "Книга 1", docCount))
        val paragraphs = mutableMapOf(1L to makeParagraphs(1L, docCount, "Текст"))
        return Harness(
            dir = dir,
            dispatcher = dispatcher,
            scope = scope,
            docs = docs,
            paragraphsByDoc = paragraphs,
            settings = settings,
            online = online,
            supertonicReady = supertonicReady,
            settingsFlow = settingsFlow,
            edgeEngine = edgeEngine,
            googleEngine = googleEngine,
            supertonicEngine = supertonicEngine,
            systemEngine = systemEngine,
        )
    }

    @Test
    fun `1 startsPlaybackSynthesizesAndUpdatesState`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val supertonic = FakeTtsEngine(TtsEngineChoice.SUPERTONIC_OFFLINE, "wav")
        val h = buildHarness(d, supertonicEngine = supertonic)
        try {
            h.controller.playOrSeekDocument(1L, 0)
            advanceUntilIdle()

            val state = h.stateStore.snapshot()
            assertEquals(1L, state.documentId)
            assertEquals(0, state.paragraphIndex)
            assertTrue(state.isPlaying)
            assertFalse(state.isLoading)
            assertNull(state.errorMessage)
            assertTrue(supertonic.calls.get() >= 1)
        } finally {
            h.destroyAll()
        }
    }

    @Test
    fun `2 pausesAndResumesWithoutResynthesizing`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val supertonic = FakeTtsEngine(TtsEngineChoice.SUPERTONIC_OFFLINE, "wav")
        val h = buildHarness(d, docCount = 1, supertonicEngine = supertonic)
        try {
            h.controller.playOrSeekDocument(1L, 0)
            advanceUntilIdle()
            val callsAfterStart = supertonic.calls.get()
            assertTrue(h.player.isPlaying)

            h.controller.togglePlayPause()
            assertFalse(h.player.isPlaying)

            h.controller.togglePlayPause()
            assertTrue(h.player.isPlaying)
            assertEquals(callsAfterStart, supertonic.calls.get())
        } finally {
            h.destroyAll()
        }
    }

    @Test
    fun `3 switchesParagraphUsingQueuedSeekOrJump`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val h = buildHarness(d, docCount = 12)
        try {
            h.controller.playOrSeekDocument(1L, 0)
            advanceUntilIdle()

            // Paragraph 1 is queued -> seeks directly without resetting queue
            h.controller.skipBy(+1)
            assertEquals("p:1:1", h.player.getMediaIdAt(h.player.currentMediaItemIndex))

            // Paragraph 10 is outside look-ahead window -> jumps and loads paragraph 10
            h.controller.playOrSeekDocument(1L, 10)
            advanceUntilIdle()
            assertEquals(10, h.stateStore.snapshot().paragraphIndex)
            assertEquals("p:1:10", h.player.getMediaIdAt(h.player.currentMediaItemIndex))
        } finally {
            h.destroyAll()
        }
    }

    @Test
    fun `4 switchesBookCancellingPreviousDocumentAndIgnoringStaleResult`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val doc1Entered = CompletableDeferred<Unit>()
        val doc1Gate = CompletableDeferred<Unit>()
        val supertonic = FakeTtsEngine(
            engineType = TtsEngineChoice.SUPERTONIC_OFFLINE,
            fileExtension = "wav",
            onSynth = { text, _ ->
                if (text.startsWith("Книга1")) {
                    doc1Entered.complete(Unit)
                    doc1Gate.await()
                }
            },
        )
        val h = buildHarness(d, docCount = 2, supertonicEngine = supertonic)
        h.paragraphsByDoc[1L] = makeParagraphs(1L, 2, "Книга1")
        h.docs[2L] = makeDoc(2L, "Книга 2", 2)
        h.paragraphsByDoc[2L] = makeParagraphs(2L, 2, "Книга2")
        try {
            h.controller.playOrSeekDocument(1L, 0)
            advanceUntilIdle()
            assertTrue(doc1Entered.isCompleted)

            h.controller.playOrSeekDocument(2L, 0)
            doc1Gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(2L, h.stateStore.snapshot().documentId)
            assertEquals("Книга 2", h.stateStore.snapshot().documentTitle)
        } finally {
            h.destroyAll()
        }
    }

    @Test
    fun `5 switchesTtsEngineAndResynthesizesCurrentParagraph`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val edge = FakeTtsEngine(TtsEngineChoice.EDGE, "mp3")
        val supertonic = FakeTtsEngine(TtsEngineChoice.SUPERTONIC_OFFLINE, "wav")
        val h = buildHarness(
            d,
            docCount = 2,
            settings = AppSettings(ttsEngine = TtsEngineChoice.SUPERTONIC_OFFLINE),
            edgeEngine = edge,
            supertonicEngine = supertonic,
        )
        try {
            h.controller.playOrSeekDocument(1L, 0)
            advanceUntilIdle()
            assertTrue(h.stateStore.snapshot().engineBadge.contains("Supertonic"))

            h.settings = h.settings.copy(ttsEngine = TtsEngineChoice.EDGE)
            h.controller.refreshQueue(restartCurrent = true)
            advanceUntilIdle()

            assertTrue(edge.calls.get() >= 1)
            assertTrue(h.stateStore.snapshot().engineBadge.contains("Edge"))
        } finally {
            h.destroyAll()
        }
    }

    @Test
    fun `6 cancelsBackgroundPrefetchOnSkipAndStop`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val h = buildHarness(d, docCount = 10)
        try {
            h.controller.playOrSeekDocument(1L, 0)
            advanceUntilIdle()
            assertTrue(h.prefetchCoordinator.diskBufferedUpToIndex >= 1)

            h.controller.stopPlayback()
            assertNull(h.stateStore.snapshot().documentId)
            assertFalse(h.player.isPlaying)
            assertEquals(0, h.player.mediaItemCount)
            assertEquals(-1, h.prefetchCoordinator.diskBufferedUpToIndex)
        } finally {
            h.destroyAll()
        }
    }

    @Test
    fun `7 deduplicatesConcurrentSynthesisAndPromotesLowToHigh`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val gate = PriorityGate()
        val holderEntered = CompletableDeferred<Unit>()
        val releaseHolder = CompletableDeferred<Unit>()
        val order = Collections.synchronizedList(mutableListOf<String>())
        val supertonic = FakeTtsEngine(
            engineType = TtsEngineChoice.SUPERTONIC_OFFLINE,
            fileExtension = "wav",
            gate = gate,
            onSynth = { text, _ ->
                order.add(text)
                if (text == "Blocker") {
                    holderEntered.complete(Unit)
                    releaseHolder.await()
                }
            },
        )
        val h = buildHarness(d, docCount = 3, supertonicEngine = supertonic)
        try {
            val blocker = async { h.orchestrator.getOrSynthesize(1L, 99, "Blocker", "ru", SynthesisPriority.HIGH) }
            testScheduler.advanceUntilIdle()
            assertTrue(holderEntered.isCompleted)

            val low = async { h.orchestrator.getOrSynthesize(1L, 0, "Текст 0", "ru", SynthesisPriority.LOW) }
            val otherLow = async { h.orchestrator.getOrSynthesize(1L, 1, "Текст 1", "ru", SynthesisPriority.LOW) }
            testScheduler.runCurrent()

            val high = async { h.orchestrator.getOrSynthesize(1L, 0, "Текст 0", "ru", SynthesisPriority.HIGH) }
            testScheduler.runCurrent()

            releaseHolder.complete(Unit)
            blocker.await().getOrThrow()
            low.await().getOrThrow()
            high.await().getOrThrow()
            otherLow.await().getOrThrow()

            assertEquals(listOf("Blocker", "Текст 0", "Текст 1"), order)
        } finally {
            h.destroyAll()
        }
    }

    @Test
    fun `8 handlesNetworkErrorWithFallbackAndWithoutFallback`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val edge = FakeTtsEngine(TtsEngineChoice.EDGE, "mp3", shouldFail = { true })
        val system = FakeTtsEngine(TtsEngineChoice.SYSTEM_ANDROID, "wav")
        val h1 = buildHarness(
            d,
            docCount = 1,
            settings = AppSettings(ttsEngine = TtsEngineChoice.EDGE, autoOfflineFallback = true),
            online = true,
            supertonicReady = false,
            edgeEngine = edge,
            systemEngine = system,
        )
        try {
            h1.controller.playOrSeekDocument(1L, 0)
            advanceUntilIdle()
            assertTrue(h1.stateStore.snapshot().engineBadge.contains("Системный TTS"))
            assertNull(h1.stateStore.snapshot().errorMessage)
        } finally {
            h1.destroyAll()
        }

        val h2 = buildHarness(
            d,
            docCount = 1,
            settings = AppSettings(ttsEngine = TtsEngineChoice.EDGE, autoOfflineFallback = false),
            online = false,
            supertonicReady = false,
            edgeEngine = edge,
            systemEngine = system,
        )
        try {
            h2.controller.playOrSeekDocument(1L, 0)
            advanceUntilIdle()
            assertNotNull(h2.stateStore.snapshot().errorMessage)
            assertFalse(h2.stateStore.snapshot().isPlaying)
        } finally {
            h2.destroyAll()
        }
    }

    @Test
    fun `9 handlesOfflineModelErrorWithSystemFallbackAndErrorState`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val supertonicFail = FakeTtsEngine(TtsEngineChoice.SUPERTONIC_OFFLINE, "wav", shouldFail = { true })
        val systemOk = FakeTtsEngine(TtsEngineChoice.SYSTEM_ANDROID, "wav")
        val h1 = buildHarness(
            d,
            docCount = 1,
            settings = AppSettings(ttsEngine = TtsEngineChoice.SUPERTONIC_OFFLINE, autoOfflineFallback = true),
            online = false,
            supertonicReady = true,
            supertonicEngine = supertonicFail,
            systemEngine = systemOk,
        )
        try {
            h1.controller.playOrSeekDocument(1L, 0)
            advanceUntilIdle()
            assertTrue(h1.stateStore.snapshot().engineBadge.contains("Системный TTS"))
        } finally {
            h1.destroyAll()
        }

        val systemFail = FakeTtsEngine(TtsEngineChoice.SYSTEM_ANDROID, "wav", shouldFail = { true })
        val h2 = buildHarness(
            d,
            docCount = 1,
            settings = AppSettings(ttsEngine = TtsEngineChoice.SUPERTONIC_OFFLINE, autoOfflineFallback = true),
            online = false,
            supertonicReady = true,
            supertonicEngine = supertonicFail,
            systemEngine = systemFail,
        )
        try {
            h2.controller.playOrSeekDocument(1L, 0)
            advanceUntilIdle()
            assertNotNull(h2.stateStore.snapshot().errorMessage)
        } finally {
            h2.destroyAll()
        }
    }

    @Test
    fun `10 recoversFromCorruptedCachedAudioFileByInvalidatingAndResynthesizing`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val supertonic = FakeTtsEngine(TtsEngineChoice.SUPERTONIC_OFFLINE, "wav")
        val h = buildHarness(d, docCount = 1, supertonicEngine = supertonic)
        try {
            val target = h.cacheManager.targetFile(1L, 0, TtsEngineChoice.SUPERTONIC_OFFLINE, "s0_st5_ru_t3", "Текст 0", "wav")
            target.parentFile?.mkdirs()
            target.writeBytes(ByteArray(200) { 0x33 }) // invalid WAV header
            assertFalse(h.cacheManager.isValidAudioFile(target))

            h.controller.playOrSeekDocument(1L, 0)
            advanceUntilIdle()

            assertEquals(1, supertonic.calls.get())
            assertTrue(h.cacheManager.isValidAudioFile(target))
            assertTrue(h.stateStore.snapshot().isPlaying)

            // Also verify runtime player error invalidates and retries once
            h.controller.onPlayerError("corrupt decode")
            advanceUntilIdle()
            assertEquals(2, supertonic.calls.get())
            assertNull(h.stateStore.snapshot().errorMessage)
        } finally {
            h.destroyAll()
        }
    }

    @Test
    fun `11 restoresSavedParagraphPositionAndPlaybackSpeed`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val h = buildHarness(
            d,
            docCount = 8,
            settings = AppSettings(ttsEngine = TtsEngineChoice.SUPERTONIC_OFFLINE, playbackSpeed = 1.5f),
        )
        h.docs[1L] = makeDoc(1L, "Книга 1", 8, savedParagraph = 5)
        try {
            h.controller.playOrSeekDocument(1L, h.docs[1L]!!.currentParagraphIndex)
            advanceUntilIdle()

            assertEquals(5, h.stateStore.snapshot().paragraphIndex)
            assertEquals(1.5f, h.player.currentSpeed, 0.001f)
            assertEquals(1.5f, h.stateStore.snapshot().speed, 0.001f)
        } finally {
            h.destroyAll()
        }
    }

    @Test
    fun `12 survivesCacheClearedDuringActivePlayback`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val supertonic = FakeTtsEngine(TtsEngineChoice.SUPERTONIC_OFFLINE, "wav")
        val h = buildHarness(d, docCount = 3, supertonicEngine = supertonic)
        try {
            h.controller.playOrSeekDocument(1L, 0)
            advanceUntilIdle()
            val callsBeforeClear = supertonic.calls.get()

            h.cacheManager.clearAll()
            h.controller.playOrSeekDocument(1L, 2)
            advanceUntilIdle()

            assertEquals(2, h.stateStore.snapshot().paragraphIndex)
            assertTrue(supertonic.calls.get() > callsBeforeClear)
            assertNull(h.stateStore.snapshot().errorMessage)
        } finally {
            h.destroyAll()
        }
    }

    @Test
    fun `13 haltsBackgroundDiskPrefetchWhenMemoryIsTightWithoutStoppingPlayback`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val supertonic = FakeTtsEngine(TtsEngineChoice.SUPERTONIC_OFFLINE, "wav")
        val h = buildHarness(
            d,
            docCount = 20,
            settings = AppSettings(ttsEngine = TtsEngineChoice.SUPERTONIC_OFFLINE, localPrefetchCount = 15),
            supertonicEngine = supertonic,
        )
        h.memoryTight = true
        try {
            h.controller.playOrSeekDocument(1L, 0)
            advanceUntilIdle()

            assertTrue(h.stateStore.snapshot().isPlaying)
            // Only current + EXO_QUEUE_WINDOW_LOCAL (4) queued; disk prefetch halted cleanly
            assertTrue(h.prefetchCoordinator.diskBufferedUpToIndex <= 4)
        } finally {
            h.destroyAll()
        }
    }

    @Test
    fun `14 destroyingSessionDuringSynthesisCancelsTasksAndPreventsPostDestroyUpdates`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val entered = CompletableDeferred<Unit>()
        val supertonic = FakeTtsEngine(
            engineType = TtsEngineChoice.SUPERTONIC_OFFLINE,
            fileExtension = "wav",
            onSynth = { _, _ ->
                entered.complete(Unit)
                CompletableDeferred<Unit>().await()
            },
        )
        val h = buildHarness(d, docCount = 2, supertonicEngine = supertonic)
        try {
            h.controller.playOrSeekDocument(1L, 0)
            advanceUntilIdle()
            assertTrue(entered.isCompleted)

            val snapshotBeforeDestroy = h.stateStore.snapshot()
            h.destroyed = true
            h.controller.destroy()
            h.controller.onIsPlayingChanged(true)
            h.controller.onPlayerError("late error")
            advanceUntilIdle()

            assertEquals(snapshotBeforeDestroy, h.stateStore.snapshot())
            assertEquals(0, h.orchestrator.debugInFlightCount())
        } finally {
            h.destroyAll()
        }
    }

    @Test
    fun `15 switchesEngineViaSettingsFlowCancelsInFlightAndResetsQueueImmediately`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val edgePrefetchEntered = CompletableDeferred<Unit>()
        val edgePrefetchGate = CompletableDeferred<Unit>()
        val edge = FakeTtsEngine(
            engineType = TtsEngineChoice.EDGE,
            fileExtension = "mp3",
            onSynth = { text, _ ->
                if (text == "Текст 1") {
                    edgePrefetchEntered.complete(Unit)
                    edgePrefetchGate.await()
                }
            },
        )
        val supertonic = FakeTtsEngine(TtsEngineChoice.SUPERTONIC_OFFLINE, "wav")
        val settingsFlow = kotlinx.coroutines.flow.MutableStateFlow(
            AppSettings(
                ttsEngine = TtsEngineChoice.EDGE,
                paragraphPauseMs = ParagraphPausePreset.SEAMLESS.ms,
                localPrefetchCount = 5,
                prefetchCount = 2,
            ),
        )
        val h = buildHarness(
            d,
            docCount = 4,
            settings = settingsFlow.value,
            settingsFlow = settingsFlow,
            edgeEngine = edge,
            supertonicEngine = supertonic,
        )
        try {
            h.controller.initializeSettings()
            testScheduler.runCurrent()

            h.controller.playOrSeekDocument(1L, 0)
            testScheduler.advanceUntilIdle()
            assertEquals(TtsEngineChoice.EDGE, h.stateStore.snapshot().activeEngine)
            assertTrue(edgePrefetchEntered.isCompleted)
            assertTrue(h.player.items.any { it.file.extension == "mp3" })

            settingsFlow.value = settingsFlow.value.copy(
                ttsEngine = TtsEngineChoice.SUPERTONIC_OFFLINE,
                supertonicSpeakerId = 2,
            )
            testScheduler.runCurrent()
            edgePrefetchGate.complete(Unit)
            advanceUntilIdle()

            val snap = h.stateStore.snapshot()
            assertTrue(supertonic.calls.get() >= 1)
            assertEquals(TtsEngineChoice.SUPERTONIC_OFFLINE, snap.activeEngine)
            assertTrue("Expected voice label to contain Елена, was: ${snap.activeVoiceLabel}", snap.activeVoiceLabel.contains("Елена"))
            assertFalse(snap.isFallbackEngine)
            assertTrue(snap.isPlaying)
            assertTrue(h.player.items.isNotEmpty())
            assertTrue(h.player.items.all { it.file.extension == "wav" })
            assertEquals(0, h.orchestrator.debugInFlightCount())
        } finally {
            h.destroyAll()
        }
    }

    @Test
    fun `16 resetTtsSessionWithClearDocCacheDeletesCacheAndResynthesizes`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val supertonic = FakeTtsEngine(TtsEngineChoice.SUPERTONIC_OFFLINE, "wav")
        val h = buildHarness(d, docCount = 2, supertonicEngine = supertonic)
        try {
            h.controller.playOrSeekDocument(1L, 0)
            advanceUntilIdle()
            assertTrue(h.cacheManager.countCachedParagraphs(1L) >= 1)
            val callsBefore = supertonic.calls.get()

            h.controller.resetTtsSession(clearDocCache = true)
            advanceUntilIdle()

            val snap = h.stateStore.snapshot()
            assertTrue(supertonic.calls.get() > callsBefore)
            assertTrue(snap.isPlaying)
            assertEquals(TtsEngineChoice.SUPERTONIC_OFFLINE, snap.activeEngine)
            assertFalse(snap.isFallbackEngine)
        } finally {
            h.destroyAll()
        }
    }

    @Test
    fun `17 resetTtsSessionWhilePausedClearsStaleQueueWithoutAutoPlay`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val edge = FakeTtsEngine(TtsEngineChoice.EDGE, "mp3")
        val supertonic = FakeTtsEngine(TtsEngineChoice.SUPERTONIC_OFFLINE, "wav")
        val settingsFlow = kotlinx.coroutines.flow.MutableStateFlow(
            AppSettings(
                ttsEngine = TtsEngineChoice.EDGE,
                paragraphPauseMs = ParagraphPausePreset.SEAMLESS.ms,
                localPrefetchCount = 5,
                prefetchCount = 2,
            ),
        )
        val h = buildHarness(
            d,
            docCount = 2,
            settings = settingsFlow.value,
            settingsFlow = settingsFlow,
            edgeEngine = edge,
            supertonicEngine = supertonic,
        )
        try {
            h.controller.initializeSettings()
            testScheduler.runCurrent()

            h.controller.playOrSeekDocument(1L, 0)
            advanceUntilIdle()
            assertTrue(h.player.isPlaying)

            h.controller.pause()
            assertFalse(h.player.isPlaying)

            settingsFlow.value = settingsFlow.value.copy(ttsEngine = TtsEngineChoice.SUPERTONIC_OFFLINE)
            h.controller.resetTtsSession(clearDocCache = false)
            advanceUntilIdle()

            assertEquals(0, h.player.mediaItemCount)
            assertFalse(h.player.isPlaying)
            assertFalse(h.stateStore.snapshot().isPlaying)
            assertEquals(0, supertonic.calls.get())

            h.controller.togglePlayPause()
            advanceUntilIdle()

            assertTrue(supertonic.calls.get() >= 1)
            assertTrue(h.player.isPlaying)
            assertEquals(TtsEngineChoice.SUPERTONIC_OFFLINE, h.stateStore.snapshot().activeEngine)
            assertFalse(h.stateStore.snapshot().isFallbackEngine)
        } finally {
            h.destroyAll()
        }
    }
}
