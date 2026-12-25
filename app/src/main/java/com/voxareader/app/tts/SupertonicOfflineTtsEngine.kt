package com.voxareader.app.tts

import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import com.voxareader.app.data.prefs.TtsEngineChoice
import com.voxareader.app.parser.TextChunker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class SupertonicOfflineTtsEngine(
    private val modelManager: SupertonicModelManager,
    private val numStepsProvider: () -> Int = { 5 },
) : TtsEngine {

    override val engineType: TtsEngineChoice = TtsEngineChoice.SUPERTONIC_OFFLINE
    override val fileExtension: String = "wav"

    private val mutex = Mutex()
    private var offlineTts: OfflineTts? = null

    private fun ensureLoaded(): OfflineTts {
        offlineTts?.let { return it }
        if (!modelManager.isModelReady()) {
            throw IOException("Офлайн-модель Supertonic 3 не установлена")
        }
        val dir = modelManager.modelDir.absolutePath
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                supertonic = OfflineTtsSupertonicModelConfig(
                    durationPredictor = "$dir/duration_predictor.int8.onnx",
                    textEncoder = "$dir/text_encoder.int8.onnx",
                    vectorEstimator = "$dir/vector_estimator.int8.onnx",
                    vocoder = "$dir/vocoder.int8.onnx",
                    ttsJson = "$dir/tts.json",
                    unicodeIndexer = "$dir/unicode_indexer.bin",
                    voiceStyle = "$dir/voice.bin",
                ),
                numThreads = threads,
                debug = false,
                provider = "cpu",
            ),
        )
        return OfflineTts(assetManager = null, config = config).also {
            offlineTts = it
        }
    }

    override suspend fun synthesizeToFile(
        text: String,
        language: String,
        voiceId: String,
        outputFile: File,
    ): Result<File> = mutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val engine = ensureLoaded()
                val sid = (voiceId.toIntOrNull() ?: 0).coerceIn(0, 9)
                val steps = numStepsProvider().coerceIn(4, 10)
                val lang = if (language == "en") "en" else "ru"
                val chunks = TextChunker.splitForTts(text, maxChars = 420)
                if (chunks.isEmpty()) {
                    throw IllegalArgumentException("Пустой текст для синтеза")
                }

                val genConfig = GenerationConfig(
                    sid = sid,
                    speed = 1.0f,
                    numSteps = steps,
                    extra = mapOf("lang" to lang),
                )

                val sampleArrays = mutableListOf<FloatArray>()
                var sampleRate = 0
                for (chunk in chunks) {
                    val audio = engine.generateWithConfig(text = chunk, config = genConfig)
                    if (audio.samples.isEmpty()) {
                        throw IOException("Supertonic 3 вернул пустое аудио")
                    }
                    sampleRate = audio.sampleRate
                    sampleArrays.add(
                        WavWriter.trimSilence(
                            samples = audio.samples,
                            sampleRate = sampleRate,
                            padStartMs = 20,
                            padEndMs = 30,
                        ),
                    )
                }
                if (sampleRate <= 0) {
                    throw IOException("Некорректная частота дискретизации Supertonic 3")
                }

                val merged = WavWriter.concatWithSilence(sampleArrays, sampleRate, silenceMs = 90)
                val trimmed = WavWriter.trimSilence(merged, sampleRate, padStartMs = 25, padEndMs = 55)
                outputFile.parentFile?.mkdirs()
                val tempFile = File(outputFile.parentFile, "${outputFile.name}.tmp")
                try {
                    WavWriter.writePcm16MonoWav(trimmed, sampleRate, tempFile)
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
    }

    suspend fun release() = mutex.withLock {
        withContext(Dispatchers.IO) {
            offlineTts?.free()
            offlineTts = null
        }
    }

    fun releaseBlocking() {
        offlineTts?.free()
        offlineTts = null
    }
}
