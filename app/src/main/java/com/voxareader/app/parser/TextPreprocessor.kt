package com.voxareader.app.parser

import com.voxareader.app.data.db.PronunciationRuleEntity

object TextPreprocessor {

    fun applyRules(text: String, rules: List<PronunciationRuleEntity>): String {
        var result = text
        for (rule in rules) {
            if (!rule.enabled || rule.pattern.isBlank()) continue
            result = if (rule.isRegex) {
                runCatching {
                    Regex(rule.pattern, RegexOption.IGNORE_CASE).replace(result, rule.replacement)
                }.getOrDefault(result)
            } else {
                val escaped = Regex.escape(rule.pattern)
                val regex = Regex("(?<![\\p{L}\\p{N}_])$escaped(?![\\p{L}\\p{N}_])", RegexOption.IGNORE_CASE)
                regex.replace(result, Regex.escapeReplacement(rule.replacement))
            }
        }
        return result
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
