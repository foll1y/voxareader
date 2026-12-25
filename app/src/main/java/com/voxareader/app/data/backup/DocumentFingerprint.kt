package com.voxareader.app.data.backup

import com.voxareader.app.data.db.ParagraphEntity
import com.voxareader.app.parser.ArticleExtractor
import com.voxareader.app.parser.ParsedParagraph
import java.net.URI
import java.security.MessageDigest

object DocumentFingerprint {

    data class ParagraphKey(
        val paragraphIndex: Int,
        val chapterIndex: Int,
        val text: String,
        val isHeading: Boolean,
    )

    fun computeFromParagraphs(
        sourceType: String,
        paragraphs: List<ParagraphKey>,
    ): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("v1\n".toByteArray(Charsets.UTF_8))
        updateLengthPrefixed(md, sourceType)
        val sorted = paragraphs.sortedBy { it.paragraphIndex }
        md.update("${sorted.size}\n".toByteArray(Charsets.UTF_8))
        for (p in sorted) {
            val normalizedText = ArticleExtractor.normalizeWhitespace(p.text)
            md.update("${p.paragraphIndex}:${p.chapterIndex}:${if (p.isHeading) 1 else 0}:".toByteArray(Charsets.UTF_8))
            updateLengthPrefixed(md, normalizedText)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun computeFromParsed(
        sourceType: String,
        paragraphs: List<ParsedParagraph>,
    ): String = computeFromParagraphs(
        sourceType = sourceType,
        paragraphs = paragraphs.map {
            ParagraphKey(it.paragraphIndex, it.chapterIndex, it.text, it.isHeading)
        },
    )

    fun computeFromEntities(
        sourceType: String,
        paragraphs: List<ParagraphEntity>,
    ): String = computeFromParagraphs(
        sourceType = sourceType,
        paragraphs = paragraphs.map {
            ParagraphKey(it.paragraphIndex, it.chapterIndex, it.text, it.isHeading)
        },
    )

    fun computeFromBackup(
        sourceType: String,
        paragraphs: List<BackupParagraph>,
    ): String = computeFromParagraphs(
        sourceType = sourceType,
        paragraphs = paragraphs.map {
            ParagraphKey(it.paragraphIndex, it.chapterIndex, it.text, it.isHeading)
        },
    )

    fun normalizeSourceUrl(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase() ?: return trimmed
            val host = uri.host?.lowercase() ?: return trimmed
            val port = when {
                uri.port == -1 -> ""
                scheme == "http" && uri.port == 80 -> ""
                scheme == "https" && uri.port == 443 -> ""
                else -> ":${uri.port}"
            }
            val userInfo = uri.rawUserInfo?.let { "$it@" }.orEmpty()
            val rawPath = uri.rawPath.orEmpty()
            val normalizedPath = when {
                rawPath.isEmpty() || rawPath == "/" -> "/"
                else -> rawPath.trimEnd('/')
            }
            val query = uri.rawQuery?.let { "?$it" }.orEmpty()
            "$scheme://$userInfo$host$port$normalizedPath$query"
        } catch (_: Exception) {
            trimmed.substringBefore('#').trimEnd('/').ifEmpty { trimmed }
        }
    }

    private fun updateLengthPrefixed(md: MessageDigest, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        md.update("${bytes.size}:".toByteArray(Charsets.UTF_8))
        md.update(bytes)
        md.update('\n'.code.toByte())
    }
}
