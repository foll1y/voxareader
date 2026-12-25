package com.voxareader.app.ui.reader

import com.voxareader.app.data.db.BookmarkEntity
import com.voxareader.app.data.db.ChapterEntity
import com.voxareader.app.data.db.DocumentEntity
import com.voxareader.app.data.db.ParagraphEntity
import com.voxareader.app.data.db.SourceType
import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.playback.AudioDownloadState
import com.voxareader.app.playback.PlaybackUiState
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
class ReaderViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun tracksActiveParagraphAndTouchesLastOpenedOnInit() = runTest(testDispatcher) {
        var touchedId = -1L
        val doc = MutableStateFlow<DocumentEntity?>(
            DocumentEntity(id = 5L, title = "Book", sourceType = SourceType.BOOK_EPUB, currentParagraphIndex = 3),
        )
        val playback = MutableStateFlow(PlaybackUiState(documentId = 99L, paragraphIndex = 7))

        val vm = ReaderViewModel(
            documentId = 5L,
            documentFlow = doc,
            chaptersFlow = MutableStateFlow(emptyList()),
            paragraphsFlow = MutableStateFlow(
                (0..5).map { ParagraphEntity(documentId = 5L, paragraphIndex = it, chapterIndex = 0, text = "P$it") },
            ),
            bookmarksFlow = MutableStateFlow(emptyList()),
            settingsFlow = MutableStateFlow(AppSettings()),
            playbackStateFlow = playback,
            downloadStateFlow = MutableStateFlow(AudioDownloadState()),
            touchLastOpenedAction = { touchedId = it },
            insertBookmarkAction = {},
            deleteBookmarkAtPositionAction = { _, _ -> },
            deleteBookmarkByIdAction = {},
            playDocumentAction = { _, _ -> },
            togglePlayPauseAction = { _, _ -> },
            previousParagraphAction = {},
            nextParagraphAction = {},
            setSpeedAction = {},
            setSleepTimerAction = {},
            downloadRangeAction = { _, _ -> },
            cancelDownloadAction = {},
            clearDownloadMessageAction = {},
            ioDispatcher = testDispatcher,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        assertEquals(5L, touchedId)
        assertEquals(3, vm.uiState.value.activeParagraphIndex)

        playback.value = PlaybackUiState(documentId = 5L, paragraphIndex = 4)
        advanceUntilIdle()
        assertEquals(4, vm.uiState.value.activeParagraphIndex)
    }

    @Test
    fun togglesBookmarkAndTrimsLongQuotesAndNotes() = runTest(testDispatcher) {
        val inserted = mutableListOf<BookmarkEntity>()
        val deletedPositions = mutableListOf<Pair<Long, Int>>()
        val bookmarks = MutableStateFlow<List<BookmarkEntity>>(emptyList())
        val longText = "А".repeat(250)
        val paragraphs = MutableStateFlow(
            listOf(ParagraphEntity(documentId = 1L, paragraphIndex = 0, chapterIndex = 2, text = longText)),
        )
        val events = mutableListOf<ReaderEvent>()

        val vm = ReaderViewModel(
            documentId = 1L,
            documentFlow = MutableStateFlow(DocumentEntity(id = 1L, title = "Doc", sourceType = SourceType.ARTICLE)),
            chaptersFlow = MutableStateFlow(emptyList()),
            paragraphsFlow = paragraphs,
            bookmarksFlow = bookmarks,
            settingsFlow = MutableStateFlow(AppSettings()),
            playbackStateFlow = MutableStateFlow(PlaybackUiState(documentId = 1L, paragraphIndex = 0)),
            downloadStateFlow = MutableStateFlow(AudioDownloadState()),
            touchLastOpenedAction = {},
            insertBookmarkAction = { bm ->
                inserted.add(bm)
                bookmarks.value = listOf(bm)
            },
            deleteBookmarkAtPositionAction = { id, pos ->
                deletedPositions.add(id to pos)
                bookmarks.value = emptyList()
            },
            deleteBookmarkByIdAction = {},
            playDocumentAction = { _, _ -> },
            togglePlayPauseAction = { _, _ -> },
            previousParagraphAction = {},
            nextParagraphAction = {},
            setSpeedAction = {},
            setSleepTimerAction = {},
            downloadRangeAction = { _, _ -> },
            cancelDownloadAction = {},
            clearDownloadMessageAction = {},
            ioDispatcher = testDispatcher,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events.add(it) } }
        advanceUntilIdle()

        vm.toggleBookmarkAtCurrent()
        advanceUntilIdle()
        assertEquals(1, inserted.size)
        assertEquals(180, inserted.first().quote.length)
        assertEquals(ReaderEvent.ShowMessage("Закладка сохранена"), events.last())

        vm.toggleBookmarkAtCurrent()
        advanceUntilIdle()
        assertEquals(listOf(1L to 0), deletedPositions)
        assertEquals(ReaderEvent.ShowMessage("Закладка удалена"), events.last())

