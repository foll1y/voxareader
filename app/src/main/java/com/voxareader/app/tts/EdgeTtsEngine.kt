package com.voxareader.app.tts

import com.voxareader.app.data.prefs.TtsEngineChoice
import com.voxareader.app.parser.TextChunker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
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
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class EdgeTtsEngine(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build(),
) : TtsEngine {

    override val engineType: TtsEngineChoice = TtsEngineChoice.EDGE
    override val fileExtension: String = "mp3"

    override suspend fun synthesizeToFile(
        text: String,
        language: String,
        voiceId: String,
        outputFile: File,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val resolvedVoice = VoiceCatalog.resolveEdgeVoice(voiceId, language)
            val chunks = TextChunker.splitForTts(text, maxChars = 600)
            if (chunks.isEmpty()) {
                throw IllegalArgumentException("Пустой текст для синтеза")
            }

            outputFile.parentFile?.mkdirs()
            val tempFile = File(outputFile.parentFile, "${outputFile.name}.tmp")
            try {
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
                if (tempFile.length() == 0L) {
                    throw IOException("Не удалось записать MP3-файл")
                }
                if (outputFile.exists()) outputFile.delete()
                if (!tempFile.renameTo(outputFile)) {
                    tempFile.copyTo(outputFile, overwrite = true)
                    tempFile.delete()
                }
                outputFile
            } catch (e: Throwable) {
                tempFile.delete()
                throw e
            }
        }
    }

    private suspend fun synthesizeChunkWithRetry(chunk: String, voiceName: String): ByteArray {
        return try {
            synthesizeChunk(chunk, voiceName)
        } catch (e: EdgeHttp403Exception) {
            if (EdgeTtsDrm.handleServerDateHeader(e.serverDateHeader)) {
                synthesizeChunk(chunk, voiceName)
            } else {
                throw e
            }
        }
    }

    private suspend fun synthesizeChunk(chunk: String, voiceName: String): ByteArray =
        suspendCancellableCoroutine { cont ->
            val connectionId = UUID.randomUUID().toString().replace("-", "")
            val gecToken = EdgeTtsDrm.generateSecMsGec()
            val wsUrl = "${EdgeTtsDrm.WSS_URL}" +
                "&ConnectionId=$connectionId" +
                "&Sec-MS-GEC=$gecToken" +
                "&Sec-MS-GEC-Version=${EdgeTtsDrm.SEC_MS_GEC_VERSION}"

            val userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/${EdgeTtsDrm.CHROMIUM_MAJOR_VERSION}.0.0.0 " +
                "Safari/537.36 Edg/${EdgeTtsDrm.CHROMIUM_MAJOR_VERSION}.0.0.0"

            val request = Request.Builder()
                .url(wsUrl)
                .header("Pragma", "no-cache")
                .header("Cache-Control", "no-cache")
                .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
                .header("User-Agent", userAgent)
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Cookie", "muid=${EdgeTtsDrm.generateMuid()};")
                .build()

            val audioStream = ByteArrayOutputStream()
            val completed = java.util.concurrent.atomic.AtomicBoolean(false)

            val ws = httpClient.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val timestamp = EdgeTtsDrm.jsDateString()
                    val configMsg = "X-Timestamp:$timestamp\r\n" +
                        "Content-Type:application/json; charset=utf-8\r\n" +
                        "Path:speech.config\r\n\r\n" +
                        """{"context":{"synthesis":{"audio":{"metadataoptions":{"sentenceBoundaryEnabled":"true","wordBoundaryEnabled":"false"},"outputFormat":"audio-24khz-48kbitrate-mono-mp3"}}}}""" +
                        "\r\n"
                    webSocket.send(configMsg)

                    val requestId = UUID.randomUUID().toString().replace("-", "")
                    val ssml = buildSsml(voiceName, chunk)
                    val ssmlMsg = "X-RequestId:$requestId\r\n" +
                        "Content-Type:application/ssml+xml\r\n" +
                        "X-Timestamp:${timestamp}Z\r\n" +
                        "Path:ssml\r\n\r\n" +
                        ssml
                    webSocket.send(ssmlMsg)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (text.contains("Path:turn.end")) {
                        if (completed.compareAndSet(false, true)) {
                            webSocket.close(1000, "done")
                            cont.resume(audioStream.toByteArray())
                        }
                    }
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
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
                            audioStream.write(data, payloadOffset, payloadLen)
                        }
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (completed.compareAndSet(false, true)) {
                        val collected = audioStream.toByteArray()
                        if (collected.isNotEmpty()) {
                            cont.resume(collected)
                        } else {
                            cont.resumeWithException(IOException("Edge TTS закрыл соединение без аудио ($code: $reason)"))
                        }
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (completed.compareAndSet(false, true)) {
                        if (response?.code == 403) {
                            cont.resumeWithException(
                                EdgeHttp403Exception(
                                    serverDateHeader = response.header("Date"),
                                    cause = t,
                                ),
                            )
                        } else {
                            val codeInfo = response?.code?.let { " (HTTP $it)" }.orEmpty()
                            cont.resumeWithException(IOException("Ошибка Edge TTS$codeInfo: ${t.message}", t))
                        }
                    }
                }
            })

            cont.invokeOnCancellation {
                completed.set(true)
                ws.cancel()
            }
        }

    internal fun buildSsml(voiceName: String, rawText: String): String {
        val cleaned = rawText.replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]"), " ")
        val escaped = cleaned
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
        return "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='en-US'>" +
            "<voice name='$voiceName'>" +
            "<prosody pitch='+0Hz' rate='+0%' volume='+0%'>" +
            escaped +
            "</prosody></voice></speak>"
    }

    private class EdgeHttp403Exception(
        val serverDateHeader: String?,
        cause: Throwable?,
    ) : IOException("Edge TTS вернул HTTP 403", cause)
}
