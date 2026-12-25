package com.voxareader.app.tts

import com.voxareader.app.data.db.PronunciationRuleEntity
import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.data.prefs.TtsEngineChoice
import com.voxareader.app.parser.TextPreprocessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException

class TtsOrchestrator(
    private val cacheManager: AudioCacheManager,
    private val edgeEngine: TtsEngine,
    private val googleEngine: TtsEngine,
    private val systemEngine: TtsEngine,
    private val supertonicEngine: TtsEngine? = null,
    private val isNetworkAvailable: () -> Boolean,
    private val isSupertonicReady: () -> Boolean = { false },
    private val settingsProvider: suspend () -> AppSettings,
    private val rulesProvider: suspend () -> List<PronunciationRuleEntity> = { emptyList() },
    private val synthesisScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {

    private val _engineStatus = MutableStateFlow<PlaybackEngineStatus>(PlaybackEngineStatus.Idle)
    val engineStatus: StateFlow<PlaybackEngineStatus> = _engineStatus.asStateFlow()

    private val inFlightLock = Any()
    private val inFlightTasks = HashMap<String, Deferred<Result<SynthesisResult>>>()

    suspend fun getOrSynthesize(
        docId: Long,
        paragraphIndex: Int,
        rawText: String,
        language: String,
    ): Result<SynthesisResult> {
        val settings = settingsProvider()
        val rules = rulesProvider()
        val preparedText = TextPreprocessor.applyRules(rawText, rules).trim()
        if (preparedText.isEmpty()) {
            return Result.failure(IllegalArgumentException("Пустой абзац"))
        }

        val voiceKeyForEngine: (TtsEngineChoice) -> String = { eng ->
            when (eng) {
                TtsEngineChoice.EDGE -> VoiceCatalog.resolveEdgeVoice(settings.edgeVoiceId, language)
                TtsEngineChoice.GOOGLE_CLOUD -> VoiceCatalog.resolveGoogleVoice(settings.googleVoiceId, language)
                TtsEngineChoice.SUPERTONIC_OFFLINE -> "s${settings.supertonicSpeakerId}_st${settings.supertonicSteps}_${language}_t2"
                TtsEngineChoice.SYSTEM_ANDROID -> "sys_$language"
            }
        }

        val preferredEngine = settings.ttsEngine
        val preferredVoiceKey = voiceKeyForEngine(preferredEngine)
        val preferredExt = engineInstance(preferredEngine)?.fileExtension ?: "mp3"

        // 1. Exact cache hit for currently configured engine & voice
        cacheManager.findExact(docId, paragraphIndex, preferredEngine, preferredVoiceKey, preferredExt)?.let { cached ->
            val label = "Кэш (${shortLabel(preferredEngine)})"
            _engineStatus.value = PlaybackEngineStatus.Active(label, isFallback = false)
            return Result.success(SynthesisResult(cached, preferredEngine, fromCache = true, badgeLabel = label))
        }

        // 2. Deduplicate concurrent synthesis for the exact same paragraph & voice
        val inFlightKey = "$docId:$paragraphIndex:${preferredEngine.name}:$preferredVoiceKey:${preparedText.hashCode()}"
        val deferred = synchronized(inFlightLock) {
            val existing = inFlightTasks[inFlightKey]
            if (existing != null && existing.isActive) {
                existing
            } else {
                lateinit var task: Deferred<Result<SynthesisResult>>
                task = synthesisScope.async(start = CoroutineStart.LAZY) {
                    try {
                        synthesizeInternal(
                            docId = docId,
                            paragraphIndex = paragraphIndex,
                            preparedText = preparedText,
                            language = language,
                            settings = settings,
                            preferredEngine = preferredEngine,
                            voiceKeyForEngine = voiceKeyForEngine,
                        )
                    } finally {
                        synchronized(inFlightLock) {
                            if (inFlightTasks[inFlightKey] === task) {
                                inFlightTasks.remove(inFlightKey)
                            }
                        }
                    }
                }
                inFlightTasks[inFlightKey] = task
                task
            }
        }
        deferred.start()
        return deferred.await()
    }

    private suspend fun synthesizeInternal(
        docId: Long,
        paragraphIndex: Int,
        preparedText: String,
        language: String,
        settings: AppSettings,
        preferredEngine: TtsEngineChoice,
        voiceKeyForEngine: (TtsEngineChoice) -> String,
    ): Result<SynthesisResult> {
        val preferredVoiceKey = voiceKeyForEngine(preferredEngine)
        val preferredExt = engineInstance(preferredEngine)?.fileExtension ?: "mp3"

        // Re-check cache right inside task in case a sibling finished before we started
        cacheManager.findExact(docId, paragraphIndex, preferredEngine, preferredVoiceKey, preferredExt)?.let { cached ->
            val label = "Кэш (${shortLabel(preferredEngine)})"
            _engineStatus.value = PlaybackEngineStatus.Active(label, isFallback = false)
            return Result.success(SynthesisResult(cached, preferredEngine, fromCache = true, badgeLabel = label))
        }

        val online = isNetworkAvailable()

        // If offline and any higher-quality cached audio exists for this paragraph, use it immediately
        if (!online) {
            cacheManager.findAnyForParagraph(docId, paragraphIndex)?.let { (cached, cachedEngine) ->
                val label = "Кэш (${shortLabel(cachedEngine)})"
                _engineStatus.value = PlaybackEngineStatus.Active(label, isFallback = false)
                return Result.success(SynthesisResult(cached, cachedEngine, fromCache = true, badgeLabel = label))
            }
        }

        // Build ordered execution chain
        val chain = buildExecutionChain(preferredEngine, online, settings.autoOfflineFallback)
        if (chain.isEmpty()) {
            // Also check any fallback cache even if online preferred engine unavailable
            cacheManager.findAnyForParagraph(docId, paragraphIndex)?.let { (cached, cachedEngine) ->
                val label = "Кэш (${shortLabel(cachedEngine)})"
                _engineStatus.value = PlaybackEngineStatus.Active(label, isFallback = false)
                return Result.success(SynthesisResult(cached, cachedEngine, fromCache = true, badgeLabel = label))
            }
            val msg = "Нет подключения к интернету и офлайн-резерв отключён"
            _engineStatus.value = PlaybackEngineStatus.Error(msg)
            return Result.failure(IOException(msg))
        }

        var lastError: Throwable? = null
        for ((index, candidate) in chain.withIndex()) {
            val engine = engineInstance(candidate) ?: continue
            val voiceKey = voiceKeyForEngine(candidate)
            val target = cacheManager.targetFile(docId, paragraphIndex, candidate, voiceKey, engine.fileExtension)

            // Check cache for this fallback candidate too
            cacheManager.findExact(docId, paragraphIndex, candidate, voiceKey, engine.fileExtension)?.let { cached ->
                val isFallback = index > 0 || candidate != preferredEngine
                val label = "Кэш (${shortLabel(candidate)})"
                _engineStatus.value = PlaybackEngineStatus.Active(label, isFallback = isFallback)
                return Result.success(SynthesisResult(cached, candidate, fromCache = true, badgeLabel = label))
            }

            val voiceId = when (candidate) {
                TtsEngineChoice.EDGE -> settings.edgeVoiceId
                TtsEngineChoice.GOOGLE_CLOUD -> settings.googleVoiceId
                TtsEngineChoice.SUPERTONIC_OFFLINE -> settings.supertonicSpeakerId.toString()
                TtsEngineChoice.SYSTEM_ANDROID -> "default"
            }

            val result = engine.synthesizeToFile(preparedText, language, voiceId, target)
            if (result.isSuccess) {
                val isFallback = candidate != preferredEngine
                val label = if (isFallback) "${shortLabel(candidate)} (резерв)" else shortLabel(candidate)
                _engineStatus.value = PlaybackEngineStatus.Active(label, isFallback = isFallback)
                return Result.success(
                    SynthesisResult(
                        file = result.getOrThrow(),
                        engineUsed = candidate,
                        fromCache = false,
                        badgeLabel = label,
                    ),
                )
            } else {
                lastError = result.exceptionOrNull()
            }
        }

        val errorMsg = lastError?.message ?: "Не удалось озвучить абзац"
        _engineStatus.value = PlaybackEngineStatus.Error(errorMsg)
        return Result.failure(lastError ?: IOException(errorMsg))
    }

    private fun buildExecutionChain(
        preferred: TtsEngineChoice,
        online: Boolean,
        autoOfflineFallback: Boolean,
    ): List<TtsEngineChoice> {
        val list = mutableListOf<TtsEngineChoice>()
        when (preferred) {
            TtsEngineChoice.EDGE -> {
                if (online) list.add(TtsEngineChoice.EDGE)
            }
            TtsEngineChoice.GOOGLE_CLOUD -> {
                if (online) list.add(TtsEngineChoice.GOOGLE_CLOUD)
            }
            TtsEngineChoice.SUPERTONIC_OFFLINE -> {
                if (supertonicEngine != null && isSupertonicReady()) {
                    list.add(TtsEngineChoice.SUPERTONIC_OFFLINE)
                }
            }
            TtsEngineChoice.SYSTEM_ANDROID -> {
                list.add(TtsEngineChoice.SYSTEM_ANDROID)
            }
        }

        if (autoOfflineFallback || preferred == TtsEngineChoice.SUPERTONIC_OFFLINE && list.isEmpty()) {
            if (supertonicEngine != null && isSupertonicReady() && TtsEngineChoice.SUPERTONIC_OFFLINE !in list) {
                list.add(TtsEngineChoice.SUPERTONIC_OFFLINE)
            }
            if (TtsEngineChoice.SYSTEM_ANDROID !in list) {
                list.add(TtsEngineChoice.SYSTEM_ANDROID)
            }
        }
        return list
    }

    private fun engineInstance(choice: TtsEngineChoice): TtsEngine? = when (choice) {
        TtsEngineChoice.EDGE -> edgeEngine
        TtsEngineChoice.GOOGLE_CLOUD -> googleEngine
        TtsEngineChoice.SUPERTONIC_OFFLINE -> supertonicEngine
        TtsEngineChoice.SYSTEM_ANDROID -> systemEngine
    }

    private fun shortLabel(choice: TtsEngineChoice): String = when (choice) {
        TtsEngineChoice.EDGE -> "Edge Neural"
        TtsEngineChoice.GOOGLE_CLOUD -> "Google TTS"
        TtsEngineChoice.SUPERTONIC_OFFLINE -> "Supertonic 3"
        TtsEngineChoice.SYSTEM_ANDROID -> "Системный TTS"
    }
}
