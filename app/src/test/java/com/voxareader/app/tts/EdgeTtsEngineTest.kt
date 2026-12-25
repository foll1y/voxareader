package com.voxareader.app.tts

import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.data.prefs.TtsEngineChoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString.Companion.toByteString
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class EdgeTtsEngineTest {

    private lateinit var server: MockWebServer
    private val engine = EdgeTtsEngine()

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun buildBinaryAudioFrame(payload: ByteArray): ByteArray {
        val header = "Path:audio\r\nContent-Type:audio/mpeg\r\n".toByteArray(Charsets.UTF_8)
        val out = ByteArray(2 + header.size + payload.size)
        out[0] = ((header.size shr 8) and 0xFF).toByte()
        out[1] = (header.size and 0xFF).toByte()
        System.arraycopy(header, 0, out, 2, header.size)
        System.arraycopy(payload, 0, out, 2 + header.size, payload.size)
        return out
    }

    private fun wsUrl(path: String): String = server.url(path).toString().replaceFirst("http://", "ws://")

    @Test
    fun convertsShortVoiceNameToFullMicrosoftVoiceName() {
        assertEquals(
            "Microsoft Server Speech Text to Speech Voice (ru-RU, SvetlanaNeural)",
            EdgeTtsEngine.toFullVoiceName("ru-RU-SvetlanaNeural"),
        )
        assertEquals(
            "Microsoft Server Speech Text to Speech Voice (ru-RU, DmitryNeural)",
            EdgeTtsEngine.toFullVoiceName("ru-RU-DmitryNeural"),
        )
        assertEquals(
            "Microsoft Server Speech Text to Speech Voice (en-US, AndrewMultilingualNeural)",
            EdgeTtsEngine.toFullVoiceName("en-US-AndrewMultilingualNeural"),
        )
        val alreadyFull = "Microsoft Server Speech Text to Speech Voice (ru-RU, SvetlanaNeural)"
        assertEquals(alreadyFull, EdgeTtsEngine.toFullVoiceName(alreadyFull))
    }

    @Test
    fun buildSsmlUsesFullVoiceNameAndEscapesXml() {
        val ssml = engine.buildSsml("ru-RU-SvetlanaNeural", "Тест <tag> & \"quote\" 'apos'")
        assertTrue(ssml.contains("name='Microsoft Server Speech Text to Speech Voice (ru-RU, SvetlanaNeural)'"))
        assertTrue(ssml.contains("Тест &lt;tag&gt; &amp; &quot;quote&quot; &apos;apos&apos;"))
    }

    @Test
    fun synthesizesAudioAndClosesCleanlyOnTurnEnd() = runTest {
        val dir = Files.createTempDirectory("edge-tts-ok").toFile()
        try {
            val mp3Payload = ByteArray(128) { (it + 1).toByte() }
            server.enqueue(
                MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    private var messagesSeen = 0
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        messagesSeen++
                        if (messagesSeen == 2) {
                            webSocket.send(buildBinaryAudioFrame(mp3Payload).toByteString())
                            webSocket.send("X-RequestId:1\r\nPath:turn.end\r\n\r\n{}")
                            webSocket.close(1000, "done")
                        }
                    }
                }),
            )
            val testEngine = EdgeTtsEngine(
                httpClient = OkHttpClient(),
                chunkTimeoutMs = 5_000L,
                wsUrlProvider = { wsUrl("/ok") },
            )
            val outFile = File(dir, "out.mp3")
            val res = testEngine.synthesizeToFile("Привет", "ru", "ru-RU-SvetlanaNeural", outFile)
            assertTrue(res.isSuccess)
            assertArrayEquals(mp3Payload, outFile.readBytes())
            assertTrue(dir.listFiles { f -> f.name.endsWith(".tmp") }.orEmpty().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun timesOutWhenServerStallsWithoutTurnEndAndDoesNotCancelCaller() = runTest {
        val dir = Files.createTempDirectory("edge-tts-timeout").toFile()
        try {
            repeat(2) {
                server.enqueue(
                    MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                        override fun onMessage(webSocket: WebSocket, text: String) {
                            // Intentionally stall and never send Path:turn.end
                        }
                    }),
                )
            }
            val testEngine = EdgeTtsEngine(
                httpClient = OkHttpClient(),
                chunkTimeoutMs = 250L,
                wsUrlProvider = { wsUrl("/stall") },
            )
            val outFile = File(dir, "stall.mp3")
            val startMs = System.currentTimeMillis()
            val res = testEngine.synthesizeToFile("Привет", "ru", "ru-RU-SvetlanaNeural", outFile)
            val elapsedMs = System.currentTimeMillis() - startMs

            assertTrue(res.isFailure)
            assertTrue(res.exceptionOrNull() is IOException)
            assertTrue("Timeout took too long: ${elapsedMs}ms", elapsedMs < 3_000L)
            assertTrue(!outFile.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun failsWhenServerClosesWithoutAudioOrReturnsHttp500() = runTest {
        val dir = Files.createTempDirectory("edge-tts-err").toFile()
        try {
            repeat(2) {
                server.enqueue(
                    MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.close(1000, "empty")
                        }
                    }),
                )
            }
            val testEngine = EdgeTtsEngine(
                httpClient = OkHttpClient(),
                chunkTimeoutMs = 2_000L,
                wsUrlProvider = { wsUrl("/empty") },
            )
            assertTrue(testEngine.synthesizeToFile("Привет", "ru", "ru-RU-SvetlanaNeural", File(dir, "e1.mp3")).isFailure)

            repeat(2) {
                server.enqueue(MockResponse().setResponseCode(500).setBody("Server error"))
            }
            assertTrue(testEngine.synthesizeToFile("Привет", "ru", "ru-RU-SvetlanaNeural", File(dir, "e2.mp3")).isFailure)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun cancelsWebSocketAndPropagatesCancellationWithoutTempFiles() = runTest {
        val dir = Files.createTempDirectory("edge-tts-cancel").toFile()
        try {
            val opened = CompletableDeferred<Unit>()
            server.enqueue(
                MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        opened.complete(Unit)
                    }
                }),
            )
            val testEngine = EdgeTtsEngine(
                httpClient = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build(),
                chunkTimeoutMs = 10_000L,
                wsUrlProvider = { wsUrl("/cancel") },
            )
            val outFile = File(dir, "cancel.mp3")
            var caughtCancel = false
            val job = launch(Dispatchers.IO) {
                try {
                    testEngine.synthesizeToFile("Привет", "ru", "ru-RU-SvetlanaNeural", outFile)
                } catch (_: CancellationException) {
                    caughtCancel = true
                }
            }
            opened.await()
            job.cancel()
            job.join()

            assertTrue(caughtCancel)
            assertTrue(!outFile.exists())
            assertTrue(dir.listFiles { f -> f.name.endsWith(".tmp") }.orEmpty().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun ignoresDuplicateTurnEndAndCloseCallbacks() = runTest {
        val dir = Files.createTempDirectory("edge-tts-dup").toFile()
        try {
            val mp3Payload = ByteArray(64) { 7 }
            server.enqueue(
                MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    private var messagesSeen = 0
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        messagesSeen++
                        if (messagesSeen == 2) {
                            webSocket.send(buildBinaryAudioFrame(mp3Payload).toByteString())
                            webSocket.send("X-RequestId:1\r\nPath:turn.end\r\n\r\n{}")
                            webSocket.send("X-RequestId:1\r\nPath:turn.end\r\n\r\n{}")
                            webSocket.close(1000, "done")
                        }
                    }
                }),
            )
            val testEngine = EdgeTtsEngine(
                httpClient = OkHttpClient(),
                chunkTimeoutMs = 5_000L,
                wsUrlProvider = { wsUrl("/dup") },
            )
            val outFile = File(dir, "dup.mp3")
            val res = testEngine.synthesizeToFile("Привет", "ru", "ru-RU-SvetlanaNeural", outFile)
            assertTrue(res.isSuccess)
            assertArrayEquals(mp3Payload, outFile.readBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun orchestratorFallsBackToSystemTtsWhenEdgeTimesOut() = runTest {
        val dir = Files.createTempDirectory("edge-tts-fallback").toFile()
        try {
            repeat(2) {
                server.enqueue(
                    MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                        override fun onMessage(webSocket: WebSocket, text: String) {
                            // stall
                        }
                    }),
                )
            }
            val stallingEdge = EdgeTtsEngine(
                httpClient = OkHttpClient(),
                chunkTimeoutMs = 200L,
                wsUrlProvider = { wsUrl("/orch-stall") },
            )
            val system = object : TtsEngine {
                override val engineType: TtsEngineChoice = TtsEngineChoice.SYSTEM_ANDROID
                override val fileExtension: String = "wav"
                override suspend fun synthesizeToFile(
                    text: String,
                    language: String,
                    voiceId: String,
                    outputFile: File,
                ): Result<File> {
                    outputFile.parentFile?.mkdirs()
                    outputFile.writeBytes(ByteArray(256) { 5 })
                    return Result.success(outputFile)
                }
            }
            val orchestrator = TtsOrchestrator(
                cacheManager = AudioCacheManager(dir),
                edgeEngine = stallingEdge,
                googleEngine = system,
                systemEngine = system,
                isNetworkAvailable = { true },
                settingsProvider = { AppSettings(ttsEngine = TtsEngineChoice.EDGE, autoOfflineFallback = true) },
            )
            val result = orchestrator.getOrSynthesize(1L, 0, "Проверка фолбэка", "ru").getOrThrow()
            assertEquals(TtsEngineChoice.SYSTEM_ANDROID, result.engineUsed)
        } finally {
            dir.deleteRecursively()
        }
    }
}
