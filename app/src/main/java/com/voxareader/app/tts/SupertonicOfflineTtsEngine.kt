package com.voxareader.app.tts

import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import com.voxareader.app.data.prefs.TtsEngineChoice
import com.voxareader.app.parser.TextChunker
import com.voxareader.app.util.AtomicFileWriter
import com.voxareader.app.util.runSuspendCatching
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class SupertonicOfflineTtsEngine(
    private val modelManager: SupertonicModelManager,
    private val numStepsProvider: suspend () -> Int = { 5 },
) : PriorityAwareTtsEngine {

    override val engineType: TtsEngineChoice = TtsEngineChoice.SUPERTONIC_OFFLINE
    override val fileExtension: String = "wav"

    private val gate = PriorityGate()
    private var offlineTts: OfflineTts? = null
    private var generationsSinceLoad = 0

    private fun ensureLoaded(): OfflineTts {
        offlineTts?.let { return it }
        if (!modelManager.isModelReady()) {
            throw IOException("Офлайн-модель Supertonic 3 не установлена")
        }
        val dir = modelManager.modelDir.absolutePath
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
                numThreads = 2,
                debug = false,
                provider = "cpu",
            ),
        )
        return OfflineTts(assetManager = null, config = config).also {
            offlineTts = it
            generationsSinceLoad = 0
        }
    }

    override suspend fun synthesizeToFile(
        text: String,
        language: String,
        voiceId: String,
        outputFile: File,
    ): Result<File> = synthesizeToFile(
        text = text,
        language = language,
        voiceId = voiceId,
        outputFile = outputFile,
        priority = SynthesisPriority.HIGH,
    )

    suspend fun synthesizeToFile(
        text: String,
        language: String,
        voiceId: String,
        outputFile: File,
        priority: SynthesisPriority = SynthesisPriority.HIGH,
    ): Result<File> = synthesizeToFile(
        text = text,
        language = language,
        voiceId = voiceId,
        outputFile = outputFile,
        priorityToken = PriorityToken(priority),
        onStateChanged = {},
    )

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
        withContext(Dispatchers.IO) {
            runSuspendCatching {
                currentCoroutineContext().ensureActive()
                if (generationsSinceLoad >= RECYCLE_AFTER_GENERATIONS && offlineTts != null) {
                    offlineTts?.free()
                    offlineTts = null
                    generationsSinceLoad = 0
                }
                val engine = ensureLoaded()
                val sid = (voiceId.toIntOrNull() ?: 0).coerceIn(0, 9)
                val steps = numStepsProvider().coerceIn(4, 10)
                val lang = if (language == "en") "en" else "ru"
                val chunks = TextChunker.splitForTts(text, maxChars = 240)
                if (chunks.isEmpty()) {
                    throw IllegalArgumentException("Пустой текст для синтеза")
                }

                val genConfig = GenerationConfig(
                    sid = sid,
                    speed = 1.0f,
                    numSteps = steps,
                    extra = mapOf("lang" to lang),
                )

                AtomicFileWriter.writeAtomically(outputFile) { tempFile ->
                    var writer: WavWriter.StreamingWavFileWriter? = null
                    try {
                        for ((idx, chunk) in chunks.withIndex()) {
                            currentCoroutineContext().ensureActive()
                            val audio = engine.generateWithConfig(text = chunk, config = genConfig)
                            if (audio.samples.isEmpty()) {
                                throw IOException("Supertonic 3 вернул пустое аудио")
                            }
                            val trimmedChunk = WavWriter.trimSilence(
                                samples = audio.samples,
                                sampleRate = audio.sampleRate,
                                padStartMs = if (idx == 0) 25 else 15,
                                padEndMs = if (idx == chunks.lastIndex) 55 else 25,
                            )
                            val (downsampled, outRate) = WavWriter.downsampleTo22050(trimmedChunk, audio.sampleRate)
                            if (outRate <= 0) {
                                throw IOException("Некорректная частота дискретизации Supertonic 3")
                            }
                            val activeWriter = writer ?: WavWriter.StreamingWavFileWriter(tempFile, outRate).also {
                                writer = it
                            }
                            if (idx > 0) {
                                activeWriter.writeSilenceMs(90)
                            }
                            activeWriter.writeSamples(downsampled)
                        }
                        currentCoroutineContext().ensureActive()
                        val finalWriter = writer ?: throw IOException("Supertonic 3 не сгенерировал аудио")
                        finalWriter.finish()
                        writer = null
                        generationsSinceLoad++
                    } catch (e: Throwable) {
                        try {
                            writer?.close()
                        } catch (_: Exception) {
                            // Best-effort close on failure or cancellation
                        }
                        throw e
                    }
                }
            }
        }
    }

    suspend fun release() = gate.withPermit(SynthesisPriority.HIGH) {
        withContext(Dispatchers.IO) {
            offlineTts?.free()
            offlineTts = null
            generationsSinceLoad = 0
        }
    }

    suspend fun releaseIfLowPriority() = gate.withPermit(SynthesisPriority.LOW) {
        withContext(Dispatchers.IO) {
            offlineTts?.free()
            offlineTts = null
            generationsSinceLoad = 0
        }
    }

    companion object {
        private const val RECYCLE_AFTER_GENERATIONS = 60
    }
}
