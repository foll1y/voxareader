package com.voxareader.app.tts

import com.voxareader.app.data.prefs.TtsEngineChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AudioCacheManagerTest {

    @Test
    fun produces16CharFingerprintAndDistinguishesSimilarInputs() {
        val dir = Files.createTempDirectory("cache-hash-test").toFile()
        try {
            val cache = AudioCacheManager(dir)
            val h1 = cache.shortHash("ru-RU-SvetlanaNeural")
            val h2 = cache.shortHash("ru-RU-SvetlanaNeuraL")
            assertEquals(16, h1.length)
            assertEquals(16, h2.length)
            assertNotEquals(h1, h2)
            assertEquals(8, cache.legacyShortHash("ru-RU-SvetlanaNeural").length)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun softCapProtectsActiveDocAndExplicitProtectedFiles() {
        val dir = Files.createTempDirectory("cache-softcap-test").toFile()
        try {
            val cache = AudioCacheManager(dir, maxSizeBytes = 1_000L)
            val unprotected = File(cache.docDir(1L, create = true), "0_edge_aaa_bbb.mp3").apply {
                writeBytes(ByteArray(400) { 1 })
                setLastModified(1_000L)
            }
            val explicitProtected = File(cache.docDir(2L, create = true), "0_edge_aaa_bbb.mp3").apply {
                writeBytes(ByteArray(400) { 2 })
                setLastModified(500L)
            }
            val activeDocDir = cache.docDir(3L, create = true)
            val activeFiles = (0 until 22).map { i ->
                File(activeDocDir, "${i}_supertonic_aaa_bbb.wav").apply {
                    writeBytes(ByteArray(100) { 3 })
                    setLastModified(10_000L + i)
                }
            }

            val evicted = cache.evictIfNeeded(
                protectedDocId = 3L,
                protectedFiles = setOf(explicitProtected),
            )

            assertTrue(evicted.contains(1L))
            assertTrue(evicted.contains(3L))
            assertFalse(unprotected.exists())
            assertTrue(explicitProtected.exists())
            // Oldest 2 of the 22 active files are evictable; newest 20 stay even though total > maxSizeBytes
            assertFalse(activeFiles[0].exists())
            assertFalse(activeFiles[1].exists())
            assertTrue(activeFiles.drop(2).all { it.exists() })
            assertTrue(cache.totalSizeBytes() > 1_000L)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun cleansStaleOrphanedTempFilesButPreservesFreshOnes() {
        val dir = Files.createTempDirectory("cache-tmp-cleanup").toFile()
        try {
            val now = 1_000_000L
            val cache = AudioCacheManager(dir, clockMs = { now })
            val docDir = cache.docDir(1L, create = true)
            val staleTmp = File(docDir, "0_edge.old.tmp").apply {
                writeBytes(ByteArray(100))
                setLastModified(now - AudioCacheManager.ORPHAN_TEMP_MAX_AGE_MS - 1_000L)
            }
            val freshTmp = File(docDir, "0_edge.new.tmp").apply {
                writeBytes(ByteArray(100))
                setLastModified(now - 5_000L)
            }

            cache.evictIfNeeded()
            assertFalse(staleTmp.exists())
            assertTrue(freshTmp.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun removesLegacyEightCharStaleVariants() {
        val dir = Files.createTempDirectory("cache-legacy-prune").toFile()
        try {
            val cache = AudioCacheManager(dir)
            val voice = "ru-RU-SvetlanaNeural"
            val docDir = cache.docDir(7L, create = true)
            val legacyFile = File(docDir, "0_edge_${cache.legacyShortHash(voice)}_oldhash.mp3").apply {
                writeBytes(ByteArray(128))
            }
            val legacy3Part = File(docDir, "0_edge_${cache.legacyShortHash(voice)}.mp3").apply {
                writeBytes(ByteArray(128))
            }
            val keepFile = cache.targetFile(7L, 0, TtsEngineChoice.EDGE, voice, "new text", "mp3").apply {
                writeBytes(ByteArray(128))
            }

            cache.removeStaleVariants(7L, 0, TtsEngineChoice.EDGE, voice, keepFile)
            assertFalse(legacyFile.exists())
            assertFalse(legacy3Part.exists())
            assertTrue(keepFile.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun validatesWavHeadersAndInvalidatesCorruptFiles() {
        val dir = Files.createTempDirectory("cache-wav-valid").toFile()
        try {
            val cache = AudioCacheManager(dir)
            val docDir = cache.docDir(5L, create = true)
            val validWav = File(docDir, "0_supertonic_a_b.wav")
            WavWriter.writePcm16MonoWav(FloatArray(200) { 0.1f }, 22050, validWav)
            val corruptWav = File(docDir, "1_supertonic_a_b.wav").apply {
                writeBytes(ByteArray(200) { 0x42 })
            }

            assertTrue(cache.isValidAudioFile(validWav))
            assertFalse(cache.isValidAudioFile(corruptWav))
            assertTrue(cache.invalidateFile(corruptWav))
            assertFalse(corruptWav.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun concurrentEvictionAndWritesDoNotThrow() {
        val dir = Files.createTempDirectory("cache-concurrent-evict").toFile()
        val pool = Executors.newFixedThreadPool(4)
        try {
            val cache = AudioCacheManager(dir, maxSizeBytes = 2_000L)
            val latch = CountDownLatch(1)
            val errors = java.util.Collections.synchronizedList(mutableListOf<Throwable>())
            val tasks = (0 until 4).map { t ->
                pool.submit {
                    try {
                        latch.await()
                        repeat(30) { i ->
                            val f = cache.targetFile(t.toLong(), i, TtsEngineChoice.EDGE, "v$t", "text-$i", "mp3")
                            f.parentFile?.mkdirs()
                            f.writeBytes(ByteArray(200) { t.toByte() })
                            cache.evictIfNeeded(protectedDocId = t.toLong())
                        }
                    } catch (e: Throwable) {
                        errors.add(e)
                    }
                }
            }
            latch.countDown()
            tasks.forEach { it.get(15, TimeUnit.SECONDS) }
            assertTrue("Unexpected concurrency errors: $errors", errors.isEmpty())
        } finally {
            pool.shutdownNow()
            dir.deleteRecursively()
        }
    }
}
