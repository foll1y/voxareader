package com.voxareader.app.ui.webview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewSecurityPolicyTest {

    @Test
    fun allowsOnlyHttpAndHttpsWithHost() {
        assertTrue(WebViewSecurityPolicy.isAllowedNavigationUrl("https://habr.com/ru/articles/"))
        assertTrue(WebViewSecurityPolicy.isAllowedNavigationUrl("http://example.com/a?b=1"))
        assertTrue(WebViewSecurityPolicy.isAllowedNavigationUrl("HTTPS://EXAMPLE.COM"))
    }

    @Test
    fun blocksUnsafeAndExternalSchemes() {
        val blocked = listOf(
            "file:///etc/passwd",
            "content://com.android.providers/secret",
            "javascript:alert(1)",
            "data:text/html,<script>alert(1)</script>",
            "blob:https://example.com/123",
            "intent://scan/#Intent;scheme=zxing;end",
            "tel:+1234567890",
            "mailto:user@example.com",
            "about:blank",
            "",
            "   ",
            "https://",
            "not a url",
            null,
        )
        for (url in blocked) {
            assertFalse("Expected blocked URL: $url", WebViewSecurityPolicy.isAllowedNavigationUrl(url))
        }
    }

    @Test
    fun stripsEmbeddedCredentialsAndExtractsHost() {
        assertEquals(
            "https://example.com/path?a=1#frag",
            WebViewSecurityPolicy.sanitizeUrlForDisplay("https://user:secret@example.com/path?a=1#frag"),
        )
        assertEquals("example.com", WebViewSecurityPolicy.extractHost("https://EXAMPLE.COM:8443/post"))
        assertNull(WebViewSecurityPolicy.extractHost("javascript:void(0)"))
    }
}
