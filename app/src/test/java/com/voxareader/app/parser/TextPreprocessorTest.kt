package com.voxareader.app.parser

import com.voxareader.app.data.db.PronunciationRuleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextPreprocessorTest {

    @Test
    fun appliesPlainWordRulesIgnoringCaseAndRespectingBoundaries() {
        val rules = listOf(
            PronunciationRuleEntity(pattern = "API", replacement = "Эй-Пи-Ай"),
            PronunciationRuleEntity(pattern = "GPU", replacement = "джи-пи-ю"),
            PronunciationRuleEntity(pattern = "disabled", replacement = "недолжно", enabled = false),
        )
        val input = "api работает быстрее на gpu, а слово rapid и disabled не трогаем."
        val output = TextPreprocessor.applyRules(input, rules)
        assertEquals("Эй-Пи-Ай работает быстрее на джи-пи-ю, а слово rapid и disabled не трогаем.", output)
    }

    @Test
    fun safelyHandlesInvalidRegexAndValidRegex() {
        val rules = listOf(
            PronunciationRuleEntity(pattern = "[unclosed(", replacement = "boom", isRegex = true),
            PronunciationRuleEntity(pattern = "(\\d+)\\s*мс", replacement = "$1 миллисекунд", isRegex = true),
        )
        val output = TextPreprocessor.applyRules("Задержка 120 мс.", rules)
        assertEquals("Задержка 120 миллисекунд.", output)
    }

    @Test
    fun rejectsRedosPatternsAndFinishesQuickly() {
        val evilPatterns = listOf("(a+)+$", "([a-zA-Z]+)*$", "(a|aa)+$", "(a|a?)+$", "(a)\\1+")
        val input = "a".repeat(40) + "!"

        for (pattern in evilPatterns) {
            val validation = TextPreprocessor.validateRule(pattern, "x", isRegex = true)
            assertTrue("Expected invalid for $pattern", validation is TextPreprocessor.RuleValidationResult.Invalid)
        }

        val startMs = System.currentTimeMillis()
        val rules = evilPatterns.map { PronunciationRuleEntity(pattern = it, replacement = "x", isRegex = true) }
        val output = TextPreprocessor.applyRules(input, rules)
        val elapsedMs = System.currentTimeMillis() - startMs

        assertEquals(input, output)
        assertTrue("ReDoS handling took too long: ${elapsedMs}ms", elapsedMs < 200L)
    }

    @Test
    fun rejectsOversizedPatternCapsOutputAndHandlesInvalidReplacement() {
        val tooLong = TextPreprocessor.validateRule("a".repeat(TextPreprocessor.MAX_PATTERN_LENGTH + 1), "b", isRegex = false)
        assertTrue(tooLong is TextPreprocessor.RuleValidationResult.Invalid)

        val expansionBomb = PronunciationRuleEntity(
            pattern = "a",
            replacement = "x".repeat(200),
            isRegex = true,
        )
        val input = "a".repeat(2_000)
        val expanded = TextPreprocessor.applyRules(input, listOf(expansionBomb))
        assertEquals(input, expanded)

        val badGroupRef = PronunciationRuleEntity(
            pattern = "(a)",
            replacement = "$9",
            isRegex = true,
        )
        assertEquals("abc", TextPreprocessor.applyRules("abc", listOf(badGroupRef)))

        val trailingSlash = PronunciationRuleEntity(
            pattern = "a",
            replacement = "\\",
            isRegex = true,
        )
        assertEquals("abc", TextPreprocessor.applyRules("abc", listOf(trailingSlash)))
    }

    @Test
    fun runtimeStepBudgetAbortsNonNestedBacktrackingPattern() {
        val trickyPattern = ".*a.*a.*a.*a.*a.*b"
        val input = "a".repeat(250)
        val rule = PronunciationRuleEntity(pattern = trickyPattern, replacement = "hit", isRegex = true)

        val startMs = System.currentTimeMillis()
        val output = TextPreprocessor.applyRules(input, listOf(rule))
        val elapsedMs = System.currentTimeMillis() - startMs

        assertEquals(input, output)
        assertTrue("Step-budgeted regex took too long: ${elapsedMs}ms", elapsedMs < 200L)
    }
}
