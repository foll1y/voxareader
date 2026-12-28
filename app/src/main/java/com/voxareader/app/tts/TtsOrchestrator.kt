package com.voxareader.app.tts

import com.voxareader.app.data.db.PronunciationRuleEntity
import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.data.prefs.TtsEngineChoice
import com.voxareader.app.parser.TextPreprocessor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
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
    private val onCacheEvicted: (suspend (Set<Long>) -> Unit)? = null,
) {

    private class InFlightEntry(
        val key: String,
        val docId: Long,
        val paragraphIndex: Int,
        val docGeneration: Long,
        val priorityToken: PriorityToken,
        var state: SynthesisTaskState = SynthesisTaskState.Created,
        var waiters: Int = 1,
        var cancelledExternally: Boolean = false,
    ) {
        lateinit var task: Deferred<Result<SynthesisResult>>
    }

    private val _engineStatus = MutableStateFlow<PlaybackEngineStatus>(PlaybackEngineStatus.Idle)
    val engineStatus: StateFlow<PlaybackEngineStatus> = _engineStatus.asStateFlow()

    private val inFlightLock = Any()
    private val inFlightTasks = HashMap<String, InFlightEntry>()
    private val documentGenerations = HashMap<Long, Long>()

    fun cancelPendingForDocument(docId: Long) {
        val toCancel = mutableListOf<Deferred<Result<SynthesisResult>>>()
        synchronized(inFlightLock) {
            val iterator = inFlightTasks.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next().value
                if (entry.docId == docId && entry.state.isPending()) {
                    entry.state = SynthesisTaskState.Cancelled
                    entry.cancelledExternally = true
                    toCancel.add(entry.task)
                    iterator.remove()
                }
            }
        }
        toCancel.forEach { it.cancel() }
    }

    fun cancelForDocument(docId: Long, includeRunning: Boolean = true) {
        val toCancel = mutableListOf<Deferred<Result<SynthesisResult>>>()
        synchronized(inFlightLock) {
            documentGenerations[docId] = (documentGenerations[docId] ?: 0L) + 1L
            val iterator = inFlightTasks.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next().value
                val shouldCancel = entry.docId == docId && (includeRunning || entry.state.isPending())
                if (shouldCancel) {
                    entry.state = SynthesisTaskState.Cancelled
                    entry.cancelledExternally = true
                    toCancel.add(entry.task)
                    iterator.remove()
                }
            }
        }
        toCancel.forEach { it.cancel() }
    }

    internal fun debugTaskState(docId: Long, paragraphIndex: Int): SynthesisTaskState? {
        synchronized(inFlightLock) {
            return inFlightTasks.values
                .firstOrNull { it.docId == docId && it.paragraphIndex == paragraphIndex }
                ?.state
        }
    }

    internal fun debugWaiterCount(docId: Long, paragraphIndex: Int): Int {
        synchronized(inFlightLock) {
            return inFlightTasks.values
                .firstOrNull { it.docId == docId && it.paragraphIndex == paragraphIndex }
                ?.waiters ?: 0
        }
    }

    internal fun debugInFlightCount(): Int = synchronized(inFlightLock) { inFlightTasks.size }

    suspend fun getOrSynthesize(
        docId: Long,
        paragraphIndex: Int,
        rawText: String,
        language: String,
        priority: SynthesisPriority = SynthesisPriority.HIGH,
    ): Result<SynthesisResult> {
        val currentDocGen = synchronized(inFlightLock) { documentGenerations[docId] ?: 0L }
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
            if (isDocumentGenerationStale(docId, currentDocGen)) {
                return Result.failure(CancellationException("Синтез отменён для устаревшего документа"))
            }
            val label = "Кэш (${shortLabel(preferredEngine)})"
            _engineStatus.value = PlaybackEngineStatus.Active(label, isFallback = false)
            return Result.success(SynthesisResult(cached, preferredEngine, fromCache = true, badgeLabel = label))
        }

        // 2. Deduplicate concurrent synthesis for the exact same paragraph, voice & prepared text
        val inFlightKey = "$docId:$paragraphIndex:${preferredEngine.name}:$preferredVoiceKey:${cacheManager.shortHash(preparedText)}"
        var shouldPromote = false
        val entry = synchronized(inFlightLock) {
            val latestDocGen = documentGenerations[docId] ?: 0L
            if (latestDocGen != currentDocGen) {
                return Result.failure(CancellationException("Синтез отменён для устаревшего документа"))
            }
            val existing = inFlightTasks[inFlightKey]
            if (existing != null &&
                existing.docGeneration == currentDocGen &&
                !existing.cancelledExternally &&
                existing.state.isActive() &&
                existing.task.isActive
            ) {
                existing.waiters++
                if (priority == SynthesisPriority.HIGH) {
                    shouldPromote = true
                }
                existing
            } else {
                val created = InFlightEntry(
                    key = inFlightKey,
                    docId = docId,
                    paragraphIndex = paragraphIndex,
                    docGeneration = currentDocGen,
                    priorityToken = PriorityToken(priority),
                    state = SynthesisTaskState.Created,
                    waiters = 1,
                )
                val task = synthesisScope.async(start = CoroutineStart.LAZY) {
                    try {
                        synthesizeInternal(
                            entry = created,
                            preparedText = preparedText,
                            language = language,
                            settings = settings,
                            preferredEngine = preferredEngine,
                            voiceKeyForEngine = voiceKeyForEngine,
                        )
                    } catch (e: CancellationException) {
                        markTerminalState(created, SynthesisTaskState.Cancelled)
                        throw e
                    } catch (e: Throwable) {
                        markTerminalState(created, SynthesisTaskState.Failed)
                        throw e
                    } finally {
                        synchronized(inFlightLock) {
                            if (created.state.isActive()) {
                                created.state = SynthesisTaskState.Cancelled
                            }
                            if (inFlightTasks[inFlightKey] === created) {
                                inFlightTasks.remove(inFlightKey)
                            }
                        }
                    }
                }
                created.task = task
                inFlightTasks[inFlightKey] = created
                created
            }
        }

        if (shouldPromote) {
            entry.priorityToken.promoteTo(SynthesisPriority.HIGH)
        }

        val result = try {
            entry.task.start()
            entry.task.await()
        } finally {
            var taskToCancel: Deferred<Result<SynthesisResult>>? = null
            synchronized(inFlightLock) {
                entry.waiters = (entry.waiters - 1).coerceAtLeast(0)
                if (entry.waiters == 0 && entry.state.isActive()) {
                    entry.state = SynthesisTaskState.Cancelled
                    entry.cancelledExternally = true
                    if (inFlightTasks[inFlightKey] === entry) {
                        inFlightTasks.remove(inFlightKey)
                    }
                    taskToCancel = entry.task
                }
            }
            taskToCancel?.cancel()
        }

        val invalidated = synchronized(inFlightLock) {
            entry.cancelledExternally || entry.docGeneration != (documentGenerations[docId] ?: 0L)
        }
        return if (invalidated) {
            Result.failure(CancellationException("Синтез отменён для устаревшего документа"))
        } else {
            result
        }
    }

    private suspend fun synthesizeInternal(
        entry: InFlightEntry,
        preparedText: String,
        language: String,
        settings: AppSettings,
        preferredEngine: TtsEngineChoice,
        voiceKeyForEngine: (TtsEngineChoice) -> String,
    ): Result<SynthesisResult> {
        val docId = entry.docId
        val paragraphIndex = entry.paragraphIndex
        ensureEntryActive(entry)

        val preferredVoiceKey = voiceKeyForEngine(preferredEngine)
        val preferredExt = engineInstance(preferredEngine)?.fileExtension ?: "mp3"

        val configuredVoiceId: (TtsEngineChoice) -> String = { eng ->
            when (eng) {
                TtsEngineChoice.EDGE -> VoiceCatalog.resolveEdgeVoice(settings.edgeVoiceId, language)
                TtsEngineChoice.GOOGLE_CLOUD -> VoiceCatalog.resolveGoogleVoice(settings.googleVoiceId, language)
                TtsEngineChoice.SUPERTONIC_OFFLINE -> settings.supertonicSpeakerId.toString()
                TtsEngineChoice.SYSTEM_ANDROID -> "default"
            }
        }

        // Re-check cache right inside task in case a sibling finished before we started
        cacheManager.findExact(docId, paragraphIndex, preferredEngine, preferredVoiceKey, preparedText, preferredExt)?.let { cached ->
            ensureEntryActive(entry)
            markTerminalState(entry, SynthesisTaskState.Completed)
            val label = "Кэш (${shortLabel(preferredEngine)})"
            val voiceLabel = VoiceCatalog.shortVoiceLabel(preferredEngine, configuredVoiceId(preferredEngine))
            updateStatusIfActive(entry, PlaybackEngineStatus.Active(label, isFallback = false))
            return Result.success(
                SynthesisResult(
                    file = cached,
                    engineUsed = preferredEngine,
                    fromCache = true,
                    badgeLabel = label,
                    voiceLabel = voiceLabel,
                    isFallback = false,
                ),
            )
        }

        val online = isNetworkAvailable()

        // If offline and any higher-quality cached audio exists matching current preparedText, use it immediately
        if (!online) {
            cacheManager.findAnyForParagraph(docId, paragraphIndex, preparedText)?.let { (cached, cachedEngine) ->
                ensureEntryActive(entry)
                markTerminalState(entry, SynthesisTaskState.Completed)
                val label = "Кэш (${shortLabel(cachedEngine)})"
                val isFallback = cachedEngine != preferredEngine
                val voiceLabel = VoiceCatalog.shortVoiceLabel(cachedEngine, configuredVoiceId(cachedEngine))
                updateStatusIfActive(entry, PlaybackEngineStatus.Active(label, isFallback = isFallback))
                return Result.success(
                    SynthesisResult(
                        file = cached,
                        engineUsed = cachedEngine,
                        fromCache = true,
                        badgeLabel = label,
                        voiceLabel = voiceLabel,
                        isFallback = isFallback,
                    ),
                )
            }
        }

        // Build ordered execution chain
        val chain = buildExecutionChain(preferredEngine, online, settings.autoOfflineFallback)
        if (chain.isEmpty()) {
            // Also check any fallback cache matching current preparedText even if online preferred engine unavailable
            cacheManager.findAnyForParagraph(docId, paragraphIndex, preparedText)?.let { (cached, cachedEngine) ->
                ensureEntryActive(entry)
                markTerminalState(entry, SynthesisTaskState.Completed)
                val label = "Кэш (${shortLabel(cachedEngine)})"
                val isFallback = cachedEngine != preferredEngine
                val voiceLabel = VoiceCatalog.shortVoiceLabel(cachedEngine, configuredVoiceId(cachedEngine))
                updateStatusIfActive(entry, PlaybackEngineStatus.Active(label, isFallback = isFallback))
                return Result.success(
                    SynthesisResult(
                        file = cached,
                        engineUsed = cachedEngine,
                        fromCache = true,
                        badgeLabel = label,
                        voiceLabel = voiceLabel,
                        isFallback = isFallback,
                    ),
                )
            }
            markTerminalState(entry, SynthesisTaskState.Failed)
            val msg = "Нет подключения к интернету и офлайн-резерв отключён"
            if (entry.priorityToken.priority == SynthesisPriority.HIGH) {
                updateStatusIfActive(entry, PlaybackEngineStatus.Error(msg))
            }
            return Result.failure(IOException(msg))
        }

        var lastError: Throwable? = null
        for ((index, candidate) in chain.withIndex()) {
            ensureEntryActive(entry)
            val engine = engineInstance(candidate) ?: continue
            val voiceKey = voiceKeyForEngine(candidate)
            val target = cacheManager.targetFile(docId, paragraphIndex, candidate, voiceKey, preparedText, engine.fileExtension)
            val voiceId = configuredVoiceId(candidate)
            val voiceLabel = VoiceCatalog.shortVoiceLabel(candidate, voiceId)

            // Check cache for this fallback candidate too
            cacheManager.findExact(docId, paragraphIndex, candidate, voiceKey, preparedText, engine.fileExtension)?.let { cached ->
                ensureEntryActive(entry)
                markTerminalState(entry, SynthesisTaskState.Completed)
                val isFallback = index > 0 || candidate != preferredEngine
                val label = "Кэш (${shortLabel(candidate)})"
                updateStatusIfActive(entry, PlaybackEngineStatus.Active(label, isFallback = isFallback))
                return Result.success(
                    SynthesisResult(
                        file = cached,
                        engineUsed = candidate,
                        fromCache = true,
                        badgeLabel = label,
                        voiceLabel = voiceLabel,
                        isFallback = isFallback,
                    ),
                )
            }

            val rawVoiceId = when (candidate) {
                TtsEngineChoice.EDGE -> settings.edgeVoiceId
                TtsEngineChoice.GOOGLE_CLOUD -> settings.googleVoiceId
                TtsEngineChoice.SUPERTONIC_OFFLINE -> settings.supertonicSpeakerId.toString()
                TtsEngineChoice.SYSTEM_ANDROID -> "default"
            }

            val result = if (engine is PriorityAwareTtsEngine) {
                engine.synthesizeToFile(
                    text = preparedText,
                    language = language,
                    voiceId = rawVoiceId,
                    outputFile = target,
                    priorityToken = entry.priorityToken,
                    onStateChanged = { newState -> updateEntryState(entry, newState) },
                )
            } else {
                updateEntryState(entry, SynthesisTaskState.Running)
                engine.synthesizeToFile(preparedText, language, rawVoiceId, target)
            }

            val err = result.exceptionOrNull()
            if (err is CancellationException) {
                throw err
            }

            if (result.isSuccess) {
                val outFile = result.getOrThrow()
                if (isEntryInvalidated(entry) || !currentCoroutineContext().isActive) {
                    markTerminalState(entry, SynthesisTaskState.Cancelled)
                    throw CancellationException("Задача синтеза отменена")
                }
                cacheManager.removeStaleVariants(docId, paragraphIndex, candidate, voiceKey, outFile)
                val evicted = cacheManager.evictIfNeeded(protectedDocId = docId)
                if (evicted.isNotEmpty()) {
                    onCacheEvicted?.invoke(evicted)
                }
                markTerminalState(entry, SynthesisTaskState.Completed)
                val isFallback = candidate != preferredEngine
                val label = if (isFallback) "${shortLabel(candidate)} (резерв)" else shortLabel(candidate)
                updateStatusIfActive(entry, PlaybackEngineStatus.Active(label, isFallback = isFallback))
                return Result.success(
                    SynthesisResult(
                        file = outFile,
                        engineUsed = candidate,
                        fromCache = false,
                        badgeLabel = label,
                        voiceLabel = voiceLabel,
                        isFallback = isFallback,
                    ),
                )
            } else {
                lastError = err
            }
        }

        markTerminalState(entry, SynthesisTaskState.Failed)
        val errorMsg = lastError?.message ?: "Не удалось озвучить абзац"
        if (entry.priorityToken.priority == SynthesisPriority.HIGH) {
            updateStatusIfActive(entry, PlaybackEngineStatus.Error(errorMsg))
        }
        return Result.failure(lastError ?: IOException(errorMsg))
    }

    private suspend fun ensureEntryActive(entry: InFlightEntry) {
        currentCoroutineContext().ensureActive()
        if (isEntryInvalidated(entry)) {
            throw CancellationException("Задача синтеза отменена")
        }
    }

    private fun isDocumentGenerationStale(docId: Long, snapshotGen: Long): Boolean =
        synchronized(inFlightLock) { (documentGenerations[docId] ?: 0L) != snapshotGen }

    private fun isEntryInvalidated(entry: InFlightEntry): Boolean =
        synchronized(inFlightLock) {
            entry.cancelledExternally ||
                entry.state == SynthesisTaskState.Cancelled ||
                entry.docGeneration != (documentGenerations[entry.docId] ?: 0L)
        }

    private fun updateEntryState(entry: InFlightEntry, newState: SynthesisTaskState) {
        synchronized(inFlightLock) {
            if (entry.state.isActive() && !entry.cancelledExternally) {
                entry.state = newState
            }
        }
    }

    private fun markTerminalState(entry: InFlightEntry, terminalState: SynthesisTaskState) {
        synchronized(inFlightLock) {
            if (entry.state.isActive()) {
                entry.state = terminalState
            }
        }
    }

    private fun updateStatusIfActive(entry: InFlightEntry, status: PlaybackEngineStatus) {
        if (!isEntryInvalidated(entry)) {
            _engineStatus.value = status
        }
    }

    private fun SynthesisTaskState.isPending(): Boolean =
        this == SynthesisTaskState.Created || this == SynthesisTaskState.WaitingForPermit

    private fun SynthesisTaskState.isActive(): Boolean =
        this == SynthesisTaskState.Created ||
            this == SynthesisTaskState.WaitingForPermit ||
            this == SynthesisTaskState.Running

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
