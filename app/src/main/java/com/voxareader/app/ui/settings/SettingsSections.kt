package com.voxareader.app.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.data.prefs.LocalBufferPreset
import com.voxareader.app.data.prefs.ParagraphPausePreset
import com.voxareader.app.data.prefs.ThemeMode
import com.voxareader.app.data.prefs.TtsEngineChoice
import com.voxareader.app.playback.PlaybackUiState
import com.voxareader.app.tts.ModelDownloadState
import com.voxareader.app.tts.VoiceCatalog
import com.voxareader.app.ui.components.formatActiveSourceBadge
import com.voxareader.app.ui.theme.voxaColors
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EngineAccordionSection(
    settings: AppSettings,
    playbackState: PlaybackUiState,
    modelState: ModelDownloadState,
    isTestingVoice: Boolean,
    onSelectEngine: (TtsEngineChoice) -> Unit,
    onAutoFallbackChange: (Boolean) -> Unit,
    onResetTtsSession: () -> Unit,
    onStartDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onSpeakerIdCommit: (Int) -> Unit,
    onStepsChange: (Int) -> Unit,
    onLocalPrefetchPresetClick: (Int) -> Unit,
    onLocalPrefetchFinished: (Int) -> Unit,
    onTestVoice: () -> Unit,
    onDeleteModel: () -> Unit,
    onSelectEdgeVoice: (String) -> Unit,
    onSaveGoogleApiKey: (String) -> Unit,
    onSelectGoogleVoice: (String) -> Unit,
) {
    var expandedEngine by remember(settings.ttsEngine) { mutableStateOf<TtsEngineChoice?>(settings.ttsEngine) }
    var confirmDeleteModel by remember { mutableStateOf(false) }
    var showGoogleApiKey by remember { mutableStateOf(false) }
    var googleKeyInput by remember(settings.googleApiKey) { mutableStateOf(settings.googleApiKey) }

    val hasActiveSession = playbackState.documentId != null
    val isFallback = hasActiveSession && playbackState.isFallbackEngine
    val statusBadge = if (hasActiveSession) {
        formatActiveSourceBadge(playbackState)
    } else {
        null
    }

    SectionCard(title = "Движок и голоса озвучки") {
        if (statusBadge != null) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (isFallback) {
                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f)
                } else {
                    MaterialTheme.voxaColors.accentSoft
                },
                border = BorderStroke(
                    1.dp,
                    if (isFallback) {
                        MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                    },
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (isFallback) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Text(
                        text = if (isFallback) statusBadge else "Активен: $statusBadge",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = if (isFallback) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onResetTtsSession,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Сбросить активную TTS-сессию")
            }
            Spacer(Modifier.height(10.dp))
        }

        val orderedEngines = listOf(
            TtsEngineChoice.SUPERTONIC_OFFLINE,
            TtsEngineChoice.EDGE,
            TtsEngineChoice.GOOGLE_CLOUD,
            TtsEngineChoice.SYSTEM_ANDROID,
        )

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            orderedEngines.forEach { engine ->
                val isSelected = settings.ttsEngine == engine
                val isExpanded = expandedEngine == engine
                val subtitle = when (engine) {
                    TtsEngineChoice.SUPERTONIC_OFFLINE -> when (modelState) {
                        is ModelDownloadState.Ready -> "Готово офлайн · ${SettingsFormatters.formatMegabytes(modelState.sizeBytes)} МБ"
                        is ModelDownloadState.Downloading -> SettingsFormatters.formatDownloadProgress(
                            percent = modelState.percent,
                            bytesDownloaded = modelState.bytesDownloaded,
                            totalBytes = modelState.totalBytes,
                        )
                        is ModelDownloadState.Extracting -> "Распаковка модели…"
                        is ModelDownloadState.Error -> "Ошибка: ${modelState.message}"
                        is ModelDownloadState.NotInstalled -> "Не установлена (~129 МБ)"
                    }
                    TtsEngineChoice.EDGE -> VoiceCatalog.shortVoiceLabel(engine, settings.edgeVoiceId)
                    TtsEngineChoice.GOOGLE_CLOUD -> if (settings.googleApiKey.isBlank()) {
                        "Требуется API-ключ"
                    } else {
                        VoiceCatalog.shortVoiceLabel(engine, settings.googleVoiceId)
                    }
                    TtsEngineChoice.SYSTEM_ANDROID -> "Встроенный движок Android"
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (isSelected) {
                        MaterialTheme.voxaColors.accentSoft.copy(alpha = 0.7f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                    },
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.voxaColors.glassBorder
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    expandedEngine = if (isExpanded) null else engine
                                }
                                .padding(start = 6.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = isSelected,
                                onClick = {
                                    onSelectEngine(engine)
                                    expandedEngine = engine
                                },
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = engine.displayName,
                                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (engine == TtsEngineChoice.SUPERTONIC_OFFLINE && modelState is ModelDownloadState.Error) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(
                                onClick = { expandedEngine = if (isExpanded) null else engine },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = if (isExpanded) "Свернуть" else "Развернуть",
                                )
                            }
                        }

                        AnimatedVisibility(
                            visible = isExpanded,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                HorizontalDivider()
                                when (engine) {
                                    TtsEngineChoice.SUPERTONIC_OFFLINE -> {
                                        when (modelState) {
                                            is ModelDownloadState.NotInstalled -> {
                                                Text(
                                                    "Модель не установлена. После разовой загрузки по Wi-Fi (~129 МБ) речь синтезируется локально без интернета.",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                                Button(
                                                    onClick = onStartDownload,
                                                    modifier = Modifier.heightIn(min = 48.dp),
                                                ) {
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
                                                LinearProgressIndicator(
                                                    progress = { (modelState.percent / 100f).coerceIn(0f, 1f) },
                                                    modifier = Modifier.fillMaxWidth(),
                                                )
                                                OutlinedButton(
                                                    onClick = onCancelDownload,
                                                    modifier = Modifier.heightIn(min = 48.dp),
                                                ) {
                                                    Text("Отмена")
                                                }
                                            }
                                            is ModelDownloadState.Extracting -> {
                                                Text("Распаковка архива (файлов: ${modelState.filesDone})…")
                                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                            }
                                            is ModelDownloadState.Error -> {
                                                Text(
                                                    "Ошибка: ${modelState.message}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.error,
                                                )
                                                Button(
                                                    onClick = onStartDownload,
                                                    modifier = Modifier.heightIn(min = 48.dp),
                                                ) {
                                                    Text("Повторить загрузку")
                                                }
                                            }
                                            is ModelDownloadState.Ready -> {
                                                var draftBuffer by remember(settings.localPrefetchCount) {
                                                    mutableFloatStateOf(
                                                        if (settings.localPrefetchCount < 0) 50f else settings.localPrefetchCount.coerceIn(3, 50).toFloat(),
                                                    )
                                                }
                                                Text(
                                                    text = "Голос (все 10 дикторов)",
                                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                                )
                                                FlowRow(
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    VoiceCatalog.supertonicSpeakers.forEach { speaker ->
                                                        val sid = speaker.id.toIntOrNull() ?: 0
                                                        FilterChip(
                                                            selected = settings.supertonicSpeakerId == sid,
                                                            onClick = { onSpeakerIdCommit(sid) },
                                                            label = { Text(speaker.label) },
                                                            modifier = Modifier.heightIn(min = 44.dp),
                                                        )
                                                    }
                                                }
                                                Text("Шаги качества (5 — быстрее, 8 — чище)")
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    listOf(5, 8).forEach { st ->
                                                        FilterChip(
                                                            selected = settings.supertonicSteps == st,
                                                            onClick = { onStepsChange(st) },
                                                            label = { Text(if (st == 5) "5 (быстро)" else "8 (качество)") },
                                                            modifier = Modifier.heightIn(min = 44.dp),
                                                        )
                                                    }
                                                }
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Text("Буфер предзагрузки", style = MaterialTheme.typography.bodyMedium)
                                                    Text(
                                                        text = if (settings.localPrefetchCount < 0) {
                                                            "Вся глава"
                                                        } else {
                                                            "${draftBuffer.roundToInt()} абз."
                                                        },
                                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                                        color = MaterialTheme.colorScheme.primary,
                                                    )
                                                }
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    LocalBufferPreset.entries.forEach { preset ->
                                                        val presetSelected = settings.localPrefetchCount == preset.count
                                                        Surface(
                                                            onClick = {
                                                                draftBuffer = if (preset.count < 0) 50f else preset.count.toFloat()
                                                                onLocalPrefetchPresetClick(preset.count)
                                                            },
                                                            shape = RoundedCornerShape(12.dp),
                                                            color = if (presetSelected) {
                                                                MaterialTheme.voxaColors.accentSoft
                                                            } else {
                                                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                                                            },
                                                            border = BorderStroke(
                                                                width = if (presetSelected) 1.5.dp else 1.dp,
                                                                color = if (presetSelected) {
                                                                    MaterialTheme.colorScheme.primary
                                                                } else {
                                                                    MaterialTheme.voxaColors.glassBorder
                                                                },
                                                            ),
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .heightIn(min = 44.dp),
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
                                                    value = draftBuffer,
                                                    onValueChange = { draftBuffer = it },
                                                    onValueChangeFinished = {
                                                        onLocalPrefetchFinished(draftBuffer.roundToInt().coerceIn(3, 50))
                                                    },
                                                    valueRange = 3f..50f,
                                                )
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    Button(
                                                        onClick = onTestVoice,
                                                        enabled = !isTestingVoice,
                                                        modifier = Modifier.heightIn(min = 48.dp),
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
                                                    OutlinedButton(
                                                        onClick = { confirmDeleteModel = true },
                                                        modifier = Modifier.heightIn(min = 48.dp),
                                                    ) {
                                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null)
                                                        Spacer(Modifier.width(4.dp))
                                                        Text("Удалить")
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    TtsEngineChoice.EDGE -> {
                                        VoiceCatalog.edgeVoices.forEach { voice ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = 48.dp)
                                                    .clickable { onSelectEdgeVoice(voice.id) },
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                RadioButton(
                                                    selected = settings.edgeVoiceId == voice.id,
                                                    onClick = { onSelectEdgeVoice(voice.id) },
                                                )
                                                Text(voice.label, style = MaterialTheme.typography.bodyMedium)
                                            }
                                        }
                                    }

                                    TtsEngineChoice.GOOGLE_CLOUD -> {
                                        OutlinedTextField(
                                            value = googleKeyInput,
                                            onValueChange = { googleKeyInput = it },
                                            label = { Text("API-ключ Google Cloud") },
                                            visualTransformation = if (showGoogleApiKey) {
                                                VisualTransformation.None
                                            } else {
                                                PasswordVisualTransformation()
                                            },
                                            trailingIcon = {
                                                IconButton(
                                                    onClick = { showGoogleApiKey = !showGoogleApiKey },
                                                    modifier = Modifier.size(48.dp),
                                                ) {
                                                    Icon(
                                                        imageVector = if (showGoogleApiKey) {
                                                            Icons.Rounded.VisibilityOff
                                                        } else {
                                                            Icons.Rounded.Visibility
                                                        },
                                                        contentDescription = if (showGoogleApiKey) "Скрыть ключ" else "Показать ключ",
                                                    )
                                                }
                                            },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Lock,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.secondary,
                                                modifier = Modifier.size(14.dp),
                                            )
                                            Text(
                                                text = "Хранится локально (Android Keystore / вне облачного бэкапа)",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(
                                                onClick = { onSaveGoogleApiKey(googleKeyInput) },
                                                modifier = Modifier.heightIn(min = 48.dp),
                                            ) {
                                                Text("Сохранить ключ")
                                            }
                                            if (googleKeyInput.isNotEmpty() || settings.googleApiKey.isNotEmpty()) {
                                                OutlinedButton(
                                                    onClick = {
                                                        googleKeyInput = ""
                                                        onSaveGoogleApiKey("")
                                                    },
                                                    modifier = Modifier.heightIn(min = 48.dp),
                                                ) {
                                                    Text("Очистить")
                                                }
                                            }
                                        }
                                        VoiceCatalog.googleVoices.forEach { voice ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = 48.dp)
                                                    .clickable { onSelectGoogleVoice(voice.id) },
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                RadioButton(
                                                    selected = settings.googleVoiceId == voice.id,
                                                    onClick = { onSelectGoogleVoice(voice.id) },
                                                )
                                                Text(voice.label, style = MaterialTheme.typography.bodyMedium)
                                            }
                                        }
                                    }

                                    TtsEngineChoice.SYSTEM_ANDROID -> {
                                        Text(
                                            text = "Используется голос, выбранный в системных настройках Android («Синтез речи»). Работает полностью офлайн как резервный вариант.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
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
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = settings.autoOfflineFallback,
                onCheckedChange = onAutoFallbackChange,
            )
        }
    }

    if (confirmDeleteModel) {
        AlertDialog(
            onDismissRequest = { confirmDeleteModel = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Удалить модель Supertonic 3?") },
            text = {
                Text("Офлайн-файлы (~129 МБ) будут удалены с устройства. При необходимости модель можно будет скачать снова.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDeleteModel = false
                        onDeleteModel()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("Удалить")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteModel = false }) { Text("Отмена") }
            },
        )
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
    var draftFontSize by remember(settings.readerFontSizeSp) {
        mutableFloatStateOf(settings.readerFontSizeSp.coerceIn(13, 28).toFloat())
    }
    SectionCard(title = "Читалка и оформление") {
        Text("Размер шрифта: ${draftFontSize.roundToInt()} sp")
        Slider(
            value = draftFontSize,
            onValueChange = { draftFontSize = it },
            onValueChangeFinished = {
                onFontSizeChange(draftFontSize.roundToInt().coerceIn(13, 28))
            },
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
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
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
            Spacer(Modifier.width(12.dp))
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
                    modifier = Modifier.heightIn(min = 44.dp),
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
    var confirmClearCache by remember { mutableStateOf(false) }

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
            Button(
                onClick = onExportBackup,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(Icons.Rounded.FileUpload, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Экспорт JSON")
            }
            OutlinedButton(
                onClick = onImportBackup,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(Icons.Rounded.FileDownload, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Импорт JSON")
            }
        }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = { confirmClearCache = true },
            enabled = cacheBytes > 0L,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Icon(Icons.Rounded.DeleteSweep, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Очистить аудиокэш")
        }
    }

    if (confirmClearCache) {
        AlertDialog(
            onDismissRequest = { confirmClearCache = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Очистить аудиокэш?") },
            text = {
                Text("Все сохранённые аудиофайлы (${SettingsFormatters.formatMegabytes(cacheBytes)} МБ) будут удалены. Книги, закладки и прогресс останутся.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmClearCache = false
                        onClearCache()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("Очистить")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearCache = false }) { Text("Отмена") }
            },
        )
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
                Button(
                    onClick = { onCopyCrashLog(lastCrash) },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Скопировать лог")
                }
                OutlinedButton(
                    onClick = onClearCrashLog,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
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
