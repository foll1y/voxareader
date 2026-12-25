package com.voxareader.app.tts

import android.util.Base64
import com.voxareader.app.data.prefs.TtsEngineChoice
import com.voxareader.app.parser.TextChunker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

class GoogleCloudTtsEngine(
    private val apiKeyProvider: suspend () -> String,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
) : TtsEngine {

    override val engineType: TtsEngineChoice = TtsEngineChoice.GOOGLE_CLOUD
    override val fileExtension: String = "mp3"

    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    internal fun buildSynthesizeRequest(apiKey: String, bodyString: String): Request {
        return Request.Builder()
            .url(SYNTHESIZE_ENDPOINT)
            .header("X-Goog-Api-Key", apiKey)
            .post(bodyString.toRequestBody(jsonMediaType))
            .build()
    }

    override suspend fun synthesizeToFile(
        text: String,
        language: String,
        voiceId: String,
        outputFile: File,
    ): Result<File> = withContext(Dispatchers.IO) {
        com.voxareader.app.util.runSuspendCatching {
            val apiKey = apiKeyProvider().trim()
            if (apiKey.isEmpty()) {
                throw IllegalStateException("Не задан API-ключ Google Cloud TTS")
            }

            val resolvedVoice = VoiceCatalog.resolveGoogleVoice(voiceId, language)
            val langCode = resolvedVoice.split("-").take(2).joinToString("-").ifEmpty { "ru-RU" }
            val chunks = TextChunker.splitForTts(text, maxChars = 700)
            if (chunks.isEmpty()) {
                throw IllegalArgumentException("Пустой текст для синтеза")
            }

            com.voxareader.app.util.AtomicFileWriter.writeAtomically(outputFile) { tempFile ->
                FileOutputStream(tempFile).use { fos ->
                    for (chunk in chunks) {
                        val payload = SynthesizeRequest(
                            input = SynthesisInput(text = chunk),
                            voice = VoiceSelection(languageCode = langCode, name = resolvedVoice),
                            audioConfig = AudioConfig(audioEncoding = "MP3", speakingRate = 1.0),
                        )
                        val bodyString = json.encodeToString(SynthesizeRequest.serializer(), payload)
                        val request = buildSynthesizeRequest(apiKey, bodyString)

                        httpClient.newCall(request).execute().use { response ->
                            val rawResp = com.voxareader.app.util.BoundedInputReader.readResponseBodyText(
                                response = response,
                                maxBytes = com.voxareader.app.util.InputSizeLimits.TTS_HTTP_RESPONSE_MAX_BYTES,
                                label = "Ответ Google Cloud TTS",
                            )
                            if (!response.isSuccessful) {
                                throw IOException("Google Cloud TTS HTTP ${response.code}: ${rawResp.take(200)}")
                            }
                            val parsed = json.decodeFromString(SynthesizeResponse.serializer(), rawResp)
                            val audioBytes = Base64.decode(parsed.audioContent, Base64.DEFAULT)
                            if (audioBytes.isEmpty()) {
                                throw IOException("Google Cloud TTS вернул пустое аудио")
                            }
                            fos.write(audioBytes)
                        }
                    }
                    fos.flush()
                }
            }
        }
    }

    companion object {
        internal const val SYNTHESIZE_ENDPOINT = "https://texttospeech.googleapis.com/v1/text:synthesize"
    }

    @Serializable
    private data class SynthesizeRequest(
        val input: SynthesisInput,
        val voice: VoiceSelection,
        val audioConfig: AudioConfig,
    )

    @Serializable
    private data class SynthesisInput(val text: String)

    @Serializable
    private data class VoiceSelection(
        val languageCode: String,
        val name: String,
    )

    @Serializable
    private data class AudioConfig(
        val audioEncoding: String,
        val speakingRate: Double = 1.0,
    )

    @Serializable
    private data class SynthesizeResponse(
        @SerialName("audioContent") val audioContent: String = "",
    )
}
