package com.voxareader.app.playback

import com.voxareader.app.data.prefs.TtsEngineChoice
import com.voxareader.app.tts.AudioCacheManager
import com.voxareader.app.tts.WavWriter
import java.io.File

/**
 * Coordinates audio cache counts, pause silence WAV generation, header validation,
 * and corrupt file invalidation for playback sessions.
 */
class PlaybackCacheCoordinator(
    private val cacheManager: AudioCacheManager,
    private val cacheDir: File,
    private val onUpdateCachedCount: suspend (docId: Long, count: Int) -> Unit,
) {
    suspend fun refreshCachedCount(docId: Long) {
        val count = cacheManager.countCachedParagraphs(docId)
        onUpdateCachedCount(docId, count)
    }

    fun isUsableAudioFile(file: File): Boolean = cacheManager.isValidAudioFile(file)

    suspend fun invalidateCorruptFile(file: File, docId: Long) {
        cacheManager.invalidateFile(file)
        refreshCachedCount(docId)
    }

    suspend fun clearDocumentCache(docId: Long) {
        cacheManager.deleteDocumentCache(docId)
        refreshCachedCount(docId)
    }

    fun resolvePauseSampleRate(file: File, engineUsed: TtsEngineChoice): Int {
        val wavRate = if (file.extension.equals("wav", ignoreCase = true)) {
            WavWriter.readWavSampleRate(file)
        } else {
            null
        }
        return wavRate ?: if (engineUsed == TtsEngineChoice.SUPERTONIC_OFFLINE) 22050 else 24000
    }

    fun getOrCreatePauseFile(extraPauseMs: Int, sampleRate: Int): File {
        val clamped = extraPauseMs.coerceIn(50, 1000)
        val safeRate = sampleRate.coerceIn(8_000, 192_000)
        val file = File(cacheDir, "voxa_gap_${clamped}ms_${safeRate}hz.wav")
        if (!cacheManager.isValidAudioFile(file)) {
            val samples = FloatArray((safeRate * clamped) / 1000)
            WavWriter.writePcm16MonoWav(samples, safeRate, file)
        }
        return file
    }
}
