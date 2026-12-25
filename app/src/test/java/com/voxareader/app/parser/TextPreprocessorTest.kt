package com.voxareader.app.parser

import com.voxareader.app.data.db.PronunciationRuleEntity
import org.junit.Assert.assertEquals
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
}
