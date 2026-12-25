package com.voxareader.app.parser

import com.voxareader.app.data.db.SourceType
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.util.zip.ZipInputStream

object Fb2Parser {

    internal const val MAX_INPUT_BYTES: Long = 80L * 1024L * 1024L
    internal const val MAX_UNCOMPRESSED_BYTES: Long = 60L * 1024L * 1024L

    private val ENCODING_REGEX = Regex("encoding\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)

    fun parse(inputStream: InputStream, fallbackTitle: String = "Книга FB2"): ParsedDocument =
        parse(inputStream, fallbackTitle, MAX_INPUT_BYTES, MAX_UNCOMPRESSED_BYTES)

    internal fun parse(
        inputStream: InputStream,
        fallbackTitle: String = "Книга FB2",
        maxInputBytes: Long = MAX_INPUT_BYTES,
        maxUncompressedBytes: Long = MAX_UNCOMPRESSED_BYTES,
    ): ParsedDocument {
        val rawBytes = readBounded(inputStream, maxInputBytes)
        val xmlBytes = unwrapIfZip(rawBytes, maxUncompressedBytes)
        val xmlText = decodeXmlBytes(xmlBytes)
        val cleanedXml = stripBinaryBlocks(xmlText)

        // Jsoup XML parser does not expand DTD entities (protects against Billion Laughs / XXE)
        // while tolerating harmless <!DOCTYPE FictionBook> declarations found in real-world FB2 files.
        val doc = Jsoup.parse(cleanedXml, "", Parser.xmlParser())
        val root = doc.children().firstOrNull { it.tagName().equals("FictionBook", ignoreCase = true) }
            ?: doc.children().firstOrNull()
            ?: throw IllegalArgumentException("Некорректный FB2: пустой XML")

        val title = findNestedText(root, listOf("description", "title-info", "book-title"))
            ?.takeIf { it.isNotBlank() } ?: fallbackTitle

        val author = extractAuthor(root)
        val paragraphs = mutableListOf<ParsedParagraph>()
        val chapters = mutableListOf<ParsedChapter>()

        val bodyNodes = root.childElements("body")
        val primaryBody = bodyNodes.firstOrNull { it.attr("name").isBlank() }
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
        val chapterTitle = titleEl?.let { normalize(it.text()) }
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
                if (child.tagName().equals("section", ignoreCase = true)) {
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
        when (el.tagName().lowercase()) {
            "title" -> {
                val text = normalize(el.text())
                if (text.isNotEmpty()) {
                    paragraphs.add(ParsedParagraph(paragraphs.size, chapterIndex, text, isHeading = true))
                }
            }
            "subtitle" -> {
                val text = normalize(el.text())
                if (text.isNotEmpty()) {
                    paragraphs.add(ParsedParagraph(paragraphs.size, chapterIndex, text, isHeading = true))
                }
            }
            "p", "text-author", "v" -> {
                val text = normalize(el.text())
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
                authorEl.childElements("first-name").firstOrNull()?.text(),
                authorEl.childElements("middle-name").firstOrNull()?.text(),
                authorEl.childElements("last-name").firstOrNull()?.text(),
            ).map { normalize(it) }.filter { it.isNotEmpty() }
            val joined = parts.joinToString(" ")
            joined.ifEmpty {
                authorEl.childElements("nickname").firstOrNull()?.text()?.let { normalize(it) }
            }
        }.filter { it.isNotEmpty() }.joinToString(", ")
    }

    private fun findNestedText(root: Element, path: List<String>): String? {
        var current: Element? = root
        for (tag in path) {
            current = current?.childElements(tag)?.firstOrNull() ?: return null
        }
        return current?.text()?.let { normalize(it) }
    }

    private fun unwrapIfZip(bytes: ByteArray, maxUncompressedBytes: Long): ByteArray {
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
                    return readBounded(zis, maxUncompressedBytes)
                }
                entry = zis.nextEntry
            }
        }
        // Fallback: first non-directory entry
        ZipInputStream(ByteArrayInputStream(bytes)).use { fallbackZis ->
            var fbEntry = fallbackZis.nextEntry
            while (fbEntry != null) {
                if (!fbEntry.isDirectory) return readBounded(fallbackZis, maxUncompressedBytes)
                fbEntry = fallbackZis.nextEntry
            }
        }
        throw IllegalArgumentException("В архиве не найден файл FB2")
    }

    private fun readBounded(stream: InputStream, maxBytes: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = stream.read(buf)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw IllegalArgumentException("Файл FB2 слишком большой (превышен лимит размера)")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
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
        var source = xml.trimStart('\uFEFF')
        if (source.startsWith("<?xml", ignoreCase = true)) {
            val declEnd = source.indexOf("?>")
            if (declEnd != -1) {
                source = source.substring(declEnd + 2)
            }
        }

        val sb = StringBuilder(minOf(source.length, 64 * 1024))
        var cursor = 0
        while (cursor < source.length) {
            val openIdx = source.indexOf("<binary", startIndex = cursor, ignoreCase = true)
            if (openIdx == -1) {
                sb.append(source, cursor, source.length)
                break
            }
            val nextIdx = openIdx + "<binary".length
            val isBinaryTag = nextIdx < source.length &&
                (source[nextIdx].isWhitespace() || source[nextIdx] == '>' || source[nextIdx] == '/')
            if (!isBinaryTag) {
                sb.append(source, cursor, nextIdx)
                cursor = nextIdx
                continue
            }
            sb.append(source, cursor, openIdx)
            val closeIdx = source.indexOf("</binary>", startIndex = nextIdx, ignoreCase = true)
            if (closeIdx == -1) {
                break
            }
            cursor = closeIdx + "</binary>".length
        }
        return sb.toString()
    }

    private fun Element.childElements(tagName: String? = null): List<Element> {
        return children().filter { el ->
            tagName == null || el.tagName().equals(tagName, ignoreCase = true)
        }
    }

    private fun normalize(input: String): String = ArticleExtractor.normalizeWhitespace(input)
}
