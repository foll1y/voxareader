package com.voxareader.app.ui.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.voxareader.app.VoxaReaderApp
import com.voxareader.app.data.db.BookmarkEntity
import com.voxareader.app.data.db.ChapterEntity
import com.voxareader.app.data.db.DocumentEntity
import com.voxareader.app.data.db.ParagraphEntity
import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.data.prefs.ParagraphPausePreset
import com.voxareader.app.playback.AudioDownloadState
import com.voxareader.app.playback.PlaybackUiState
import com.voxareader.app.playback.SleepTimerOption
import com.voxareader.app.ui.components.shortEngineDisplayName
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ReaderUiState(
    val documentId: Long = -1L,
    val document: DocumentEntity? = null,
    val chapters: List<ChapterEntity> = emptyList(),
    val paragraphs: List<ParagraphEntity> = emptyList(),
    val bookmarks: List<BookmarkEntity> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val playbackState: PlaybackUiState = PlaybackUiState(),
    val downloadState: AudioDownloadState = AudioDownloadState(),
) {
    val isThisDocActive: Boolean
        get() = playbackState.documentId == documentId

    val activeParagraphIndex: Int
        get() = if (isThisDocActive) {
            playbackState.paragraphIndex
        } else {
            document?.currentParagraphIndex ?: 0
        }

    val bookmarkedParagraphs: Set<Int>
        get() = bookmarks.mapTo(mutableSetOf()) { it.paragraphIndex }

    val isCurrentBookmarked: Boolean
        get() = activeParagraphIndex in bookmarkedParagraphs

    val pausePreset: ParagraphPausePreset
        get() = ParagraphPausePreset.fromMs(settings.paragraphPauseMs)

    val readingProgress: Float
        get() = if (paragraphs.isNotEmpty()) {
            ((activeParagraphIndex + 1).toFloat() / paragraphs.size.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

    val isDownloadingThisDoc: Boolean
        get() = downloadState.isDownloading && downloadState.documentId == documentId

    val docCachedCount: Int
        get() = document?.audioCachedCount ?: 0

    val isDocCached: Boolean
        get() = docCachedCount > 0 && paragraphs.isNotEmpty() && docCachedCount >= paragraphs.size

    val cacheBannerState: ReaderCacheBannerState
        get() = PlaybackCacheUiFormatter.buildBannerState(
            isDownloadingThisDoc = isDownloadingThisDoc,
            downloadDone = downloadState.done,
            downloadTotal = downloadState.total,
            isThisDocActive = isThisDocActive,
            isBufferingAhead = playbackState.isBufferingAhead,
            bufferedAheadCount = playbackState.bufferedAheadCount,
            bufferTargetCount = playbackState.bufferTargetCount,
            cachedParagraphsCount = docCachedCount,
            totalParagraphs = paragraphs.size,
        )

    val chipEngineLabel: String
        get() = if (isThisDocActive && playbackState.engineBadge.contains("резерв")) {
            playbackState.engineBadge
        } else {
            shortEngineDisplayName(settings.ttsEngine)
        }
}

sealed interface ReaderEvent {
    data class ShowMessage(val message: String) : ReaderEvent
}

class ReaderViewModel(
    private val documentId: Long,
    documentFlow: Flow<DocumentEntity?>,
    chaptersFlow: Flow<List<ChapterEntity>>,
    paragraphsFlow: Flow<List<ParagraphEntity>>,
    bookmarksFlow: Flow<List<BookmarkEntity>>,
    settingsFlow: Flow<AppSettings>,
    playbackStateFlow: StateFlow<PlaybackUiState>,
    downloadStateFlow: StateFlow<AudioDownloadState>,
    private val touchLastOpenedAction: suspend (Long) -> Unit,
    private val insertBookmarkAction: suspend (BookmarkEntity) -> Unit,
    private val deleteBookmarkAtPositionAction: suspend (Long, Int) -> Unit,
    private val deleteBookmarkByIdAction: suspend (Long) -> Unit,
    private val playDocumentAction: (Long, Int) -> Unit,
    private val togglePlayPauseAction: (Long, Int) -> Unit,
    private val previousParagraphAction: () -> Unit,
    private val nextParagraphAction: () -> Unit,
    private val setSpeedAction: (Float) -> Unit,
    private val setSleepTimerAction: (SleepTimerOption) -> Unit,
    private val downloadRangeAction: (Long, Int?) -> Unit,
    private val cancelDownloadAction: () -> Unit,
    private val clearDownloadMessageAction: () -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _events = MutableSharedFlow<ReaderEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<ReaderEvent> = _events.asSharedFlow()

    private data class DocBundle(
        val document: DocumentEntity?,
        val chapters: List<ChapterEntity>,
        val paragraphs: List<ParagraphEntity>,
        val bookmarks: List<BookmarkEntity>,
    )

    private data class LiveBundle(
        val settings: AppSettings,
        val playback: PlaybackUiState,
        val download: AudioDownloadState,
    )

    private val docBundleFlow = combine(
        documentFlow,
        chaptersFlow,
        paragraphsFlow,
        bookmarksFlow,
    ) { doc, chapters, paragraphs, bookmarks ->
        DocBundle(doc, chapters, paragraphs, bookmarks)
    }

    private val liveBundleFlow = combine(
        settingsFlow,
        playbackStateFlow,
        downloadStateFlow,
    ) { settings, playback, download ->
        LiveBundle(settings, playback, download)
    }

    val uiState: StateFlow<ReaderUiState> = combine(
        docBundleFlow,
        liveBundleFlow,
    ) { docBundle, live ->
        ReaderUiState(
            documentId = documentId,
            document = docBundle.document,
            chapters = docBundle.chapters,
            paragraphs = docBundle.paragraphs,
            bookmarks = docBundle.bookmarks,
            settings = live.settings,
            playbackState = live.playback,
            downloadState = live.download,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ReaderUiState(documentId = documentId),
    )

    init {
        viewModelScope.launch(ioDispatcher) {
            touchLastOpenedAction(documentId)
        }
    }

    fun playFrom(index: Int) {
        playDocumentAction(documentId, index)
    }

    fun togglePlayPause() {
        val state = uiState.value
        if (state.isThisDocActive) {
            togglePlayPauseAction(documentId, state.activeParagraphIndex)
        } else {
            playDocumentAction(documentId, state.activeParagraphIndex)
        }
    }

    fun previousParagraph() {
        val state = uiState.value
        if (state.isThisDocActive) {
            previousParagraphAction()
        } else {
            playFrom((state.activeParagraphIndex - 1).coerceAtLeast(0))
        }
    }

    fun nextParagraph() {
        val state = uiState.value
        if (state.isThisDocActive) {
            nextParagraphAction()
        } else {
            val maxIndex = (state.paragraphs.size - 1).coerceAtLeast(0)
            playFrom((state.activeParagraphIndex + 1).coerceAtMost(maxIndex))
        }
    }

    fun setSpeed(speed: Float) {
        setSpeedAction(speed)
    }

    fun setSleepTimer(option: SleepTimerOption) {
        setSleepTimerAction(option)
    }

    fun toggleDownloadAudio() {
        val state = uiState.value
        if (state.isDownloadingThisDoc) {
            cancelDownloadAction()
        } else {
            val currentChapter = state.paragraphs.getOrNull(state.activeParagraphIndex)?.chapterIndex
            val chapterOnly = if (state.chapters.size > 1) currentChapter else null
            downloadRangeAction(documentId, chapterOnly)
        }
    }

    fun cancelDownload() {
        cancelDownloadAction()
    }

    fun clearDownloadMessage() {
        clearDownloadMessageAction()
    }

    fun addBookmark(
        paragraph: ParagraphEntity,
        note: String = "",
        notifyMessage: String = "Закладка добавлена",
    ) {
        viewModelScope.launch(ioDispatcher) {
            insertBookmarkAction(
                BookmarkEntity(
                    documentId = documentId,
                    chapterIndex = paragraph.chapterIndex,
                    paragraphIndex = paragraph.paragraphIndex,
                    quote = paragraph.text.take(180),
                    note = note.trim(),
                ),
            )
            _events.tryEmit(ReaderEvent.ShowMessage(notifyMessage))
        }
    }

    fun toggleBookmarkAtCurrent() {
        val state = uiState.value
        val activeIdx = state.activeParagraphIndex
        val paragraph = state.paragraphs.getOrNull(activeIdx) ?: return
        if (state.isCurrentBookmarked) {
            viewModelScope.launch(ioDispatcher) {
                deleteBookmarkAtPositionAction(documentId, activeIdx)
                _events.tryEmit(ReaderEvent.ShowMessage("Закладка удалена"))
            }
        } else {
            addBookmark(paragraph, notifyMessage = "Закладка сохранена")
        }
    }

    fun deleteBookmark(bookmarkId: Long) {
        viewModelScope.launch(ioDispatcher) {
            deleteBookmarkByIdAction(bookmarkId)
        }
    }

    companion object {
        fun factory(app: VoxaReaderApp, documentId: Long): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val docDao = app.database.documentDao()
                    val bookmarkDao = app.database.bookmarkDao()
                    return ReaderViewModel(
                        documentId = documentId,
                        documentFlow = docDao.observeDocument(documentId),
                        chaptersFlow = docDao.observeChapters(documentId),
                        paragraphsFlow = docDao.observeParagraphs(documentId),
                        bookmarksFlow = bookmarkDao.observeBookmarks(documentId),
                        settingsFlow = app.settingsRepository.settingsFlow,
                        playbackStateFlow = app.playbackController.state,
                        downloadStateFlow = app.audioDownloadManager.state,
                        touchLastOpenedAction = { id -> docDao.touchLastOpened(id) },
                        insertBookmarkAction = { bm -> bookmarkDao.insert(bm) },
                        deleteBookmarkAtPositionAction = { id, pos -> bookmarkDao.deleteAtPosition(id, pos) },
                        deleteBookmarkByIdAction = { bmId -> bookmarkDao.deleteById(bmId) },
                        playDocumentAction = { id, idx -> app.playbackController.playDocument(id, idx) },
                        togglePlayPauseAction = { id, idx -> app.playbackController.togglePlayPause(id, idx) },
                        previousParagraphAction = { app.playbackController.previousParagraph() },
                        nextParagraphAction = { app.playbackController.nextParagraph() },
                        setSpeedAction = { sp -> app.playbackController.setSpeed(sp) },
                        setSleepTimerAction = { opt -> app.playbackController.setSleepTimer(opt) },
                        downloadRangeAction = { id, chapter -> app.audioDownloadManager.downloadRange(id, chapter) },
                        cancelDownloadAction = { app.audioDownloadManager.cancel() },
                        clearDownloadMessageAction = { app.audioDownloadManager.clearMessage() },
                    ) as T
                }
            }
    }
}
