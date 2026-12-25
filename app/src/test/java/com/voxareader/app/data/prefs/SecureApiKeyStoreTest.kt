package com.voxareader.app.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files

class SecureApiKeyStoreTest {

    @Test
    fun writesReadsOverwritesAndClearsApiKey() {
        val dir = Files.createTempDirectory("secure-api-key-test").toFile()
        try {
            val store = SecureApiKeyStore(dir, enableKeystore = false)
            assertEquals("", store.read())

            store.write("  AIzaSyTestKey123  ")
            assertEquals("AIzaSyTestKey123", store.read())

            store.write("AIzaSyUpdated456")
            assertEquals("AIzaSyUpdated456", store.read())

            store.clear()
            assertEquals("", store.read())

            store.write("AIzaSyAgain")
            store.write("   ")
            assertEquals("", store.read())
        } finally {
            dir.deleteRecursively()
        }
    }
}
