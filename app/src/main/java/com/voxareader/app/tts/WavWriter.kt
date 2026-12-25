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
        com.voxareader.app.util.AtomicFileWriter.writeAtomically(outputFile, minBytes = 44L) { tempFile ->
            FileOutputStream(tempFile).use {
                it.write(bytes)
                it.flush()
            }
        }
        return outputFile
    }

    fun readWavSampleRate(file: File): Int? {
        if (!file.exists() || !file.isFile || file.length() < 28L) return null
        val header = ByteArray(28)
        val read = runCatching {
            file.inputStream().use { it.read(header) }
        }.getOrNull() ?: return null
        if (read < 28) return null
        val riff = header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte()
        val wave = header[8] == 'W'.code.toByte() && header[9] == 'A'.code.toByte() &&
            header[10] == 'V'.code.toByte() && header[11] == 'E'.code.toByte()
        if (!riff || !wave) return null
        val rate = ByteBuffer.wrap(header, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int
        return rate.takeIf { it in 8_000..192_000 }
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

    fun downsampleTo22050(samples: FloatArray, sampleRate: Int): Pair<FloatArray, Int> {
        if (samples.isEmpty() || sampleRate <= 24000) return samples to sampleRate
        val targetRate = 22050
        if (sampleRate == 44100) {
            val outSize = samples.size / 2
            if (outSize == 0) return FloatArray(0) to targetRate
            val out = FloatArray(outSize)
            val lastIdx = samples.lastIndex
            for (i in 0 until outSize) {
                val c = i * 2
                val s0 = samples[(c - 2).coerceAtLeast(0)]
                val s1 = samples[(c - 1).coerceAtLeast(0)]
                val s2 = samples[c]
                val s3 = samples[(c + 1).coerceAtMost(lastIdx)]
                val s4 = samples[(c + 2).coerceAtMost(lastIdx)]
                out[i] = 0.0625f * s0 + 0.25f * s1 + 0.375f * s2 + 0.25f * s3 + 0.0625f * s4
            }
            return out to targetRate
        }
        val ratio = sampleRate.toDouble() / targetRate.toDouble()
        val outSize = (samples.size / ratio).toInt().coerceAtLeast(1)
        val out = FloatArray(outSize)
        val lastIdx = samples.lastIndex
        for (i in 0 until outSize) {
            val srcPos = i * ratio
            val idx0 = srcPos.toInt().coerceIn(0, lastIdx)
            val idx1 = (idx0 + 1).coerceAtMost(lastIdx)
            val frac = (srcPos - idx0).toFloat()
            out[i] = samples[idx0] * (1f - frac) + samples[idx1] * frac
        }
        return out to targetRate
    }

    class StreamingWavFileWriter(
        private val outputFile: File,
        private val sampleRate: Int,
    ) : java.io.Closeable {
        private val stream: java.io.BufferedOutputStream
        private val scratch = ByteArray(8192)
        private var dataBytes = 0L
        private var closed = false
        private var finished = false

        init {
            require(sampleRate > 0) { "Invalid sampleRate: $sampleRate" }
            outputFile.parentFile?.mkdirs()
            stream = java.io.BufferedOutputStream(FileOutputStream(outputFile), 16384)
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put('R'.code.toByte())
            header.put('I'.code.toByte())
            header.put('F'.code.toByte())
            header.put('F'.code.toByte())
            header.putInt(36) // placeholder
            header.put('W'.code.toByte())
            header.put('A'.code.toByte())
            header.put('V'.code.toByte())
            header.put('E'.code.toByte())
            header.put('f'.code.toByte())
            header.put('m'.code.toByte())
            header.put('t'.code.toByte())
            header.put(' '.code.toByte())
            header.putInt(16)
            header.putShort(1.toShort())
            header.putShort(1.toShort())
            header.putInt(sampleRate)
            header.putInt(sampleRate * 2)
            header.putShort(2.toShort())
            header.putShort(16.toShort())
            header.put('d'.code.toByte())
            header.put('a'.code.toByte())
            header.put('t'.code.toByte())
            header.put('a'.code.toByte())
            header.putInt(0) // placeholder
            stream.write(header.array())
        }

        fun writeSamples(samples: FloatArray) {
            check(!closed && !finished) { "StreamingWavFileWriter is already closed" }
            var offset = 0
            while (offset < samples.size) {
                val count = minOf(4096, samples.size - offset)
                var b = 0
                for (i in 0 until count) {
                    val sample = samples[offset + i]
                    val clamped = when {
                        sample.isNaN() -> 0f
                        sample > 1f -> 1f
                        sample < -1f -> -1f
                        else -> sample
                    }
                    val pcm = (clamped * 32767f).toInt()
                    scratch[b++] = (pcm and 0xFF).toByte()
                    scratch[b++] = ((pcm shr 8) and 0xFF).toByte()
                }
                stream.write(scratch, 0, b)
                dataBytes += b
                offset += count
            }
        }

        fun writeSilenceMs(silenceMs: Int) {
            check(!closed && !finished) { "StreamingWavFileWriter is already closed" }
            if (silenceMs <= 0) return
            val totalSamples = (sampleRate.toLong() * silenceMs.toLong()) / 1000L
            var remainingBytes = totalSamples * 2L
            scratch.fill(0)
            while (remainingBytes > 0L) {
                val toWrite = minOf(scratch.size.toLong(), remainingBytes).toInt()
                stream.write(scratch, 0, toWrite)
                dataBytes += toWrite
                remainingBytes -= toWrite
            }
        }

        fun finish() {
            if (finished) return
            close()
            finished = true
            java.io.RandomAccessFile(outputFile, "rw").use { raf ->
                val riffSize = (36L + dataBytes).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                val dataSize = dataBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                val buf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)

                raf.seek(4L)
                buf.clear()
                buf.putInt(riffSize)
                raf.write(buf.array())

                raf.seek(40L)
                buf.clear()
                buf.putInt(dataSize)
                raf.write(buf.array())
            }
        }

        override fun close() {
            if (closed) return
            closed = true
            stream.flush()
            stream.close()
        }
    }
}
