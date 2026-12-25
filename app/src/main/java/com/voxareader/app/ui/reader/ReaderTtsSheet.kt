package com.voxareader.app.ui.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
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
import com.voxareader.app.data.prefs.TtsEngineChoice
import com.voxareader.app.data.prefs.formatLocalBufferLabel
import com.voxareader.app.tts.ModelDownloadState
import com.voxareader.app.tts.VoiceCatalog
import com.voxareader.app.ui.settings.SettingsFormatters
import com.voxareader.app.ui.theme.voxaColors
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderTtsSheet(
    app: VoxaReaderApp,
    settings: AppSettings,
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val modelState by app.supertonicModelManager.state.collectAsStateWithLifecycle()
    val activePausePreset = ParagraphPausePreset.fromMs(settings.paragraphPauseMs)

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
                        text = "Источник озвучки",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    )
                    Text(
                        text = "Переключается сразу с текущего абзаца",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Surface(
                    onClick = onDismiss,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.size(34.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Закрыть",
                            modifier = Modifier.size(18.dp),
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
                            scope.launch {
                                app.settingsRepository.setTtsEngine(engine)
                                app.playbackController.refreshQueue(restartCurrent = true)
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
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                Color.Transparent
                            },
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
                            items((0..9).toList()) { sid ->
                                val selected = settings.supertonicSpeakerId == sid
                                VoicePill(
                                    label = "Голос ${sid + 1}",
                                    selected = selected,
                                    onClick = {
                                        scope.launch {
                                            app.settingsRepository.setSupertonicSpeakerId(sid)
                                            app.playbackController.refreshQueue(restartCurrent = true)
                                        }
                                    },
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(5 to "5 — быстро", 8 to "8 — чище").forEach { (steps, label) ->
                                VoicePill(
                                    label = label,
                                    selected = settings.supertonicSteps == steps,
                                    onClick = {
                                        scope.launch {
                                            app.settingsRepository.setSupertonicSteps(steps)
                                            app.playbackController.refreshQueue(restartCurrent = true)
                                        }
                                    },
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
                                        scope.launch {
                                            app.settingsRepository.setEdgeVoiceId(voice.id)
                                            app.playbackController.refreshQueue(restartCurrent = true)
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
                                        scope.launch {
                                            app.settingsRepository.setGoogleVoiceId(voice.id)
                                            app.playbackController.refreshQueue(restartCurrent = true)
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

            // Local deep buffer controls (Supertonic 3 only)
            if (settings.ttsEngine == TtsEngineChoice.SUPERTONIC_OFFLINE) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                            text = formatLocalBufferLabel(settings.localPrefetchCount),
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
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    Slider(
                        value = if (settings.localPrefetchCount < 0) 50f else settings.localPrefetchCount.toFloat(),
                        onValueChange = { value ->
                            scope.launch {
                                app.settingsRepository.setLocalPrefetchCount(value.roundToInt())
                            }
                        },
                        onValueChangeFinished = {
                            app.playbackController.refreshQueue(restartCurrent = false)
                        },
                        valueRange = 3f..50f,
                    )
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
                            modifier = Modifier.weight(1f),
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

            // Footer link to full settings
            TextButton(
                onClick = {
                    onDismiss()
                    onOpenSettings()
                },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Все настройки и словарь произношения")
            }
        }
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
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            maxLines = 1,
        )
    }
}
