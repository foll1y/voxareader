package com.voxareader.app.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.data.prefs.LocalBufferPreset
import com.voxareader.app.data.prefs.ParagraphPausePreset
import com.voxareader.app.data.prefs.ThemeMode
import com.voxareader.app.data.prefs.TtsEngineChoice
import com.voxareader.app.data.prefs.formatLocalBufferLabel
import com.voxareader.app.tts.ModelDownloadState
import com.voxareader.app.tts.VoiceCatalog
import com.voxareader.app.ui.theme.voxaColors
import kotlin.math.roundToInt

@Composable
internal fun EngineSelectorSection(
    settings: AppSettings,
    onSelectEngine: (TtsEngineChoice) -> Unit,
    onAutoFallbackChange: (Boolean) -> Unit,
) {
    SectionCard(title = "Движок озвучки") {
        TtsEngineChoice.entries.forEach { engine ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectEngine(engine) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = settings.ttsEngine == engine,
                    onClick = { onSelectEngine(engine) },
                )
                Text(engine.displayName, style = MaterialTheme.typography.bodyLarge)
            }
        }
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Автопереход в офлайн", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "При потере сети или ошибке облака сначала включается Supertonic 3, затем системный TTS",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = settings.autoOfflineFallback,
                onCheckedChange = onAutoFallbackChange,
            )
        }
    }
}

@Composable
internal fun SupertonicSettingsSection(
    settings: AppSettings,
    modelState: ModelDownloadState,
    isTestingVoice: Boolean,
    onStartDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onSpeakerIdChange: (Int) -> Unit,
    onSpeakerIdFinished: () -> Unit,
    onStepsChange: (Int) -> Unit,
    onLocalPrefetchPresetClick: (Int) -> Unit,
    onLocalPrefetchSliderChange: (Int) -> Unit,
    onLocalPrefetchFinished: () -> Unit,
    onTestVoice: () -> Unit,
    onDeleteModel: () -> Unit,
) {
    SectionCard(title = "Офлайн-нейросеть (Supertonic 3 int8)") {
        when (modelState) {
            is ModelDownloadState.NotInstalled -> {
                Text(
                    "Модель не установлена. После разовой загрузки по Wi-Fi (~129 МБ) русская и английская речь будет синтезироваться локально без интернета.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Button(onClick = onStartDownload) {
                    Icon(Icons.Rounded.Download, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Скачать (~129 МБ)")
                }
            }
            is ModelDownloadState.Downloading -> {
                Text(
                    SettingsFormatters.formatDownloadProgress(
                        percent = modelState.percent,
                        bytesDownloaded = modelState.bytesDownloaded,
                        totalBytes = modelState.totalBytes,
                    ),
                )
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { modelState.percent / 100f },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onCancelDownload) {
                    Text("Отмена")
                }
            }
            is ModelDownloadState.Extracting -> {
                Text("Распаковка архива (файлов: ${modelState.filesDone})…")
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            is ModelDownloadState.Error -> {
                Text(
                    "Ошибка: ${modelState.message}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = onStartDownload) {
                    Text("Повторить загрузку")
                }
            }
            is ModelDownloadState.Ready -> {
                val sizeMb = SettingsFormatters.formatMegabytes(modelState.sizeBytes)
                Text(
                    "Установлена ($sizeMb МБ) — готова к работе офлайн",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Spacer(Modifier.height(10.dp))
                Text("Голос (1–10): ${settings.supertonicSpeakerId + 1}")
                Slider(
                    value = settings.supertonicSpeakerId.toFloat(),
                    onValueChange = { onSpeakerIdChange(it.toInt()) },
                    onValueChangeFinished = onSpeakerIdFinished,
                    valueRange = 0f..9f,
                    steps = 8,
                )
                Text("Шаги качества (5 — быстрее, 8 — чище): ${settings.supertonicSteps}")
                Row(
                    modifier = Modifier.padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(5, 8).forEach { st ->
                        FilterChip(
                            selected = settings.supertonicSteps == st,
                            onClick = { onStepsChange(st) },
                            label = { Text(if (st == 5) "5 (быстро)" else "8 (качество)") },
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Буфер предзагрузки", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = formatLocalBufferLabel(settings.localPrefetchCount),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    LocalBufferPreset.entries.forEach { preset ->
                        val selected = settings.localPrefetchCount == preset.count
                        Surface(
                            onClick = { onLocalPrefetchPresetClick(preset.count) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) {
                                MaterialTheme.voxaColors.accentSoft
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                            },
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.voxaColors.glassBorder
                                },
                            ),
                            modifier = Modifier.weight(1f),
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = preset.label,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
                Slider(
                    value = if (settings.localPrefetchCount < 0) 50f else settings.localPrefetchCount.toFloat(),
                    onValueChange = { value -> onLocalPrefetchSliderChange(value.roundToInt()) },
                    onValueChangeFinished = onLocalPrefetchFinished,
                    valueRange = 3f..50f,
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onTestVoice,
                        enabled = !isTestingVoice,
                    ) {
                        if (isTestingVoice) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("Проверить голос")
                    }
                    OutlinedButton(onClick = onDeleteModel) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Удалить")
                    }
                }
            }
        }
    }
}

@Composable
internal fun EdgeVoicesSection(
    selectedVoiceId: String,
    onSelectVoice: (String) -> Unit,
) {
    SectionCard(title = "Голоса Microsoft Edge Neural (бесплатно)") {
        VoiceCatalog.edgeVoices.forEach { voice ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectVoice(voice.id) }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = selectedVoiceId == voice.id,
                    onClick = { onSelectVoice(voice.id) },
                )
                Text(voice.label)
            }
        }
    }
}

