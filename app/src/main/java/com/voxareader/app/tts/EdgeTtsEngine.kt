package com.voxareader.app.tts

import com.voxareader.app.data.prefs.TtsEngineChoice
import com.voxareader.app.parser.TextChunker
import com.voxareader.app.util.AtomicFileWriter
import com.voxareader.app.util.runSuspendCatching
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class EdgeTtsEngine(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build(),
    private val chunkTimeoutMs: Long = DEFAULT_CHUNK_TIMEOUT_MS,
    private val maxAudioBytesPerChunk: Int = DEFAULT_MAX_AUDIO_BYTES_PER_CHUNK,
    private val wsUrlProvider: () -> String = { defaultWsUrl() },
) : TtsEngine {

    override val engineType: TtsEngineChoice = TtsEngineChoice.EDGE
    override val fileExtension: String = "mp3"

    override suspend fun synthesizeToFile(
        text: String,
        language: String,
        voiceId: String,
        outputFile: File,
    ): Result<File> = withContext(Dispatchers.IO) {
        runSuspendCatching {
            val resolvedVoice = VoiceCatalog.resolveEdgeVoice(voiceId, language)
            val chunks = TextChunker.splitForTts(text, maxChars = 600)
            if (chunks.isEmpty()) {
                throw IllegalArgumentException("Пустой текст для синтеза")
            }

            AtomicFileWriter.writeAtomically(outputFile) { tempFile ->
                FileOutputStream(tempFile).use { fos ->
                    for (chunk in chunks) {
                        val mp3Bytes = synthesizeChunkWithRetry(chunk, resolvedVoice)
                        if (mp3Bytes.isEmpty()) {
                            throw IOException("Edge TTS вернул пустой аудиопоток")
                        }
                        fos.write(mp3Bytes)
                    }
                    fos.flush()
                }
            }
        }
    }

    private suspend fun synthesizeChunkWithRetry(chunk: String, voiceName: String): ByteArray {
        var lastError: Throwable? = null
        val candidates = if (voiceName == "ru-RU-DmitryNeural") {
            listOf("ru-RU-DmitryNeural", "ru-RU-SvetlanaNeural")
        } else {
            listOf(voiceName)
        }

        for (candidate in candidates) {
            // Up to 2 attempts per voice (clock skew correction on 403 or fresh socket on IOException/timeout)
            for (attempt in 1..2) {
                try {
                    return synthesizeChunk(chunk, candidate)
                } catch (e: EdgeHttp403Exception) {
                    lastError = e
                    if (attempt == 1 && EdgeTtsDrm.handleServerDateHeader(e.serverDateHeader)) {
                        continue
                    }
                    break
                } catch (e: IOException) {
                    lastError = e
                    if (attempt == 1) continue
                }
            }
        }

        val errMsg = lastError?.message.orEmpty()
        if (errMsg.contains("Connection reset", ignoreCase = true) ||
            errMsg.contains("закрыл соединение", ignoreCase = true)
        ) {
            throw IOException(
                "Edge TTS оборвал соединение ($errMsg). Возможна блокировка speech.platform.bing.com провайдером — попробуйте другой голос (Svetlana / Brian), VPN, Google Cloud TTS или офлайн Supertonic 3.",
                lastError,
            )
        }
        throw lastError ?: IOException("Edge TTS недоступен")
    }

    private suspend fun synthesizeChunk(chunk: String, voiceName: String): ByteArray {
        return try {
            withTimeout(chunkTimeoutMs) {
                synthesizeChunkOnce(chunk, voiceName)
            }
        } catch (e: TimeoutCancellationException) {
            if (!currentCoroutineContext().isActive) {
                throw e
            }
            throw IOException("Таймаут ожидания ответа Edge TTS (${chunkTimeoutMs} мс)", e)
        }
    }

    private suspend fun synthesizeChunkOnce(chunk: String, voiceName: String): ByteArray =
        suspendCancellableCoroutine { cont ->
            val wsUrl = wsUrlProvider()

            val userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/${EdgeTtsDrm.CHROMIUM_MAJOR_VERSION}.0.0.0 " +
                "Safari/537.36 Edg/${EdgeTtsDrm.CHROMIUM_MAJOR_VERSION}.0.0.0"

            val request = Request.Builder()
                .url(wsUrl)
                .header("Pragma", "no-cache")
                .header("Cache-Control", "no-cache")
                .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
                .header("User-Agent", userAgent)
                .header("Accept-Encoding", "gzip, deflate, br, zstd")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Cookie", "muid=${EdgeTtsDrm.generateMuid()};")
                .build()

            val audioStream = ByteArrayOutputStream()
            val completed = AtomicBoolean(false)

            fun finishWithAudio(webSocket: WebSocket, closeGracefully: Boolean, emptyMessage: String) {
                if (!completed.compareAndSet(false, true)) return
                if (closeGracefully) {
                    webSocket.close(1000, "done")
                } else {
                    webSocket.cancel()
                }
                val collected = synchronized(audioStream) { audioStream.toByteArray() }
                if (!cont.isActive) return
                if (collected.isNotEmpty()) {
                    cont.resume(collected)
                } else {
                    cont.resumeWithException(IOException(emptyMessage))
                }
            }

            fun finishWithError(webSocket: WebSocket, error: Throwable) {
                if (!completed.compareAndSet(false, true)) return
                webSocket.cancel()
                if (cont.isActive) {
                    cont.resumeWithException(error)
                }
            }

            val ws = httpClient.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val timestamp = EdgeTtsDrm.jsDateString()
                    val configMsg = "X-Timestamp:$timestamp\r\n" +
                        "Content-Type:application/json; charset=utf-8\r\n" +
                        "Path:speech.config\r\n\r\n" +
                        """{"context":{"synthesis":{"audio":{"metadataoptions":{"sentenceBoundaryEnabled":"true","wordBoundaryEnabled":"false"},"outputFormat":"audio-24khz-48kbitrate-mono-mp3"}}}}""" +
                        "\r\n"
                    val requestId = UUID.randomUUID().toString().replace("-", "")
                    val ssml = buildSsml(voiceName, chunk)
                    val ssmlMsg = "X-RequestId:$requestId\r\n" +
                        "Content-Type:application/ssml+xml\r\n" +
                        "X-Timestamp:${timestamp}Z\r\n" +
                        "Path:ssml\r\n\r\n" +
                        ssml
                    if (!webSocket.send(configMsg) || !webSocket.send(ssmlMsg)) {
                        finishWithError(webSocket, IOException("Не удалось отправить запрос в WebSocket Edge TTS"))
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (text.contains("Path:turn.end")) {
                        finishWithAudio(
                            webSocket = webSocket,
                            closeGracefully = true,
                            emptyMessage = "Edge TTS закрыл соединение без аудио (turn.end)",
                        )
                    }
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    if (completed.get()) return
                    val data = bytes.toByteArray()
                    if (data.size < 2) return
                    val headerLen = ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
                    val payloadOffset = 2 + headerLen
                    if (payloadOffset > data.size) return
                    val headerText = String(data, 2, headerLen, Charsets.UTF_8)
                    if (headerText.contains("Path:audio") &&
                        (!headerText.contains("Content-Type:") || headerText.contains("audio/mpeg"))
                    ) {
                        val payloadLen = data.size - payloadOffset
                        if (payloadLen > 0) {
                            val overflow = synchronized(audioStream) {
                                if (audioStream.size().toLong() + payloadLen.toLong() > maxAudioBytesPerChunk.toLong()) {
                                    true
                                } else {
                                    audioStream.write(data, payloadOffset, payloadLen)
                                    false
                                }
                            }
                            if (overflow) {
                                finishWithError(
                                    webSocket,
                                    IOException("Превышен лимит размера аудиопотока Edge TTS"),
                                )
                            }
                        }
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                    finishWithAudio(
                        webSocket = webSocket,
                        closeGracefully = false,
                        emptyMessage = "Edge TTS закрыл соединение без аудио ($code: $reason)",
                    )
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    finishWithAudio(
                        webSocket = webSocket,
                        closeGracefully = false,
                        emptyMessage = "Edge TTS закрыл соединение без аудио ($code: $reason)",
                    )
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    webSocket.cancel()
                    val error = if (response?.code == 403) {
                        EdgeHttp403Exception(
                            serverDateHeader = response.header("Date"),
                            cause = t,
                        )
                    } else {
                        val codeInfo = response?.code?.let { " (HTTP $it)" }.orEmpty()
                        IOException("Ошибка Edge TTS$codeInfo: ${t.message}", t)
                    }
                    finishWithError(webSocket, error)
                }
            })

            cont.invokeOnCancellation {
                completed.set(true)
                ws.cancel()
            }
        }

    internal fun buildSsml(voiceName: String, rawText: String): String {
        val fullVoice = toFullVoiceName(voiceName)
        val cleaned = rawText.replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]"), " ")
        val escaped = cleaned
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
        return "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='en-US'>" +
            "<voice name='$fullVoice'>" +
            "<prosody pitch='+0Hz' rate='+0%' volume='+0%'>" +
            escaped +
            "</prosody></voice></speak>"
    }

    private class EdgeHttp403Exception(
        val serverDateHeader: String?,
        cause: Throwable?,
    ) : IOException("Edge TTS вернул HTTP 403", cause)

    companion object {
        const val DEFAULT_CHUNK_TIMEOUT_MS = 20_000L
        const val DEFAULT_MAX_AUDIO_BYTES_PER_CHUNK = 10 * 1024 * 1024

        private val SHORT_VOICE_REGEX = Regex("^([a-z]{2,}(?:-[A-Z][a-z]{3})?)-([A-Z]{2,})-(.+Neural)$")

        private fun defaultWsUrl(): String {
            val connectionId = UUID.randomUUID().toString().replace("-", "")
            val gecToken = EdgeTtsDrm.generateSecMsGec()
            return "${EdgeTtsDrm.WSS_URL}" +
                "&ConnectionId=$connectionId" +
                "&Sec-MS-GEC=$gecToken" +
                "&Sec-MS-GEC-Version=${EdgeTtsDrm.SEC_MS_GEC_VERSION}"
        }

        fun toFullVoiceName(voice: String): String {
            val match = SHORT_VOICE_REGEX.matchEntire(voice.trim()) ?: return voice
            val lang = match.groupValues[1]
            var region = match.groupValues[2]
            var name = match.groupValues[3]
            val dashIdx = name.indexOf('-')
            if (dashIdx != -1) {
                region = "$region-${name.substring(0, dashIdx)}"
                name = name.substring(dashIdx + 1)
            }
            return "Microsoft Server Speech Text to Speech Voice ($lang-$region, $name)"
        }
    }
}
