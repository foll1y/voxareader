package com.voxareader.app.ui.pronunciation

data class ParsedPronunciationLine(
    val pattern: String,
    val replacement: String,
    val isRegex: Boolean = false,
)

data class BulkParseResult(
    val rules: List<ParsedPronunciationLine>,
    val skippedLines: List<String>,
    val duplicateCount: Int,
)

/**
 * Parses handwritten or LLM-generated pronunciation dictionary text into rules.
 *
 * Accepts one rule per line with flexible separators (`→`, `->`, `=>`, `⇒`, tab,
 * `|`, `=`, spaced dashes ` - `/` — `/` – `, and `:`). Ignores markdown code fences,
 * table divider rows, list markers, comments, and blank lines.
 */
object PronunciationBulkParser {

    const val AI_PROMPT_TEMPLATE: String =
        "Составь словарь произношения для озвучки TTS. " +
            "Выведи только строки формата `слово -> как читать по-русски` " +
            "(по одной на строку, без пояснений и нумерации). " +
            "Учитывай ударения и букву ё. Вот текст / слова:\n"

    private val LIST_MARKER_REGEX = Regex("""^(?:[-*•–—]\s+|\d+[.)]\s+)""")
    private val TABLE_DIVIDER_REGEX = Regex("""^\|?\s*:?-{2,}:?\s*(?:\|\s*:?-{2,}:?\s*)+\|?$""")
    private val URL_PREFIX_REGEX = Regex("""^https?://""", RegexOption.IGNORE_CASE)

    private val SEPARATOR_TOKENS = listOf(
        "→",
        "⇒",
        "->",
        "=>",
        "\t",
        "|",
        "=",
        " — ",
        " – ",
        " - ",
        ":",
    )

    fun parse(rawText: String): BulkParseResult {
        if (rawText.isBlank()) {
            return BulkParseResult(emptyList(), emptyList(), 0)
        }

        val ordered = LinkedHashMap<String, ParsedPronunciationLine>()
        val skipped = mutableListOf<String>()
        var duplicates = 0

        for (rawLine in rawText.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue
            if (isIgnorableLine(trimmed)) continue

            val cleaned = cleanLineWrapper(trimmed)
            if (cleaned.isEmpty()) continue

            val pair = splitRule(cleaned)
            if (pair == null) {
                skipped.add(trimmed)
                continue
            }

            val pattern = unwrapToken(pair.first)
            val replacement = unwrapToken(pair.second)

            if (pattern.isEmpty() || replacement.isEmpty()) {
                skipped.add(trimmed)
                continue
            }

            val key = pattern.lowercase()
            if (ordered.containsKey(key)) {
                duplicates++
            }
            ordered[key] = ParsedPronunciationLine(
                pattern = pattern,
                replacement = replacement,
                isRegex = false,
            )
        }

        return BulkParseResult(
            rules = ordered.values.toList(),
            skippedLines = skipped,
            duplicateCount = duplicates,
        )
    }

    private fun isIgnorableLine(line: String): Boolean {
        if (line.startsWith("```") || line.startsWith("~~~")) return true
        if (line.startsWith("#") || line.startsWith("//")) return true
        if (TABLE_DIVIDER_REGEX.matches(line)) return true
        return false
    }

    private fun cleanLineWrapper(line: String): String {
        var result = line.replaceFirst(LIST_MARKER_REGEX, "").trim()
        // Strip outer markdown table pipes like `| API | эй-пи-ай |`
        if (result.startsWith("|") && result.endsWith("|") && result.length >= 2) {
            result = result.substring(1, result.length - 1).trim()
        }
        return result
    }

    private fun splitRule(line: String): Pair<String, String>? {
        for (separator in SEPARATOR_TOKENS) {
            if (separator == ":" && URL_PREFIX_REGEX.containsMatchIn(line)) {
                continue
            }
            val index = line.indexOf(separator)
            if (index <= 0) continue

            val left = line.substring(0, index).trim()
            val right = line.substring(index + separator.length).trim()
            if (left.isEmpty() || right.isEmpty()) continue

            // Ignore markdown table headers like "Слово | Как читать"
            if (separator == "|" && isTableHeader(left, right)) {
                return null
            }

            return left to right
        }
        return null
    }

    private fun isTableHeader(left: String, right: String): Boolean {
        val l = left.lowercase().trim('*', '`', ' ')
        val r = right.lowercase().trim('*', '`', ' ')
        return (l == "слово" || l == "термин" || l == "pattern" || l == "word" || l == "оригинал") &&
            (r.contains("произношен") || r.contains("читать") || r.contains("замен") ||
                r == "replacement" || r == "pronunciation" || r == "чтение")
    }

    private fun unwrapToken(raw: String): String {
        var s = raw.trim()
        var changed = true
        while (changed && s.length >= 2) {
            changed = false
            val pairs = listOf(
                "**" to "**",
                "__" to "__",
                "`" to "`",
                "\"" to "\"",
                "'" to "'",
                "«" to "»",
                "“" to "”",
            )
            for ((prefix, suffix) in pairs) {
                if (s.startsWith(prefix) && s.endsWith(suffix) && s.length > prefix.length + suffix.length) {
                    s = s.substring(prefix.length, s.length - suffix.length).trim()
                    changed = true
                    break
                }
            }
        }
        return s
    }
}
