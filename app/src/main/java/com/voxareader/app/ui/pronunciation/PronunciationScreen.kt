package com.voxareader.app.ui.pronunciation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voxareader.app.VoxaReaderApp
import com.voxareader.app.data.db.PronunciationRuleEntity
import com.voxareader.app.parser.TextPreprocessor
import com.voxareader.app.ui.theme.voxaColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PronunciationScreen(
    app: VoxaReaderApp,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val rules by app.database.pronunciationRuleDao().observeAll()
        .collectAsStateWithLifecycle(initialValue = emptyList())

    var previewInput by remember { mutableStateOf("Новый API и JSON работают по Wi-Fi и т.д.") }
    var editingRule by remember { mutableStateOf<PronunciationRuleEntity?>(null) }
    var showDialog by remember { mutableStateOf(false) }
    var showBulkDialog by remember { mutableStateOf(false) }

    val previewOutput = remember(previewInput, rules) {
        TextPreprocessor.applyRules(previewInput, rules)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Назад")
                    }
                },
                title = { Text("Словарь произношения") },
                actions = {
                    IconButton(onClick = { showBulkDialog = true }) {
                        Icon(
                            Icons.AutoMirrored.Rounded.PlaylistAdd,
                            contentDescription = "Добавить списком",
                        )
                    }
                    IconButton(onClick = {
                        scope.launch {
                            val added = withContext(Dispatchers.IO) {
                                val existingPatterns = app.database.pronunciationRuleDao()
                                    .getAllRules()
                                    .map { it.pattern.lowercase() }
                                    .toSet()
                                val toAdd = TextPreprocessor.defaultRules()
                                    .filter { it.pattern.lowercase() !in existingPatterns }
                                if (toAdd.isNotEmpty()) {
                                    app.database.pronunciationRuleDao().insertAll(toAdd)
                                }
                                toAdd.size
                            }
                            val msg = if (added > 0) {
                                app.playbackController.refreshQueue(restartCurrent = true)
                                "Добавлено базовых правил: $added"
                            } else {
                                "Все базовые правила уже добавлены"
                            }
                            snackbarHostState.showSnackbar(msg)
                        }
                    }) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = "Добавить базовый набор")
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = {
                editingRule = null
                showDialog = true
            }) {
                Icon(Icons.Rounded.Add, contentDescription = "Добавить правило")
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.voxaColors.glassBorder),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "Проверка (До → После)",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = previewInput,
                        onValueChange = { previewInput = it },
                        label = { Text("Тестовая фраза") },
                        singleLine = false,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Будет озвучено: $previewOutput",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }

            if (rules.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Правил пока нет", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Добавьте замены сложных слов, аббревиатур или ударений, либо загрузите готовый набор для IT-терминов.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = { showBulkDialog = true }) {
                        Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Добавить списком (текст / ИИ)")
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                app.database.pronunciationRuleDao().insertAll(TextPreprocessor.defaultRules())
                            }
                            app.playbackController.refreshQueue(restartCurrent = true)
                            snackbarHostState.showSnackbar("Базовый набор добавлен")
                        }
                    }) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Добавить базовый набор (IT/аббревиатуры)")
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(rules, key = { it.id }) { rule ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, MaterialTheme.voxaColors.glassBorder),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${rule.pattern} → ${rule.replacement}",
                                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                    )
                                    Text(
                                        text = if (rule.isRegex) "Регулярное выражение" else "По слову (без учёта регистра)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = rule.enabled,
                                    onCheckedChange = { enabled ->
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                app.database.pronunciationRuleDao().update(rule.copy(enabled = enabled))
                                            }
                                            app.playbackController.refreshQueue(restartCurrent = true)
                                        }
                                    },
                                )
                                IconButton(onClick = {
                                    editingRule = rule
                                    showDialog = true
                                }) {
                                    Icon(Icons.Rounded.Edit, contentDescription = "Изменить")
                                }
                                IconButton(onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            app.database.pronunciationRuleDao().deleteById(rule.id)
                                        }
                                        app.playbackController.refreshQueue(restartCurrent = true)
                                    }
                                }) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Удалить")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDialog) {
        val current = editingRule
        var pattern by remember(current) { mutableStateOf(current?.pattern.orEmpty()) }
        var replacement by remember(current) { mutableStateOf(current?.replacement.orEmpty()) }
        var isRegex by remember(current) { mutableStateOf(current?.isRegex ?: false) }

        val regexValid = !isRegex || runCatching { Regex(pattern) }.isSuccess

        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(if (current == null) "Новое правило" else "Редактировать правило") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pattern,
                        onValueChange = { pattern = it },
                        label = { Text("Что искать") },
                        singleLine = true,
                        isError = pattern.isNotBlank() && !regexValid,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = replacement,
                        onValueChange = { replacement = it },
                        label = { Text("Как читать") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = isRegex, onCheckedChange = { isRegex = it })
                        Text("Регулярное выражение (regex)")
                    }
                    if (pattern.isNotBlank() && !regexValid) {
                        Text(
                            "Некорректный regex — правило не сработает",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDialog = false
                        val trimmedPattern = pattern.trim()
                        val trimmedReplacement = replacement
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                val entity = (current ?: PronunciationRuleEntity(
                                    pattern = trimmedPattern,
                                    replacement = trimmedReplacement,
                                    isRegex = isRegex,
                                    enabled = true,
                                )).copy(
                                    pattern = trimmedPattern,
                                    replacement = trimmedReplacement,
                                    isRegex = isRegex,
                                )
                                if (current == null) {
                                    app.database.pronunciationRuleDao().insert(entity)
                                } else {
                                    app.database.pronunciationRuleDao().update(entity)
                                }
                            }
                            app.playbackController.refreshQueue(restartCurrent = true)
                        }
                    },
                    enabled = pattern.isNotBlank() && regexValid,
                ) {
                    Text("Сохранить")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDialog = false }) { Text("Отмена") }
            },
        )
    }

    if (showBulkDialog) {
        BulkImportPronunciationDialog(
            onDismiss = { showBulkDialog = false },
            onCopyPrompt = {
                scope.launch {
                    snackbarHostState.showSnackbar("Промпт для ИИ скопирован в буфер обмена")
                }
            },
            onImport = { parsedRules, overwriteExisting ->
                showBulkDialog = false
                scope.launch {
                    val (added, updated, skippedExisting) = withContext(Dispatchers.IO) {
                        val dao = app.database.pronunciationRuleDao()
                        val existingByPattern = dao.getAllRules()
                            .associateBy { it.pattern.lowercase() }

                        val toInsert = mutableListOf<PronunciationRuleEntity>()
                        var updatedCount = 0
                        var skippedCount = 0

                        for (item in parsedRules) {
                            val existing = existingByPattern[item.pattern.lowercase()]
                            if (existing != null) {
                                if (overwriteExisting) {
                                    dao.update(
                                        existing.copy(
                                            pattern = item.pattern,
                                            replacement = item.replacement,
                                            isRegex = false,
                                            enabled = true,
                                        ),
                                    )
                                    updatedCount++
                                } else {
                                    skippedCount++
                                }
                            } else {
                                toInsert.add(
                                    PronunciationRuleEntity(
                                        pattern = item.pattern,
                                        replacement = item.replacement,
                                        isRegex = false,
                                        enabled = true,
                                    ),
                                )
                            }
                        }
                        if (toInsert.isNotEmpty()) {
                            dao.insertAll(toInsert)
                        }
                        Triple(toInsert.size, updatedCount, skippedCount)
                    }

                    if (added > 0 || updated > 0) {
                        app.playbackController.refreshQueue(restartCurrent = true)
                    }
                    val parts = buildList {
                        if (added > 0) add("добавлено: $added")
                        if (updated > 0) add("обновлено: $updated")
                        if (skippedExisting > 0) add("пропущено существующих: $skippedExisting")
                    }
                    val message = if (parts.isEmpty()) {
                        "Новых правил не найдено"
                    } else {
                        "Словарь — ${parts.joinToString(", ")}"
                    }
                    snackbarHostState.showSnackbar(message)
                }
            },
        )
    }
}

@Composable
private fun BulkImportPronunciationDialog(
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
