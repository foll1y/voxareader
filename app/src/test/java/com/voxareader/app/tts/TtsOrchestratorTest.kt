package com.voxareader.app.tts

import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.data.prefs.TtsEngineChoice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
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
            gate.complete(Unit)

            val r1 = first.await().getOrThrow()
            val r2 = second.await().getOrThrow()
            assertEquals(1, supertonic.calls)
            assertEquals(r1.file.absolutePath, r2.file.absolutePath)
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
            first.cancel()
            gate.complete(Unit)

            val res = second.await().getOrThrow()
            assertEquals(TtsEngineChoice.SUPERTONIC_OFFLINE, res.engineUsed)
            assertEquals(1, supertonic.calls)
        } finally {
            synthScope.cancel()
            dir.deleteRecursively()
        }
    }
}
