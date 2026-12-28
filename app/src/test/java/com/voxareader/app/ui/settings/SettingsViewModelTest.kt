package com.voxareader.app.ui.settings

import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.data.prefs.TtsEngineChoice
import com.voxareader.app.tts.ModelDownloadState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createVm(
        settingsFlow: MutableStateFlow<AppSettings> = MutableStateFlow(AppSettings()),
        onSetEngine: (TtsEngineChoice) -> Unit = {},
        onSetApiKey: (String) -> Unit = {},
        onRefreshQueue: (Boolean) -> Unit = {},
        cacheSizeRef: () -> Long = { 0L },
        onClearCache: () -> Unit = {},
        crashTextRef: () -> String? = { null },
        onClearCrash: () -> Unit = {},
    ): SettingsViewModel = SettingsViewModel(
        settingsFlow = settingsFlow,
        modelStateFlow = MutableStateFlow(ModelDownloadState.NotInstalled),
        setTtsEngineAction = { eng ->
            onSetEngine(eng)
            settingsFlow.value = settingsFlow.value.copy(ttsEngine = eng)
        },
        setAutoOfflineFallbackAction = {},
        setEdgeVoiceIdAction = {},
        setGoogleApiKeyAction = { key ->
            onSetApiKey(key)
            settingsFlow.value = settingsFlow.value.copy(googleApiKey = key)
        },
        setGoogleVoiceIdAction = {},
        setSupertonicSpeakerIdAction = {},
        setSupertonicStepsAction = {},
        setLocalPrefetchCountAction = {},
        setReaderFontSizeSpAction = {},
        setParagraphPauseMsAction = {},
        setFocusReadingDimmingAction = {},
        setThemeModeAction = {},
        refreshQueueAction = onRefreshQueue,
        refreshModelStateAction = {},
        startModelDownloadAction = {},
        cancelModelDownloadAction = {},
        deleteModelAction = {},
        testSupertonicVoiceAction = { Result.success(File("/tmp/preview.wav")) },
        getCacheSizeBytesAction = { cacheSizeRef() },
        clearAudioCacheAction = { onClearCache() },
        exportBackupJsonAction = { "{}" },
        importBackupJsonAction = { "ok" },
        readLastCrashAction = { crashTextRef() },
        clearLastCrashAction = { onClearCrash() },
        ioDispatcher = testDispatcher,
    )

    @Test
    fun clearAudioCacheResetsSizeAndEmitsConfirmation() = runTest(testDispatcher) {
        var cacheSize = 4_096L
        var cleared = false
        val events = mutableListOf<SettingsEvent>()
        val vm = createVm(
            cacheSizeRef = { cacheSize },
            onClearCache = {
                cleared = true
                cacheSize = 0L
            },
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events.add(it) } }

        vm.refreshDiagnosticsAndCache()
        advanceUntilIdle()
        assertEquals(4_096L, vm.uiState.value.cacheBytes)

        vm.clearAudioCache()
        advanceUntilIdle()
        assertEquals(true, cleared)
        assertEquals(0L, vm.uiState.value.cacheBytes)
        assertEquals(SettingsEvent.ShowMessage("Аудиокэш очищен"), events.last())
    }

    @Test
    fun setTtsEngineAndGoogleApiKeyUpdateStateAndQueue() = runTest(testDispatcher) {
        val refreshed = mutableListOf<Boolean>()
        var savedKey = ""
        val events = mutableListOf<SettingsEvent>()
        val vm = createVm(
            onRefreshQueue = { refreshed.add(it) },
            onSetApiKey = { savedKey = it },
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events.add(it) } }

        vm.setTtsEngine(TtsEngineChoice.SUPERTONIC_OFFLINE)
        advanceUntilIdle()
        assertEquals(TtsEngineChoice.SUPERTONIC_OFFLINE, vm.uiState.value.settings.ttsEngine)
        assertEquals(emptyList<Boolean>(), refreshed)

        vm.setGoogleApiKey("my-secret-key")
        advanceUntilIdle()
        assertEquals("my-secret-key", savedKey)
        assertEquals("my-secret-key", vm.uiState.value.settings.googleApiKey)
        assertEquals(SettingsEvent.ShowMessage("API-ключ сохранён локально"), events.last())
    }

    @Test
    fun clearCrashLogRemovesCrashTextFromState() = runTest(testDispatcher) {
        var crash: String? = "NullPointerException"
        val vm = createVm(
            crashTextRef = { crash },
            onClearCrash = { crash = null },
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        vm.refreshDiagnosticsAndCache()
        advanceUntilIdle()
        assertEquals("NullPointerException", vm.uiState.value.lastCrash)

        vm.clearCrashLog()
        advanceUntilIdle()
        assertNull(vm.uiState.value.lastCrash)
    }

    @Test
    fun promptsUserConsentBeforeSavingPlaintextApiKeyOnKeystoreFailure() = runTest(testDispatcher) {
        val savedCalls = mutableListOf<Pair<String, Boolean>>()
        val vm = SettingsViewModel(
            settingsFlow = MutableStateFlow(AppSettings()),
            modelStateFlow = MutableStateFlow(ModelDownloadState.NotInstalled),
            setTtsEngineAction = {},
            setAutoOfflineFallbackAction = {},
            setEdgeVoiceIdAction = {},
            setGoogleApiKeyAction = {},
            setGoogleVoiceIdAction = {},
            setSupertonicSpeakerIdAction = {},
            setSupertonicStepsAction = {},
            setLocalPrefetchCountAction = {},
            setReaderFontSizeSpAction = {},
            setParagraphPauseMsAction = {},
            setFocusReadingDimmingAction = {},
            setThemeModeAction = {},
            refreshQueueAction = {},
            refreshModelStateAction = {},
            startModelDownloadAction = {},
            cancelModelDownloadAction = {},
            deleteModelAction = {},
            testSupertonicVoiceAction = { Result.success(File("/tmp/preview.wav")) },
            getCacheSizeBytesAction = { 0L },
            clearAudioCacheAction = {},
            exportBackupJsonAction = { "{}" },
            importBackupJsonAction = { "ok" },
            readLastCrashAction = { null },
            clearLastCrashAction = {},
            ioDispatcher = testDispatcher,
            setGoogleApiKeyWithConsentAction = { key, allowPlain ->
                savedCalls.add(key to allowPlain)
                if (!allowPlain) {
                    throw com.voxareader.app.data.prefs.KeystoreUnavailableException("No keystore")
                }
            },
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        vm.setGoogleApiKey("AIzaSySecretKey123456")
        advanceUntilIdle()
        assertEquals(listOf("AIzaSySecretKey123456" to false), savedCalls)
        assertEquals("AIzaSySecretKey123456", vm.uiState.value.pendingPlaintextApiKeyConsent)

        vm.confirmSaveApiKeyWithoutEncryption()
        advanceUntilIdle()
        assertEquals(
            listOf("AIzaSySecretKey123456" to false, "AIzaSySecretKey123456" to true),
            savedCalls,
        )
        assertNull(vm.uiState.value.pendingPlaintextApiKeyConsent)
    }
}
