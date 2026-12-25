package com.voxareader.app.parser

import com.voxareader.app.data.db.SourceType
import com.voxareader.app.util.BoundedInputReader
import com.voxareader.app.util.InputSizeLimits
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

object TxtParser {

    private val CHAPTER_HEADING_REGEX = Regex(
        "^(глава|часть|раздел|книга|эпилог|пролог|chapter|part|section|book|prologue|epilogue)(?![\\p{L}\\p{N}_]).{0,80}$",
        RegexOption.IGNORE_CASE,
    )

    private const val FALLBACK_CHUNK_SIZE = 150

    fun parse(inputStream: InputStream, fallbackTitle: String = "Текстовый документ"): ParsedDocument =
        parse(inputStream, fallbackTitle, InputSizeLimits.TXT_MAX_BYTES)

    internal fun parse(
        inputStream: InputStream,
        fallbackTitle: String = "Текстовый документ",
        maxBytes: Long = InputSizeLimits.TXT_MAX_BYTES,
    ): ParsedDocument {
        val bytes = BoundedInputReader.readBytes(inputStream, maxBytes, "Файл TXT")
        val decoded = decodeBytes(bytes)
        val rawParagraphs = extractNormalizedParagraphs(decoded)

        if (rawParagraphs.isEmpty()) {
            return ParsedDocument(
                title = fallbackTitle,
                author = "",
                sourceType = SourceType.BOOK_TXT,
                language = "ru",
                chapters = listOf(ParsedChapter(0, fallbackTitle, 0, 0)),
                paragraphs = listOf(ParsedParagraph(0, 0, fallbackTitle, isHeading = true)),
            )
        }

        val chapters = mutableListOf<ParsedChapter>()
        val paragraphs = mutableListOf<ParsedParagraph>()
        val hasExplicitHeadings = rawParagraphs.count { CHAPTER_HEADING_REGEX.matches(it) } >= 2

        if (hasExplicitHeadings) {
            var currentChapterIndex = 0
            var currentChapterTitle = fallbackTitle
            var chapterStart = 0

            for ((idx, text) in rawParagraphs.withIndex()) {
                val isHeading = CHAPTER_HEADING_REGEX.matches(text)
                if (isHeading && paragraphs.size > chapterStart) {
                    chapters.add(
                        ParsedChapter(currentChapterIndex, currentChapterTitle, chapterStart, paragraphs.lastIndex),
                    )
                    currentChapterIndex = chapters.size
                    currentChapterTitle = text.take(100)
                    chapterStart = paragraphs.size
                } else if (isHeading && idx == 0) {
                    currentChapterTitle = text.take(100)
                }
                paragraphs.add(ParsedParagraph(paragraphs.size, currentChapterIndex, text, isHeading = isHeading))
            }
            if (paragraphs.size > chapterStart) {
                chapters.add(
                    ParsedChapter(currentChapterIndex, currentChapterTitle, chapterStart, paragraphs.lastIndex),
                )
            }
        } else {
            val totalChunks = (rawParagraphs.size + FALLBACK_CHUNK_SIZE - 1) / FALLBACK_CHUNK_SIZE
            for (chunkIdx in 0 until totalChunks) {
                val start = chunkIdx * FALLBACK_CHUNK_SIZE
                val endExclusive = minOf(start + FALLBACK_CHUNK_SIZE, rawParagraphs.size)
                val chapterTitle = if (totalChunks == 1) fallbackTitle else "Часть ${chunkIdx + 1}"
                for (i in start until endExclusive) {
                    paragraphs.add(ParsedParagraph(i, chunkIdx, rawParagraphs[i], isHeading = false))
                }
                chapters.add(ParsedChapter(chunkIdx, chapterTitle, start, endExclusive - 1))
            }
        }

        val sample = paragraphs.take(20).joinToString(" ") { it.text }
        return ParsedDocument(
            title = fallbackTitle,
            author = "",
            sourceType = SourceType.BOOK_TXT,
            language = LanguageDetector.detect(sample),
            chapters = chapters,
            paragraphs = paragraphs,
        )
    }

    /**
     * Single-pass paragraph scanner handling LF, CR, and CRLF without allocating
     * duplicate full-document String copies or regex split arrays.
     */
    private fun extractNormalizedParagraphs(text: String): List<String> {
        val result = mutableListOf<String>()
        val len = text.length
        var start = 0
        var i = 0
        while (i < len) {
            val ch = text[i]
            if (ch == '\n' || ch == '\r') {
                if (i > start) {
                    val normalized = ArticleExtractor.normalizeWhitespace(text.substring(start, i))
                    if (normalized.isNotEmpty()) {
                        result.add(normalized)
                    }
                }
                if (ch == '\r' && i + 1 < len && text[i + 1] == '\n') {
                    i += 2
                } else {
                    i += 1
                }
                start = i
            } else {
                i++
            }
        }
        if (len > start) {
            val normalized = ArticleExtractor.normalizeWhitespace(text.substring(start, len))
            if (normalized.isNotEmpty()) {
                result.add(normalized)
            }
        }
        return result
    }

    internal fun decodeBytes(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        return try {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: Exception) {
            String(bytes, Charset.forName("windows-1251"))
        }
    }
}
