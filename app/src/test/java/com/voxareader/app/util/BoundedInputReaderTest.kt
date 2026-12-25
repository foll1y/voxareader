package com.voxareader.app.util

import com.voxareader.app.data.backup.BackupManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicLong

class BoundedInputReaderTest {

    private class CountingInputStream(
        private val data: ByteArray,
        private val failAfterBytes: Long = Long.MAX_VALUE,
    ) : InputStream() {
        val totalReturned = AtomicLong(0L)
        private var pos = 0

        override fun read(): Int {
            if (totalReturned.get() >= failAfterBytes) throw IOException("simulated read failure")
            if (pos >= data.size) return -1
            totalReturned.incrementAndGet()
            return data[pos++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (totalReturned.get() >= failAfterBytes) throw IOException("simulated read failure")
            if (pos >= data.size) return -1
            val count = minOf(len, data.size - pos)
            System.arraycopy(data, pos, b, off, count)
            pos += count
            totalReturned.addAndGet(count.toLong())
            return count
        }
    }

    @Test
    fun readsEmptyAndExactBoundaryStreams() {
        assertArrayEquals(
            ByteArray(0),
            BoundedInputReader.readBytes(ByteArrayInputStream(ByteArray(0)), maxBytes = 10L, label = "empty"),
        )
        val exact = ByteArray(10) { it.toByte() }
        assertArrayEquals(
            exact,
            BoundedInputReader.readBytes(ByteArrayInputStream(exact), maxBytes = 10L, label = "exact"),
        )
    }

    @Test
    fun abortsImmediatelyAboveLimitWithoutDrainingWholeStream() {
        val huge = ByteArray(100_000) { 'x'.code.toByte() }
        val stream = CountingInputStream(huge)

        try {
            BoundedInputReader.readBytes(stream, maxBytes = 100L, label = "huge")
            fail("Expected InputSizeLimitExceededException")
        } catch (e: InputSizeLimitExceededException) {
            assertEquals(100L, e.limitBytes)
        }

        assertTrue("Stream should stop near limit+1, got ${stream.totalReturned.get()}", stream.totalReturned.get() <= 101L)
    }

    @Test
    fun boundedInputStreamEnforcesSingleByteAndBulkReads() {
        val data = ByteArray(20) { 1 }
        val single = BoundedInputStream(ByteArrayInputStream(data), maxBytes = 3L, label = "single")
        assertEquals(1, single.read())
        assertEquals(1, single.read())
        assertEquals(1, single.read())
        try {
            single.read()
            fail("Expected InputSizeLimitExceededException on 4th byte")
        } catch (_: InputSizeLimitExceededException) {
            // expected
        }

        val bulk = BoundedInputStream(ByteArrayInputStream(data), maxBytes = 5L, label = "bulk")
        val buf = ByteArray(10)
        try {
            bulk.read(buf, 0, buf.size)
            fail("Expected InputSizeLimitExceededException on bulk read")
        } catch (_: InputSizeLimitExceededException) {
            // expected
        }
        assertEquals(6L, bulk.bytesRead)
    }

    @Test
    fun propagatesIoExceptionDuringReadAndCopiesBoundedToFile() {
        val failing = CountingInputStream(ByteArray(1024) { 2 }, failAfterBytes = 10L)
        try {
            BoundedInputReader.readBytes(failing, maxBytes = 1024L, label = "failing")
            fail("Expected IOException")
        } catch (e: IOException) {
            assertEquals("simulated read failure", e.message)
        }

        val dir = Files.createTempDirectory("bounded-copy-test").toFile()
        try {
            val out = dir.resolve("copy.bin")
            val payload = ByteArray(1024) { 3 }
            val copied = BoundedInputReader.copyToFile(ByteArrayInputStream(payload), out, maxBytes = 1024L, label = "copy")
            assertEquals(1024L, copied)
            assertArrayEquals(payload, out.readBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun decodeBackupFromStreamRejectsOversizedJson() {
        val oversized = """{"schemaVersion":1,"documents":[],"pronunciationRules":[],"pad":"${"a".repeat(2_000)}"}"""
        try {
            BackupManager.decodeBackupFromStream(
                inputStream = ByteArrayInputStream(oversized.toByteArray(Charsets.UTF_8)),
                maxBytes = 256L,
            )
            fail("Expected InputSizeLimitExceededException")
        } catch (_: InputSizeLimitExceededException) {
            // expected
        }
    }
}
