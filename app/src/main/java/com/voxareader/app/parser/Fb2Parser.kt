package com.voxareader.app.parser

import com.voxareader.app.data.db.SourceType
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.StringReader
import java.nio.charset.Charset
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

object Fb2Parser {

    private val ENCODING_REGEX = Regex("encoding\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)

    fun parse(inputStream: InputStream, fallbackTitle: String = "Книга FB2"): ParsedDocument {
        val rawBytes = inputStream.readBytes()
        val xmlBytes = unwrapIfZip(rawBytes)
        val xmlText = decodeXmlBytes(xmlBytes)
        val cleanedXml = stripBinaryBlocks(xmlText)

        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", false)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        }
        val builder = factory.newDocumentBuilder()
        val doc = builder.parse(InputSource(StringReader(cleanedXml)))
        val root = doc.documentElement

        val title = findNestedText(root, listOf("description", "title-info", "book-title"))
            ?.takeIf { it.isNotBlank() } ?: fallbackTitle

        val author = extractAuthor(root)
        val paragraphs = mutableListOf<ParsedParagraph>()
        val chapters = mutableListOf<ParsedChapter>()

        val bodyNodes = root.childElements("body")
        val primaryBody = bodyNodes.firstOrNull { it.getAttribute("name").isNullOrBlank() }
            ?: bodyNodes.firstOrNull()

        if (primaryBody != null) {
            val sections = primaryBody.childElements("section")
            if (sections.isNotEmpty()) {
                for (section in sections) {
                    parseSection(section, chapters, paragraphs, fallbackTitle)
                }
            } else {
                val startIdx = paragraphs.size
                extractFlowNodes(primaryBody, chapterIndex = 0, paragraphs = paragraphs)
                if (paragraphs.size > startIdx) {
                    chapters.add(ParsedChapter(0, title, startIdx, paragraphs.lastIndex))
                }
            }
        }

        if (paragraphs.isEmpty()) {
            paragraphs.add(ParsedParagraph(0, 0, title, isHeading = true))
            chapters.add(ParsedChapter(0, title, 0, 0))
        } else if (chapters.isEmpty()) {
            chapters.add(ParsedChapter(0, title, 0, paragraphs.lastIndex))
        }

        val sample = paragraphs.take(20).joinToString(" ") { it.text }
        return ParsedDocument(
            title = title,
            author = author,
            sourceType = SourceType.BOOK_FB2,
            sourceUrl = null,
            language = LanguageDetector.detect(sample),
            chapters = chapters,
            paragraphs = paragraphs,
        )
    }

    private fun parseSection(
        section: Element,
        chapters: MutableList<ParsedChapter>,
        paragraphs: MutableList<ParsedParagraph>,
        fallbackTitle: String,
    ) {
        val nestedSections = section.childElements("section")
        val titleEl = section.childElements("title").firstOrNull()
        val chapterTitle = titleEl?.let { normalize(it.textContent) }
            ?.takeIf { it.isNotBlank() }
            ?: "$fallbackTitle — Глава ${chapters.size + 1}"

        if (nestedSections.isEmpty()) {
            val chapterIdx = chapters.size
            val startIdx = paragraphs.size
            extractFlowNodes(section, chapterIdx, paragraphs)
            if (paragraphs.size > startIdx) {
                chapters.add(ParsedChapter(chapterIdx, chapterTitle, startIdx, paragraphs.lastIndex))
            }
        } else {
            val chapterIdx = chapters.size
            val introStart = paragraphs.size
            // Emit section's own title/epigraph/intro paragraphs before descending
            for (child in section.childElements()) {
                if (child.tagName.equals("section", ignoreCase = true)) {
                    break
                }
                emitNode(child, chapterIdx, paragraphs)
            }
            if (paragraphs.size > introStart) {
                chapters.add(ParsedChapter(chapterIdx, chapterTitle, introStart, paragraphs.lastIndex))
            }
            for (nested in nestedSections) {
                parseSection(nested, chapters, paragraphs, fallbackTitle)
            }
        }
    }

    private fun extractFlowNodes(
        parent: Element,
        chapterIndex: Int,
        paragraphs: MutableList<ParsedParagraph>,
    ) {
        for (child in parent.childElements()) {
            emitNode(child, chapterIndex, paragraphs)
        }
    }

    private fun emitNode(
        el: Element,
        chapterIndex: Int,
        paragraphs: MutableList<ParsedParagraph>,
    ) {
        when (el.tagName.lowercase()) {
            "title" -> {
                val text = normalize(el.textContent)
                if (text.isNotEmpty()) {
                    paragraphs.add(ParsedParagraph(paragraphs.size, chapterIndex, text, isHeading = true))
                }
            }
            "subtitle" -> {
                val text = normalize(el.textContent)
                if (text.isNotEmpty()) {
                    paragraphs.add(ParsedParagraph(paragraphs.size, chapterIndex, text, isHeading = true))
                }
            }
            "p", "text-author", "v" -> {
                val text = normalize(el.textContent)
                if (text.isNotEmpty()) {
                    paragraphs.add(ParsedParagraph(paragraphs.size, chapterIndex, text, isHeading = false))
                }
            }
            "epigraph", "poem", "stanza", "cite" -> {
                extractFlowNodes(el, chapterIndex, paragraphs)
            }
        }
    }

    private fun extractAuthor(root: Element): String {
        val desc = root.childElements("description").firstOrNull() ?: return ""
        val titleInfo = desc.childElements("title-info").firstOrNull() ?: return ""
        val authors = titleInfo.childElements("author")
        return authors.mapNotNull { authorEl ->
            val parts = listOfNotNull(
                authorEl.childElements("first-name").firstOrNull()?.textContent,
                authorEl.childElements("middle-name").firstOrNull()?.textContent,
                authorEl.childElements("last-name").firstOrNull()?.textContent,
            ).map { normalize(it) }.filter { it.isNotEmpty() }
            val joined = parts.joinToString(" ")
            joined.ifEmpty {
                authorEl.childElements("nickname").firstOrNull()?.textContent?.let { normalize(it) }
            }
        }.filter { it.isNotEmpty() }.joinToString(", ")
    }

    private fun findNestedText(root: Element, path: List<String>): String? {
        var current: Element? = root
        for (tag in path) {
            current = current?.childElements(tag)?.firstOrNull() ?: return null
        }
        return current?.textContent?.let { normalize(it) }
    }

    private fun unwrapIfZip(bytes: ByteArray): ByteArray {
        val isZip = bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() &&
            bytes[3] == 0x04.toByte()
        if (!isZip) return bytes

        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entry.name.endsWith(".fb2", ignoreCase = true)) {
                    return zis.readBytes()
                }
                entry = zis.nextEntry
            }
            // Fallback: first non-directory entry
            ZipInputStream(ByteArrayInputStream(bytes)).use { fallbackZis ->
                var fbEntry = fallbackZis.nextEntry
                while (fbEntry != null) {
                    if (!fbEntry.isDirectory) return fallbackZis.readBytes()
                    fbEntry = fallbackZis.nextEntry
                }
            }
        }
        throw IllegalArgumentException("В архиве не найден файл FB2")
    }

    internal fun decodeXmlBytes(bytes: ByteArray): String {
        val bomOffset = when {
            bytes.size >= 3 &&
                bytes[0] == 0xEF.toByte() &&
                bytes[1] == 0xBB.toByte() &&
                bytes[2] == 0xBF.toByte() -> return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            else -> 0
        }
        val headerProbe = String(bytes, bomOffset, minOf(bytes.size - bomOffset, 300), Charsets.ISO_8859_1)
        val encodingName = ENCODING_REGEX.find(headerProbe)?.groupValues?.get(1)?.trim()
        val charset = encodingName?.let {
            runCatching { Charset.forName(it) }.getOrNull()
        } ?: Charsets.UTF_8
        return String(bytes, bomOffset, bytes.size - bomOffset, charset)
    }

    private fun stripBinaryBlocks(xml: String): String {
        // Avoid loading huge base64 images into DOM parser memory
        val withoutBinaries = Regex("<binary\\b[^>]*>.*?</binary>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .replace(xml, "")
        // Also normalize xml declaration encoding since input is already a decoded Java String
        return Regex("^<\\?xml[^>]*\\?>", RegexOption.IGNORE_CASE)
            .replace(withoutBinaries.trimStart('\uFEFF')) { "" }
    }

    private fun Element.childElements(tagName: String? = null): List<Element> {
        val nodes = childNodes
        val result = mutableListOf<Element>()
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n.nodeType == Node.ELEMENT_NODE && n is Element) {
                if (tagName == null || n.tagName.equals(tagName, ignoreCase = true)) {
                    result.add(n)
                }
            }
        }
        return result
    }

    private fun normalize(input: String): String = ArticleExtractor.normalizeWhitespace(input)
}
