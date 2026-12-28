package com.voxareader.app.ui.library

import com.voxareader.app.data.db.DocumentEntity
import com.voxareader.app.data.db.SourceType
import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.parser.ParsedChapter
import com.voxareader.app.parser.ParsedDocument
import com.voxareader.app.parser.ParsedParagraph
import com.voxareader.app.parser.WebImportResult
import com.voxareader.app.playback.AudioDownloadState
import com.voxareader.app.playback.PlaybackUiState
import com.voxareader.app.tts.ModelDownloadState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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
class LibraryViewModelTest {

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
        docs: MutableStateFlow<List<DocumentEntity>> = MutableStateFlow(emptyList()),
        playback: MutableStateFlow<PlaybackUiState> = MutableStateFlow(PlaybackUiState()),
        importUrlAction: suspend (String) -> WebImportResult = { WebImportResult.Failure("err") },
        saveAction: suspend (ParsedDocument) -> Long = { 1L },
        deleteAction: suspend (Long) -> Unit = {},
        log: MutableList<String> = mutableListOf(),
    ): LibraryViewModel = LibraryViewModel(
        documentsFlow = docs,
        settingsFlow = MutableStateFlow(AppSettings()),
        modelStateFlow = MutableStateFlow(ModelDownloadState.NotInstalled),
        playbackStateFlow = playback,
        downloadStateFlow = MutableStateFlow(AudioDownloadState()),
        importUrlAction = importUrlAction,
        saveParsedDocumentAction = saveAction,
        deleteDocumentAction = { id ->
            log.add("delete:$id")
            deleteAction(id)
        },
        cancelDownloadForDoc = { id -> log.add("cancelDownload:$id") },
        cancelTtsForDoc = { id -> log.add("cancelTts:$id") },
        stopPlaybackForDoc = { id -> log.add("stopPlayback:$id") },
        playDocumentAction = { _, _ -> },
        togglePlayPauseAction = { _, _ -> },
        nextParagraphAction = {},
        stopPlaybackAction = {},
        refreshModelStateAction = {},
        ioDispatcher = testDispatcher,
        deleteDelayMs = 0L,
    )

    @Test
    fun filtersByTypeSearchAndPicksActiveHeroDocument() = runTest(testDispatcher) {
        val docs = MutableStateFlow(
            listOf(
                DocumentEntity(id = 1, title = "Kotlin Coroutines", author = "JetBrains", sourceType = SourceType.ARTICLE),
                DocumentEntity(id = 2, title = "Война и мир", author = "Толстой", sourceType = SourceType.BOOK_FB2),
                DocumentEntity(id = 3, title = "Заметка", author = "", sourceType = SourceType.TEXT),
            ),
        )
        val playback = MutableStateFlow(PlaybackUiState(documentId = 2L))
        val vm = createVm(docs = docs, playback = playback)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        assertEquals(2L, vm.uiState.value.heroDocument?.id)
        assertEquals(listOf(1L, 3L), vm.uiState.value.filteredDocuments.map { it.id })

        vm.setFilter(LibraryFilter.BOOKS)
        advanceUntilIdle()
        assertEquals(emptyList<Long>(), vm.uiState.value.filteredDocuments.map { it.id })

        vm.setFilter(LibraryFilter.ARTICLES)
        advanceUntilIdle()
        assertEquals(listOf(1L, 3L), vm.uiState.value.filteredDocuments.map { it.id })

        vm.setFilter(LibraryFilter.ALL)
        vm.setSearchQuery("толст")
        advanceUntilIdle()
        assertEquals(listOf(2L), vm.uiState.value.filteredDocuments.map { it.id })
    }

    @Test
    fun importUrlEmitsSuccessNeedsWebViewAndFailureEvents() = runTest(testDispatcher) {
        val sampleDoc = ParsedDocument(
            title = "Статья",
            author = "",
            sourceType = SourceType.ARTICLE,
            sourceUrl = "https://example.com/a",
            language = "ru",
            chapters = listOf(ParsedChapter(0, "Статья", 0, 0)),
            paragraphs = listOf(ParsedParagraph(0, 0, "Привет мир")),
        )
        val vmSuccess = createVm(
            importUrlAction = { WebImportResult.Success(sampleDoc) },
            saveAction = { 42L },
        )
        val emittedSuccess = mutableListOf<LibraryEvent>()
        val job1 = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vmSuccess.events.collect { emittedSuccess.add(it) }
        }
        vmSuccess.importUrl("https://example.com/a")
        advanceUntilIdle()
        assertEquals(listOf(LibraryEvent.OpenDocument(42L)), emittedSuccess)
        job1.cancel()

        val vmWv = createVm(
            importUrlAction = { WebImportResult.NeedsWebView("https://example.com/cf", "Cloudflare") },
        )
        val emittedWv = mutableListOf<LibraryEvent>()
        val job2 = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vmWv.events.collect { emittedWv.add(it) }
        }
        vmWv.importUrl("https://example.com/cf")
        advanceUntilIdle()
        assertEquals(
            listOf(
                LibraryEvent.ShowMessage("Cloudflare"),
                LibraryEvent.OpenWebView("https://example.com/cf"),
            ),
            emittedWv,
        )
        job2.cancel()

        val vmFail = createVm(
            importUrlAction = { WebImportResult.Failure("Нет сети") },
        )
        val emittedFail = mutableListOf<LibraryEvent>()
        val job3 = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vmFail.events.collect { emittedFail.add(it) }
        }
        vmFail.importUrl("https://example.com/fail")
        advanceUntilIdle()
        assertEquals(listOf(LibraryEvent.ShowMessage("Нет сети")), emittedFail)
        job3.cancel()
    }

    @Test
    fun importPlainTextSavesAndEmitsOpenDocument() = runTest(testDispatcher) {
        var saved: ParsedDocument? = null
        val vm = createVm(
            saveAction = { doc ->
                saved = doc
                99L
            },
        )
        val emitted = mutableListOf<LibraryEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.events.collect { emitted.add(it) }
        }

        vm.importPlainText("Привет, это текст для озвучки.", title = "Мой текст")
        advanceUntilIdle()

        assertEquals("Мой текст", saved?.title)
        assertEquals(listOf(LibraryEvent.OpenDocument(99L)), emitted)
    }

    @Test
    fun deleteDocumentCancelsPendingTasksBeforeDeleting() = runTest(testDispatcher) {
        val log = mutableListOf<String>()
        val vm = createVm(log = log)

        vm.deleteDocument(7L)
        advanceUntilIdle()

        assertEquals(
            listOf(
                "cancelDownload:7",
                "cancelTts:7",
                "stopPlayback:7",
                "delete:7",
            ),
            log,
        )
        assertTrue(vm.uiState.first().documents.isEmpty())
    }
}
