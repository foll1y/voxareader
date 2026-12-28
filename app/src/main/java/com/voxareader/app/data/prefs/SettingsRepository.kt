package com.voxareader.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "voxareader_settings")

enum class TtsEngineChoice(val displayName: String) {
    EDGE("Microsoft Edge Neural"),
    GOOGLE_CLOUD("Google Cloud TTS"),
    SUPERTONIC_OFFLINE("Supertonic 3 (офлайн)"),
    SYSTEM_ANDROID("Системный TTS Android"),
}

enum class ThemeMode(val displayName: String) {
    SYSTEM("Системная"),
    DARK("Тёмная"),
    LIGHT("Светлая"),
}

enum class ReaderTapMode(val label: String) {
    IMMERSIVE("Скрыть панели"),
    NONE("Ничего"),
    PLAY("Озвучить абзац"),
}

enum class ParagraphPausePreset(
    val ms: Int,
    val label: String,
    val shortLabel: String,
) {
    SEAMLESS(100, "Бесшовно", "0.1 с"),
    SHORT(250, "Короткая", "0.25 с"),
    NORMAL(450, "Обычная", "0.45 с"),
    ;

    companion object {
        fun fromMs(ms: Int): ParagraphPausePreset = when {
            ms <= 160 -> SEAMLESS
            ms <= 340 -> SHORT
            else -> NORMAL
        }
    }
}

enum class LocalBufferPreset(
    val count: Int,
    val label: String,
) {
    FIVE(5, "5 абз."),
    FIFTEEN(15, "15 абз."),
    THIRTY(30, "30 абз."),
    CHAPTER(-1, "Вся глава"),
}

fun formatLocalBufferLabel(count: Int): String = if (count < 0) "Вся глава" else "$count абз."

data class AppSettings(
    val ttsEngine: TtsEngineChoice = TtsEngineChoice.EDGE,
    val edgeVoiceId: String = "ru-RU-SvetlanaNeural",
    val googleApiKey: String = "",
    val googleVoiceId: String = "ru-RU-Chirp3-HD-Charon",
    val supertonicSpeakerId: Int = 0,
    val supertonicSteps: Int = 5,
    val autoOfflineFallback: Boolean = true,
    val playbackSpeed: Float = 1.0f,
    val prefetchCount: Int = 3,
    val localPrefetchCount: Int = 15,
    val paragraphPauseMs: Int = ParagraphPausePreset.SEAMLESS.ms,
    val focusReadingDimming: Boolean = true,
    val readerFontSizeSp: Int = 18,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val readerTapMode: ReaderTapMode = ReaderTapMode.IMMERSIVE,
)

