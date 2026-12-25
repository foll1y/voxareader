package com.voxareader.app.ui.webview

import com.voxareader.app.data.db.SourceType
import com.voxareader.app.parser.ArticleExtractor
import com.voxareader.app.parser.ParsedDocument
import com.voxareader.app.util.InputSizeLimits
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jsoup.Jsoup

@Serializable
data class WebViewPagePayload(
    val html: String = "",
    val text: String = "",
)

object WebViewPageExtractor {

    const val EXTRACT_PAGE_JS: String =
        "(function(){var maxHtml=${InputSizeLimits.WEBVIEW_MAX_HTML_CHARS};" +
            "var maxText=${InputSizeLimits.WEBVIEW_MAX_TEXT_CHARS};" +
            "var h=document.documentElement?document.documentElement.outerHTML:'';" +
            "var t=document.body?(document.body.innerText||''):'';" +
            "if(h.length>maxHtml){h=h.slice(0,maxHtml);}" +
            "if(t.length>maxText){t=t.slice(0,maxText);}" +
            "return JSON.stringify({html:h,text:t});})()"

    const val EXTRACT_SELECTION_JS: String =
        "(function(){var maxText=${InputSizeLimits.WEBVIEW_MAX_TEXT_CHARS};" +
            "var s=window.getSelection?window.getSelection().toString():'';" +
            "if(s.length>maxText){s=s.slice(0,maxText);}" +
            "return s;})()"

    private const val MIN_INNER_TEXT_CHARS = 40
    private const val MIN_FALLBACK_TEXT_CHARS = 20

    private val json = Json { ignoreUnknownKeys = true }

    fun decodeSelection(
        rawJsResult: String?,
        maxChars: Int = InputSizeLimits.WEBVIEW_MAX_TEXT_CHARS,
    ): String {
        if (rawJsResult.isNullOrBlank() || rawJsResult == "null") return ""
        val decoded = try {
            json.decodeFromString<String>(rawJsResult)
        } catch (_: Exception) {
            rawJsResult.trim('"')
        }
        return decoded.take(maxChars)
    }

    fun decodePayload(
        rawJsResult: String?,
        maxHtmlChars: Int = InputSizeLimits.WEBVIEW_MAX_HTML_CHARS,
        maxTextChars: Int = InputSizeLimits.WEBVIEW_MAX_TEXT_CHARS,
    ): WebViewPagePayload {
        if (rawJsResult.isNullOrBlank() || rawJsResult == "null") {
            return WebViewPagePayload()
        }
        val unwrapped = try {
            json.decodeFromString<String>(rawJsResult)
        } catch (_: Exception) {
            rawJsResult.trim('"')
        }
        if (unwrapped.isBlank()) return WebViewPagePayload()
        val payload = try {
            json.decodeFromString<WebViewPagePayload>(unwrapped)
        } catch (_: Exception) {
            // Backward-safe fallback: never treat raw markup as plain text automatically
            WebViewPagePayload(html = unwrapped, text = "")
        }
        return WebViewPagePayload(
            html = payload.html.take(maxHtmlChars),
            text = payload.text.take(maxTextChars),
        )
    }

    /**
     * Extracts readable article content from WebView page HTML + rendered `innerText`.
     * Never falls back to passing raw HTML markup into [ArticleExtractor.extractFromPlainText].
     */
    fun extractDocument(
        html: String,
        innerText: String,
        url: String?,
        fallbackTitle: String?,
        maxHtmlChars: Int = InputSizeLimits.WEBVIEW_MAX_HTML_CHARS,
        maxTextChars: Int = InputSizeLimits.WEBVIEW_MAX_TEXT_CHARS,
    ): ParsedDocument? {
        val boundedHtml = html.take(maxHtmlChars)
        val boundedText = innerText.take(maxTextChars)
        val trimmedTitle = fallbackTitle?.takeIf { it.isNotBlank() }
        if (boundedHtml.isNotBlank()) {
            ArticleExtractor.extractFromHtml(
                html = boundedHtml,
                url = url,
                fallbackTitle = trimmedTitle,
            ).document?.let { return it }
        }

        val cleanText = boundedText.trim()
            .takeIf { it.length >= MIN_INNER_TEXT_CHARS }
            ?: stripHtmlToText(boundedHtml)

        if (cleanText.length < MIN_FALLBACK_TEXT_CHARS) {
            return null
        }

        return ArticleExtractor.extractFromPlainText(
            rawText = cleanText,
            title = trimmedTitle,
            sourceUrl = url,
            sourceType = SourceType.ARTICLE,
        )
    }

    private fun stripHtmlToText(html: String): String {
        if (html.isBlank()) return ""
        val doc = Jsoup.parse(html)
        doc.select("script, style, noscript, svg, template, iframe").remove()
        return doc.body()?.text()?.trim().orEmpty()
    }
}
