package com.voxareader.app.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voxareader.app.VoxaReaderApp
import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.data.prefs.LocalBufferPreset
import com.voxareader.app.data.prefs.ParagraphPausePreset
import com.voxareader.app.data.prefs.ReaderTapMode
import com.voxareader.app.data.prefs.ThemeMode
import com.voxareader.app.data.prefs.TtsEngineChoice
import com.voxareader.app.data.prefs.formatLocalBufferLabel
import com.voxareader.app.tts.ModelDownloadState
import com.voxareader.app.tts.VoiceCatalog
import com.voxareader.app.ui.settings.SettingsFormatters
import com.voxareader.app.ui.theme.voxaColors
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class ReaderSheetTab(val label: String) {
    TTS("Озвучка"),
    APPEARANCE("Вид текста"),
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReaderTtsSheet(
    app: VoxaReaderApp,
    settings: AppSettings,
    initialTab: ReaderSheetTab = ReaderSheetTab.TTS,
    activeSourceLabel: String = "",
    isFallbackActive: Boolean = false,
    onResetTtsSession: () -> Unit = {},
    onResynthesizeDocument: () -> Unit = {},
    onFontSizeChange: (Int) -> Unit = {},
    onFocusDimmingChange: (Boolean) -> Unit = {},
    onTapModeChange: (ReaderTapMode) -> Unit = {},
    onThemeModeChange: (ThemeMode) -> Unit = {},
    onShowMessage: (String) -> Unit = {},
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val modelState by app.supertonicModelManager.state.collectAsStateWithLifecycle()
    val activePausePreset = ParagraphPausePreset.fromMs(settings.paragraphPauseMs)

    var selectedTab by remember(initialTab) { mutableStateOf(initialTab) }
    var showSupertonicAdvanced by remember { mutableStateOf(false) }
    var confirmResynthesize by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        app.supertonicModelManager.refreshState()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (selectedTab == ReaderSheetTab.TTS) "Озвучка" else "Вид текста",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    )
                    Text(
                        text = if (selectedTab == ReaderSheetTab.TTS) {
                            "Смена источника сразу сбрасывает текущую очередь"
                        } else {
                            "Шрифт, фокус, нажатия и тема приложения"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Закрыть",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            // Two-tab segmented control
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ReaderSheetTab.entries.forEach { tab ->
                        val active = selectedTab == tab
                        Surface(
                            onClick = { selectedTab = tab },
                            shape = RoundedCornerShape(12.dp),
                            color = if (active) MaterialTheme.colorScheme.surface else Color.Transparent,
                            shadowElevation = if (active) 2.dp else 0.dp,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = tab.label,
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                    ),
                                    color = if (active) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (selectedTab == ReaderSheetTab.TTS) {
                // Active / fallback banner
                if (activeSourceLabel.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isFallbackActive) {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f)
                        } else {
                            MaterialTheme.voxaColors.accentSoft
                        },
                        border = BorderStroke(
                            1.dp,
                            if (isFallbackActive) {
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
                            if (isFallbackActive) {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Text(
                                text = if (isFallbackActive) {
                                    "Fallback: $activeSourceLabel"
                                } else {
                                    "Активен: $activeSourceLabel"
                                },
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = if (isFallbackActive) {
                                    MaterialTheme.colorScheme.onErrorContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // Engine cards
                val orderedEngines = listOf(
                    TtsEngineChoice.SUPERTONIC_OFFLINE,
                    TtsEngineChoice.EDGE,
                    TtsEngineChoice.GOOGLE_CLOUD,
                    TtsEngineChoice.SYSTEM_ANDROID,
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    orderedEngines.forEach { engine ->
                        val selected = settings.ttsEngine == engine
                        val subtitle = when (engine) {
                            TtsEngineChoice.SUPERTONIC_OFFLINE -> when (val ms = modelState) {
                                is ModelDownloadState.Ready -> "Локально · без сети (${SettingsFormatters.formatMegabytes(ms.sizeBytes)} МБ)"
                                is ModelDownloadState.Downloading -> SettingsFormatters.formatDownloadProgress(
                                    percent = ms.percent,
                                    bytesDownloaded = ms.bytesDownloaded,
                                    totalBytes = ms.totalBytes,
                                )
                                is ModelDownloadState.Extracting -> "Распаковка модели…"
                                is ModelDownloadState.Error -> "Ошибка загрузки: ${ms.message}"
                                is ModelDownloadState.NotInstalled -> "Локальная нейросеть · требуется загрузка (~129 МБ)"
                            }
                            TtsEngineChoice.EDGE -> "Бесплатно · онлайн"
                            TtsEngineChoice.GOOGLE_CLOUD -> if (settings.googleApiKey.isBlank()) {
                                "Добавьте API-ключ в Настройках"
                            } else {
                                "BYOK · Chirp 3 HD / WaveNet"
                            }
                            TtsEngineChoice.SYSTEM_ANDROID -> "Резервный офлайн"
                        }

                        Surface(
                            onClick = {
                                if (engine == TtsEngineChoice.GOOGLE_CLOUD && settings.googleApiKey.isBlank()) {
                                    onDismiss()
                                    onOpenSettings()
                                    return@Surface
                                }
                                if (settings.ttsEngine != engine) {
                                    scope.launch {
                                        app.settingsRepository.setTtsEngine(engine)
                                    }
                                    onShowMessage("Источник TTS: ${engine.displayName}")
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                            color = if (selected) {
                                MaterialTheme.voxaColors.accentSoft
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                            },
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = engine.displayName,
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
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
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (selected) {
                                        Box(
                                            modifier = Modifier
                                                .size(22.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.primary),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = "Выбран",
                                                tint = MaterialTheme.colorScheme.onPrimary,
                                                modifier = Modifier.size(14.dp),
                                            )
                                        }
                                    }
                                }

                                if (engine == TtsEngineChoice.SUPERTONIC_OFFLINE) {
                                    when (val ms = modelState) {
                                        is ModelDownloadState.NotInstalled, is ModelDownloadState.Error -> {
                                            Spacer(Modifier.height(8.dp))
                                            Button(
                                                onClick = { app.supertonicModelManager.startDownload() },
                                                shape = RoundedCornerShape(12.dp),
                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = MaterialTheme.colorScheme.primary,
                                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                                ),
                                                modifier = Modifier.heightIn(min = 48.dp),
                                            ) {
                                                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    text = if (ms is ModelDownloadState.Error) "Повторить (~129 МБ)" else "Скачать (~129 МБ)",
                                                    style = MaterialTheme.typography.labelMedium,
                                                )
                                            }
                                        }
                                        is ModelDownloadState.Downloading -> {
                                            Spacer(Modifier.height(8.dp))
                                            LinearProgressIndicator(
                                                progress = { (ms.percent / 100f).coerceIn(0f, 1f) },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(4.dp)
                                                    .clip(RoundedCornerShape(50)),
                                            )
                                        }
                                        is ModelDownloadState.Extracting -> {
                                            Spacer(Modifier.height(8.dp))
                                            LinearProgressIndicator(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(4.dp)
                                                    .clip(RoundedCornerShape(50)),
                                            )
                                        }
                                        is ModelDownloadState.Ready -> Unit
                                    }
                                }
                            }
                        }
                    }
                }

                // Voice selector
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Голос",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    when (settings.ttsEngine) {
                        TtsEngineChoice.SUPERTONIC_OFFLINE -> {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(VoiceCatalog.supertonicSpeakers, key = { it.id }) { speaker ->
                                    val sid = speaker.id.toIntOrNull() ?: 0
                                    val selected = settings.supertonicSpeakerId == sid
                                    VoicePill(
                                        label = speaker.label,
                                        selected = selected,
                                        onClick = {
                                            if (!selected) {
                                                scope.launch {
                                                    app.settingsRepository.setSupertonicSpeakerId(sid)
                                                }
                                                onShowMessage("Голос: ${speaker.label}")
                                            }
                                        },
                                    )
                                }
                            }

                            // Collapsible Supertonic advanced parameters (steps + buffer)
                            Surface(
                                onClick = { showSupertonicAdvanced = !showSupertonicAdvanced },
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "Параметры Supertonic (${settings.supertonicSteps} ш., буфер ${formatLocalBufferLabel(settings.localPrefetchCount)})",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Icon(
                                        imageVector = if (showSupertonicAdvanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                        contentDescription = if (showSupertonicAdvanced) "Свернуть" else "Развернуть",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }

                            AnimatedVisibility(
                                visible = showSupertonicAdvanced,
                                enter = expandVertically() + fadeIn(),
                                exit = shrinkVertically() + fadeOut(),
                            ) {
                                var draftBuffer by remember(settings.localPrefetchCount) {
                                    mutableFloatStateOf(
                                        if (settings.localPrefetchCount < 0) 50f else settings.localPrefetchCount.coerceIn(3, 50).toFloat(),
                                    )
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        listOf(5 to "5 — быстро", 8 to "8 — чище").forEach { (steps, label) ->
                                            VoicePill(
                                                label = label,
                                                selected = settings.supertonicSteps == steps,
                                                onClick = {
                                                    if (settings.supertonicSteps != steps) {
                                                        scope.launch {
                                                            app.settingsRepository.setSupertonicSteps(steps)
                                                        }
                                                    }
                                                },
                                            )
                                        }
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "Буфер очереди",
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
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
                                            val selected = settings.localPrefetchCount == preset.count
                                            Surface(
                                                onClick = {
                                                    draftBuffer = if (preset.count < 0) 50f else preset.count.toFloat()
                                                    scope.launch {
                                                        app.settingsRepository.setLocalPrefetchCount(preset.count)
                                                        app.playbackController.refreshQueue(restartCurrent = false)
                                                    }
                                                },
                                                shape = RoundedCornerShape(12.dp),
                                                color = if (selected) {
                                                    MaterialTheme.voxaColors.accentSoft
                                                } else {
                                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                                                },
                                                border = BorderStroke(
                                                    width = if (selected) 1.5.dp else 1.dp,
                                                    color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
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
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    Slider(
                                        value = draftBuffer,
                                        onValueChange = { draftBuffer = it },
                                        onValueChangeFinished = {
                                            val committed = draftBuffer.roundToInt().coerceIn(3, 50)
                                            scope.launch {
                                                app.settingsRepository.setLocalPrefetchCount(committed)
                                                app.playbackController.refreshQueue(restartCurrent = false)
                                            }
                                        },
                                        valueRange = 3f..50f,
                                    )
                                }
                            }
                        }
                        TtsEngineChoice.EDGE -> {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(VoiceCatalog.edgeVoices, key = { it.id }) { voice ->
                                    val shortLabel = voice.label.substringBefore(" (")
                                    VoicePill(
                                        label = shortLabel,
                                        selected = settings.edgeVoiceId == voice.id,
                                        onClick = {
                                            if (settings.edgeVoiceId != voice.id) {
                                                scope.launch {
                                                    app.settingsRepository.setEdgeVoiceId(voice.id)
                                                }
                                                onShowMessage("Голос: $shortLabel")
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        TtsEngineChoice.GOOGLE_CLOUD -> {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(VoiceCatalog.googleVoices, key = { it.id }) { voice ->
                                    val shortLabel = voice.label
                                        .replace("Chirp 3 HD — ", "Chirp 3 ")
                                        .substringBefore(" (")
                                    VoicePill(
                                        label = shortLabel,
                                        selected = settings.googleVoiceId == voice.id,
                                        onClick = {
                                            if (settings.googleVoiceId != voice.id) {
                                                scope.launch {
                                                    app.settingsRepository.setGoogleVoiceId(voice.id)
                                                }
                                                onShowMessage("Голос: $shortLabel")
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        TtsEngineChoice.SYSTEM_ANDROID -> {
                            VoicePill(
                                label = "Системный голос устройства",
                                selected = true,
                                onClick = {},
                            )
                        }
                    }
                }

                // Pause selector
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Пауза между абзацами",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ParagraphPausePreset.entries.forEach { preset ->
                            val selected = activePausePreset == preset
                            Surface(
                                onClick = {
                                    scope.launch {
                                        app.settingsRepository.setParagraphPauseMs(preset.ms)
                                        app.playbackController.refreshQueue(restartCurrent = false)
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                color = if (selected) {
                                    MaterialTheme.voxaColors.accentSoft
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                                },
                                border = BorderStroke(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        text = preset.label,
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = preset.shortLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                // Reset / Re-synthesize controls
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            onResetTtsSession()
                            onShowMessage("TTS-сессия сброшена")
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Сбросить TTS-сессию")
                    }
                    OutlinedButton(
                        onClick = { confirmResynthesize = true },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Пересинтезировать документ")
                    }
                }

                // Footer link to full settings
                TextButton(
                    onClick = {
                        onDismiss()
                        onOpenSettings()
                    },
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Все настройки и словарь произношения")
                }
            } else {
                // APPEARANCE TAB
                var draftFontSize by remember(settings.readerFontSizeSp) {
                    mutableFloatStateOf(settings.readerFontSizeSp.coerceIn(13, 28).toFloat())
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Размер шрифта",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "${draftFontSize.roundToInt()} sp",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                val next = (draftFontSize.roundToInt() - 1).coerceIn(13, 28)
                                draftFontSize = next.toFloat()
                                onFontSizeChange(next)
                            },
                            enabled = draftFontSize.roundToInt() > 13,
                            contentPadding = PaddingValues(0.dp),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.size(48.dp),
                        ) {
                            Text("A−", fontWeight = FontWeight.SemiBold)
                        }
                        Slider(
                            value = draftFontSize,
                            onValueChange = { draftFontSize = it },
                            onValueChangeFinished = {
                                onFontSizeChange(draftFontSize.roundToInt().coerceIn(13, 28))
                            },
                            valueRange = 13f..28f,
                            steps = 14,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = {
                                val next = (draftFontSize.roundToInt() + 1).coerceIn(13, 28)
                                draftFontSize = next.toFloat()
                                onFontSizeChange(next)
                            },
                            enabled = draftFontSize.roundToInt() < 28,
                            contentPadding = PaddingValues(0.dp),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.size(48.dp),
                        ) {
                            Text("A+", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                // Focus reading dimming
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Приглушать неактивные абзацы",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                            Text(
                                text = "Фокус-режим: выделяет текущий абзац",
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
                }

                // Tap mode
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Одиночное нажатие на абзац",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ReaderTapMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.readerTapMode == mode,
                                onClick = { onTapModeChange(mode) },
                                label = { Text(mode.label) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }
                }

                // All 3 theme modes
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Тема приложения",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.themeMode == mode,
                                onClick = { onThemeModeChange(mode) },
                                label = { Text(mode.displayName) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmResynthesize) {
        AlertDialog(
            onDismissRequest = { confirmResynthesize = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Пересинтезировать документ?") },
            text = {
                Text("Аудиокэш этого документа будет удалён, а очередь воспроизведения пересобрана с текущим источником TTS.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmResynthesize = false
                        onResynthesizeDocument()
                        onShowMessage("Кэш документа очищен, очередь обновлена")
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("Очистить и пересобрать")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmResynthesize = false }) { Text("Отмена") }
            },
        )
    }
}

@Composable
private fun VoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f)
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        modifier = Modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                maxLines = 1,
            )
        }
    }
}
