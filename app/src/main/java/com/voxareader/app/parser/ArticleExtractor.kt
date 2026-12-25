package com.voxareader.app.parser

import com.voxareader.app.data.db.SourceType
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

data class ArticleExtractionResult(
    val document: ParsedDocument?,
    val needsWebView: Boolean,
    val reason: String? = null,
)

object ArticleExtractor {

    private const val MIN_MEANINGFUL_CHARS = 300

    private val REMOVE_SELECTORS = listOf(
        "script", "style", "noscript", "iframe", "svg", "canvas", "form", "button",
        "nav", "footer", "aside", "dialog", "menu", "template",
        "[role=navigation]", "[role=banner]", "[role=complementary]", "[role=dialog]",
        "[aria-hidden=true]",
        ".comments", "#comments", ".comment-list", ".sidebar", ".share", ".share-buttons",
        ".social-share", ".advertisement", ".ads", ".ad-banner", ".cookie-banner",
        ".newsletter", ".popup", ".modal", ".related-posts", ".recommended",
        ".breadcrumb", ".breadcrumbs", ".pagination", ".tags",
    )

    private val CHALLENGE_MARKERS = listOf(
        "just a moment",
        "checking your browser",
        "enable javascript and cookies",
        "cf-browser-verification",
        "ddos-guard",
        "attention required! | cloudflare",
        "please verify you are a human",
        "включите javascript",
    )

    fun extractFromHtml(html: String, url: String?, fallbackTitle: String? = null): ArticleExtractionResult {
        val lowerSample = html.take(6000).lowercase()
        val hasChallenge = CHALLENGE_MARKERS.any { it in lowerSample } && html.length < 40_000

        val doc = Jsoup.parse(html, url.orEmpty())
        val rawTitle = extractTitle(doc, fallbackTitle)
        val author = extractAuthor(doc)

        // Remove obvious boilerplate elements
        doc.select(REMOVE_SELECTORS.joinToString(",")).remove()

        // Try removing <header> only if it does not hold the sole article content
        val mainCandidate = findBestContainer(doc)
        val extractedParagraphs = extractBlocks(mainCandidate)

        val totalChars = extractedParagraphs.sumOf { it.first.length }
        if (hasChallenge || totalChars < MIN_MEANINGFUL_CHARS) {
            val fallbackDoc = if (extractedParagraphs.isNotEmpty() && !hasChallenge) {
                buildParsedDocument(rawTitle, author, url, extractedParagraphs)
            } else {
                null
            }
            return ArticleExtractionResult(
                document = fallbackDoc,
                needsWebView = true,
                reason = if (hasChallenge) {
                    "Страница защищена проверкой браузера — откройте её во встроенном WebView"
                } else {
                    "Мало текста (возможно, нужен JavaScript или авторизация)"
                },
            )
        }

        return ArticleExtractionResult(
            document = buildParsedDocument(rawTitle, author, url, extractedParagraphs),
            needsWebView = false,
        )
    }

    fun extractFromPlainText(
        rawText: String,
        title: String? = null,
        sourceUrl: String? = null,
        sourceType: String = SourceType.TEXT,
    ): ParsedDocument {
        val lines = rawText
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .split(Regex("\n+"))
            .map { normalizeWhitespace(it) }
            .filter { it.isNotEmpty() }

        val finalTitle = title?.trim()?.takeIf { it.isNotEmpty() }
            ?: lines.firstOrNull()?.take(80)
            ?: "Сохранённый текст"

        val paragraphs = lines.mapIndexed { idx, text ->
            ParsedParagraph(
                paragraphIndex = idx,
                chapterIndex = 0,
                text = text,
                isHeading = idx == 0 && text.length <= 120 && lines.size > 1,
            )
        }.ifEmpty {
            listOf(ParsedParagraph(0, 0, finalTitle, isHeading = true))
        }

        val sampleText = paragraphs.take(15).joinToString(" ") { it.text }
        return ParsedDocument(
            title = finalTitle,
            author = "",
            sourceType = sourceType,
            sourceUrl = sourceUrl,
            language = LanguageDetector.detect(sampleText),
            chapters = listOf(
                ParsedChapter(
                    chapterIndex = 0,
                    title = finalTitle,
                    startParagraphIndex = 0,
                    endParagraphIndex = paragraphs.lastIndex,
                ),
            ),
            paragraphs = paragraphs,
        )
    }

