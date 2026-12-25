package com.voxareader.app.tts

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files

class SupertonicArchiveExtractorTest {

    @Test
    fun extractsRequiredFilesStrippingTopDirectory() {
        val tarBz2 = buildTarBz2(
            SupertonicModelManager.REQUIRED_FILES.associate {
                "sherpa-onnx-supertonic-3-tts-int8-2026-05-11/$it" to "payload-$it"
            },
        )
        val target = Files.createTempDirectory("supertonic-test").toFile()
        try {
            val count = SupertonicModelManager.extractTarBz2(ByteArrayInputStream(tarBz2), target)
            assertEquals(SupertonicModelManager.REQUIRED_FILES.size, count)
            val manager = SupertonicModelManager(target)
            assertTrue(manager.isModelReady())
        } finally {
            target.deleteRecursively()
        }
    }

    @Test(expected = SecurityException::class)
    fun rejectsZipSlipPathTraversal() {
        val evil = buildTarBz2(
            mapOf("top/../../evil.txt" to "boom"),
        )
        val target = Files.createTempDirectory("supertonic-evil").toFile()
        try {
            SupertonicModelManager.extractTarBz2(ByteArrayInputStream(evil), target)
        } finally {
            target.deleteRecursively()
        }
    }

    private fun buildTarBz2(entries: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        BZip2CompressorOutputStream(out).use { bzOut ->
            TarArchiveOutputStream(bzOut).use { tarOut ->
                tarOut.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                for ((name, content) in entries) {
                    val bytes = content.toByteArray(Charsets.UTF_8)
                    val entry = TarArchiveEntry(name).apply { size = bytes.size.toLong() }
                    tarOut.putArchiveEntry(entry)
                    tarOut.write(bytes)
                    tarOut.closeArchiveEntry()
                }
            }
        }
        return out.toByteArray()
    }

    @Test
    fun verifiesSha256DigestAccurately() {
        val file = java.io.File.createTempFile("supertonic-sha-", ".bin")
        try {
            file.writeBytes("voxareader-sha256-test".toByteArray(Charsets.UTF_8))
            val expected = SupertonicModelManager.sha256Hex(file.inputStream())
            assertTrue(SupertonicModelManager.verifySha256(file, expected.uppercase()))
            assertTrue(!SupertonicModelManager.verifySha256(file, "0".repeat(64)))
            assertEquals(64, expected.length)
        } finally {
            file.delete()
        }
    }
}
