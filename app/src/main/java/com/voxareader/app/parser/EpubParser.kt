package com.voxareader.app.parser

import com.voxareader.app.data.db.SourceType
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.URLDecoder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

object EpubParser {

    internal const val MAX_ARCHIVE_BYTES: Long = 150L * 1024L * 1024L
    internal const val MAX_ENTRY_BYTES: Long = 10L * 1024L * 1024L
    internal const val MAX_TOTAL_TEXT_BYTES: Long = 50L * 1024L * 1024L

    fun parse(inputStream: InputStream, fallbackTitle: String = "Книга EPUB"): ParsedDocument {
        val tempFile = File.createTempFile("voxa_epub_", ".epub")
        try {
            copyBoundedToFile(inputStream, tempFile, MAX_ARCHIVE_BYTES)
            ZipFile(tempFile).use { zipFile ->
                val entryIndex = buildEntryIndex(zipFile)
                val reader = ZipTextReader(zipFile, entryIndex, MAX_ENTRY_BYTES, MAX_TOTAL_TEXT_BYTES)

                val containerXml = reader.readEntryBytes("meta-inf/container.xml")
                    ?: throw IllegalArgumentException("Некорректный EPUB: отсутствует META-INF/container.xml")

                val containerDoc = Jsoup.parse(containerXml.toString(Charsets.UTF_8), "", Parser.xmlParser())
                val opfPath = containerDoc.selectFirst("rootfile")?.attr("full-path")?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: throw IllegalArgumentException("Некорректный EPUB: не найден путь к OPF")

                val opfBytes = reader.readEntryBytes(opfPath)
                    ?: throw IllegalArgumentException("Некорректный EPUB: отсутствует $opfPath")
                val opfDir = opfPath.substringBeforeLast('/', missingDelimiterValue = "")
                val opfDoc = Jsoup.parse(opfBytes.toString(Charsets.UTF_8), "", Parser.xmlParser())

                val title = opfDoc.selectFirst("metadata > title, dc|title, title")?.text()
                    ?.let { ArticleExtractor.normalizeWhitespace(it) }
                    ?.takeIf { it.isNotEmpty() }
                    ?: fallbackTitle
                val author = opfDoc.select("metadata > creator, dc|creator, creator")
                    .map { ArticleExtractor.normalizeWhitespace(it.text()) }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .joinToString(", ")

                val manifestById = mutableMapOf<String, ManifestItem>()
                for (item in opfDoc.select("manifest > item")) {
                    val id = item.attr("id")
                    val href = item.attr("href")
                    val mediaType = item.attr("media-type")
                    val properties = item.attr("properties")
                    if (id.isNotEmpty() && href.isNotEmpty()) {
                        manifestById[id] = ManifestItem(
                            href = resolvePath(opfDir, href),
                            mediaType = mediaType,
                            properties = properties,
                        )
                    }
                }

                val tocTitles = extractTocTitles(reader, opfDoc, manifestById)
                val spineIds = opfDoc.select("spine > itemref").mapNotNull { it.attr("idref").takeIf(String::isNotBlank) }

                val chapters = mutableListOf<ParsedChapter>()
                val paragraphs = mutableListOf<ParsedParagraph>()

                for (idRef in spineIds) {
                    val item = manifestById[idRef] ?: continue
                    if (item.properties.contains("nav")) continue
                    val contentBytes = reader.readEntryBytes(item.href) ?: continue
                    val html = contentBytes.toString(Charsets.UTF_8)
                    val doc = Jsoup.parse(html)
                    doc.select("script, style, noscript, svg").remove()

                    val blocks = extractXhtmlBlocks(doc)
                    if (blocks.isEmpty()) continue

                    val chapterIdx = chapters.size
                    val startIdx = paragraphs.size
                    val headingFromDoc = blocks.firstOrNull { it.second }?.first
                    val tocKey = normalizeKey(item.href)
                    val chapterTitle = tocTitles[tocKey]
                        ?: headingFromDoc?.take(120)
                        ?: "Глава ${chapterIdx + 1}"

                    for ((text, isHeading) in blocks) {
                        paragraphs.add(
                            ParsedParagraph(
                                paragraphIndex = paragraphs.size,
                                chapterIndex = chapterIdx,
                                text = text,
                                isHeading = isHeading,
                            ),
                        )
                    }
                    chapters.add(
                        ParsedChapter(
                            chapterIndex = chapterIdx,
                            title = chapterTitle,
                            startParagraphIndex = startIdx,
                            endParagraphIndex = paragraphs.lastIndex,
                        ),
                    )
                }

                if (paragraphs.isEmpty()) {
                    paragraphs.add(ParsedParagraph(0, 0, title, isHeading = true))
                    chapters.add(ParsedChapter(0, title, 0, 0))
                }

                val sample = paragraphs.take(20).joinToString(" ") { it.text }
                return ParsedDocument(
                    title = title,
                    author = author,
                    sourceType = SourceType.BOOK_EPUB,
                    sourceUrl = null,
                    language = LanguageDetector.detect(sample),
                    chapters = chapters,
                    paragraphs = paragraphs,
                )
            }
        } finally {
            tempFile.delete()
        }
    }

