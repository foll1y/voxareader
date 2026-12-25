package com.voxareader.app.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavWriterTest {

    @Test
    fun encodesValidPcm16MonoWavWithClipping() {
        val samples = floatArrayOf(-2.0f, -0.5f, 0.0f, 0.5f, 2.0f, Float.NaN)
        val wav = WavWriter.encodePcm16MonoWav(samples, sampleRate = 24000)

        assertEquals(44 + samples.size * 2, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))

        val buf = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(16, buf.getInt(16))
        assertEquals(1.toShort(), buf.getShort(20)) // PCM
        assertEquals(1.toShort(), buf.getShort(22)) // Mono
        assertEquals(24000, buf.getInt(24))
        assertEquals(16.toShort(), buf.getShort(34)) // bits per sample
        assertEquals(samples.size * 2, buf.getInt(40))

        // Check clipping and NaN sanitization
        assertEquals((-32767).toShort(), buf.getShort(44))
        assertEquals(32767.toShort(), buf.getShort(44 + 8))
        assertEquals(0.toShort(), buf.getShort(44 + 10))
    }

    @Test
    fun concatenatesChunksWithSilenceGap() {
        val a = floatArrayOf(0.2f, 0.3f)
        val b = floatArrayOf(0.4f, 0.5f, 0.6f)
        val merged = WavWriter.concatWithSilence(listOf(a, b), sampleRate = 1000, silenceMs = 10)
        // 2 + 10 + 3 = 15
        assertEquals(15, merged.size)
        assertEquals(0.2f, merged[0], 0.0001f)
        assertTrue((2 until 12).all { merged[it] == 0f })
        assertEquals(0.6f, merged[14], 0.0001f)
    }

    @Test
    fun trimsLeadingAndTrailingSilenceWithPadding() {
        val sampleRate = 1000
        val leading = FloatArray(100) { 0.001f }
        val speech = FloatArray(50) { 0.4f }
        val trailing = FloatArray(100) { 0.002f }
        val input = leading + speech + trailing

        val trimmed = WavWriter.trimSilence(
            samples = input,
            sampleRate = sampleRate,
            threshold = 0.008f,
            padStartMs = 10,
            padEndMs = 20,
            fadeMs = 2,
        )
        // start = 100 - 10 = 90, endExclusive = 150 + 20 = 170 => length 80
        assertEquals(80, trimmed.size)
        // Fade-in starts at 0 and speech middle remains untouched
        assertEquals(0f, trimmed[0], 0.0001f)
        assertEquals(0.4f, trimmed[35], 0.0001f)
        assertEquals(0f, trimmed.last(), 0.0001f)
    }

    @Test
    fun preservesAllSilentAudioWithoutReturningEmpty() {
        val silent = FloatArray(60) { 0.001f }
        val trimmed = WavWriter.trimSilence(silent, sampleRate = 1000, threshold = 0.008f)
        assertEquals(60, trimmed.size)
    }

    @Test
    fun downsamples44100To22050WithLowPassFilter() {
        val dcInput = FloatArray(200) { 0.5f }
        val (out, outRate) = WavWriter.downsampleTo22050(dcInput, sampleRate = 44100)
        assertEquals(22050, outRate)
        assertEquals(100, out.size)
        assertTrue(out.all { kotlin.math.abs(it - 0.5f) < 0.0001f })
    }

    @Test
    fun streamingWavWriterProducesValidHeaderAndSamples() {
        val tmp = java.io.File.createTempFile("voxa-stream-", ".wav")
        try {
            val chunk1 = floatArrayOf(0.5f, -0.5f)
            val chunk2 = floatArrayOf(1.0f, 0.0f)
            val writer = WavWriter.StreamingWavFileWriter(tmp, sampleRate = 1000)
            writer.writeSamples(chunk1)
            writer.writeSilenceMs(10) // 10 samples
            writer.writeSamples(chunk2)
            writer.finish()

            val wav = tmp.readBytes()
            val totalSamples = 2 + 10 + 2
            assertEquals(44 + totalSamples * 2, wav.size)
            assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
            assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
            assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))

            val buf = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(36 + totalSamples * 2, buf.getInt(4))
            assertEquals(1000, buf.getInt(24))
            assertEquals(totalSamples * 2, buf.getInt(40))
            assertEquals((0.5f * 32767f).toInt().toShort(), buf.getShort(44))
            assertEquals((-0.5f * 32767f).toInt().toShort(), buf.getShort(46))
            assertTrue((0 until 10).all { buf.getShort(48 + it * 2) == 0.toShort() })
            assertEquals(32767.toShort(), buf.getShort(48 + 20))
            assertEquals(0.toShort(), buf.getShort(48 + 22))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun readsSampleRateFromWavHeaderAndRejectsInvalidFiles() {
        val wav22k = java.io.File.createTempFile("voxa-rate22-", ".wav")
        val badFile = java.io.File.createTempFile("voxa-ratebad-", ".bin")
        try {
            WavWriter.writePcm16MonoWav(floatArrayOf(0.1f, -0.1f), 22050, wav22k)
            badFile.writeBytes("not a wav file at all, just text payload!".toByteArray(Charsets.UTF_8))

            assertEquals(22050, WavWriter.readWavSampleRate(wav22k))
            assertEquals(null, WavWriter.readWavSampleRate(badFile))
        } finally {
            wav22k.delete()
            badFile.delete()
        }
    }
}
