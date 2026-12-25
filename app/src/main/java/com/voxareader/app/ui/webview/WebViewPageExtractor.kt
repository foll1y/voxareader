package com.voxareader.app.ui.webview

import com.voxareader.app.data.db.SourceType
import com.voxareader.app.parser.ArticleExtractor
import com.voxareader.app.parser.ParsedDocument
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
        "(function(){return JSON.stringify({" +
            "html: document.documentElement ? document.documentElement.outerHTML : ''," +
            "text: document.body ? (document.body.innerText || '') : ''" +
            "});})()"

    private const val MIN_INNER_TEXT_CHARS = 40
    private const val MIN_FALLBACK_TEXT_CHARS = 20

    private val json = Json { ignoreUnknownKeys = true }

    fun decodePayload(rawJsResult: String?): WebViewPagePayload {
        if (rawJsResult.isNullOrBlank() || rawJsResult == "null") {
            return WebViewPagePayload()
        }
        val unwrapped = runCatching { json.decodeFromString<String>(rawJsResult) }
            .getOrDefault(rawJsResult.trim('"'))
        if (unwrapped.isBlank()) return WebViewPagePayload()
        return runCatching { json.decodeFromString<WebViewPagePayload>(unwrapped) }
            .getOrElse {
                // Backward-safe fallback: never treat raw markup as plain text automatically
                WebViewPagePayload(html = unwrapped, text = "")
            }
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
    ): ParsedDocument? {
        val trimmedTitle = fallbackTitle?.takeIf { it.isNotBlank() }
        if (html.isNotBlank()) {
            ArticleExtractor.extractFromHtml(
                html = html,
                url = url,
                fallbackTitle = trimmedTitle,
            ).document?.let { return it }
        }

        val cleanText = innerText.trim()
            .takeIf { it.length >= MIN_INNER_TEXT_CHARS }
            ?: stripHtmlToText(html)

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