        vm.addBookmark(paragraphs.value.first(), note = "  Важная мысль  ")
        advanceUntilIdle()
        assertEquals("Важная мысль", inserted.last().note)
    }

    @Test
    fun downloadsChapterForMultiChapterBookAndClampsNavigation() = runTest(testDispatcher) {
        val downloads = mutableListOf<Pair<Long, Int?>>()
        val plays = mutableListOf<Pair<Long, Int>>()
        var cancelled = false
        val chapters = MutableStateFlow(
            listOf(
                ChapterEntity(id = 1, documentId = 10L, chapterIndex = 0, title = "Ch1", startParagraphIndex = 0, endParagraphIndex = 1),
                ChapterEntity(id = 2, documentId = 10L, chapterIndex = 1, title = "Ch2", startParagraphIndex = 2, endParagraphIndex = 2),
            ),
        )
        val paragraphs = MutableStateFlow(
            listOf(
                ParagraphEntity(documentId = 10L, paragraphIndex = 0, chapterIndex = 0, text = "0"),
                ParagraphEntity(documentId = 10L, paragraphIndex = 1, chapterIndex = 0, text = "1"),
                ParagraphEntity(documentId = 10L, paragraphIndex = 2, chapterIndex = 1, text = "2"),
            ),
        )
        val downloadState = MutableStateFlow(AudioDownloadState())

        val vm = ReaderViewModel(
            documentId = 10L,
            documentFlow = MutableStateFlow(
                DocumentEntity(id = 10L, title = "Book", sourceType = SourceType.BOOK_FB2, currentParagraphIndex = 2),
            ),
            chaptersFlow = chapters,
            paragraphsFlow = paragraphs,
            bookmarksFlow = MutableStateFlow(emptyList()),
            settingsFlow = MutableStateFlow(AppSettings()),
            playbackStateFlow = MutableStateFlow(PlaybackUiState()),
            downloadStateFlow = downloadState,
            touchLastOpenedAction = {},
            insertBookmarkAction = {},
            deleteBookmarkAtPositionAction = { _, _ -> },
            deleteBookmarkByIdAction = {},
            playDocumentAction = { id, idx -> plays.add(id to idx) },
            togglePlayPauseAction = { _, _ -> },
            previousParagraphAction = {},
            nextParagraphAction = {},
            setSpeedAction = {},
            setSleepTimerAction = {},
            downloadRangeAction = { id, ch -> downloads.add(id to ch) },
            cancelDownloadAction = { cancelled = true },
            clearDownloadMessageAction = {},
            ioDispatcher = testDispatcher,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.toggleDownloadAudio()
        assertEquals(listOf(10L to 1), downloads)

        downloadState.value = AudioDownloadState(isDownloading = true, documentId = 10L, done = 1, total = 3)
        advanceUntilIdle()
        vm.toggleDownloadAudio()
        assertTrue(cancelled)

        // Inactive doc navigation clamps within bounds
        vm.nextParagraph()
        assertEquals(listOf(10L to 2), plays)

        vm.previousParagraph()
        assertEquals(10L to 1, plays.last())

        // Single chapter downloads full doc (chapter = null)
        downloadState.value = AudioDownloadState()
        chapters.value = listOf(chapters.value.first())
        advanceUntilIdle()
        vm.toggleDownloadAudio()
        assertEquals(10L to null, downloads.last())
    }

    @Test
    fun explicitPlayFromAndTogglePlayPausePreserveActiveParagraphSync() = runTest(testDispatcher) {
        val plays = mutableListOf<Pair<Long, Int>>()
        val toggles = mutableListOf<Pair<Long, Int>>()
        val playback = MutableStateFlow(PlaybackUiState(documentId = 99L, paragraphIndex = 0))

        val vm = ReaderViewModel(
            documentId = 7L,
            documentFlow = MutableStateFlow(
                DocumentEntity(id = 7L, title = "Doc", sourceType = SourceType.BOOK_TXT, currentParagraphIndex = 2),
            ),
            chaptersFlow = MutableStateFlow(emptyList()),
            paragraphsFlow = MutableStateFlow(
                (0..4).map { ParagraphEntity(documentId = 7L, paragraphIndex = it, chapterIndex = 0, text = "P$it") },
            ),
            bookmarksFlow = MutableStateFlow(emptyList()),
            settingsFlow = MutableStateFlow(AppSettings()),
            playbackStateFlow = playback,
            downloadStateFlow = MutableStateFlow(AudioDownloadState()),
            touchLastOpenedAction = {},
            insertBookmarkAction = {},
            deleteBookmarkAtPositionAction = { _, _ -> },
            deleteBookmarkByIdAction = {},
            playDocumentAction = { id, idx -> plays.add(id to idx) },
            togglePlayPauseAction = { id, idx -> toggles.add(id to idx) },
            previousParagraphAction = {},
            nextParagraphAction = {},
            setSpeedAction = {},
            setSleepTimerAction = {},
            downloadRangeAction = { _, _ -> },
            cancelDownloadAction = {},
            clearDownloadMessageAction = {},
            ioDispatcher = testDispatcher,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        // Explicit start from chosen paragraph
        vm.playFrom(4)
        assertEquals(listOf(7L to 4), plays)

        // Inactive doc: Play/Pause starts from saved paragraph index
        vm.togglePlayPause()
        assertEquals(listOf(7L to 4, 7L to 2), plays)
        assertTrue(toggles.isEmpty())

        // Active doc: Play/Pause delegates toggle and tracks synced paragraph index
        playback.value = PlaybackUiState(documentId = 7L, paragraphIndex = 3, isPlaying = true)
        advanceUntilIdle()
        assertEquals(3, vm.uiState.value.activeParagraphIndex)

        vm.togglePlayPause()
        assertEquals(listOf(7L to 3), toggles)
    }
}
