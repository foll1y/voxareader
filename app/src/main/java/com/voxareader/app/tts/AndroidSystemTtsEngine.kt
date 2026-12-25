package com.voxareader.app.tts

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.voxareader.app.data.prefs.TtsEngineChoice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class AndroidSystemTtsEngine(private val context: Context) : TtsEngine {

    override val engineType: TtsEngineChoice = TtsEngineChoice.SYSTEM_ANDROID
    override val fileExtension: String = "wav"

    private val mutex = Mutex()
    private var tts: TextToSpeech? = null
    private var ready = false

    private suspend fun ensureReady(): TextToSpeech = withContext(Dispatchers.Main) {
        if (tts != null && ready) return@withContext tts!!
        val initDeferred = CompletableDeferred<Boolean>()
        val engine = TextToSpeech(context.applicationContext) { status ->
            initDeferred.complete(status == TextToSpeech.SUCCESS)
        }
        val ok = initDeferred.await()
        if (!ok) {
            engine.shutdown()
            throw IOException("Системный синтезатор речи Android недоступен")
        }
        tts = engine
        ready = true
        engine
    }

    override suspend fun synthesizeToFile(
        text: String,
        language: String,
        voiceId: String,
        outputFile: File,
    ): Result<File> = mutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val engine = ensureReady()
                val locale = if (language == "en") Locale.US else Locale("ru", "RU")
                withContext(Dispatchers.Main) {
                    engine.language = locale
                    engine.setSpeechRate(1.0f)
                }

                outputFile.parentFile?.mkdirs()
                val tempFile = File(outputFile.parentFile, "${outputFile.name}.tmp")
                val utteranceId = UUID.randomUUID().toString()

                try {
                    suspendCancellableCoroutine<Unit> { cont ->
                        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(id: String?) = Unit
                            override fun onDone(id: String?) {
                                if (id == utteranceId && cont.isActive) {
                                    cont.resume(Unit)
                                }
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(id: String?) {
                                if (id == utteranceId && cont.isActive) {
                                    cont.resumeWithException(IOException("Ошибка системного TTS"))
                                }
                            }

                            override fun onError(id: String?, errorCode: Int) {
                                if (id == utteranceId && cont.isActive) {
                                    cont.resumeWithException(IOException("Ошибка системного TTS (код $errorCode)"))
                                }
                            }
                        })
                        val res = engine.synthesizeToFile(text, null, tempFile, utteranceId)
                        if (res != TextToSpeech.SUCCESS && cont.isActive) {
                            cont.resumeWithException(IOException("Не удалось запустить системный TTS"))
                        }
                        cont.invokeOnCancellation {
                            engine.stop()
                        }
                    }

                    if (!tempFile.exists() || tempFile.length() == 0L) {
                        throw IOException("Системный TTS создал пустой файл")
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
    }

    fun release() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
    }
}
