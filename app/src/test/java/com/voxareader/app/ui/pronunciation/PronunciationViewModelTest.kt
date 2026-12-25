package com.voxareader.app.ui.pronunciation

import com.voxareader.app.data.db.PronunciationRuleEntity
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PronunciationViewModelTest {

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
        initial: List<PronunciationRuleEntity> = emptyList(),
        onRulesChanged: () -> Unit = {},
    ): Pair<PronunciationViewModel, MutableStateFlow<List<PronunciationRuleEntity>>> {
        val rulesFlow = MutableStateFlow(initial)
        var nextId = (initial.maxOfOrNull { it.id } ?: 0L) + 1L
        val vm = PronunciationViewModel(
            rulesFlow = rulesFlow,
            getAllRules = { rulesFlow.value },
            insertRule = { rule ->
                rulesFlow.value = rulesFlow.value + rule.copy(id = nextId++)
            },
            insertAllRules = { rules ->
                val added = rules.map { it.copy(id = nextId++) }
                rulesFlow.value = rulesFlow.value + added
            },
            updateRule = { updated ->
                rulesFlow.value = rulesFlow.value.map { if (it.id == updated.id) updated else it }
            },
            deleteRuleById = { id ->
                rulesFlow.value = rulesFlow.value.filterNot { it.id == id }
            },
            onRulesChanged = onRulesChanged,
            ioDispatcher = testDispatcher,
            computeDispatcher = testDispatcher,
        )
        return vm to rulesFlow
    }

    @Test
    fun updatesLivePreviewOutputWhenRulesOrInputChange() = runTest(testDispatcher) {
        val (vm, rulesFlow) = createVm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.setPreviewInput("Новый API")
        rulesFlow.value = listOf(PronunciationRuleEntity(id = 1, pattern = "API", replacement = "эй-пи-ай"))
        advanceUntilIdle()

        assertEquals("Новый эй-пи-ай", vm.uiState.value.previewOutput)
    }

    @Test
    fun addDefaultRulesDeduplicatesAndNotifiesQueueRefresh() = runTest(testDispatcher) {
        var refreshCount = 0
        val (vm, _) = createVm(
            initial = listOf(PronunciationRuleEntity(id = 1, pattern = "api", replacement = "апи")),
            onRulesChanged = { refreshCount++ },
        )
        val messages = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { messages.add(it) } }

        vm.addDefaultRules()
        advanceUntilIdle()

        assertEquals(1, refreshCount)
        assertTrue(messages.last().startsWith("Добавлено базовых правил:"))

        vm.addDefaultRules()
        advanceUntilIdle()

        assertEquals(1, refreshCount)
        assertEquals("Все базовые правила уже добавлены", messages.last())
    }

    @Test
    fun importBulkRespectsOverwriteExistingFlag() = runTest(testDispatcher) {
        var refreshCount = 0
        val (vm, rulesFlow) = createVm(
            initial = listOf(PronunciationRuleEntity(id = 1, pattern = "API", replacement = "старое")),
            onRulesChanged = { refreshCount++ },
        )
        val messages = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { messages.add(it) } }

        val batch = listOf(
            ParsedPronunciationLine("api", "новое"),
            ParsedPronunciationLine("JSON", "джейсон"),
        )
        vm.importBulk(batch, overwriteExisting = false)
        advanceUntilIdle()

        assertEquals("старое", rulesFlow.value.first { it.id == 1L }.replacement)
        assertEquals(2, rulesFlow.value.size)
        assertEquals(1, refreshCount)
        assertEquals("Словарь — добавлено: 1, пропущено существующих: 1", messages.last())

        vm.importBulk(listOf(ParsedPronunciationLine("api", "эй-пи-ай")), overwriteExisting = true)
        advanceUntilIdle()

        assertEquals("эй-пи-ай", rulesFlow.value.first { it.id == 1L }.replacement)
        assertEquals(2, refreshCount)
        assertEquals("Словарь — обновлено: 1", messages.last())
    }

    @Test
    fun saveRuleRejectsUnsafeRegexAndEmitsError() = runTest(testDispatcher) {
        var refreshCount = 0
        val (vm, rulesFlow) = createVm(onRulesChanged = { refreshCount++ })
        val messages = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { messages.add(it) } }

        vm.saveRule(existing = null, pattern = "(a+)+$", replacement = "x", isRegex = true)
        advanceUntilIdle()

        assertTrue(rulesFlow.value.isEmpty())
        assertEquals(0, refreshCount)
        assertEquals(1, messages.size)
        assertTrue(messages.first().contains("regex", ignoreCase = true))
    }
}
