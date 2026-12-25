package com.voxareader.app.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashLogManagerTest {

    @Test
    fun redactsApiKeysAndAuthHeadersFromCrashReports() {
        val raw = """
            java.io.IOException: request failed
            URL: https://texttospeech.googleapis.com/v1/text:synthesize?key=my-secret-param&alt=json
            X-Goog-Api-Key: secret-header-val
            Authorization: Bearer super-secret-token
            Cookie: sessionid=abc123; muid=xyz
            KeyValue: AIzaSyDUMMYKEYVALUE0123456789ABCDEF
        """.trimIndent()

        val clean = CrashLogManager.sanitizeReport(raw)
        assertFalse(clean.contains("my-secret-param"))
        assertFalse(clean.contains("secret-header-val"))
        assertFalse(clean.contains("super-secret-token"))
        assertFalse(clean.contains("sessionid=abc123"))
        assertFalse(clean.contains("AIzaSyDUMMYKEYVALUE0123456789ABCDEF"))
        assertTrue(clean.contains("[REDACTED]"))
        assertTrue(clean.contains("[REDACTED_API_KEY]"))
    }
}
