package com.voxareader.app.parser

import com.voxareader.app.data.db.PronunciationRuleEntity
import java.util.LinkedHashMap
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

object TextPreprocessor {

    const val MAX_PATTERN_LENGTH = 200
    const val MAX_REPLACEMENT_LENGTH = 200
    const val MAX_INPUT_TEXT_LENGTH = 50_000
    const val MAX_OUTPUT_TEXT_LENGTH = 100_000
    const val MAX_REGEX_STEPS = 100_000
    const val MAX_RULES = 500
    private const val PATTERN_CACHE_SIZE = 128

    sealed class RuleValidationResult {
        data object Valid : RuleValidationResult()
        data class Invalid(val reason: String) : RuleValidationResult()
    }

    private class RegexStepLimitExceededException : RuntimeException("Regex step limit exceeded")

    private class BoundedCharSequence(
        private val delegate: CharSequence,
        private val maxSteps: Int,
        private val sharedSteps: IntArray = IntArray(1),
    ) : CharSequence {
        override val length: Int get() = delegate.length

        override fun get(index: Int): Char {
            val next = ++sharedSteps[0]
            if (next > maxSteps) {
                throw RegexStepLimitExceededException()
            }
            return delegate[index]
        }

        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence {
            val next = ++sharedSteps[0]
            if (next > maxSteps) {
                throw RegexStepLimitExceededException()
            }
            return BoundedCharSequence(
                delegate = delegate.subSequence(startIndex, endIndex),
                maxSteps = maxSteps,
                sharedSteps = sharedSteps,
            )
        }

        override fun toString(): String = delegate.toString()
    }

