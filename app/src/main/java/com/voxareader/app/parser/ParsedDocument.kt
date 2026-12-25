package com.voxareader.app.parser

data class ParsedChapter(
    val chapterIndex: Int,
    val title: String,
    val startParagraphIndex: Int,
    val endParagraphIndex: Int,
)

data class ParsedParagraph(
    val paragraphIndex: Int,
    val chapterIndex: Int,
    val text: String,
    val isHeading: Boolean = false,
)

data class ParsedDocument(
    val title: String,
    val author: String = "",
    val sourceType: String,
    val sourceUrl: String? = null,
    val language: String = "ru",
    val chapters: List<ParsedChapter>,
    val paragraphs: List<ParsedParagraph>,
)

object LanguageDetector {
    fun detect(text: String): String {
        var cyrillic = 0
        var latin = 0
        for (ch in text) {
            when (ch) {
                in '\u0400'..'\u04FF' -> cyrillic++
                in 'A'..'Z', in 'a'..'z' -> latin++
            }
            if (cyrillic + latin >= 400) break
        }
        return if (cyrillic >= latin && cyrillic > 0) "ru" else if (latin > 0) "en" else "ru"
    }
}
