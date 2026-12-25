package com.voxareader.app.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class GoogleCloudTtsEngineTest {

    @Test
    fun sendsApiKeyInHeaderInsteadOfQueryParameter() {
        val engine = GoogleCloudTtsEngine(apiKeyProvider = { "secret-123" })
        val request = engine.buildSynthesizeRequest("secret-123", "{}")

        assertEquals(GoogleCloudTtsEngine.SYNTHESIZE_ENDPOINT, request.url.toString())
        assertFalse(request.url.toString().contains("key="))
        assertNull(request.url.queryParameter("key"))
        assertEquals("secret-123", request.header("X-Goog-Api-Key"))
    }
}
