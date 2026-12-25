package com.voxareader.app.tts

import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.data.prefs.TtsEngineChoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

class TtsOrchestratorTest {

    private class FakeEngine(
        override val engineType: TtsEngineChoice,
        override val fileExtension: String = "mp3",
        private val shouldFail: Boolean = false,
        private val startedSignal: CompletableDeferred<Unit>? = null,
        private val releaseGate: CompletableDeferred<Unit>? = null,
    ) : TtsEngine {
        val callCount = AtomicInteger(0)
        val calls: Int get() = callCount.get()

        override suspend fun synthesizeToFile(
            text: String,
            language: String,
            voiceId: String,
            outputFile: File,
        ): Result<File> {
            callCount.incrementAndGet()
            startedSignal?.complete(Unit)
            releaseGate?.await()
            if (shouldFail) return Result.failure(IOException("$engineType failed"))
            outputFile.parentFile?.mkdirs()
            outputFile.writeBytes(ByteArray(256) { 1 })
            return Result.success(outputFile)
        }
    }

    private class FakePriorityEngine(
        private val gate: PriorityGate = PriorityGate(),
        override val engineType: TtsEngineChoice = TtsEngineChoice.SUPERTONIC_OFFLINE,
        override val fileExtension: String = "wav",
        private val onRun: suspend (text: String, token: PriorityToken, outputFile: File) -> Result<File>,
    ) : PriorityAwareTtsEngine {
        val callCount = AtomicInteger(0)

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
        ): Result<File> = gate.withPermit(
            priorityToken = priorityToken,
            onWaiting = { onStateChanged(SynthesisTaskState.WaitingForPermit) },
            onAcquired = { onStateChanged(SynthesisTaskState.Running) },
        ) {
            callCount.incrementAndGet()
            onRun(text, priorityToken, outputFile)
        }
    }

    private suspend fun awaitCondition(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!predicate()) {
                yield()
            }
        }
    }

    @Test
    fun fallsBackToSupertonicBeforeSystemWhenOffline() = runTest {
        val dir = Files.createTempDirectory("tts-orch-1").toFile()
        try {
            val edge = FakeEngine(TtsEngineChoice.EDGE)
            val google = FakeEngine(TtsEngineChoice.GOOGLE_CLOUD)
            val supertonic = FakeEngine(TtsEngineChoice.SUPERTONIC_OFFLINE, "wav")
            val system = FakeEngine(TtsEngineChoice.SYSTEM_ANDROID, "wav")

            val orchestrator = TtsOrchestrator(
                cacheManager = AudioCacheManager(dir),
                edgeEngine = edge,
                googleEngine = google,
                systemEngine = system,
                supertonicEngine = supertonic,
                isNetworkAvailable = { false },
                isSupertonicReady = { true },
                settingsProvider = { AppSettings(ttsEngine = TtsEngineChoice.EDGE, autoOfflineFallback = true) },
            )

            val res = orchestrator.getOrSynthesize(1L, 0, "Привет мир", "ru").getOrThrow()
            assertEquals(TtsEngineChoice.SUPERTONIC_OFFLINE, res.engineUsed)
            assertEquals(0, edge.calls)
            assertEquals(1, supertonic.calls)
            assertEquals(0, system.calls)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun fallsBackToSystemWhenCloudFailsAndSupertonicMissing() = runTest {
        val dir = Files.createTempDirectory("tts-orch-2").toFile()
        try {
            val edge = FakeEngine(TtsEngineChoice.EDGE, shouldFail = true)
            val google = FakeEngine(TtsEngineChoice.GOOGLE_CLOUD)
            val supertonic = FakeEngine(TtsEngineChoice.SUPERTONIC_OFFLINE, "wav")
            val system = FakeEngine(TtsEngineChoice.SYSTEM_ANDROID, "wav")

            val orchestrator = TtsOrchestrator(
                cacheManager = AudioCacheManager(dir),
                edgeEngine = edge,
                googleEngine = google,
                systemEngine = system,
                supertonicEngine = supertonic,
                isNetworkAvailable = { true },
                isSupertonicReady = { false },
                settingsProvider = { AppSettings(ttsEngine = TtsEngineChoice.EDGE, autoOfflineFallback = true) },
            )

            val res = orchestrator.getOrSynthesize(2L, 0, "Тестовый абзац", "ru").getOrThrow()
            assertEquals(TtsEngineChoice.SYSTEM_ANDROID, res.engineUsed)
            assertEquals(1, edge.calls)
            assertEquals(0, supertonic.calls)
            assertEquals(1, system.calls)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun prefersCachedAudioOverNetwork() = runTest {
        val dir = Files.createTempDirectory("tts-orch-3").toFile()
        try {
            val cache = AudioCacheManager(dir)
            val edge = FakeEngine(TtsEngineChoice.EDGE)
            val google = FakeEngine(TtsEngineChoice.GOOGLE_CLOUD)
            val system = FakeEngine(TtsEngineChoice.SYSTEM_ANDROID, "wav")
            val orchestrator = TtsOrchestrator(
                cacheManager = cache,
                edgeEngine = edge,
                googleEngine = google,
                systemEngine = system,
                isNetworkAvailable = { true },
                settingsProvider = { AppSettings(ttsEngine = TtsEngineChoice.EDGE) },
            )

            val first = orchestrator.getOrSynthesize(3L, 0, "Один и тот же текст", "ru").getOrThrow()
            val second = orchestrator.getOrSynthesize(3L, 0, "Один и тот же текст", "ru").getOrThrow()
            assertTrue(!first.fromCache)
            assertTrue(second.fromCache)
            assertEquals(1, edge.calls)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun deduplicatesConcurrentSynthesisRequestsForSameParagraph() = runTest {
        val dir = Files.createTempDirectory("tts-orch-4").toFile()
        val synthScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val started = CompletableDeferred<Unit>()
            val gate = CompletableDeferred<Unit>()
            val supertonic = FakeEngine(
                engineType = TtsEngineChoice.SUPERTONIC_OFFLINE,
                fileExtension = "wav",
                startedSignal = started,
                releaseGate = gate,
            )
            val orchestrator = TtsOrchestrator(
                cacheManager = AudioCacheManager(dir),
                edgeEngine = FakeEngine(TtsEngineChoice.EDGE),
                googleEngine = FakeEngine(TtsEngineChoice.GOOGLE_CLOUD),
                systemEngine = FakeEngine(TtsEngineChoice.SYSTEM_ANDROID, "wav"),
                supertonicEngine = supertonic,
                isNetworkAvailable = { false },
                isSupertonicReady = { true },
                settingsProvider = { AppSettings(ttsEngine = TtsEngineChoice.SUPERTONIC_OFFLINE) },
                synthesisScope = synthScope,
            )

            val first = async(Dispatchers.IO) { orchestrator.getOrSynthesize(4L, 2, "Общий абзац", "ru") }
            started.await()
            val second = async(Dispatchers.IO) { orchestrator.getOrSynthesize(4L, 2, "Общий абзац", "ru") }
            awaitCondition { orchestrator.debugWaiterCount(4L, 2) == 2 }
            gate.complete(Unit)

            val r1 = first.await().getOrThrow()
            val r2 = second.await().getOrThrow()
            assertEquals(1, supertonic.calls)
            assertEquals(r1.file.absolutePath, r2.file.absolutePath)
            assertEquals(0, orchestrator.debugInFlightCount())
        } finally {
            synthScope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun keepsSharedSynthesisAliveWhenFirstCallerCancels() = runTest {
        val dir = Files.createTempDirectory("tts-orch-5").toFile()
        val synthScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val started = CompletableDeferred<Unit>()
            val gate = CompletableDeferred<Unit>()
            val supertonic = FakeEngine(
                engineType = TtsEngineChoice.SUPERTONIC_OFFLINE,
                fileExtension = "wav",
                startedSignal = started,
                releaseGate = gate,
            )
            val orchestrator = TtsOrchestrator(
                cacheManager = AudioCacheManager(dir),
                edgeEngine = FakeEngine(TtsEngineChoice.EDGE),
                googleEngine = FakeEngine(TtsEngineChoice.GOOGLE_CLOUD),
                systemEngine = FakeEngine(TtsEngineChoice.SYSTEM_ANDROID, "wav"),
                supertonicEngine = supertonic,
                isNetworkAvailable = { false },
                isSupertonicReady = { true },
                settingsProvider = { AppSettings(ttsEngine = TtsEngineChoice.SUPERTONIC_OFFLINE) },
                synthesisScope = synthScope,
            )

            val first = async(Dispatchers.IO) { orchestrator.getOrSynthesize(5L, 1, "Не отменять", "ru") }
            started.await()
            val second = async(Dispatchers.IO) { orchestrator.getOrSynthesize(5L, 1, "Не отменять", "ru") }
            awaitCondition { orchestrator.debugWaiterCount(5L, 1) == 2 }
            first.cancel()
            awaitCondition { orchestrator.debugWaiterCount(5L, 1) == 1 }
            gate.complete(Unit)

            val res = second.await().getOrThrow()
            assertEquals(TtsEngineChoice.SUPERTONIC_OFFLINE, res.engineUsed)
            assertEquals(1, supertonic.calls)
            assertEquals(0, orchestrator.debugInFlightCount())
        } finally {
            synthScope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun invalidatesCacheAndRemovesStaleFileWhenPronunciationRuleChanges() = runTest {
        val dir = Files.createTempDirectory("tts-orch-rule").toFile()
        try {
            val cache = AudioCacheManager(dir)
            val edge = FakeEngine(TtsEngineChoice.EDGE)
            var activeRules = emptyList<com.voxareader.app.data.db.PronunciationRuleEntity>()
            val orchestrator = TtsOrchestrator(
                cacheManager = cache,
                edgeEngine = edge,
                googleEngine = FakeEngine(TtsEngineChoice.GOOGLE_CLOUD),
                systemEngine = FakeEngine(TtsEngineChoice.SYSTEM_ANDROID, "wav"),
                isNetworkAvailable = { true },
                settingsProvider = { AppSettings(ttsEngine = TtsEngineChoice.EDGE) },
                rulesProvider = { activeRules },
            )

            val first = orchestrator.getOrSynthesize(10L, 0, "Новый API", "ru").getOrThrow()
            assertTrue(!first.fromCache)
            assertTrue(first.file.exists())

            activeRules = listOf(
                com.voxareader.app.data.db.PronunciationRuleEntity(
                    pattern = "API",
                    replacement = "эй-пи-ай",
                    isRegex = false,
                    enabled = true,
                ),
            )

            val second = orchestrator.getOrSynthesize(10L, 0, "Новый API", "ru").getOrThrow()
            assertTrue(!second.fromCache)
            assertEquals(2, edge.calls)
            assertTrue(second.file.exists())
            assertTrue(!first.file.exists())
            assertTrue(first.file.absolutePath != second.file.absolutePath)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun offlineFallbackCacheIgnoresAudioWithDifferentPreparedTextHash() = runTest {
        val dir = Files.createTempDirectory("tts-orch-offline-hash").toFile()
        try {
            val cache = AudioCacheManager(dir)
            val oldTarget = cache.targetFile(11L, 0, TtsEngineChoice.EDGE, "ru-RU-SvetlanaNeural", "Новый API", "mp3")
            oldTarget.parentFile?.mkdirs()
            oldTarget.writeBytes(ByteArray(256) { 2 })

            val match = cache.findAnyForParagraph(11L, 0, "Новый API")
            val mismatch = cache.findAnyForParagraph(11L, 0, "Новый эй-пи-ай")

            assertEquals(oldTarget.absolutePath, match?.first?.absolutePath)
            assertEquals(null, mismatch)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun findExactDoesNotCreateEmptyDirectoryOnCacheMiss() {
        val dir = Files.createTempDirectory("tts-orch-nodir").toFile()
        try {
            val cache = AudioCacheManager(dir)
            val missed = cache.findExact(999L, 0, TtsEngineChoice.EDGE, "ru-RU-SvetlanaNeural", "Текст", "mp3")
            assertEquals(null, missed)
            assertTrue(!File(dir, "999").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun lruEvictionDeletesOldestUnprotectedFilesFirst() {
        val dir = Files.createTempDirectory("tts-orch-lru").toFile()
        try {
            val cache = AudioCacheManager(dir, maxSizeBytes = 500L)
            val oldDocFile = File(cache.docDir(1L, create = true), "0_edge_aaaa_bbbb.mp3")
            val midDocFile = File(cache.docDir(2L, create = true), "0_edge_aaaa_bbbb.mp3")
            val protectedFile = File(cache.docDir(3L, create = true), "0_edge_aaaa_bbbb.mp3")

            oldDocFile.writeBytes(ByteArray(250) { 1 })
            midDocFile.writeBytes(ByteArray(250) { 2 })
            protectedFile.writeBytes(ByteArray(250) { 3 })

            oldDocFile.setLastModified(1_000L)
            midDocFile.setLastModified(2_000L)
            protectedFile.setLastModified(500L)

            val evicted = cache.evictIfNeeded(protectedDocId = 3L)

            assertTrue(evicted.contains(1L))
            assertTrue(!oldDocFile.exists())
            assertTrue(protectedFile.exists())
            assertTrue(cache.totalSizeBytes() <= 500L)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun promotesInFlightLowTaskToHighWhenPlaybackRequestsSameParagraph() = runTest {
        val dir = Files.createTempDirectory("tts-orch-promote").toFile()
        val synthScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val holderEntered = CompletableDeferred<Unit>()
            val releaseHolder = CompletableDeferred<Unit>()
            val executionOrder = Collections.synchronizedList(mutableListOf<String>())
            val supertonic = FakePriorityEngine(
                onRun = { text, _, out ->
                    executionOrder.add(text)
                    if (text == "Blocker") {
                        holderEntered.complete(Unit)
                        releaseHolder.await()
                    }
                    out.parentFile?.mkdirs()
                    out.writeBytes(ByteArray(256) { 1 })
                    Result.success(out)
                },
            )
            val orchestrator = TtsOrchestrator(
                cacheManager = AudioCacheManager(dir),
                edgeEngine = FakeEngine(TtsEngineChoice.EDGE),
                googleEngine = FakeEngine(TtsEngineChoice.GOOGLE_CLOUD),
                systemEngine = FakeEngine(TtsEngineChoice.SYSTEM_ANDROID, "wav"),
                supertonicEngine = supertonic,
                isNetworkAvailable = { false },
                isSupertonicReady = { true },
                settingsProvider = { AppSettings(ttsEngine = TtsEngineChoice.SUPERTONIC_OFFLINE) },
                synthesisScope = synthScope,
            )

            val blocker = async(Dispatchers.IO) {
                orchestrator.getOrSynthesize(20L, 0, "Blocker", "ru", SynthesisPriority.HIGH)
            }
            holderEntered.await()

            val lowTarget = async(Dispatchers.IO) {
                orchestrator.getOrSynthesize(20L, 1, "Target", "ru", SynthesisPriority.LOW)
            }
            awaitCondition { orchestrator.debugTaskState(20L, 1) == SynthesisTaskState.WaitingForPermit }

            val otherLow = async(Dispatchers.IO) {
                orchestrator.getOrSynthesize(20L, 2, "OtherLow", "ru", SynthesisPriority.LOW)
            }
            awaitCondition { orchestrator.debugTaskState(20L, 2) == SynthesisTaskState.WaitingForPermit }

            val promotedHigh = async(Dispatchers.IO) {
                orchestrator.getOrSynthesize(20L, 1, "Target", "ru", SynthesisPriority.HIGH)
            }
            awaitCondition { orchestrator.debugWaiterCount(20L, 1) == 2 }

            releaseHolder.complete(Unit)
            blocker.await().getOrThrow()
            val rLow = lowTarget.await().getOrThrow()
            val rHigh = promotedHigh.await().getOrThrow()
            otherLow.await().getOrThrow()

            assertEquals(rLow.file.absolutePath, rHigh.file.absolutePath)
            assertEquals(listOf("Blocker", "Target", "OtherLow"), executionOrder)
            assertEquals(3, supertonic.callCount.get())
            assertEquals(0, orchestrator.debugInFlightCount())
        } finally {
            synthScope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun keepsHighPriorityWhenLowCallerJoinsSameParagraph() = runTest {
        val dir = Files.createTempDirectory("tts-orch-high-low").toFile()
        val synthScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val holderEntered = CompletableDeferred<Unit>()
            val releaseHolder = CompletableDeferred<Unit>()
            val executionOrder = Collections.synchronizedList(mutableListOf<String>())
            val supertonic = FakePriorityEngine(
                onRun = { text, token, out ->
                    executionOrder.add("$text:${token.priority}")
                    if (text == "Blocker") {
                        holderEntered.complete(Unit)
                        releaseHolder.await()
                    }
                    out.parentFile?.mkdirs()
                    out.writeBytes(ByteArray(256) { 1 })
                    Result.success(out)
                },
            )
            val orchestrator = TtsOrchestrator(
                cacheManager = AudioCacheManager(dir),
                edgeEngine = FakeEngine(TtsEngineChoice.EDGE),
                googleEngine = FakeEngine(TtsEngineChoice.GOOGLE_CLOUD),
                systemEngine = FakeEngine(TtsEngineChoice.SYSTEM_ANDROID, "wav"),
                supertonicEngine = supertonic,
                isNetworkAvailable = { false },
                isSupertonicReady = { true },
                settingsProvider = { AppSettings(ttsEngine = TtsEngineChoice.SUPERTONIC_OFFLINE) },
                synthesisScope = synthScope,
            )

            val blocker = async(Dispatchers.IO) {
                orchestrator.getOrSynthesize(21L, 0, "Blocker", "ru", SynthesisPriority.HIGH)
            }
            holderEntered.await()

            val lowOther = async(Dispatchers.IO) {
                orchestrator.getOrSynthesize(21L, 2, "LowOther", "ru", SynthesisPriority.LOW)
            }
            awaitCondition { orchestrator.debugTaskState(21L, 2) == SynthesisTaskState.WaitingForPermit }

            val highTarget = async(Dispatchers.IO) {
                orchestrator.getOrSynthesize(21L, 1, "HighTarget", "ru", SynthesisPriority.HIGH)
            }
            awaitCondition { orchestrator.debugTaskState(21L, 1) == SynthesisTaskState.WaitingForPermit }

            val joiningLow = async(Dispatchers.IO) {
                orchestrator.getOrSynthesize(21L, 1, "HighTarget", "ru", SynthesisPriority.LOW)
            }
            awaitCondition { orchestrator.debugWaiterCount(21L, 1) == 2 }

            releaseHolder.complete(Unit)
            blocker.await().getOrThrow()
            highTarget.await().getOrThrow()
            joiningLow.await().getOrThrow()
            lowOther.await().getOrThrow()

            assertEquals(listOf("Blocker:HIGH", "HighTarget:HIGH", "LowOther:LOW"), executionOrder)
        } finally {
            synthScope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun cancellingFirstCallerKeepsTaskAliveForSecondCallerWithZeroWaiterLeak() = runTest {
        val dir = Files.createTempDirectory("tts-orch-cancel-one").toFile()
        val synthScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val supertonic = FakePriorityEngine(
                onRun = { _, _, out ->
                    entered.complete(Unit)
                    release.await()
                    out.parentFile?.mkdirs()
                    out.writeBytes(ByteArray(256) { 1 })
                    Result.success(out)
                },
            )
            val orchestrator = TtsOrchestrator(
                cacheManager = AudioCacheManager(dir),
                edgeEngine = FakeEngine(TtsEngineChoice.EDGE),
                googleEngine = FakeEngine(TtsEngineChoice.GOOGLE_CLOUD),
                systemEngine = FakeEngine(TtsEngineChoice.SYSTEM_ANDROID, "wav"),
                supertonicEngine = supertonic,
                isNetworkAvailable = { false },
                isSupertonicReady = { true },
                settingsProvider = { AppSettings(ttsEngine = TtsEngineChoice.SUPERTONIC_OFFLINE) },
                synthesisScope = synthScope,
            )

            val caller1 = async(Dispatchers.IO) {
                orchestrator.getOrSynthesize(22L, 0, "Shared", "ru", SynthesisPriority.LOW)
            }
            entered.await()
            val caller2 = async(Dispatchers.IO) {
                orchestrator.getOrSynthesize(22L, 0, "Shared", "ru", SynthesisPriority.HIGH)
            }
            awaitCondition { orchestrator.debugWaiterCount(22L, 0) == 2 }
            caller1.cancel()
            awaitCondition { orchestrator.debugWaiterCount(22L, 0) == 1 }
            release.complete(Unit)

            assertTrue(caller2.await().isSuccess)
            assertEquals(1, supertonic.callCount.get())
            assertEquals(0, orchestrator.debugWaiterCount(22L, 0))
            assertEquals(0, orchestrator.debugInFlightCount())
        } finally {
            synthScope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun cancellingAllCallersWhileWaitingForPermitCancelsTaskBeforeSynthesisStarts() = runTest {
        val dir = Files.createTempDirectory("tts-orch-cancel-wait").toFile()
        val synthScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val holderEntered = CompletableDeferred<Unit>()
            val releaseHolder = CompletableDeferred<Unit>()
            val targetStarted = AtomicInteger(0)
            val supertonic = FakePriorityEngine(
                onRun = { text, _, out ->
                    if (text == "Blocker") {
                        holderEntered.complete(Unit)
                        releaseHolder.await()
                    } else {
                        targetStarted.incrementAndGet()
                    }
                    out.parentFile?.mkdirs()
                    out.writeBytes(ByteArray(256) { 1 })
                    Result.success(out)
                },
            )
            val orchestrator = TtsOrchestrator(
                cacheManager = AudioCacheManager(dir),
                edgeEngine = FakeEngine(TtsEngineChoice.EDGE),
                googleEngine = FakeEngine(TtsEngineChoice.GOOGLE_CLOUD),
                systemEngine = FakeEngine(TtsEngineChoice.SYSTEM_ANDROID, "wav"),
                supertonicEngine = supertonic,
                isNetworkAvailable = { false },
                isSupertonicReady = { true },
                settingsProvider = { AppSettings(ttsEngine = TtsEngineChoice.SUPERTONIC_OFFLINE) },
                synthesisScope = synthScope,
            )

            val blocker = async(Dispatchers.IO) {
                orchestrator.getOrSynthesize(23L, 0, "Blocker", "ru", SynthesisPriority.HIGH)
            }
            holderEntered.await()

            val waiting1 = async(Dispatchers.IO) {
                orchestrator.getOrSynthesize(23L, 1, "Queued", "ru", SynthesisPriority.LOW)
            }
            awaitCondition { orchestrator.debugTaskState(23L, 1) == SynthesisTaskState.WaitingForPermit }
            val waiting2 = async(Dispatchers.IO) {
                orchestrator.getOrSynthesize(23L, 1, "Queued", "ru", SynthesisPriority.HIGH)
            }
            awaitCondition { orchestrator.debugWaiterCount(23L, 1) == 2 }

            waiting1.cancel()
            waiting2.cancel()
            awaitCondition { orchestrator.debugTaskState(23L, 1) == null }

            releaseHolder.complete(Unit)
            blocker.await().getOrThrow()
            assertEquals(0, targetStarted.get())
            assertEquals(0, orchestrator.debugInFlightCount())
        } finally {
            synthScope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun cancellingAllCallersDuringRunningSynthesisCancelsEngineAndTransitionsToCancelled() = runTest {
        val dir = Files.createTempDirectory("tts-orch-cancel-run").toFile()
        val synthScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val entered = CompletableDeferred<Unit>()
            val engineCancelled = CompletableDeferred<Unit>()
            val systemCalls = AtomicInteger(0)
            val supertonic = FakePriorityEngine(
                onRun = { _, _, _ ->
                    entered.complete(Unit)
                    try {
                        CompletableDeferred<Unit>().await()
                        error("unreachable")
                    } catch (e: CancellationException) {
                        engineCancelled.complete(Unit)
                        throw e
                    }
                },
            )
            val system = FakeEngine(TtsEngineChoice.SYSTEM_ANDROID, "wav")
            val orchestrator = TtsOrchestrator(
                cacheManager = AudioCacheManager(dir),
                edgeEngine = FakeEngine(TtsEngineChoice.EDGE),
                googleEngine = FakeEngine(TtsEngineChoice.GOOGLE_CLOUD),
                systemEngine = system,
                supertonicEngine = supertonic,
                isNetworkAvailable = { false },
                isSupertonicReady = { true },
                settingsProvider = { AppSettings(ttsEngine = TtsEngineChoice.SUPERTONIC_OFFLINE, autoOfflineFallback = true) },
                synthesisScope = synthScope,
            )

            val job = async(Dispatchers.IO) {
                orchestrator.getOrSynthesize(24L, 0, "Running", "ru", SynthesisPriority.HIGH)
            }
            entered.await()
            job.cancel()
            engineCancelled.await()
            awaitCondition { orchestrator.debugInFlightCount() == 0 }

            // Must NOT fall back to system TTS on cancellation
            assertEquals(0, system.calls + systemCalls.get())
        } finally {
            synthScope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun allowsFreshSynthesisRequestImmediatelyAfterCancellation() = runTest {
        val dir = Files.createTempDirectory("tts-orch-retry-after-cancel").toFile()
        val synthScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val enteredFirst = CompletableDeferred<Unit>()
            val calls = AtomicInteger(0)
            val supertonic = FakePriorityEngine(
                onRun = { _, _, out ->
                    val n = calls.incrementAndGet()
                    if (n == 1) {
                        enteredFirst.complete(Unit)
                        CompletableDeferred<Unit>().await()
                    }
                    out.parentFile?.mkdirs()
                    out.writeBytes(ByteArray(256) { n.toByte() })
                    Result.success(out)
                },
            )
            val orchestrator = TtsOrchestrator(
                cacheManager = AudioCacheManager(dir),
                edgeEngine = FakeEngine(TtsEngineChoice.EDGE),
                googleEngine = FakeEngine(TtsEngineChoice.GOOGLE_CLOUD),
                systemEngine = FakeEngine(TtsEngineChoice.SYSTEM_ANDROID, "wav"),
                supertonicEngine = supertonic,
                isNetworkAvailable = { false },
                isSupertonicReady = { true },
                settingsProvider = { AppSettings(ttsEngine = TtsEngineChoice.SUPERTONIC_OFFLINE) },
                synthesisScope = synthScope,
            )

            val first = async(Dispatchers.IO) {
                orchestrator.getOrSynthesize(25L, 0, "Retry me", "ru", SynthesisPriority.HIGH)
            }
            enteredFirst.await()
            first.cancel()
            awaitCondition { orchestrator.debugInFlightCount() == 0 }

            val second = orchestrator.getOrSynthesize(25L, 0, "Retry me", "ru", SynthesisPriority.HIGH).getOrThrow()
            assertTrue(second.file.exists())
            assertEquals(2, calls.get())
            assertEquals(2.toByte(), second.file.readBytes()[0])
        } finally {
            synthScope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun deduplicatesManyConcurrentRequestsForSameParagraphWithoutLeakingWaiters() = runTest {
        val dir = Files.createTempDirectory("tts-orch-many").toFile()
        val synthScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val supertonic = FakePriorityEngine(
                onRun = { _, _, out ->
                    entered.complete(Unit)
                    release.await()
                    out.parentFile?.mkdirs()
                    out.writeBytes(ByteArray(256) { 9 })
                    Result.success(out)
                },
            )
            val orchestrator = TtsOrchestrator(
                cacheManager = AudioCacheManager(dir),
                edgeEngine = FakeEngine(TtsEngineChoice.EDGE),
                googleEngine = FakeEngine(TtsEngineChoice.GOOGLE_CLOUD),
                systemEngine = FakeEngine(TtsEngineChoice.SYSTEM_ANDROID, "wav"),
                supertonicEngine = supertonic,
                isNetworkAvailable = { false },
                isSupertonicReady = { true },
                settingsProvider = { AppSettings(ttsEngine = TtsEngineChoice.SUPERTONIC_OFFLINE) },
                synthesisScope = synthScope,
            )

            val jobs = (0 until 12).map { i ->
                async(Dispatchers.IO) {
                    val prio = if (i % 3 == 0) SynthesisPriority.HIGH else SynthesisPriority.LOW
                    orchestrator.getOrSynthesize(26L, 0, "Popular", "ru", prio)
                }
            }
            entered.await()
            awaitCondition { orchestrator.debugWaiterCount(26L, 0) == 12 }
            release.complete(Unit)

            val results = jobs.awaitAll()
            assertTrue(results.all { it.isSuccess })
            assertEquals(1, supertonic.callCount.get())
            assertEquals(0, orchestrator.debugInFlightCount())
        } finally {
            synthScope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun switchingBookCancelsOldDocumentSynthesisAndBlocksStaleResult() = runTest {
        val dir = Files.createTempDirectory("tts-orch-switch-book").toFile()
        val synthScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val doc1Entered = CompletableDeferred<Unit>()
            val doc1Release = CompletableDeferred<Unit>()
            val supertonic = FakePriorityEngine(
                onRun = { text, _, out ->
                    if (text == "BookOne") {
                        doc1Entered.complete(Unit)
                        doc1Release.await()
                    }
                    out.parentFile?.mkdirs()
                    out.writeBytes(ByteArray(256) { 5 })
                    Result.success(out)
                },
            )
            val orchestrator = TtsOrchestrator(
                cacheManager = AudioCacheManager(dir),
                edgeEngine = FakeEngine(TtsEngineChoice.EDGE),
                googleEngine = FakeEngine(TtsEngineChoice.GOOGLE_CLOUD),
                systemEngine = FakeEngine(TtsEngineChoice.SYSTEM_ANDROID, "wav"),
                supertonicEngine = supertonic,
                isNetworkAvailable = { false },
                isSupertonicReady = { true },
                settingsProvider = { AppSettings(ttsEngine = TtsEngineChoice.SUPERTONIC_OFFLINE) },
                synthesisScope = synthScope,
            )

            val oldBookJob = async(Dispatchers.IO) {
                try {
                    orchestrator.getOrSynthesize(100L, 0, "BookOne", "ru", SynthesisPriority.HIGH)
                } catch (e: CancellationException) {
                    Result.failure(e)
                }
            }
            doc1Entered.await()

            orchestrator.cancelForDocument(100L, includeRunning = true)
            doc1Release.complete(Unit)

            val oldResult = oldBookJob.await()
            assertTrue(oldResult.isFailure)
            assertTrue(oldResult.exceptionOrNull() is CancellationException)

            val newBookResult = orchestrator.getOrSynthesize(200L, 0, "BookTwo", "ru", SynthesisPriority.HIGH)
            assertTrue(newBookResult.isSuccess)
            assertEquals(0, orchestrator.debugInFlightCount())
        } finally {
            synthScope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun taskFinishingRightAfterCancellationDoesNotReturnStaleResultOrPolluteStatus() = runTest {
        val dir = Files.createTempDirectory("tts-orch-stale-finish").toFile()
        val synthScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val entered = CompletableDeferred<Unit>()
            val finishNow = CompletableDeferred<Unit>()
            val orchestrator = TtsOrchestrator(
                cacheManager = AudioCacheManager(dir),
                edgeEngine = FakeEngine(TtsEngineChoice.EDGE),
                googleEngine = FakeEngine(TtsEngineChoice.GOOGLE_CLOUD),
                systemEngine = FakeEngine(TtsEngineChoice.SYSTEM_ANDROID, "wav"),
                supertonicEngine = FakePriorityEngine(
                    onRun = { _, _, out ->
                        entered.complete(Unit)
                        // Ignore cancellation on the simulated native call and return success anyway
                        finishNow.await()
                        out.parentFile?.mkdirs()
                        out.writeBytes(ByteArray(256) { 3 })
                        Result.success(out)
                    },
                ),
                isNetworkAvailable = { false },
                isSupertonicReady = { true },
                settingsProvider = { AppSettings(ttsEngine = TtsEngineChoice.SUPERTONIC_OFFLINE) },
                synthesisScope = synthScope,
            )

            val pending = async(Dispatchers.IO) {
                try {
                    orchestrator.getOrSynthesize(300L, 0, "Stale", "ru", SynthesisPriority.HIGH)
                } catch (e: CancellationException) {
                    Result.failure(e)
                }
            }
            entered.await()
            orchestrator.cancelForDocument(300L, includeRunning = true)
            finishNow.complete(Unit)

            val res = pending.await()
            assertFalse(res.isSuccess)
            assertEquals(PlaybackEngineStatus.Idle, orchestrator.engineStatus.value)
            assertEquals(0, orchestrator.debugInFlightCount())
        } finally {
            synthScope.cancel()
            dir.deleteRecursively()
        }
    }
}
