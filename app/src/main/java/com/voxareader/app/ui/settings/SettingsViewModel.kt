package com.voxareader.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.voxareader.app.VoxaReaderApp
import com.voxareader.app.data.backup.BackupManager
import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.data.prefs.ThemeMode
import com.voxareader.app.data.prefs.TtsEngineChoice
import com.voxareader.app.playback.PlaybackUiState
import com.voxareader.app.tts.ModelDownloadState
import com.voxareader.app.util.BoundedInputReader
import com.voxareader.app.util.CrashLogManager
import com.voxareader.app.util.InputSizeLimits
import com.voxareader.app.util.runSuspendCatching
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val modelState: ModelDownloadState = ModelDownloadState.NotInstalled,
    val cacheBytes: Long = 0L,
    val isTestingVoice: Boolean = false,
    val lastCrash: String? = null,
    val pendingPlaintextApiKeyConsent: String? = null,
    val playbackState: PlaybackUiState = PlaybackUiState(),
)

sealed interface SettingsEvent {
    data class ShowMessage(val message: String) : SettingsEvent
    data class PlayPreviewFile(val filePath: String) : SettingsEvent
}

class SettingsViewModel(
    settingsFlow: Flow<AppSettings>,
    modelStateFlow: StateFlow<ModelDownloadState>,
    private val setTtsEngineAction: suspend (TtsEngineChoice) -> Unit,
    private val setAutoOfflineFallbackAction: suspend (Boolean) -> Unit,
    private val setEdgeVoiceIdAction: suspend (String) -> Unit,
    private val setGoogleApiKeyAction: suspend (String) -> Unit,
    private val setGoogleVoiceIdAction: suspend (String) -> Unit,
    private val setSupertonicSpeakerIdAction: suspend (Int) -> Unit,
    private val setSupertonicStepsAction: suspend (Int) -> Unit,
    private val setLocalPrefetchCountAction: suspend (Int) -> Unit,
    private val setReaderFontSizeSpAction: suspend (Int) -> Unit,
    private val setParagraphPauseMsAction: suspend (Int) -> Unit,
    private val setFocusReadingDimmingAction: suspend (Boolean) -> Unit,
    private val setThemeModeAction: suspend (ThemeMode) -> Unit,
    private val refreshQueueAction: (restartCurrent: Boolean) -> Unit,
    private val refreshModelStateAction: () -> Unit,
    private val startModelDownloadAction: () -> Unit,
    private val cancelModelDownloadAction: () -> Unit,
    private val deleteModelAction: suspend () -> Unit,
    private val testSupertonicVoiceAction: suspend (speakerId: Int) -> Result<File>,
    private val getCacheSizeBytesAction: suspend () -> Long,
    private val clearAudioCacheAction: suspend () -> Unit,
    private val exportBackupJsonAction: suspend () -> String,
    private val importBackupJsonAction: suspend (String) -> String,
    private val readLastCrashAction: suspend () -> String?,
    private val clearLastCrashAction: suspend () -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val exportBackupToStreamAction: (suspend (OutputStream) -> Unit)? = null,
    private val importBackupFromStreamAction: (suspend (InputStream) -> String)? = null,
    private val setGoogleApiKeyWithConsentAction: (suspend (String, Boolean) -> Unit)? = null,
    playbackStateFlow: StateFlow<PlaybackUiState> = MutableStateFlow(PlaybackUiState()),
    private val resetTtsSessionAction: (Boolean) -> Unit = {},
) : ViewModel() {

    private val cacheBytesFlow = MutableStateFlow(0L)
    private val isTestingVoiceFlow = MutableStateFlow(false)
    private val lastCrashFlow = MutableStateFlow<String?>(null)
    private val pendingPlaintextConsentFlow = MutableStateFlow<String?>(null)

    private val _events = MutableSharedFlow<SettingsEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<SettingsEvent> = _events.asSharedFlow()

    private val localFlow = combine(
        cacheBytesFlow,
        isTestingVoiceFlow,
        lastCrashFlow,
        pendingPlaintextConsentFlow,
    ) { cacheBytes, testing, crash, pendingKey ->
        LocalSettingsState(cacheBytes, testing, crash, pendingKey)
    }

    private data class LocalSettingsState(
        val cacheBytes: Long,
        val isTestingVoice: Boolean,
        val lastCrash: String?,
        val pendingPlaintextApiKeyConsent: String?,
    )

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsFlow,
        modelStateFlow,
        localFlow,
        playbackStateFlow,
    ) { settings, modelState, local, playbackState ->
        SettingsUiState(
            settings = settings,
            modelState = modelState,
            cacheBytes = local.cacheBytes,
            isTestingVoice = local.isTestingVoice,
            lastCrash = local.lastCrash,
            pendingPlaintextApiKeyConsent = local.pendingPlaintextApiKeyConsent,
            playbackState = playbackState,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SettingsUiState(),
    )

    fun refreshDiagnosticsAndCache() {
        refreshModelStateAction()
        viewModelScope.launch {
            cacheBytesFlow.value = withContext(ioDispatcher) { getCacheSizeBytesAction() }
            lastCrashFlow.value = withContext(ioDispatcher) { readLastCrashAction() }
        }
    }

    fun setTtsEngine(engine: TtsEngineChoice) {
        viewModelScope.launch {
            setTtsEngineAction(engine)
        }
    }

    fun resetActiveTtsSession() {
        resetTtsSessionAction(false)
        _events.tryEmit(SettingsEvent.ShowMessage("TTS-сессия сброшена"))
    }

    fun setAutoOfflineFallback(enabled: Boolean) {
        viewModelScope.launch {
            setAutoOfflineFallbackAction(enabled)
        }
    }

    fun startModelDownload() {
        startModelDownloadAction()
    }

    fun cancelModelDownload() {
        cancelModelDownloadAction()
    }

    fun setSupertonicSpeakerId(speakerId: Int) {
        viewModelScope.launch {
            setSupertonicSpeakerIdAction(speakerId)
        }
    }

    fun finishSupertonicSpeakerChange() {
        // PlaybackSessionController reacts automatically to TtsConfigSignature changes
    }

    fun setSupertonicSteps(steps: Int) {
        viewModelScope.launch {
            setSupertonicStepsAction(steps)
        }
    }

    fun setLocalPrefetchCount(count: Int, refreshNow: Boolean = false) {
        viewModelScope.launch {
            setLocalPrefetchCountAction(count)
            if (refreshNow) {
                refreshQueueAction(false)
            }
        }
    }

    fun finishLocalPrefetchChange() {
        refreshQueueAction(false)
    }

    fun testSupertonicVoice() {
        if (isTestingVoiceFlow.value) return
        isTestingVoiceFlow.value = true
        val speakerId = uiState.value.settings.supertonicSpeakerId
        viewModelScope.launch {
            val result = testSupertonicVoiceAction(speakerId)
            isTestingVoiceFlow.value = false
            result.onSuccess { file ->
                _events.tryEmit(SettingsEvent.PlayPreviewFile(file.absolutePath))
            }.onFailure { err ->
                _events.tryEmit(
                    SettingsEvent.ShowMessage("Ошибка проверки голоса: ${err.message ?: "неизвестная ошибка"}"),
                )
            }
        }
    }

    fun deleteSupertonicModel() {
        viewModelScope.launch {
            deleteModelAction()
            _events.tryEmit(SettingsEvent.ShowMessage("Модель Supertonic 3 удалена"))
        }
    }

    fun setEdgeVoiceId(voiceId: String) {
        viewModelScope.launch {
            setEdgeVoiceIdAction(voiceId)
        }
    }

    fun setGoogleApiKey(apiKey: String) {
        val trimmed = apiKey.trim()
        viewModelScope.launch {
            try {
                val consentSaver = setGoogleApiKeyWithConsentAction
                if (consentSaver != null) {
                    consentSaver(trimmed, false)
                } else {
                    setGoogleApiKeyAction(trimmed)
                }
                pendingPlaintextConsentFlow.value = null
                _events.tryEmit(SettingsEvent.ShowMessage("API-ключ сохранён локально"))
            } catch (_: com.voxareader.app.data.prefs.KeystoreUnavailableException) {
                pendingPlaintextConsentFlow.value = trimmed
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _events.tryEmit(
                    SettingsEvent.ShowMessage("Не удалось сохранить ключ: ${e.message ?: "ошибка хранилища"}"),
                )
            }
        }
    }

    fun confirmSaveApiKeyWithoutEncryption() {
        val pendingKey = pendingPlaintextConsentFlow.value ?: return
        pendingPlaintextConsentFlow.value = null
        viewModelScope.launch {
            try {
                val consentSaver = setGoogleApiKeyWithConsentAction
                if (consentSaver != null) {
                    consentSaver(pendingKey, true)
                } else {
                    setGoogleApiKeyAction(pendingKey)
                }
                _events.tryEmit(SettingsEvent.ShowMessage("API-ключ сохранён без шифрования в защищённой папке"))
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _events.tryEmit(
                    SettingsEvent.ShowMessage("Не удалось сохранить ключ: ${e.message ?: "ошибка хранилища"}"),
                )
            }
        }
    }

    fun dismissPlaintextApiKeyConsent() {
        pendingPlaintextConsentFlow.value = null
    }

    fun setGoogleVoiceId(voiceId: String) {
        viewModelScope.launch {
            setGoogleVoiceIdAction(voiceId)
        }
    }

    fun setReaderFontSizeSp(sizeSp: Int) {
        viewModelScope.launch {
            setReaderFontSizeSpAction(sizeSp)
        }
    }

    fun setParagraphPauseMs(pauseMs: Int) {
        viewModelScope.launch {
            setParagraphPauseMsAction(pauseMs)
            refreshQueueAction(false)
        }
    }

    fun setFocusReadingDimming(enabled: Boolean) {
        viewModelScope.launch {
            setFocusReadingDimmingAction(enabled)
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            setThemeModeAction(mode)
        }
    }

    fun clearAudioCache() {
        viewModelScope.launch {
            withContext(ioDispatcher) {
                clearAudioCacheAction()
            }
            cacheBytesFlow.value = withContext(ioDispatcher) { getCacheSizeBytesAction() }
            _events.tryEmit(SettingsEvent.ShowMessage("Аудиокэш очищен"))
        }
    }

    fun exportBackup(openOutputStream: () -> OutputStream?) {
        viewModelScope.launch {
            val res = withContext(ioDispatcher) {
                runSuspendCatching {
                    val out = openOutputStream()
                        ?: throw IllegalStateException("Не удалось открыть файл для записи")
                    val streamAction = exportBackupToStreamAction
                    if (streamAction != null) {
                        streamAction(out)
                    } else {
                        val json = exportBackupJsonAction()
                        out.use {
                            it.write(json.toByteArray(Charsets.UTF_8))
                            it.flush()
                        }
                    }
                }
            }
            res.onSuccess {
                _events.tryEmit(SettingsEvent.ShowMessage("Бэкап экспортирован"))
            }.onFailure { err ->
                _events.tryEmit(
                    SettingsEvent.ShowMessage("Ошибка экспорта: ${err.message ?: "неизвестная ошибка"}"),
                )
            }
        }
    }

    fun importBackup(openInputStream: () -> InputStream?) {
        viewModelScope.launch {
            val res = withContext(ioDispatcher) {
                runSuspendCatching {
                    val input = openInputStream()
                        ?: throw IllegalStateException("Не удалось открыть файл бэкапа")
                    val streamAction = importBackupFromStreamAction
                    if (streamAction != null) {
                        streamAction(input)
                    } else {
                        val rawJson = input.use {
                            BoundedInputReader.readUtf8String(
                                inputStream = it,
                                maxBytes = InputSizeLimits.BACKUP_JSON_MAX_BYTES,
                                label = "JSON бэкапа",
                            )
                        }
                        importBackupJsonAction(rawJson)
                    }
                }
            }
            res.onSuccess { summary ->
                _events.tryEmit(SettingsEvent.ShowMessage(summary))
            }.onFailure { err ->
                _events.tryEmit(
                    SettingsEvent.ShowMessage("Ошибка импорта: ${err.message ?: "некорректный файл"}"),
                )
            }
        }
    }

    fun clearCrashLog() {
        viewModelScope.launch {
            withContext(ioDispatcher) {
                clearLastCrashAction()
            }
            lastCrashFlow.value = null
        }
    }

    companion object {
        fun factory(app: VoxaReaderApp): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val repo = app.settingsRepository
                    return SettingsViewModel(
                        settingsFlow = repo.settingsFlow,
                        modelStateFlow = app.supertonicModelManager.state,
                        setTtsEngineAction = { repo.setTtsEngine(it) },
                        setAutoOfflineFallbackAction = { repo.setAutoOfflineFallback(it) },
                        setEdgeVoiceIdAction = { repo.setEdgeVoiceId(it) },
                        setGoogleApiKeyAction = { repo.setGoogleApiKey(it) },
                        setGoogleVoiceIdAction = { repo.setGoogleVoiceId(it) },
                        setSupertonicSpeakerIdAction = { repo.setSupertonicSpeakerId(it) },
                        setSupertonicStepsAction = { repo.setSupertonicSteps(it) },
                        setLocalPrefetchCountAction = { repo.setLocalPrefetchCount(it) },
                        setReaderFontSizeSpAction = { repo.setReaderFontSizeSp(it) },
                        setParagraphPauseMsAction = { repo.setParagraphPauseMs(it) },
                        setFocusReadingDimmingAction = { repo.setFocusReadingDimming(it) },
                        setThemeModeAction = { repo.setThemeMode(it) },
                        refreshQueueAction = { restart -> app.playbackController.refreshQueue(restart) },
                        refreshModelStateAction = { app.supertonicModelManager.refreshState() },
                        startModelDownloadAction = { app.supertonicModelManager.startDownload() },
                        cancelModelDownloadAction = { app.supertonicModelManager.cancelDownload() },
                        deleteModelAction = {
                            app.supertonicOfflineTtsEngine.release()
                            app.supertonicModelManager.deleteModel()
                        },
                        testSupertonicVoiceAction = { speakerId ->
                            val previewFile = File(app.cacheDir, "supertonic_preview.wav")
                            app.supertonicOfflineTtsEngine.synthesizeToFile(
                                text = "Привет! Это проверка офлайн-синтеза речи Supertonic 3 на русском языке.",
                                language = "ru",
                                voiceId = speakerId.toString(),
                                outputFile = previewFile,
                            )
                        },
                        getCacheSizeBytesAction = { app.audioCacheManager.totalSizeBytes() },
                        clearAudioCacheAction = {
                            app.audioCacheManager.clearAll()
                            app.database.documentDao().resetAllAudioCachedCounts()
                        },
                        exportBackupJsonAction = { BackupManager.exportJson(app.database) },
                        importBackupJsonAction = { rawJson ->
                            val s = BackupManager.importJson(app.database, rawJson)
                            "Импортировано: ${s.documentsAdded} док. (объед. ${s.documentsMerged}), ${s.bookmarksAdded} закл., ${s.rulesAdded} правил"
                        },
                        readLastCrashAction = { CrashLogManager.readLastCrash(app) },
                        clearLastCrashAction = { CrashLogManager.clearLastCrash(app) },
                        exportBackupToStreamAction = { out -> BackupManager.exportToStream(app.database, out) },
                        importBackupFromStreamAction = { input ->
                            val s = BackupManager.importFromStream(app.database, input)
                            "Импортировано: ${s.documentsAdded} док. (объед. ${s.documentsMerged}), ${s.bookmarksAdded} закл., ${s.rulesAdded} правил"
                        },
                        setGoogleApiKeyWithConsentAction = { key, allowPlain ->
                            repo.setGoogleApiKey(key, allowPlaintextFallback = allowPlain)
                        },
                        playbackStateFlow = app.playbackController.state,
                        resetTtsSessionAction = { clearCache -> app.playbackController.resetTtsSession(clearCache) },
                    ) as T
                }
            }
    }
}
