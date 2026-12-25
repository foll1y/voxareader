package com.voxareader.app.util

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AtomicFileWriterTest {

    @Test
    fun createsNewFileWithoutLeavingTempFiles() {
        val dir = Files.createTempDirectory("atomic-writer-create").toFile()
        try {
            val target = File(dir, "new.bin")
            val payload = "hello world".toByteArray(Charsets.UTF_8)

            AtomicFileWriter.writeAtomically(target) { tmp ->
                tmp.writeBytes(payload)
            }

            assertTrue(target.exists())
            assertArrayEquals(payload, target.readBytes())
            assertEquals(listOf("new.bin"), dir.list()?.toList())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun replacesExistingFileAtomically() {
        val dir = Files.createTempDirectory("atomic-writer-replace").toFile()
        try {
            val target = File(dir, "data.bin")
            target.writeBytes("old-content-123".toByteArray(Charsets.UTF_8))

            val updated = "new-content-456789".toByteArray(Charsets.UTF_8)
            AtomicFileWriter.writeAtomically(target) { tmp ->
                tmp.writeBytes(updated)
            }

            assertArrayEquals(updated, target.readBytes())
            assertEquals(listOf("data.bin"), dir.list()?.toList())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun writeFailurePreservesExistingFileAndCleansTemp() {
        val dir = Files.createTempDirectory("atomic-writer-write-fail").toFile()
        try {
            val target = File(dir, "keep.bin")
            val original = "original-working-bytes".toByteArray(Charsets.UTF_8)
            target.writeBytes(original)

            try {
                AtomicFileWriter.writeAtomically(target) { tmp ->
                    tmp.writeBytes("partial-corrupt".toByteArray(Charsets.UTF_8))
                    throw IOException("disk write failed")
                }
                fail("Expected IOException")
            } catch (_: IOException) {
                // expected
            }

            assertArrayEquals(original, target.readBytes())
            assertEquals(listOf("keep.bin"), dir.list()?.toList())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun replaceFailurePreservesExistingFileAndCleansTemp() {
        val dir = Files.createTempDirectory("atomic-writer-replace-fail").toFile()
        try {
            val target = File(dir, "stable.bin")
            val original = "stable-original-version".toByteArray(Charsets.UTF_8)
            target.writeBytes(original)

            val failingReplacer = object : AtomicFileWriter.FileReplacer {
                override fun replace(tempFile: File, targetFile: File) {
                    throw IOException("simulated atomic move failure")
                }
            }

            try {
                AtomicFileWriter.writeAtomicallyWithReplacer(target, replacer = failingReplacer) { tmp ->
                    tmp.writeBytes("replacement-bytes".toByteArray(Charsets.UTF_8))
                }
                fail("Expected IOException")
            } catch (_: IOException) {
                // expected
            }

            assertArrayEquals(original, target.readBytes())
            assertEquals(listOf("stable.bin"), dir.list()?.toList())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun missingOrUndersizedTempFilePreservesExistingFile() {
        val dir = Files.createTempDirectory("atomic-writer-short").toFile()
        try {
            val target = File(dir, "audio.wav")
            val original = ByteArray(128) { 7 }
            target.writeBytes(original)

            // Missing temp file
            try {
                AtomicFileWriter.writeAtomically(target, minBytes = 10L) { _ ->
                    // writes nothing
                }
                fail("Expected IOException for missing temp file")
            } catch (_: IOException) {
                // expected
            }
            assertArrayEquals(original, target.readBytes())

            // Undersized / corrupt temp file
            try {
                AtomicFileWriter.writeAtomically(target, minBytes = 64L) { tmp ->
                    tmp.writeBytes(ByteArray(12) { 1 })
                }
                fail("Expected IOException for undersized temp file")
            } catch (_: IOException) {
                // expected
            }
            assertArrayEquals(original, target.readBytes())
            assertEquals(listOf("audio.wav"), dir.list()?.toList())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun concurrentWritesNeverCorruptTargetOrLeaveTempFiles() {
        val dir = Files.createTempDirectory("atomic-writer-concurrent").toFile()
        val executor = Executors.newFixedThreadPool(2)
        try {
            val target = File(dir, "shared.bin")
            val payloadA = ByteArray(64 * 1024) { 'A'.code.toByte() }
            val payloadB = ByteArray(64 * 1024) { 'B'.code.toByte() }

            repeat(20) {
                val startLatch = CountDownLatch(1)
                val f1 = executor.submit(
                    Callable {
                        startLatch.await()
                        AtomicFileWriter.writeAtomically(target) { tmp ->
                            tmp.writeBytes(payloadA)
                        }
                    },
                )
                val f2 = executor.submit(
                    Callable {
                        startLatch.await()
                        AtomicFileWriter.writeAtomically(target) { tmp ->
                            tmp.writeBytes(payloadB)
                        }
                    },
                )
                startLatch.countDown()
                f1.get(10, TimeUnit.SECONDS)
                f2.get(10, TimeUnit.SECONDS)

                val actual = target.readBytes()
                val matchesA = actual.contentEquals(payloadA)
                val matchesB = actual.contentEquals(payloadB)
                assertTrue("Concurrent write corrupted target file", matchesA || matchesB)
                assertEquals(listOf("shared.bin"), dir.list()?.toList())
            }
        } finally {
            executor.shutdownNow()
            dir.deleteRecursively()
        }
    }

    @Test
    fun cancellationInsideBlockPreservesExistingFileAndDeletesTemp() = runTest {
        val dir = Files.createTempDirectory("atomic-writer-cancel").toFile()
        try {
            val target = File(dir, "cancel.bin")
            val original = "keep-me-safe".toByteArray(Charsets.UTF_8)
            target.writeBytes(original)
            val entered = CompletableDeferred<Unit>()
            val never = CompletableDeferred<Unit>()
            var caughtCancel = false

            val job = launch(Dispatchers.IO) {
                try {
                    AtomicFileWriter.writeAtomically(target) { tmp ->
                        tmp.writeBytes("in-progress".toByteArray(Charsets.UTF_8))
                        entered.complete(Unit)
                        never.await()
                    }
                } catch (_: CancellationException) {
                    caughtCancel = true
                }
            }

            entered.await()
            job.cancel()
            job.join()

            assertTrue(caughtCancel)
            assertArrayEquals(original, target.readBytes())
            val leftovers = dir.listFiles { f -> f.name.endsWith(".tmp") }.orEmpty()
            assertFalse("Temp files leaked: ${leftovers.map { it.name }}", leftovers.isNotEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}