    private fun extractTitle(doc: Document, fallbackTitle: String?): String {
        val ogTitle = doc.selectFirst("meta[property=og:title]")?.attr("content")?.trim()
        val h1 = doc.selectFirst("article h1, main h1, h1")?.text()?.trim()
        val docTitle = doc.title().trim()
        return listOfNotNull(h1, ogTitle, fallbackTitle?.trim(), docTitle)
            .firstOrNull { it.isNotBlank() }
            ?.let { normalizeWhitespace(it) }
            ?: "Статья без названия"
    }

    private fun extractAuthor(doc: Document): String {
        val meta = doc.selectFirst("meta[name=author]")?.attr("content")
            ?: doc.selectFirst("meta[property=article:author]")?.attr("content")
            ?: doc.selectFirst("[rel=author], .author, .tm-user-info__username")?.text()
        return normalizeWhitespace(meta.orEmpty()).take(100)
    }

    private fun findBestContainer(doc: Document): Element {
        val explicit = doc.select(
            "article, main, [role=main], .article-body, .article__body, .post-content, .entry-content, .tm-article-body"
        )
        val bestExplicit = explicit.maxByOrNull { scoreElement(it) }
        if (bestExplicit != null && scoreElement(bestExplicit) >= 250) {
            return bestExplicit
        }

        val candidates = doc.select("body section, body div")
        val bestDiv = candidates
            .filter { it.select("p").isNotEmpty() }
            .maxByOrNull { scoreElement(it) }

        return bestDiv?.takeIf { scoreElement(it) >= 250 } ?: (doc.body() ?: doc)
    }

    private fun scoreElement(element: Element): Int {
        val pTextLen = element.select("p").sumOf { normalizeWhitespace(it.text()).length }
        val linkTextLen = element.select("a").sumOf { normalizeWhitespace(it.text()).length }
        val linkDensity = if (pTextLen > 0) linkTextLen.toDouble() / (pTextLen + 1) else 1.0
        if (linkDensity > 0.65) return 0
        val headingBonus = element.select("h1, h2, h3").size * 40
        val penalty = if (element.select("p").size < 2 && pTextLen < 400) 150 else 0
        return (pTextLen * (1.0 - linkDensity * 0.5)).toInt() + headingBonus - penalty
    }

    private fun extractBlocks(container: Element): List<Pair<String, Boolean>> {
        val result = mutableListOf<Pair<String, Boolean>>()
        val seen = HashSet<String>()
        val elements = container.select("h1, h2, h3, h4, p, li, blockquote, pre")
        for (el in elements) {
            if (el.tagName() == "p" && el.parents().any { it.tagName() == "blockquote" || it.tagName() == "li" }) {
                continue
            }
            if (el.tagName() == "li" && el.select("p").isNotEmpty()) {
                val inner = el.select("p").joinToString(" ") { normalizeWhitespace(it.text()) }
                val clean = normalizeWhitespace(inner)
                if (clean.length >= 12 && seen.add(clean)) {
                    result.add(clean to false)
                }
                continue
            }
            val isHeading = el.tagName() in setOf("h1", "h2", "h3", "h4")
            val text = normalizeWhitespace(el.text())
            val minLen = if (isHeading) 2 else 15
            if (text.length < minLen) continue
            if (text.startsWith("©") && text.length < 120) continue
            if (seen.add(text)) {
                result.add(text to isHeading)
            }
        }
        return result
    }

    private fun buildParsedDocument(
        title: String,
        author: String,
        url: String?,
        blocks: List<Pair<String, Boolean>>,
    ): ParsedDocument {
        val paragraphs = blocks.mapIndexed { idx, (text, isHeading) ->
            ParsedParagraph(
                paragraphIndex = idx,
                chapterIndex = 0,
                text = text,
                isHeading = isHeading,
            )
        }
        val sampleText = paragraphs.take(15).joinToString(" ") { it.text }
        return ParsedDocument(
            title = title,
            author = author,
            sourceType = SourceType.ARTICLE,
            sourceUrl = url,
            language = LanguageDetector.detect(sampleText),
            chapters = listOf(
                ParsedChapter(
                    chapterIndex = 0,
                    title = title,
                    startParagraphIndex = 0,
                    endParagraphIndex = paragraphs.lastIndex,
                ),
            ),
            paragraphs = paragraphs,
        )
    }

    internal fun normalizeWhitespace(input: String): String {
        return input
            .replace('\u00A0', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
