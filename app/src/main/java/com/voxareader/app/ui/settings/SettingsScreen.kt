package com.voxareader.app.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.voxareader.app.VoxaReaderApp
import com.voxareader.app.ui.theme.voxaColors
import kotlinx.coroutines.launch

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
    val viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.factory(app))
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var previewPlayer by remember { mutableStateOf<MediaPlayer?>(null) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        viewModel.exportBackup { context.contentResolver.openOutputStream(uri) }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        viewModel.importBackup { context.contentResolver.openInputStream(uri) }
    }

    DisposableEffect(Unit) {
        onDispose {
            previewPlayer?.release()
            previewPlayer = null
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.refreshDiagnosticsAndCache()
        viewModel.events.collect { event ->
            when (event) {
                is SettingsEvent.ShowMessage -> snackbarHostState.showSnackbar(event.message)
                is SettingsEvent.PlayPreviewFile -> {
                    previewPlayer?.release()
                    val mp = MediaPlayer().apply {
                        setDataSource(event.filePath)
                        prepare()
                        setOnCompletionListener {
                            it.release()
                            previewPlayer = null
                        }
                        start()
                    }
                    previewPlayer = mp
                }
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
            EngineSelectorSection(
                settings = uiState.settings,
                onSelectEngine = viewModel::setTtsEngine,
                onAutoFallbackChange = viewModel::setAutoOfflineFallback,
            )

            SupertonicSettingsSection(
                settings = uiState.settings,
                modelState = uiState.modelState,
                isTestingVoice = uiState.isTestingVoice,
                onStartDownload = viewModel::startModelDownload,
                onCancelDownload = viewModel::cancelModelDownload,
                onSpeakerIdChange = viewModel::setSupertonicSpeakerId,
                onSpeakerIdFinished = viewModel::finishSupertonicSpeakerChange,
                onStepsChange = viewModel::setSupertonicSteps,
                onLocalPrefetchPresetClick = { count ->
                    viewModel.setLocalPrefetchCount(count, refreshNow = true)
                },
                onLocalPrefetchSliderChange = { count ->
                    viewModel.setLocalPrefetchCount(count, refreshNow = false)
                },
                onLocalPrefetchFinished = viewModel::finishLocalPrefetchChange,
                onTestVoice = viewModel::testSupertonicVoice,
                onDeleteModel = viewModel::deleteSupertonicModel,
            )

            EdgeVoicesSection(
                selectedVoiceId = uiState.settings.edgeVoiceId,
                onSelectVoice = viewModel::setEdgeVoiceId,
            )

            GoogleCloudSection(
                googleApiKey = uiState.settings.googleApiKey,
                selectedVoiceId = uiState.settings.googleVoiceId,
                onSaveApiKey = viewModel::setGoogleApiKey,
                onSelectVoice = viewModel::setGoogleVoiceId,
            )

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

            ReaderAppearanceSection(
                settings = uiState.settings,
                onFontSizeChange = viewModel::setReaderFontSizeSp,
                onPausePresetClick = viewModel::setParagraphPauseMs,
                onFocusDimmingChange = viewModel::setFocusReadingDimming,
                onThemeModeChange = viewModel::setThemeMode,
            )

            CacheAndBackupSection(
                cacheBytes = uiState.cacheBytes,
                onExportBackup = { exportBackupLauncher.launch("voxareader-backup.json") },
                onImportBackup = { importBackupLauncher.launch(arrayOf("application/json", "text/*")) },
                onClearCache = viewModel::clearAudioCache,
            )

            DiagnosticsSection(
                lastCrash = uiState.lastCrash,
                onCopyCrashLog = { crashText ->
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("VoxaReader Crash Log", crashText))
                    scope.launch { snackbarHostState.showSnackbar("Краш-лог скопирован") }
                },
                onClearCrashLog = viewModel::clearCrashLog,
            )
        }
    }

    if (uiState.pendingPlaintextApiKeyConsent != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = viewModel::dismissPlaintextApiKeyConsent,
            title = { Text("Android Keystore недоступен") },
            text = {
                Text(
                    "Не удалось зашифровать API-ключ через системный Android Keystore. " +
                        "Ключ не будет сохранён в открытом виде без вашего согласия. " +
                        "Сохранить его без шифрования в локальной директории noBackupFilesDir (исключена из облачного бэкапа)?",
                )
            },
            confirmButton = {
                androidx.compose.material3.Button(onClick = viewModel::confirmSaveApiKeyWithoutEncryption) {
                    Text("Сохранить без шифрования")
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = viewModel::dismissPlaintextApiKeyConsent) {
                    Text("Отмена")
                }
            },
        )
    }
}
