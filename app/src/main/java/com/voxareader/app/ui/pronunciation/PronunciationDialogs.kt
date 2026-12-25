package com.voxareader.app.ui.pronunciation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.voxareader.app.data.db.PronunciationRuleEntity

@Composable
internal fun EditPronunciationRuleDialog(
    current: PronunciationRuleEntity?,
    onDismiss: () -> Unit,
    onSave: (pattern: String, replacement: String, isRegex: Boolean) -> Unit,
) {
    var pattern by remember(current) { mutableStateOf(current?.pattern.orEmpty()) }
    var replacement by remember(current) { mutableStateOf(current?.replacement.orEmpty()) }
    var isRegex by remember(current) { mutableStateOf(current?.isRegex ?: false) }

    val validation = remember(pattern, replacement, isRegex) {
        com.voxareader.app.parser.TextPreprocessor.validateRule(pattern.trim(), replacement, isRegex)
    }
    val ruleValid = validation is com.voxareader.app.parser.TextPreprocessor.RuleValidationResult.Valid
    val invalidReason = (validation as? com.voxareader.app.parser.TextPreprocessor.RuleValidationResult.Invalid)?.reason

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (current == null) "Новое правило" else "Редактировать правило") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = pattern,
                    onValueChange = { pattern = it },
                    label = { Text("Что искать") },
                    singleLine = true,
                    isError = pattern.isNotBlank() && !ruleValid,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = replacement,
                    onValueChange = { replacement = it },
                    label = { Text("Как читать") },
                    singleLine = true,
                    isError = invalidReason != null && pattern.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = isRegex, onCheckedChange = { isRegex = it })
                    Text("Регулярное выражение (regex)")
                }
                if (pattern.isNotBlank() && invalidReason != null) {
                    Text(
                        invalidReason,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(pattern, replacement, isRegex) },
                enabled = pattern.isNotBlank() && ruleValid,
            ) {
                Text("Сохранить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        },
    )
}

@Composable
internal fun BulkImportPronunciationDialog(
    onDismiss: () -> Unit,
    onCopyPrompt: () -> Unit,
    onImport: (rules: List<ParsedPronunciationLine>, overwriteExisting: Boolean) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var rawText by remember { mutableStateOf("") }
    var overwriteExisting by remember { mutableStateOf(true) }

    val parsed = remember(rawText) {
        PronunciationBulkParser.parse(rawText)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Добавить списком") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Вставьте текст от нейросети или свой список — по одному правилу на строку: слово = замена, слово -> замена, слово → замена, слово - замена или слово: замена.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(PronunciationBulkParser.AI_PROMPT_TEMPLATE))
                        onCopyPrompt()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Скопировать промпт для ИИ")
                }
                OutlinedTextField(
                    value = rawText,
                    onValueChange = { rawText = it },
                    label = { Text("Список правил") },
                    placeholder = {
                        Text("API -> эй-пи-ай\nWi-Fi = вай-фай\nJSON → джейсон")
                    },
                    minLines = 6,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Checkbox(
                        checked = overwriteExisting,
                        onCheckedChange = { overwriteExisting = it },
                    )
                    Text(
                        text = "Обновлять существующие правила",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                if (rawText.isNotBlank()) {
                    val summaryParts = buildList {
                        add("Найдено правил: ${parsed.rules.size}")
                        if (parsed.duplicateCount > 0) {
                            add("дублей в тексте: ${parsed.duplicateCount}")
                        }
                        if (parsed.skippedLines.isNotEmpty()) {
                            add("пропущено строк: ${parsed.skippedLines.size}")
                        }
                    }
                    Text(
                        text = summaryParts.joinToString(" • "),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = if (parsed.rules.isNotEmpty()) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )

                    if (parsed.rules.isNotEmpty()) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            ),
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                parsed.rules.take(4).forEach { rule ->
                                    Text(
                                        text = "${rule.pattern} → ${rule.replacement}",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                if (parsed.rules.size > 4) {
                                    Text(
                                        text = "… и ещё ${parsed.rules.size - 4}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onImport(parsed.rules, overwriteExisting) },
                enabled = parsed.rules.isNotEmpty(),
            ) {
                Text(if (parsed.rules.isNotEmpty()) "Добавить (${parsed.rules.size})" else "Добавить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        },
    )
}