class SettingsRepository internal constructor(
    private val context: Context,
    private val apiKeyStore: SecureApiKeyStore,
) {
    constructor(context: Context) : this(context, SecureApiKeyStore(context))

    private object Keys {
        val TTS_ENGINE = stringPreferencesKey("tts_engine")
        val EDGE_VOICE_ID = stringPreferencesKey("edge_voice_id")
        val GOOGLE_API_KEY = stringPreferencesKey("google_api_key")
        val GOOGLE_VOICE_ID = stringPreferencesKey("google_voice_id")
        val SUPERTONIC_SPEAKER_ID = intPreferencesKey("supertonic_speaker_id")
        val SUPERTONIC_STEPS = intPreferencesKey("supertonic_steps")
        val AUTO_OFFLINE_FALLBACK = booleanPreferencesKey("auto_offline_fallback")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val PREFETCH_COUNT = intPreferencesKey("prefetch_count")
        val LOCAL_PREFETCH_COUNT = intPreferencesKey("local_prefetch_count")
        val PARAGRAPH_PAUSE_MS = intPreferencesKey("paragraph_pause_ms")
        val FOCUS_READING_DIMMING = booleanPreferencesKey("focus_reading_dimming")
        val READER_FONT_SIZE_SP = intPreferencesKey("reader_font_size_sp")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val READER_TAP_MODE = stringPreferencesKey("reader_tap_mode")
    }

    private val apiKeyFlow = MutableStateFlow(apiKeyStore.read())
    private val migrationMutex = Mutex()
    @Volatile
    private var legacyMigrated = false

    val settingsFlow: Flow<AppSettings> = combine(
        context.dataStore.data,
        apiKeyFlow,
    ) { prefs, secureKey ->
        val rawLocal = prefs[Keys.LOCAL_PREFETCH_COUNT] ?: 15
        val legacyKey = prefs[Keys.GOOGLE_API_KEY]
        AppSettings(
            ttsEngine = prefs[Keys.TTS_ENGINE]
                ?.let { runCatching { TtsEngineChoice.valueOf(it) }.getOrNull() }
                ?: TtsEngineChoice.EDGE,
            edgeVoiceId = prefs[Keys.EDGE_VOICE_ID] ?: "ru-RU-SvetlanaNeural",
            googleApiKey = secureKey.ifEmpty { legacyKey.orEmpty() },
            googleVoiceId = prefs[Keys.GOOGLE_VOICE_ID] ?: "ru-RU-Chirp3-HD-Charon",
            supertonicSpeakerId = (prefs[Keys.SUPERTONIC_SPEAKER_ID] ?: 0).coerceIn(0, 9),
            supertonicSteps = (prefs[Keys.SUPERTONIC_STEPS] ?: 5).coerceIn(4, 10),
            autoOfflineFallback = prefs[Keys.AUTO_OFFLINE_FALLBACK] ?: true,
            playbackSpeed = (prefs[Keys.PLAYBACK_SPEED] ?: 1.0f).coerceIn(0.6f, 2.5f),
            prefetchCount = (prefs[Keys.PREFETCH_COUNT] ?: 3).coerceIn(1, 6),
            localPrefetchCount = if (rawLocal < 0) -1 else rawLocal.coerceIn(3, 50),
            paragraphPauseMs = (prefs[Keys.PARAGRAPH_PAUSE_MS] ?: ParagraphPausePreset.SEAMLESS.ms)
                .coerceIn(0, 1000),
            focusReadingDimming = prefs[Keys.FOCUS_READING_DIMMING] ?: true,
            readerFontSizeSp = (prefs[Keys.READER_FONT_SIZE_SP] ?: 18).coerceIn(13, 28),
            themeMode = prefs[Keys.THEME_MODE]
                ?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                ?: ThemeMode.SYSTEM,
            readerTapMode = prefs[Keys.READER_TAP_MODE]
                ?.let { runCatching { ReaderTapMode.valueOf(it) }.getOrNull() }
                ?: ReaderTapMode.IMMERSIVE,
        )
    }

    private suspend fun ensureLegacyKeyMigrated() {
        if (legacyMigrated) return
        migrationMutex.withLock {
            if (legacyMigrated) return
            val existingState = apiKeyStore.readResult()
            if (existingState is ApiKeyReadResult.Success && !existingState.isEncrypted) {
                apiKeyStore.migratePlaintextToEncrypted()
            }
            val prefs = context.dataStore.data.first()
            val legacyKey = prefs[Keys.GOOGLE_API_KEY]
            if (legacyKey != null) {
                val trimmed = legacyKey.trim()
                if (apiKeyStore.hasEncryptedFile()) {
                    // Never overwrite an existing encrypted key file during legacy migration
                    val postCheck = apiKeyStore.readResult()
                    if (postCheck is ApiKeyReadResult.Success) {
                        apiKeyFlow.value = postCheck.apiKey
                        context.dataStore.edit { it.remove(Keys.GOOGLE_API_KEY) }
                        legacyMigrated = true
                    }
                    return@withLock
                }
                if (trimmed.isNotEmpty()) {
                    try {
                        apiKeyStore.write(trimmed, allowPlaintextFallback = false)
                        apiKeyFlow.value = trimmed
                        context.dataStore.edit { it.remove(Keys.GOOGLE_API_KEY) }
                        legacyMigrated = true
                    } catch (_: KeystoreUnavailableException) {
                        // Preserve legacy DataStore key until Keystore succeeds or user explicitly saves
                    }
                } else {
                    context.dataStore.edit { it.remove(Keys.GOOGLE_API_KEY) }
                    legacyMigrated = true
                }
            } else {
                if (existingState is ApiKeyReadResult.Success) {
                    apiKeyFlow.value = existingState.apiKey
                }
                legacyMigrated = true
            }
        }
    }

    suspend fun currentSettings(): AppSettings {
        ensureLegacyKeyMigrated()
        return settingsFlow.first()
    }

    suspend fun getGoogleApiKey(): String {
        ensureLegacyKeyMigrated()
        return apiKeyFlow.value
    }

    suspend fun setTtsEngine(engine: TtsEngineChoice) {
        context.dataStore.edit { it[Keys.TTS_ENGINE] = engine.name }
    }

    suspend fun setEdgeVoiceId(voiceId: String) {
        context.dataStore.edit { it[Keys.EDGE_VOICE_ID] = voiceId }
    }

    suspend fun setGoogleApiKey(apiKey: String, allowPlaintextFallback: Boolean = false) {
        val trimmed = apiKey.trim()
        apiKeyStore.write(trimmed, allowPlaintextFallback = allowPlaintextFallback)
        apiKeyFlow.value = trimmed
        context.dataStore.edit { it.remove(Keys.GOOGLE_API_KEY) }
        legacyMigrated = true
    }

    suspend fun setGoogleVoiceId(voiceId: String) {
        context.dataStore.edit { it[Keys.GOOGLE_VOICE_ID] = voiceId }
    }

    suspend fun setSupertonicSpeakerId(speakerId: Int) {
        context.dataStore.edit { it[Keys.SUPERTONIC_SPEAKER_ID] = speakerId.coerceIn(0, 9) }
    }

    suspend fun setSupertonicSteps(steps: Int) {
        context.dataStore.edit { it[Keys.SUPERTONIC_STEPS] = steps.coerceIn(4, 10) }
    }

    suspend fun setAutoOfflineFallback(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_OFFLINE_FALLBACK] = enabled }
    }

    suspend fun setPlaybackSpeed(speed: Float) {
        context.dataStore.edit { it[Keys.PLAYBACK_SPEED] = speed.coerceIn(0.6f, 2.5f) }
    }

    suspend fun setPrefetchCount(count: Int) {
        context.dataStore.edit { it[Keys.PREFETCH_COUNT] = count.coerceIn(1, 6) }
    }

    suspend fun setLocalPrefetchCount(count: Int) {
        val normalized = if (count < 0) -1 else count.coerceIn(3, 50)
        context.dataStore.edit { it[Keys.LOCAL_PREFETCH_COUNT] = normalized }
    }

    suspend fun setParagraphPauseMs(pauseMs: Int) {
        context.dataStore.edit { it[Keys.PARAGRAPH_PAUSE_MS] = pauseMs.coerceIn(0, 1000) }
    }

    suspend fun setFocusReadingDimming(enabled: Boolean) {
        context.dataStore.edit { it[Keys.FOCUS_READING_DIMMING] = enabled }
    }

    suspend fun setReaderFontSizeSp(sizeSp: Int) {
        context.dataStore.edit { it[Keys.READER_FONT_SIZE_SP] = sizeSp.coerceIn(13, 28) }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setReaderTapMode(mode: ReaderTapMode) {
        context.dataStore.edit { it[Keys.READER_TAP_MODE] = mode.name }
    }
}
