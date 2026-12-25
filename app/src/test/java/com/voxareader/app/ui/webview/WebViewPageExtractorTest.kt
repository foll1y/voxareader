package com.voxareader.app.ui.webview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewPageExtractorTest {

    @Test
    fun neverReturnsRawHtmlWhenReadabilityFindsNoArticle() {
        val html = """
            <html>
              <head><style>.box { color: red; }</style></head>
              <body>
                <script>window.__DATA__ = { secret: 1 };</script>
                <div class="empty"></div>
              </body>
            </html>
        """.trimIndent()

        val result = WebViewPageExtractor.extractDocument(
            html = html,
            innerText = "",
            url = "https://example.com/blocked",
            fallbackTitle = "Blocked",
        )

        assertNull(result)
    }

    @Test
    fun usesRenderedInnerTextFallbackWithoutHtmlTags() {
        val html = "<html><head><style>body{margin:0}</style></head><body><script>var x=1;</script><div id='app'></div></body></html>"
        val innerText = "Это короткий, но осмысленный текст статьи, который отрисовался через JavaScript на странице."

        val doc = WebViewPageExtractor.extractDocument(
            html = html,
            innerText = innerText,
            url = "https://example.com/spa",
            fallbackTitle = "SPA Article",
        )

        assertNotNull(doc)
        val joined = doc!!.paragraphs.joinToString("\n") { it.text }
        assertTrue(joined.contains("осмысленный текст статьи"))
        assertFalse(joined.contains("<div"))
        assertFalse(joined.contains("<script"))
        assertFalse(joined.contains("margin:0"))
        assertEquals("SPA Article", doc.title)
    }

    @Test
    fun decodesJsonEncodedPayloadFromEvaluateJavascript() {
        val jsResult = "\"{\\\"html\\\":\\\"<html><body><p>Hi</p></body></html>\\\",\\\"text\\\":\\\"Hello world\\\"}\""
        val payload = WebViewPageExtractor.decodePayload(jsResult)

        assertEquals("<html><body><p>Hi</p></body></html>", payload.html)
        assertEquals("Hello world", payload.text)
    }
}
