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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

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
    private val onCacheEvicted: (suspend (Set<Long>) -> Unit)? = null,
) {

    private class InFlightEntry(
        val docId: Long,
        val task: Deferred<Result<SynthesisResult>>,
        val waiters: AtomicInteger = AtomicInteger(0),
        val started: AtomicBoolean = AtomicBoolean(false),
    )

    private val _engineStatus = MutableStateFlow<PlaybackEngineStatus>(PlaybackEngineStatus.Idle)
    val engineStatus: StateFlow<PlaybackEngineStatus> = _engineStatus.asStateFlow()

    private val inFlightLock = Any()
    private val inFlightTasks = HashMap<String, InFlightEntry>()

    fun cancelPendingForDocument(docId: Long) {
        synchronized(inFlightLock) {
            val iterator = inFlightTasks.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next().value
                if (entry.docId == docId && !entry.started.get()) {
                    entry.task.cancel()
                    iterator.remove()
                }
            }
        }
    }

    suspend fun getOrSynthesize(
        docId: Long,
        paragraphIndex: Int,
        rawText: String,
        language: String,
        priority: SynthesisPriority = SynthesisPriority.HIGH,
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
                TtsEngineChoice.SUPERTONIC_OFFLINE -> "s${settings.supertonicSpeakerId}_st${settings.supertonicSteps}_${language}_t3"
                TtsEngineChoice.SYSTEM_ANDROID -> "sys_$language"
            }
        }

        val preferredEngine = settings.ttsEngine
        val preferredVoiceKey = voiceKeyForEngine(preferredEngine)
        val preferredExt = engineInstance(preferredEngine)?.fileExtension ?: "mp3"

        // 1. Exact cache hit for currently configured engine, voice & prepared text
        cacheManager.findExact(docId, paragraphIndex, preferredEngine, preferredVoiceKey, preparedText, preferredExt)?.let { cached ->
            val label = "Кэш (${shortLabel(preferredEngine)})"
            _engineStatus.value = PlaybackEngineStatus.Active(label, isFallback = false)
            return Result.success(SynthesisResult(cached, preferredEngine, fromCache = true, badgeLabel = label))
        }

        // 2. Deduplicate concurrent synthesis for the exact same paragraph, voice & prepared text
        val inFlightKey = "$docId:$paragraphIndex:${preferredEngine.name}:$preferredVoiceKey:${cacheManager.shortHash(preparedText)}"
        val entry = synchronized(inFlightLock) {
            val existing = inFlightTasks[inFlightKey]
            if (existing != null && existing.task.isActive) {
                existing.waiters.incrementAndGet()
                existing
            } else {
                lateinit var created: InFlightEntry
                val task = synthesisScope.async(start = CoroutineStart.LAZY) {
                    try {
                        synthesizeInternal(
                            docId = docId,
                            paragraphIndex = paragraphIndex,
                            preparedText = preparedText,
                            language = language,
                            settings = settings,
                            preferredEngine = preferredEngine,
                            voiceKeyForEngine = voiceKeyForEngine,
                            priority = priority,
                            startedFlag = created.started,
                        )
                    } finally {
                        synchronized(inFlightLock) {
                            if (inFlightTasks[inFlightKey] === created) {
                                inFlightTasks.remove(inFlightKey)
                            }
                        }
                    }
                }
                created = InFlightEntry(
                    docId = docId,
                    task = task,
                    waiters = AtomicInteger(1),
                )
                inFlightTasks[inFlightKey] = created
                created
            }
        }
        entry.task.start()
        return try {
            entry.task.await()
        } finally {
            if (entry.waiters.decrementAndGet() <= 0 && !entry.started.get()) {
                entry.task.cancel()
            }
        }
    }

    private suspend fun synthesizeInternal(
        docId: Long,
        paragraphIndex: Int,
        preparedText: String,
        language: String,
        settings: AppSettings,
        preferredEngine: TtsEngineChoice,
        voiceKeyForEngine: (TtsEngineChoice) -> String,
        priority: SynthesisPriority,
        startedFlag: AtomicBoolean,
    ): Result<SynthesisResult> {
        val preferredVoiceKey = voiceKeyForEngine(preferredEngine)
        val preferredExt = engineInstance(preferredEngine)?.fileExtension ?: "mp3"

        // Re-check cache right inside task in case a sibling finished before we started
        cacheManager.findExact(docId, paragraphIndex, preferredEngine, preferredVoiceKey, preparedText, preferredExt)?.let { cached ->
            val label = "Кэш (${shortLabel(preferredEngine)})"
            _engineStatus.value = PlaybackEngineStatus.Active(label, isFallback = false)
            return Result.success(SynthesisResult(cached, preferredEngine, fromCache = true, badgeLabel = label))
        }

        val online = isNetworkAvailable()

        // If offline and any higher-quality cached audio exists matching current preparedText, use it immediately
        if (!online) {
            cacheManager.findAnyForParagraph(docId, paragraphIndex, preparedText)?.let { (cached, cachedEngine) ->
                val label = "Кэш (${shortLabel(cachedEngine)})"
                _engineStatus.value = PlaybackEngineStatus.Active(label, isFallback = false)
                return Result.success(SynthesisResult(cached, cachedEngine, fromCache = true, badgeLabel = label))
            }
        }

        // Build ordered execution chain
        val chain = buildExecutionChain(preferredEngine, online, settings.autoOfflineFallback)
        if (chain.isEmpty()) {
            // Also check any fallback cache matching current preparedText even if online preferred engine unavailable
            cacheManager.findAnyForParagraph(docId, paragraphIndex, preparedText)?.let { (cached, cachedEngine) ->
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
            val target = cacheManager.targetFile(docId, paragraphIndex, candidate, voiceKey, preparedText, engine.fileExtension)

            // Check cache for this fallback candidate too
            cacheManager.findExact(docId, paragraphIndex, candidate, voiceKey, preparedText, engine.fileExtension)?.let { cached ->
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

            startedFlag.set(true)
            val result = if (candidate == TtsEngineChoice.SUPERTONIC_OFFLINE && engine is SupertonicOfflineTtsEngine) {
                engine.synthesizeToFile(preparedText, language, voiceId, target, priority = priority)
            } else {
                engine.synthesizeToFile(preparedText, language, voiceId, target)
            }
            if (result.isSuccess) {
                val outFile = result.getOrThrow()
                cacheManager.removeStaleVariants(docId, paragraphIndex, candidate, voiceKey, outFile)
                val evicted = cacheManager.evictIfNeeded(protectedDocId = docId)
                if (evicted.isNotEmpty()) {
                    onCacheEvicted?.invoke(evicted)
                }
                val isFallback = candidate != preferredEngine
                val label = if (isFallback) "${shortLabel(candidate)} (резерв)" else shortLabel(candidate)
                _engineStatus.value = PlaybackEngineStatus.Active(label, isFallback = isFallback)
                return Result.success(
                    SynthesisResult(
                        file = outFile,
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
