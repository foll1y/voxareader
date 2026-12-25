package com.voxareader.app.ui.settings

import android.media.MediaPlayer
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voxareader.app.VoxaReaderApp
import com.voxareader.app.data.backup.BackupManager
import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.data.prefs.LocalBufferPreset
import com.voxareader.app.data.prefs.ParagraphPausePreset
import com.voxareader.app.data.prefs.ThemeMode
import com.voxareader.app.data.prefs.TtsEngineChoice
import com.voxareader.app.data.prefs.formatLocalBufferLabel
import com.voxareader.app.tts.ModelDownloadState
import com.voxareader.app.tts.VoiceCatalog
import com.voxareader.app.ui.theme.voxaColors
import com.voxareader.app.util.CrashLogManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    app: VoxaReaderApp,
    onBack: () -> Unit,
    onOpenPronunciation: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val settings by app.settingsRepository.settingsFlow
        .collectAsStateWithLifecycle(initialValue = AppSettings())
    val modelState by app.supertonicModelManager.state
        .collectAsStateWithLifecycle()

    var googleKeyInput by remember(settings.googleApiKey) { mutableStateOf(settings.googleApiKey) }
    var cacheBytes by remember { mutableLongStateOf(0L) }
    var isTestingVoice by remember { mutableStateOf(false) }
    var previewPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var lastCrash by remember { mutableStateOf<String?>(null) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val json = BackupManager.exportJson(app.database)
                    val out = context.contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Не удалось открыть файл для записи")
                    out.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                }
            }
            res.onSuccess {
                snackbarHostState.showSnackbar("Бэкап экспортирован")
            }.onFailure { err ->
                snackbarHostState.showSnackbar("Ошибка экспорта: ${err.message ?: "неизвестная ошибка"}")
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("Не удалось открыть файл бэкапа")
                    val rawJson = input.use { it.readBytes().toString(Charsets.UTF_8) }
                    BackupManager.importJson(app.database, rawJson)
                }
            }
            res.onSuccess { s ->
                snackbarHostState.showSnackbar(
                    "Импортировано: ${s.documentsAdded} док. (объед. ${s.documentsMerged}), ${s.bookmarksAdded} закл., ${s.rulesAdded} правил",
                )
            }.onFailure { err ->
                snackbarHostState.showSnackbar("Ошибка импорта: ${err.message ?: "некорректный файл"}")
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            previewPlayer?.release()
            previewPlayer = null
        }
    }

    fun refreshCacheSize() {
        scope.launch {
            cacheBytes = withContext(Dispatchers.IO) { app.audioCacheManager.totalSizeBytes() }
        }
    }

    LaunchedEffect(Unit) {
        refreshCacheSize()
        app.supertonicModelManager.refreshState()
        lastCrash = withContext(Dispatchers.IO) { CrashLogManager.readLastCrash(context) }
    }

    fun testSupertonicVoice() {
        if (isTestingVoice) return
        isTestingVoice = true
        scope.launch {
            val previewFile = File(context.cacheDir, "supertonic_preview.wav")
            val result = app.supertonicOfflineTtsEngine.synthesizeToFile(
                text = "Привет! Это проверка офлайн-синтеза речи Supertonic 3 на русском языке.",
                language = "ru",
                voiceId = settings.supertonicSpeakerId.toString(),
                outputFile = previewFile,
            )
            isTestingVoice = false
            result.onSuccess { file ->
                previewPlayer?.release()
                val mp = MediaPlayer().apply {
                    setDataSource(file.absolutePath)
                    prepare()
                    setOnCompletionListener {
                        it.release()
                        previewPlayer = null
                    }
                    start()
                }
                previewPlayer = mp
            }.onFailure { err ->
                snackbarHostState.showSnackbar("Ошибка проверки голоса: ${err.message ?: "неизвестная ошибка"}")
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Назад")
                    }
                },
                title = { Text("Настройки") },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Engine selector
            SectionCard(title = "Движок озвучки") {
                TtsEngineChoice.entries.forEach { engine ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                scope.launch {
                                    app.settingsRepository.setTtsEngine(engine)
                                    app.playbackController.refreshQueue(restartCurrent = true)
                                }
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = settings.ttsEngine == engine,
                            onClick = {
                                scope.launch {
                                    app.settingsRepository.setTtsEngine(engine)
                                    app.playbackController.refreshQueue(restartCurrent = true)
                                }
                            },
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
                        onCheckedChange = { scope.launch { app.settingsRepository.setAutoOfflineFallback(it) } },
                    )
                }
            }

            // Supertonic 3 Offline Neural TTS
            SectionCard(title = "Офлайн-нейросеть (Supertonic 3 int8)") {
                when (val s = modelState) {
                    is ModelDownloadState.NotInstalled -> {
                        Text(
                            "Модель не установлена. После разовой загрузки по Wi-Fi (~129 МБ) русская и английская речь будет синтезироваться локально без интернета.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(onClick = { app.supertonicModelManager.startDownload() }) {
                            Icon(Icons.Rounded.Download, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Скачать (~129 МБ)")
                        }
                    }
                    is ModelDownloadState.Downloading -> {
                        Text(
                            SettingsFormatters.formatDownloadProgress(
                                percent = s.percent,
                                bytesDownloaded = s.bytesDownloaded,
                                totalBytes = s.totalBytes,
                            ),
                        )
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { s.percent / 100f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = { app.supertonicModelManager.cancelDownload() }) {
                            Text("Отмена")
                        }
                    }
                    is ModelDownloadState.Extracting -> {
                        Text("Распаковка архива (файлов: ${s.filesDone})…")
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    is ModelDownloadState.Error -> {
                        Text(
                            "Ошибка: ${s.message}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { app.supertonicModelManager.startDownload() }) {
                            Text("Повторить загрузку")
                        }
                    }
                    is ModelDownloadState.Ready -> {
                        val sizeMb = SettingsFormatters.formatMegabytes(s.sizeBytes)
                        Text(
                            "Установлена ($sizeMb МБ) — готова к работе офлайн",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text("Голос (1–10): ${settings.supertonicSpeakerId + 1}")
                        Slider(
                            value = settings.supertonicSpeakerId.toFloat(),
                            onValueChange = {
                                scope.launch { app.settingsRepository.setSupertonicSpeakerId(it.toInt()) }
                            },
                            onValueChangeFinished = {
                                app.playbackController.refreshQueue(restartCurrent = true)
                            },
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
                                    onClick = {
                                        scope.launch {
                                            app.settingsRepository.setSupertonicSteps(st)
                                            app.playbackController.refreshQueue(restartCurrent = true)
                                        }
                                    },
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
                                androidx.compose.material3.Surface(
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
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.voxaColors.glassBorder
                                        },
                                    ),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    androidx.compose.foundation.layout.Box(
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
                            onValueChange = { value ->
                                scope.launch { app.settingsRepository.setLocalPrefetchCount(value.roundToInt()) }
                            },
                            onValueChangeFinished = {
                                app.playbackController.refreshQueue(restartCurrent = false)
                            },
                            valueRange = 3f..50f,
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = ::testSupertonicVoice,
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
                            OutlinedButton(onClick = {
                                scope.launch {
                                    app.supertonicOfflineTtsEngine.release()
                                    app.supertonicModelManager.deleteModel()
                                    snackbarHostState.showSnackbar("Модель Supertonic 3 удалена")
                                }
                            }) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text("Удалить")
                            }
                        }
                    }
                }
            }

            // Edge voices
            SectionCard(title = "Голоса Microsoft Edge Neural (бесплатно)") {
                VoiceCatalog.edgeVoices.forEach { voice ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                scope.launch {
                                    app.settingsRepository.setEdgeVoiceId(voice.id)
                                    app.playbackController.refreshQueue(restartCurrent = true)
                                }
                            }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = settings.edgeVoiceId == voice.id,
                            onClick = {
                                scope.launch {
                                    app.settingsRepository.setEdgeVoiceId(voice.id)
                                    app.playbackController.refreshQueue(restartCurrent = true)
                                }
                            },
                        )
                        Text(voice.label)
                    }
                }
            }

            // Google Cloud TTS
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
                OutlinedButton(onClick = {
                    scope.launch {
                        app.settingsRepository.setGoogleApiKey(googleKeyInput)
                        snackbarHostState.showSnackbar("API-ключ сохранён локально")
                    }
                }) {
                    Text("Сохранить ключ")
                }
                Spacer(Modifier.height(8.dp))
                VoiceCatalog.googleVoices.forEach { voice ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                scope.launch {
                                    app.settingsRepository.setGoogleVoiceId(voice.id)
                                    app.playbackController.refreshQueue(restartCurrent = true)
                                }
                            }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = settings.googleVoiceId == voice.id,
                            onClick = {
                                scope.launch {
                                    app.settingsRepository.setGoogleVoiceId(voice.id)
                                    app.playbackController.refreshQueue(restartCurrent = true)
                                }
                            },
                        )
                        Text(voice.label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            // Dictionary
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.voxaColors.glassBorder),
            ) {
                ListItem(
                    headlineContent = { Text("Словарь произношения и ударений") },
                    supportingContent = { Text("Замены аббревиатур и сложных слов перед озвучкой") },
                    leadingContent = { Icon(Icons.Rounded.RecordVoiceOver, null) },
                    trailingContent = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null) },
                    modifier = Modifier.clickable(onClick = onOpenPronunciation),
                )
            }

            // Reader appearance
            SectionCard(title = "Читалка и оформление") {
                Text("Размер шрифта: ${settings.readerFontSizeSp} sp")
                Slider(
                    value = settings.readerFontSizeSp.toFloat(),
                    onValueChange = { scope.launch { app.settingsRepository.setReaderFontSizeSp(it.toInt()) } },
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
                        androidx.compose.material3.Surface(
                            onClick = {
                                scope.launch {
                                    app.settingsRepository.setParagraphPauseMs(preset.ms)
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
                        onCheckedChange = { scope.launch { app.settingsRepository.setFocusReadingDimming(it) } },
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
                            onClick = { scope.launch { app.settingsRepository.setThemeMode(mode) } },
                            label = { Text(mode.displayName) },
                        )
                    }
                }
            }

            // Cache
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
                        onClick = { exportBackupLauncher.launch("voxareader-backup.json") },
                    ) {
                        Icon(Icons.Rounded.FileUpload, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Экспорт JSON")
                    }
                    OutlinedButton(
                        onClick = { importBackupLauncher.launch(arrayOf("application/json", "text/*")) },
                    ) {
                        Icon(Icons.Rounded.FileDownload, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Импорт JSON")
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            app.audioCacheManager.clearAll()
                            app.database.documentDao().resetAllAudioCachedCounts()
                        }
                        refreshCacheSize()
                        snackbarHostState.showSnackbar("Аудиокэш очищен")
                    }
                }) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = null)
                    Text("  Очистить аудиокэш")
                }
            }

            // Diagnostics / Crash log
            SectionCard(title = "Диагностика") {
                val crashText = lastCrash
                if (crashText.isNullOrBlank()) {
                    Text(
                        text = "Критических сбоев не зафиксировано",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    val preview = crashText.lineSequence().take(4).joinToString("\n")
                    Text(
                        text = preview,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("VoxaReader Crash Log", crashText))
                            scope.launch { snackbarHostState.showSnackbar("Краш-лог скопирован") }
                        }) {
                            Text("Скопировать лог")
                        }
                        OutlinedButton(onClick = {
                            scope.launch(Dispatchers.IO) {
                                CrashLogManager.clearLastCrash(context)
                                lastCrash = null
                            }
                        }) {
                            Text("Очистить")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionCard(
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