    private fun extractXhtmlBlocks(doc: org.jsoup.nodes.Document): List<Pair<String, Boolean>> {
        val body = doc.body() ?: return emptyList()
        val blocks = mutableListOf<Pair<String, Boolean>>()
        val elements = body.select("h1, h2, h3, h4, p, li, blockquote")
        for (el in elements) {
            if (el.tagName() == "p" && el.parents().any { it.tagName() == "li" || it.tagName() == "blockquote" }) {
                continue
            }
            val isHeading = el.tagName() in setOf("h1", "h2", "h3", "h4")
            val text = ArticleExtractor.normalizeWhitespace(el.text())
            if (text.isEmpty()) continue
            blocks.add(text to isHeading)
        }
        if (blocks.isEmpty()) {
            val fallback = ArticleExtractor.normalizeWhitespace(body.text())
            if (fallback.isNotEmpty()) {
                blocks.add(fallback to false)
            }
        }
        return blocks
    }

    private fun extractTocTitles(
        reader: ZipTextReader,
        opfDoc: org.jsoup.nodes.Document,
        manifestById: Map<String, ManifestItem>,
    ): Map<String, String> {
        val result = mutableMapOf<String, String>()

        // Try EPUB 3 nav document first
        val navItem = manifestById.values.firstOrNull { it.properties.contains("nav") }
        if (navItem != null) {
            val navBytes = reader.readEntryBytes(navItem.href)
            if (navBytes != null) {
                val navDir = navItem.href.substringBeforeLast('/', missingDelimiterValue = "")
                val navDoc = Jsoup.parse(navBytes.toString(Charsets.UTF_8))
                for (link in navDoc.select("nav a[href]")) {
                    val href = link.attr("href").substringBefore('#')
                    val label = ArticleExtractor.normalizeWhitespace(link.text())
                    if (href.isNotEmpty() && label.isNotEmpty()) {
                        result.putIfAbsent(normalizeKey(resolvePath(navDir, href)), label)
                    }
                }
            }
        }

        // Try EPUB 2 NCX
        val ncxId = opfDoc.selectFirst("spine")?.attr("toc").orEmpty()
        val ncxItem = manifestById[ncxId]
            ?: manifestById.values.firstOrNull { it.mediaType.equals("application/x-dtbncx+xml", ignoreCase = true) }
        if (ncxItem != null) {
            val ncxBytes = reader.readEntryBytes(ncxItem.href)
            if (ncxBytes != null) {
                val ncxDir = ncxItem.href.substringBeforeLast('/', missingDelimiterValue = "")
                val ncxDoc = Jsoup.parse(ncxBytes.toString(Charsets.UTF_8), "", Parser.xmlParser())
                for (navPoint in ncxDoc.select("navPoint")) {
                    val label = navPoint.selectFirst("navLabel > text")?.text()
                        ?.let { ArticleExtractor.normalizeWhitespace(it) }.orEmpty()
                    val src = navPoint.selectFirst("content")?.attr("src")?.substringBefore('#').orEmpty()
                    if (label.isNotEmpty() && src.isNotEmpty()) {
                        result.putIfAbsent(normalizeKey(resolvePath(ncxDir, src)), label)
                    }
                }
            }
        }
        return result
    }

    private fun copyBoundedToFile(inputStream: InputStream, targetFile: File, maxBytes: Long) {
        val buf = ByteArray(16 * 1024)
        var total = 0L
        FileOutputStream(targetFile).use { fos ->
            while (true) {
                val read = inputStream.read(buf)
                if (read == -1) break
                total += read
                if (total > maxBytes) {
                    throw IllegalArgumentException("Файл EPUB слишком большой (превышен лимит размера)")
                }
                fos.write(buf, 0, read)
            }
            fos.flush()
        }
    }

    private fun buildEntryIndex(zipFile: ZipFile): Map<String, ZipEntry> {
        val index = mutableMapOf<String, ZipEntry>()
        val entries = zipFile.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (!entry.isDirectory) {
                index.putIfAbsent(normalizeKey(entry.name), entry)
            }
        }
        return index
    }

    private class ZipTextReader(
        private val zipFile: ZipFile,
        private val entryIndex: Map<String, ZipEntry>,
        private val maxEntryBytes: Long,
        private val maxTotalBytes: Long,
    ) {
        private var totalReadBytes = 0L

        fun readEntryBytes(path: String): ByteArray? {
            val entry = entryIndex[normalizeKey(path)] ?: return null
            val remainingBudget = maxTotalBytes - totalReadBytes
            val allowedBytes = minOf(maxEntryBytes, remainingBudget)
            if (allowedBytes <= 0L) {
                throw IllegalArgumentException("Текстовое содержимое EPUB слишком большое (превышен лимит размера)")
            }
            zipFile.getInputStream(entry).use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var entryRead = 0L
                while (true) {
                    val read = input.read(buf)
                    if (read == -1) break
                    entryRead += read
                    if (entryRead > allowedBytes) {
                        throw IllegalArgumentException("Глава или файл внутри EPUB превышает лимит размера")
                    }
                    out.write(buf, 0, read)
                }
                totalReadBytes += entryRead
                return out.toByteArray()
            }
        }
    }

    private fun resolvePath(baseDir: String, relative: String): String {
        val decoded = runCatching { URLDecoder.decode(relative, "UTF-8") }.getOrDefault(relative)
        val raw = if (baseDir.isEmpty()) decoded else "$baseDir/$decoded"
        val parts = mutableListOf<String>()
        for (part in raw.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts.add(part)
            }
        }
        return parts.joinToString("/")
    }

    private fun normalizeKey(path: String): String =
        path.replace('\\', '/').trimStart('/').lowercase()

    private data class ManifestItem(
        val href: String,
        val mediaType: String,
        val properties: String,
    )
}
