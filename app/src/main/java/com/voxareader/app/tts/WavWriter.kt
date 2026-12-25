package com.voxareader.app.tts

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

object WavWriter {

    fun writePcm16MonoWav(
        samples: FloatArray,
        sampleRate: Int,
        outputFile: File,
    ): File {
        require(sampleRate > 0) { "Invalid sampleRate: $sampleRate" }
        val bytes = encodePcm16MonoWav(samples, sampleRate)
        outputFile.parentFile?.mkdirs()
        FileOutputStream(outputFile).use { it.write(bytes) }
        return outputFile
    }

    fun encodePcm16MonoWav(samples: FloatArray, sampleRate: Int): ByteArray {
        require(sampleRate > 0) { "Invalid sampleRate: $sampleRate" }
        val dataSize = samples.size * 2
        val totalSize = 44 + dataSize
        val buffer = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)

        // RIFF header
        buffer.put('R'.code.toByte())
        buffer.put('I'.code.toByte())
        buffer.put('F'.code.toByte())
        buffer.put('F'.code.toByte())
        buffer.putInt(36 + dataSize)
        buffer.put('W'.code.toByte())
        buffer.put('A'.code.toByte())
        buffer.put('V'.code.toByte())
        buffer.put('E'.code.toByte())

        // fmt chunk
        buffer.put('f'.code.toByte())
        buffer.put('m'.code.toByte())
        buffer.put('t'.code.toByte())
        buffer.put(' '.code.toByte())
        buffer.putInt(16) // PCM chunk size
        buffer.putShort(1.toShort()) // PCM format
        buffer.putShort(1.toShort()) // Mono
        buffer.putInt(sampleRate)
        buffer.putInt(sampleRate * 2) // ByteRate
        buffer.putShort(2.toShort()) // BlockAlign
        buffer.putShort(16.toShort()) // BitsPerSample

        // data chunk
        buffer.put('d'.code.toByte())
        buffer.put('a'.code.toByte())
        buffer.put('t'.code.toByte())
        buffer.put('a'.code.toByte())
        buffer.putInt(dataSize)

        for (sample in samples) {
            val clamped = when {
                sample.isNaN() -> 0f
                sample > 1f -> 1f
                sample < -1f -> -1f
                else -> sample
            }
            val pcm = (clamped * 32767f).toInt().toShort()
            buffer.putShort(pcm)
        }
        return buffer.array()
    }

    fun concatWithSilence(
        chunks: List<FloatArray>,
        sampleRate: Int,
        silenceMs: Int = 180,
    ): FloatArray {
        if (chunks.isEmpty()) return FloatArray(0)
        if (chunks.size == 1) return chunks.first()
        val silenceSamples = (sampleRate * silenceMs) / 1000
        val totalLength = chunks.sumOf { it.size } + silenceSamples * (chunks.size - 1)
        val merged = FloatArray(totalLength)
        var offset = 0
        chunks.forEachIndexed { idx, chunk ->
            System.arraycopy(chunk, 0, merged, offset, chunk.size)
            offset += chunk.size
            if (idx < chunks.lastIndex) {
                offset += silenceSamples
            }
        }
        return merged
    }

    fun trimSilence(
        samples: FloatArray,
        sampleRate: Int,
        threshold: Float = 0.008f,
        padStartMs: Int = 25,
        padEndMs: Int = 55,
        fadeMs: Int = 5,
    ): FloatArray {
        if (samples.isEmpty()) return FloatArray(0)
        var firstActive = -1
        for (i in samples.indices) {
            val s = samples[i]
            if (!s.isNaN() && kotlin.math.abs(s) >= threshold) {
                firstActive = i
                break
            }
        }
        if (firstActive == -1) return samples.copyOf()

        var lastActive = firstActive
        for (i in samples.lastIndex downTo firstActive) {
            val s = samples[i]
            if (!s.isNaN() && kotlin.math.abs(s) >= threshold) {
                lastActive = i
                break
            }
        }

        val start = (firstActive - (sampleRate * padStartMs) / 1000).coerceAtLeast(0)
        val endExclusive = (lastActive + 1 + (sampleRate * padEndMs) / 1000).coerceAtMost(samples.size)
        val result = samples.copyOfRange(start, endExclusive)

        val fadeSamples = ((sampleRate * fadeMs) / 1000).coerceAtMost(result.size / 4)
        if (fadeSamples > 0) {
            if (start > 0) {
                for (i in 0 until fadeSamples) {
                    result[i] = result[i] * (i.toFloat() / fadeSamples.toFloat())
                }
            }
            if (endExclusive < samples.size) {
                for (i in 0 until fadeSamples) {
                    val idx = result.lastIndex - i
                    result[idx] = result[idx] * (i.toFloat() / fadeSamples.toFloat())
                }
            }
        }
        return result
    }
}
