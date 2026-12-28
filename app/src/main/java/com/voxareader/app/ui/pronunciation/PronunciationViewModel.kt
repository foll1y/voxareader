package com.voxareader.app.ui.pronunciation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.voxareader.app.VoxaReaderApp
import com.voxareader.app.data.db.PronunciationRuleEntity
import com.voxareader.app.parser.TextPreprocessor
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
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DEFAULT_PREVIEW_INPUT = "Новый API и JSON работают по Wi-Fi и т.д."

data class PronunciationUiState(
    val rules: List<PronunciationRuleEntity> = emptyList(),
    val searchQuery: String = "",
    val filteredRules: List<PronunciationRuleEntity> = emptyList(),
    val previewInput: String = DEFAULT_PREVIEW_INPUT,
    val previewOutput: String = DEFAULT_PREVIEW_INPUT,
)

class PronunciationViewModel(
    rulesFlow: Flow<List<PronunciationRuleEntity>>,
    private val getAllRules: suspend () -> List<PronunciationRuleEntity>,
    private val insertRule: suspend (PronunciationRuleEntity) -> Unit,
    private val insertAllRules: suspend (List<PronunciationRuleEntity>) -> Unit,
    private val updateRule: suspend (PronunciationRuleEntity) -> Unit,
    private val deleteRuleById: suspend (Long) -> Unit,
    private val onRulesChanged: () -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val previewInputFlow = MutableStateFlow(DEFAULT_PREVIEW_INPUT)
    private val searchQueryFlow = MutableStateFlow("")
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private val _undoEvents = MutableSharedFlow<PronunciationRuleEntity>(extraBufferCapacity = 4)
    val undoEvents: SharedFlow<PronunciationRuleEntity> = _undoEvents.asSharedFlow()

    val uiState: StateFlow<PronunciationUiState> = combine(
        rulesFlow,
        previewInputFlow,
        searchQueryFlow,
    ) { rules, previewInput, searchQuery ->
        val q = searchQuery.trim()
        val filtered = if (q.isEmpty()) {
            rules
        } else {
            rules.filter {
                it.pattern.contains(q, ignoreCase = true) ||
                    it.replacement.contains(q, ignoreCase = true)
            }
        }
        PronunciationUiState(
            rules = rules,
            searchQuery = searchQuery,
            filteredRules = filtered,
            previewInput = previewInput,
            previewOutput = TextPreprocessor.applyRules(previewInput, rules),
        )
    }
        .flowOn(computeDispatcher)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = PronunciationUiState(),
        )

    fun setPreviewInput(input: String) {
        previewInputFlow.value = input
    }

    fun setSearchQuery(query: String) {
        searchQueryFlow.value = query
    }

    fun addDefaultRules(showCountMessage: Boolean = true) {
        viewModelScope.launch {
            val added = withContext(ioDispatcher) {
                val existingPatterns = getAllRules()
                    .map { it.pattern.lowercase() }
                    .toSet()
                val toAdd = TextPreprocessor.defaultRules()
                    .filter { it.pattern.lowercase() !in existingPatterns }
                if (toAdd.isNotEmpty()) {
                    insertAllRules(toAdd)
                }
                toAdd.size
            }
            if (added > 0) {
                onRulesChanged()
                _events.tryEmit(
                    if (showCountMessage) "Добавлено базовых правил: $added" else "Базовый набор добавлен",
                )
            } else {
                _events.tryEmit("Все базовые правила уже добавлены")
            }
        }
    }

    fun toggleRule(rule: PronunciationRuleEntity, enabled: Boolean) {
        viewModelScope.launch {
            withContext(ioDispatcher) {
                updateRule(rule.copy(enabled = enabled))
            }
            onRulesChanged()
        }
    }

    fun deleteRule(ruleId: Long) {
        viewModelScope.launch {
            val deleted = withContext(ioDispatcher) {
                val target = getAllRules().firstOrNull { it.id == ruleId }
                deleteRuleById(ruleId)
                target
            }
            onRulesChanged()
            if (deleted != null) {
                _undoEvents.tryEmit(deleted)
            }
        }
    }

    fun restoreRule(rule: PronunciationRuleEntity) {
        viewModelScope.launch {
            withContext(ioDispatcher) {
                insertRule(rule)
            }
            onRulesChanged()
            _events.tryEmit("Восстановлено: ${rule.pattern}")
        }
    }

    fun saveRule(
        existing: PronunciationRuleEntity?,
        pattern: String,
        replacement: String,
        isRegex: Boolean,
    ) {
        val trimmedPattern = pattern.trim()
        val validation = TextPreprocessor.validateRule(trimmedPattern, replacement, isRegex)
        if (validation is TextPreprocessor.RuleValidationResult.Invalid) {
            _events.tryEmit(validation.reason)
            return
        }
        viewModelScope.launch {
            withContext(ioDispatcher) {
                val entity = (existing ?: PronunciationRuleEntity(
                    pattern = trimmedPattern,
                    replacement = replacement,
                    isRegex = isRegex,
                    enabled = true,
                )).copy(
                    pattern = trimmedPattern,
                    replacement = replacement,
                    isRegex = isRegex,
                )
                if (existing == null) {
                    insertRule(entity)
                } else {
                    updateRule(entity)
                }
            }
            onRulesChanged()
        }
    }

    fun importBulk(
        parsedRules: List<ParsedPronunciationLine>,
        overwriteExisting: Boolean,
    ) {
        viewModelScope.launch {
            val (added, updated, skippedExisting) = withContext(ioDispatcher) {
                val existingByPattern = getAllRules()
                    .associateBy { it.pattern.lowercase() }

                val toInsert = mutableListOf<PronunciationRuleEntity>()
                var updatedCount = 0
                var skippedCount = 0

                for (item in parsedRules) {
                    val existing = existingByPattern[item.pattern.lowercase()]
                    if (existing != null) {
                        if (overwriteExisting) {
                            updateRule(
                                existing.copy(
                                    pattern = item.pattern,
                                    replacement = item.replacement,
                                    isRegex = false,
                                    enabled = true,
                                ),
                            )
                            updatedCount++
                        } else {
                            skippedCount++
                        }
                    } else {
                        toInsert.add(
                            PronunciationRuleEntity(
                                pattern = item.pattern,
                                replacement = item.replacement,
                                isRegex = false,
                                enabled = true,
                            ),
                        )
                    }
                }
                if (toInsert.isNotEmpty()) {
                    insertAllRules(toInsert)
                }
                Triple(toInsert.size, updatedCount, skippedCount)
            }

            if (added > 0 || updated > 0) {
                onRulesChanged()
            }
            val parts = buildList {
                if (added > 0) add("добавлено: $added")
                if (updated > 0) add("обновлено: $updated")
                if (skippedExisting > 0) add("пропущено существующих: $skippedExisting")
            }
            val message = if (parts.isEmpty()) {
                "Новых правил не найдено"
            } else {
                "Словарь — ${parts.joinToString(", ")}"
            }
            _events.tryEmit(message)
        }
    }

    companion object {
        fun factory(app: VoxaReaderApp): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val dao = app.database.pronunciationRuleDao()
                    return PronunciationViewModel(
                        rulesFlow = dao.observeAll(),
                        getAllRules = { dao.getAllRules() },
                        insertRule = { dao.insert(it) },
                        insertAllRules = { dao.insertAll(it) },
                        updateRule = { dao.update(it) },
                        deleteRuleById = { dao.deleteById(it) },
                        onRulesChanged = { app.playbackController.refreshQueue(restartCurrent = true) },
                    ) as T
                }
            }
    }
}