    private val patternCacheLock = Any()
    private val patternCache = object : LinkedHashMap<String, Pattern>(PATTERN_CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pattern>?): Boolean =
            size > PATTERN_CACHE_SIZE
    }

    fun validateRule(
        pattern: String,
        replacement: String,
        isRegex: Boolean,
    ): RuleValidationResult {
        if (pattern.isBlank()) {
            return RuleValidationResult.Invalid("Шаблон не может быть пустым")
        }
        if (pattern.length > MAX_PATTERN_LENGTH) {
            return RuleValidationResult.Invalid("Шаблон длиннее $MAX_PATTERN_LENGTH символов")
        }
        if (replacement.length > MAX_REPLACEMENT_LENGTH) {
            return RuleValidationResult.Invalid("Замена длиннее $MAX_REPLACEMENT_LENGTH символов")
        }
        if (!isRegex) {
            return RuleValidationResult.Valid
        }

        if (containsBackreference(pattern)) {
            return RuleValidationResult.Invalid("Обратные ссылки (\\1…\\9) в regex запрещены из-за риска зависания")
        }
        if (hasPotentialCatastrophicBacktracking(pattern)) {
            return RuleValidationResult.Invalid("Небезопасный regex (вложенные или пересекающиеся квантификаторы)")
        }
        return try {
            Pattern.compile(pattern, Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE)
            RuleValidationResult.Valid
        } catch (_: PatternSyntaxException) {
            RuleValidationResult.Invalid("Некорректный синтаксис регулярного выражения")
        }
    }

    fun applyRules(text: String, rules: List<PronunciationRuleEntity>): String {
        if (text.isEmpty() || rules.isEmpty()) return text
        val hasTail = text.length > MAX_INPUT_TEXT_LENGTH
        var result = if (hasTail) text.substring(0, MAX_INPUT_TEXT_LENGTH) else text
        val tail = if (hasTail) text.substring(MAX_INPUT_TEXT_LENGTH) else ""

        var processed = 0
        for (rule in rules) {
            if (!rule.enabled || rule.pattern.isBlank()) continue
            if (processed >= MAX_RULES) break
            processed++

            if (validateRule(rule.pattern, rule.replacement, rule.isRegex) !is RuleValidationResult.Valid) {
                continue
            }

            result = if (rule.isRegex) {
                applySafeRegex(result, rule.pattern, rule.replacement)
            } else {
                replacePlainWord(result, rule.pattern, rule.replacement)
            }
        }
        return if (hasTail) result + tail else result
    }

    private fun applySafeRegex(text: String, patternStr: String, replacement: String): String {
        val pattern = getOrCompilePattern(patternStr) ?: return text
        return try {
            val bounded = BoundedCharSequence(text, MAX_REGEX_STEPS)
            val matcher = pattern.matcher(bounded)
            val sb = StringBuffer(minOf(text.length + 32, MAX_OUTPUT_TEXT_LENGTH))
            var foundAny = false
            while (matcher.find()) {
                foundAny = true
                matcher.appendReplacement(sb, replacement)
                if (sb.length > MAX_OUTPUT_TEXT_LENGTH) {
                    return text
                }
            }
            if (!foundAny) return text
            matcher.appendTail(sb)
            if (sb.length > MAX_OUTPUT_TEXT_LENGTH) text else sb.toString()
        } catch (_: RegexStepLimitExceededException) {
            text
        } catch (_: IndexOutOfBoundsException) {
            text
        } catch (_: IllegalArgumentException) {
            text
        }
    }

    private fun getOrCompilePattern(patternStr: String): Pattern? {
        synchronized(patternCacheLock) {
            patternCache[patternStr]?.let { return it }
        }
        val compiled = try {
            Pattern.compile(patternStr, Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE)
        } catch (_: PatternSyntaxException) {
            return null
        }
        synchronized(patternCacheLock) {
            patternCache[patternStr] = compiled
        }
        return compiled
    }

    /**
     * Direct O(n) case-insensitive replacement respecting Unicode letter/digit/underscore boundaries.
     */
    private fun replacePlainWord(text: String, pattern: String, replacement: String): String {
        val textLen = text.length
        val patLen = pattern.length
        if (patLen == 0 || textLen < patLen) return text

        var sb: StringBuilder? = null
        var cursor = 0
        var i = 0
        while (i <= textLen - patLen) {
            if (text.regionMatches(i, pattern, 0, patLen, ignoreCase = true)) {
                val leftBoundaryOk = i == 0 || !isWordChar(text[i - 1])
                val rightIdx = i + patLen
                val rightBoundaryOk = rightIdx == textLen || !isWordChar(text[rightIdx])
                if (leftBoundaryOk && rightBoundaryOk) {
                    val out = sb ?: StringBuilder(textLen + 16).also { sb = it }
                    if (out.length + (i - cursor) + replacement.length > MAX_OUTPUT_TEXT_LENGTH) {
                        return text
                    }
                    out.append(text, cursor, i)
                    out.append(replacement)
                    i = rightIdx
                    cursor = i
                    continue
                }
            }
            i++
        }
        val out = sb ?: return text
        if (out.length + (textLen - cursor) > MAX_OUTPUT_TEXT_LENGTH) return text
        out.append(text, cursor, textLen)
        return out.toString()
    }

    private fun isWordChar(c: Char): Boolean = Character.isLetterOrDigit(c) || c == '_'

    private fun containsBackreference(pattern: String): Boolean {
        var inCharClass = false
        var i = 0
        while (i < pattern.length) {
            val ch = pattern[i]
            if (ch == '\\' && i + 1 < pattern.length) {
                val next = pattern[i + 1]
                if (!inCharClass && next in '1'..'9') {
                    return true
                }
                i += 2
                continue
            }
            when (ch) {
                '[' -> inCharClass = true
                ']' -> inCharClass = false
            }
            i++
        }
        return false
    }

    private class GroupFrame(
        var hasInnerQuantifier: Boolean = false,
        var hasAlternation: Boolean = false,
        var hasEmptyOrOptionalBranch: Boolean = false,
        var branchStartIndex: Int = 0,
        val branches: MutableList<String> = mutableListOf(),
    )

    private fun hasPotentialCatastrophicBacktracking(pattern: String): Boolean {
        val stack = ArrayDeque<GroupFrame>()
        var inCharClass = false
        var i = 0
        while (i < pattern.length) {
            val ch = pattern[i]
            if (ch == '\\' && i + 1 < pattern.length) {
                i += 2
                continue
            }
            if (inCharClass) {
                if (ch == ']') inCharClass = false
                i++
                continue
            }
            when (ch) {
                '[' -> inCharClass = true
                '(' -> {
                    val start = if (i + 1 < pattern.length && pattern[i + 1] == '?') {
                        val nextIdx = skipGroupPrefix(pattern, i)
                        if (nextIdx > i) {
                            i = nextIdx - 1
                            nextIdx
                        } else {
                            i + 1
                        }
                    } else {
                        i + 1
                    }
                    stack.addLast(GroupFrame(branchStartIndex = start))
                }
                '|' -> {
                    stack.lastOrNull()?.let { frame ->
                        frame.hasAlternation = true
                        val branch = pattern.substring(frame.branchStartIndex, i)
                        frame.branches.add(branch)
                        if (branch.isEmpty() || branch.endsWith('?')) {
                            frame.hasEmptyOrOptionalBranch = true
                        }
                        frame.branchStartIndex = i + 1
                    }
                }
                ')' -> {
                    val frame = stack.removeLastOrNull()
                    if (frame == null) {
                        i++
                        continue
                    }
                    val lastBranch = pattern.substring(frame.branchStartIndex, i)
                    frame.branches.add(lastBranch)
                    if (lastBranch.isEmpty() || lastBranch.endsWith('?')) {
                        frame.hasEmptyOrOptionalBranch = true
                    }
                    val quantLen = repeatingQuantifierLengthAt(pattern, i + 1)
                    if (quantLen > 0) {
                        if (frame.hasInnerQuantifier) return true
                        if (frame.hasAlternation && hasOverlappingAlternation(frame)) return true
                        // Propagate inner quantifier flag to enclosing group
                        stack.lastOrNull()?.hasInnerQuantifier = true
                        i += quantLen
                    } else if (frame.hasInnerQuantifier) {
                        stack.lastOrNull()?.hasInnerQuantifier = true
                    }
                }
                '+', '*' -> {
                    stack.lastOrNull()?.hasInnerQuantifier = true
                }
                '{' -> {
                    val qLen = repeatingQuantifierLengthAt(pattern, i)
                    if (qLen > 0) {
                        stack.lastOrNull()?.hasInnerQuantifier = true
                        i += qLen - 1
                    }
                }
            }
            i++
        }
        return false
    }

    private fun skipGroupPrefix(pattern: String, openParenIdx: Int): Int {
        if (openParenIdx + 2 >= pattern.length) return openParenIdx + 1
        return when {
            pattern.startsWith("(?:", openParenIdx) -> openParenIdx + 3
            pattern.startsWith("(?=", openParenIdx) -> openParenIdx + 3
            pattern.startsWith("(?!", openParenIdx) -> openParenIdx + 3
            pattern.startsWith("(?<=", openParenIdx) -> openParenIdx + 4
            pattern.startsWith("(?<!", openParenIdx) -> openParenIdx + 4
            else -> openParenIdx + 1
        }
    }

    private fun hasOverlappingAlternation(frame: GroupFrame): Boolean {
        if (frame.hasEmptyOrOptionalBranch) return true
        val cleaned = frame.branches.map { it.lowercase() }
        for (a in cleaned.indices) {
            for (b in a + 1 until cleaned.size) {
                val left = cleaned[a]
                val right = cleaned[b]
                if (left.isEmpty() || right.isEmpty()) return true
                if (left.startsWith(right) || right.startsWith(left)) return true
                if (isBroadWildcardBranch(left) || isBroadWildcardBranch(right)) return true
            }
        }
        return false
    }

    private fun isBroadWildcardBranch(branch: String): Boolean =
        branch == "." || branch == "\\w" || branch == "\\s" || branch == "\\d" || branch == "\\S"

    /**
     * Returns length of a repeating quantifier (`+`, `*`, `{m,}`, `{m,n}` where n > 1) at [index],
     * or 0 if there is no repeating quantifier starting at [index].
     */
    private fun repeatingQuantifierLengthAt(pattern: String, index: Int): Int {
        if (index >= pattern.length) return 0
        return when (pattern[index]) {
            '+', '*' -> {
                if (index + 1 < pattern.length && (pattern[index + 1] == '?' || pattern[index + 1] == '+')) 2 else 1
            }
            '{' -> {
                val close = pattern.indexOf('}', startIndex = index + 1)
                if (close == -1) return 0
                val body = pattern.substring(index + 1, close)
                val comma = body.indexOf(',')
                val isRepeating = if (comma == -1) {
                    (body.toIntOrNull() ?: 0) > 1
                } else {
                    val maxPart = body.substring(comma + 1).trim()
                    maxPart.isEmpty() || (maxPart.toIntOrNull() ?: 0) > 1
                }
                if (!isRepeating) return 0
                val baseLen = (close - index) + 1
                if (close + 1 < pattern.length && (pattern[close + 1] == '?' || pattern[close + 1] == '+')) {
                    baseLen + 1
                } else {
                    baseLen
                }
            }
            else -> 0
        }
    }

    fun defaultRules(): List<PronunciationRuleEntity> = listOf(
        PronunciationRuleEntity(pattern = "API", replacement = "Эй-Пи-Ай"),
        PronunciationRuleEntity(pattern = "URL", replacement = "Ю-Эр-Эл"),
        PronunciationRuleEntity(pattern = "JSON", replacement = "джейсон"),
        PronunciationRuleEntity(pattern = "SQL", replacement = "эс-кью-эл"),
        PronunciationRuleEntity(pattern = "SDK", replacement = "эс-дэ-ка"),
        PronunciationRuleEntity(pattern = "CPU", replacement = "си-пи-ю"),
        PronunciationRuleEntity(pattern = "GPU", replacement = "джи-пи-ю"),
        PronunciationRuleEntity(pattern = "TTS", replacement = "ти-ти-эс"),
        PronunciationRuleEntity(pattern = "Wi-Fi", replacement = "вай-фай"),
        PronunciationRuleEntity(pattern = "и т.д.", replacement = "и так далее"),
        PronunciationRuleEntity(pattern = "и т.п.", replacement = "и тому подобное"),
        PronunciationRuleEntity(pattern = "в т.ч.", replacement = "в том числе"),
    )
}