@Composable
internal fun GoogleCloudSection(
    googleApiKey: String,
    selectedVoiceId: String,
    onSaveApiKey: (String) -> Unit,
    onSelectVoice: (String) -> Unit,
) {
    var googleKeyInput by remember(googleApiKey) { mutableStateOf(googleApiKey) }
    SectionCard(title = "Google Cloud TTS (свой API-ключ, опционально)") {
        OutlinedTextField(
            value = googleKeyInput,
            onValueChange = { googleKeyInput = it },
            label = { Text("API-ключ Google Cloud") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { onSaveApiKey(googleKeyInput) }) {
            Text("Сохранить ключ")
        }
        Spacer(Modifier.height(8.dp))
        VoiceCatalog.googleVoices.forEach { voice ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectVoice(voice.id) }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = selectedVoiceId == voice.id,
                    onClick = { onSelectVoice(voice.id) },
                )
                Text(voice.label, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
internal fun ReaderAppearanceSection(
    settings: AppSettings,
    onFontSizeChange: (Int) -> Unit,
    onPausePresetClick: (Int) -> Unit,
    onFocusDimmingChange: (Boolean) -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
) {
    SectionCard(title = "Читалка и оформление") {
        Text("Размер шрифта: ${settings.readerFontSizeSp} sp")
        Slider(
            value = settings.readerFontSizeSp.toFloat(),
            onValueChange = { onFontSizeChange(it.toInt()) },
            valueRange = 13f..28f,
            steps = 14,
        )
        Spacer(Modifier.height(8.dp))
        Text("Пауза между абзацами", style = MaterialTheme.typography.bodyMedium)
        val activePausePreset = ParagraphPausePreset.fromMs(settings.paragraphPauseMs)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ParagraphPausePreset.entries.forEach { preset ->
                val selected = activePausePreset == preset
                Surface(
                    onClick = { onPausePresetClick(preset.ms) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) {
                        MaterialTheme.voxaColors.accentSoft
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                    },
                    border = BorderStroke(
                        width = if (selected) 1.5.dp else 1.dp,
                        color = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.voxaColors.glassBorder
                        },
                    ),
                    modifier = Modifier.weight(1f),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = preset.label,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                        )
                        Text(
                            text = preset.shortLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Приглушать неактивные абзацы", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Фокус-режим: выделяет текущий абзац ярче остальных",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = settings.focusReadingDimming,
                onCheckedChange = onFocusDimmingChange,
            )
        }
        Spacer(Modifier.height(10.dp))
        Text("Тема приложения", style = MaterialTheme.typography.bodyMedium)
        Row(
            modifier = Modifier.padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemeMode.entries.forEach { mode ->
                FilterChip(
                    selected = settings.themeMode == mode,
                    onClick = { onThemeModeChange(mode) },
                    label = { Text(mode.displayName) },
                )
            }
        }
    }
}

@Composable
internal fun CacheAndBackupSection(
    cacheBytes: Long,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onClearCache: () -> Unit,
) {
    SectionCard(title = "Аудиокэш и бэкап") {
        val mb = SettingsFormatters.formatMegabytes(cacheBytes)
        Text("Занято аудиокэшем: $mb МБ (лимит 512 МБ, автоочистка старых)")
        Spacer(Modifier.height(4.dp))
        Text(
            "Android Auto Backup автоматически сохраняет библиотеку, позиции и закладки (аудиокэш, модели и API-ключ Google Cloud исключены). Ручной бэкап сохраняет все тексты, позиции, закладки и словарь произношения без API-ключа Google Cloud.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onExportBackup) {
                Icon(Icons.Rounded.FileUpload, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Экспорт JSON")
            }
            OutlinedButton(onClick = onImportBackup) {
                Icon(Icons.Rounded.FileDownload, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Импорт JSON")
            }
        }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = onClearCache) {
            Icon(Icons.Rounded.DeleteSweep, contentDescription = null)
            Text("  Очистить аудиокэш")
        }
    }
}

@Composable
internal fun DiagnosticsSection(
    lastCrash: String?,
    onCopyCrashLog: (String) -> Unit,
    onClearCrashLog: () -> Unit,
) {
    SectionCard(title = "Диагностика") {
        if (lastCrash.isNullOrBlank()) {
            Text(
                text = "Критических сбоев не зафиксировано",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            val preview = lastCrash.lineSequence().take(4).joinToString("\n")
            Text(
                text = preview,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onCopyCrashLog(lastCrash) }) {
                    Text("Скопировать лог")
                }
                OutlinedButton(onClick = onClearCrashLog) {
                    Text("Очистить")
                }
            }
        }
    }
}

@Composable
internal fun SectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.voxaColors.glassBorder),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}
