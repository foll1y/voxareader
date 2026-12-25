package com.voxareader.app.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.InvalidKeyException
import java.security.KeyStoreException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SecureApiKeyStoreTest {

    private class JvmAesGcmKeyCipher : KeyCipher {
        private var key: SecretKey = generateKey()

        override fun encrypt(plainBytes: ByteArray): EncryptedPayload {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            return EncryptedPayload(iv = cipher.iv, cipherText = cipher.doFinal(plainBytes))
        }

        override fun decrypt(iv: ByteArray, cipherText: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            return cipher.doFinal(cipherText)
        }

        override fun deleteKey() {
            key = generateKey()
        }

        private fun generateKey(): SecretKey {
            val gen = KeyGenerator.getInstance("AES")
            gen.init(256)
            return gen.generateKey()
        }
    }

    private class FailingKeyCipher : KeyCipher {
        override fun encrypt(plainBytes: ByteArray): EncryptedPayload = throw KeyStoreException("TEE unavailable")
        override fun decrypt(iv: ByteArray, cipherText: ByteArray): ByteArray = throw KeyStoreException("TEE unavailable")
        override fun deleteKey() = Unit
    }

    private class InvalidatedOnceKeyCipher(
        private val delegate: KeyCipher,
    ) : KeyCipher {
        private var invalidated = true
        var deleteCount = 0

        override fun encrypt(plainBytes: ByteArray): EncryptedPayload {
            if (invalidated) {
                invalidated = false
                throw InvalidKeyException("Key permanently invalidated")
            }
            return delegate.encrypt(plainBytes)
        }

        override fun decrypt(iv: ByteArray, cipherText: ByteArray): ByteArray = delegate.decrypt(iv, cipherText)

        override fun deleteKey() {
            deleteCount++
            delegate.deleteKey()
        }
    }

    @Test
    fun writesReadsOverwritesAndClearsEncryptedApiKey() {
        val dir = Files.createTempDirectory("secure-api-key-enc").toFile()
        try {
            val store = SecureApiKeyStore(dir, keyCipher = JvmAesGcmKeyCipher())
            assertEquals(ApiKeyReadResult.Empty, store.readResult())

            store.write("  AIzaSyTestKey1234567890  ")
            val rawBytes = File(dir, "voxa_google_api_key.bin").readBytes()
            assertFalse(rawBytes.toString(Charsets.UTF_8).contains("AIzaSyTestKey1234567890"))
            assertEquals(ApiKeyReadResult.Success("AIzaSyTestKey1234567890", isEncrypted = true), store.readResult())
            assertEquals("AIzaSyTestKey1234567890", store.read())

            store.write("AIzaSyUpdated4567890123")
            assertEquals("AIzaSyUpdated4567890123", store.read())

            store.clear()
            assertEquals("", store.read())

            store.write("AIzaSyAgain1234567890")
            store.write("   ")
            assertEquals("", store.read())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun refusesSilentPlaintextFallbackAndPreservesExistingEncryptedKey() {
        val dir = Files.createTempDirectory("secure-api-key-nofallback").toFile()
        try {
            val working = SecureApiKeyStore(dir, keyCipher = JvmAesGcmKeyCipher())
            working.write("AIzaSyOriginalEncrypted123")
            val originalBytes = File(dir, "voxa_google_api_key.bin").readBytes()

            val broken = SecureApiKeyStore(dir, keyCipher = FailingKeyCipher())
            try {
                broken.write("AIzaSyNewSecret999", allowPlaintextFallback = false)
                fail("Expected KeystoreUnavailableException")
            } catch (_: KeystoreUnavailableException) {
                // expected
            }

            // Existing encrypted file must remain untouched
            assertTrue(File(dir, "voxa_google_api_key.bin").readBytes().contentEquals(originalBytes))
            val readErr = broken.readResult()
            assertTrue(readErr is ApiKeyReadResult.Error && readErr.hasEncryptedData)
            assertTrue(working.hasEncryptedFile())
            assertEquals("AIzaSyOriginalEncrypted123", working.read())

            // Explicit consent allows plaintext fallback in noBackupFilesDir
            broken.write("AIzaSyConsentPlain123", allowPlaintextFallback = true)
            assertEquals(ApiKeyReadResult.Success("AIzaSyConsentPlain123", isEncrypted = false), broken.readResult())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun recoversOnceFromInvalidatedKeyAndMigratesLegacyPlaintext() {
        val dir = Files.createTempDirectory("secure-api-key-recover").toFile()
        try {
            val realCipher = JvmAesGcmKeyCipher()
            val invalidated = InvalidatedOnceKeyCipher(realCipher)
            val store = SecureApiKeyStore(dir, keyCipher = invalidated)

            store.write("AIzaSyRecovered123456")
            assertEquals(1, invalidated.deleteCount)
            assertEquals(ApiKeyReadResult.Success("AIzaSyRecovered123456", isEncrypted = true), store.readResult())

            // Simulate legacy plaintext format then migrate to encrypted
            val plainStore = SecureApiKeyStore(dir, keyCipher = null)
            plainStore.write("AIzaSyLegacyPlain123", allowPlaintextFallback = true)
            assertEquals(ApiKeyReadResult.Success("AIzaSyLegacyPlain123", isEncrypted = false), store.readResult())

            assertTrue(store.migratePlaintextToEncrypted())
            assertEquals(ApiKeyReadResult.Success("AIzaSyLegacyPlain123", isEncrypted = true), store.readResult())
            assertFalse(File(dir, "voxa_google_api_key.bin").readBytes().toString(Charsets.UTF_8).contains("AIzaSyLegacyPlain123"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
