package com.voxareader.app.data.prefs

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SecureApiKeyStoreAndroidTest {

    private lateinit var testDir: File
    private lateinit var cipher: AndroidKeyStoreCipher
    private lateinit var store: SecureApiKeyStore

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        testDir = File(context.noBackupFilesDir, "secure_key_store_android_test").apply {
            deleteRecursively()
            mkdirs()
        }
        cipher = AndroidKeyStoreCipher(TEST_KEY_ALIAS)
        cipher.deleteKey()
        store = SecureApiKeyStore(storageDir = testDir, keyCipher = cipher)
    }

    @After
    fun tearDown() {
        cipher.deleteKey()
        testDir.deleteRecursively()
    }

    @Test
    fun writeAndRead_encryptsWithAndroidKeyStoreWithoutPlaintextOnDisk() {
        val sampleKey = "AIzaSyTestInstrumentationSampleKey_123456"

        store.write(sampleKey, allowPlaintextFallback = false)

        val result = store.readResult()
        assertEquals(ApiKeyReadResult.Success(sampleKey, isEncrypted = true), result)

        val keyFile = File(testDir, "voxa_google_api_key.bin")
        assertTrue(keyFile.exists())
        val rawBytes = keyFile.readBytes()
        assertTrue(rawBytes.isNotEmpty())
        assertEquals(0x01.toByte(), rawBytes[0])
        assertFalse(
            "Raw encrypted file must not contain plaintext API key bytes",
            containsSubarray(rawBytes, sampleKey.toByteArray(Charsets.UTF_8)),
        )

        store.clear()
        assertEquals(ApiKeyReadResult.Empty, store.readResult())
        assertFalse(keyFile.exists())
    }

    private fun containsSubarray(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty() || needle.size > haystack.size) return false
        for (i in 0..(haystack.size - needle.size)) {
            var matched = true
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) {
                    matched = false
                    break
                }
            }
            if (matched) return true
        }
        return false
    }

    companion object {
        private const val TEST_KEY_ALIAS = "voxareader_android_test_key_v1"
    }
}
