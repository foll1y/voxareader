package com.voxareader.app.ui.pronunciation

import org.junit.Assert.assertEquals
import org.junit.Test

class PronunciationBulkParserTest {

    @Test
    fun parsesCommonSeparatorsAndKeepsHyphenatedWordsIntact() {
        val input = """
            API = эй-пи-ай
            JSON -> джейсон
            Wi-Fi → вай-фай
            PostgreSQL - постгрес
            C++ => си плюс плюс
            Node.js: ноуд джей-эс
            Docker	докер
        """.trimIndent()

        val result = PronunciationBulkParser.parse(input)

        assertEquals(7, result.rules.size)
        assertEquals(0, result.skippedLines.size)
        assertEquals(0, result.duplicateCount)
        assertEquals(ParsedPronunciationLine("API", "эй-пи-ай"), result.rules[0])
        assertEquals(ParsedPronunciationLine("JSON", "джейсон"), result.rules[1])
        assertEquals(ParsedPronunciationLine("Wi-Fi", "вай-фай"), result.rules[2])
        assertEquals(ParsedPronunciationLine("PostgreSQL", "постгрес"), result.rules[3])
        assertEquals(ParsedPronunciationLine("C++", "си плюс плюс"), result.rules[4])
        assertEquals(ParsedPronunciationLine("Node.js", "ноуд джей-эс"), result.rules[5])
        assertEquals(ParsedPronunciationLine("Docker", "докер"), result.rules[6])
    }

    @Test
    fun parsesLlmMarkdownOutputAndIgnoresNoise() {
        val input = """
            ```
            # Словарь для статьи
            - **API** → `эй-пи-ай`
            1. "Kubernetes" -> «кубернетес»
            2) SQL — эс-кью-эл
            // комментарий
            | Слово | Как читать |
            | --- | --- |
            | Nginx | энжинкс |
            Строка без разделителя
            ```
        """.trimIndent()

        val result = PronunciationBulkParser.parse(input)

        assertEquals(
            listOf(
                ParsedPronunciationLine("API", "эй-пи-ай"),
                ParsedPronunciationLine("Kubernetes", "кубернетес"),
                ParsedPronunciationLine("SQL", "эс-кью-эл"),
                ParsedPronunciationLine("Nginx", "энжинкс"),
            ),
            result.rules,
        )
        assertEquals(2, result.skippedLines.size)
    }

    @Test
    fun deduplicatesCaseInsensitivelyKeepingLatestValue() {
        val input = """
            api = эйпиай
            API -> эй-пи-ай
            JSON = джейсон
        """.trimIndent()

        val result = PronunciationBulkParser.parse(input)

        assertEquals(2, result.rules.size)
        assertEquals(1, result.duplicateCount)
        assertEquals("эй-пи-ай", result.rules[0].replacement)
    }

    @Test
    fun skipsUrlLinesWithoutRuleSeparator() {
        val result = PronunciationBulkParser.parse("https://example.com/article")
        assertEquals(0, result.rules.size)
        assertEquals(1, result.skippedLines.size)
    }
}
