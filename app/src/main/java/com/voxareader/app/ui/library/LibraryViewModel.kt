package com.voxareader.app.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.voxareader.app.VoxaReaderApp
import com.voxareader.app.data.db.DocumentEntity
import com.voxareader.app.data.db.SourceType
import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.parser.ArticleExtractor
import com.voxareader.app.parser.EpubParser
import com.voxareader.app.parser.Fb2Parser
import com.voxareader.app.parser.ParsedDocument
import com.voxareader.app.parser.TxtParser
import com.voxareader.app.parser.WebImportResult
import com.voxareader.app.playback.AudioDownloadState
import com.voxareader.app.playback.PlaybackUiState
import com.voxareader.app.tts.ModelDownloadState
import com.voxareader.app.ui.components.shortEngineDisplayName
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream

enum class LibraryFilter(val label: String) {
    ALL("Все"),
    ARTICLES("Статьи"),
    BOOKS("Книги"),
}

data class LibraryUiState(
    val documents: List<DocumentEntity> = emptyList(),
    val filteredDocuments: List<DocumentEntity> = emptyList(),
    val heroDocument: DocumentEntity? = null,
    val filter: LibraryFilter = LibraryFilter.ALL,
    val searchQuery: String = "",
    val isImporting: Boolean = false,
    val statusHint: String = "",
    val playbackState: PlaybackUiState = PlaybackUiState(),
    val downloadState: AudioDownloadState = AudioDownloadState(),
)

sealed interface LibraryEvent {
    data class OpenDocument(val documentId: Long) : LibraryEvent
    data class OpenWebView(val url: String) : LibraryEvent
    data class ShowMessage(val message: String) : LibraryEvent
}

class LibraryViewModel(
    documentsFlow: Flow<List<DocumentEntity>>,
    settingsFlow: Flow<AppSettings>,
    modelStateFlow: StateFlow<ModelDownloadState>,
    playbackStateFlow: StateFlow<PlaybackUiState>,
    downloadStateFlow: StateFlow<AudioDownloadState>,
    private val importUrlAction: suspend (String) -> WebImportResult,
    private val saveParsedDocumentAction: suspend (ParsedDocument) -> Long,
    private val deleteDocumentAction: suspend (Long) -> Unit,
    private val cancelDownloadForDoc: (Long) -> Unit,
    private val cancelTtsForDoc: (Long) -> Unit,
    private val stopPlaybackForDoc: (Long) -> Unit,
    private val playDocumentAction: (Long, Int) -> Unit,
    private val togglePlayPauseAction: (Long?, Int) -> Unit,
    private val nextParagraphAction: () -> Unit,
    private val stopPlaybackAction: () -> Unit,
    private val refreshModelStateAction: () -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val deleteDelayMs: Long = 150L,
) : ViewModel() {

    private val filterFlow = MutableStateFlow(LibraryFilter.ALL)
    private val searchQueryFlow = MutableStateFlow("")
    private val isImportingFlow = MutableStateFlow(false)

    private val _events = MutableSharedFlow<LibraryEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<LibraryEvent> = _events.asSharedFlow()

    private data class CoreData(
        val documents: List<DocumentEntity>,
        val settings: AppSettings,
        val modelState: ModelDownloadState,
    )

    private data class LocalState(
        val filter: LibraryFilter,
        val searchQuery: String,
        val isImporting: Boolean,
    )

    private val coreDataFlow = combine(
        documentsFlow,
        settingsFlow,
        modelStateFlow,
    ) { docs, settings, modelState ->
        CoreData(docs, settings, modelState)
    }

    private val localStateFlow = combine(
        filterFlow,
        searchQueryFlow,
        isImportingFlow,
    ) { filter, query, importing ->
        LocalState(filter, query, importing)
    }

    private val livePlayerFlow = combine(
        playbackStateFlow,
        downloadStateFlow,
    ) { playback, download ->
        playback to download
    }

    val uiState: StateFlow<LibraryUiState> = combine(
        coreDataFlow,
        localStateFlow,
        livePlayerFlow,
    ) { core, local, (playback, download) ->
        val heroDoc = core.documents.firstOrNull { it.id == playback.documentId }
            ?: core.documents.firstOrNull()
        val filtered = core.documents.filter { doc ->
            if (local.searchQuery.isBlank() && heroDoc != null && doc.id == heroDoc.id) {
                return@filter false
            }
            val matchesFilter = when (local.filter) {
                LibraryFilter.ALL -> true
                LibraryFilter.ARTICLES ->
                    doc.sourceType == SourceType.ARTICLE || doc.sourceType == SourceType.TEXT
                LibraryFilter.BOOKS -> doc.sourceType in setOf(
                    SourceType.BOOK_FB2,
                    SourceType.BOOK_EPUB,
                    SourceType.BOOK_TXT,
                )
            }
            val matchesQuery = local.searchQuery.isBlank() ||
                doc.title.contains(local.searchQuery, ignoreCase = true) ||
                doc.author.contains(local.searchQuery, ignoreCase = true)
            matchesFilter && matchesQuery
        }
        val statusHint = if (core.modelState is ModelDownloadState.Ready) {
            "Supertonic 3 готов"
        } else {
            shortEngineDisplayName(core.settings.ttsEngine)
        }
        LibraryUiState(
            documents = core.documents,
            filteredDocuments = filtered,
            heroDocument = heroDoc,
            filter = local.filter,
            searchQuery = local.searchQuery,
            isImporting = local.isImporting,
            statusHint = statusHint,
            playbackState = playback,
            downloadState = download,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = LibraryUiState(),
    )

    fun setFilter(filter: LibraryFilter) {
        filterFlow.value = filter
    }

    fun setSearchQuery(query: String) {
        searchQueryFlow.value = query
    }

    fun refreshModelState() {
        refreshModelStateAction()
    }

    fun importUrl(url: String) {
        if (url.isBlank()) return
        isImportingFlow.value = true
        viewModelScope.launch {
            when (val res = importUrlAction(url)) {
                is WebImportResult.Success -> {
                    val id = withContext(ioDispatcher) { saveParsedDocumentAction(res.document) }
                    isImportingFlow.value = false
                    _events.tryEmit(LibraryEvent.OpenDocument(id))
                }
                is WebImportResult.NeedsWebView -> {
                    isImportingFlow.value = false
                    _events.tryEmit(LibraryEvent.ShowMessage(res.reason))
                    _events.tryEmit(LibraryEvent.OpenWebView(res.url))
                }
                is WebImportResult.Failure -> {
                    isImportingFlow.value = false
                    _events.tryEmit(LibraryEvent.ShowMessage(res.message))
                }
            }
        }
    }

    fun importPlainText(rawText: String, title: String? = null) {
        if (rawText.isBlank()) return
        isImportingFlow.value = true
        viewModelScope.launch {
            val id = withContext(ioDispatcher) {
                val parsed = ArticleExtractor.extractFromPlainText(
                    rawText = rawText,
                    title = title?.takeIf { it.isNotBlank() },
                )
                saveParsedDocumentAction(parsed)
            }
            isImportingFlow.value = false
            _events.tryEmit(LibraryEvent.OpenDocument(id))
        }
    }

    fun importBook(
        displayName: String,
        mimeType: String,
        openStream: () -> InputStream?,
    ) {
        isImportingFlow.value = true
        viewModelScope.launch {
            val result = withContext(ioDispatcher) {
                runCatching {
                    val baseTitle = displayName
                        .removeSuffix(".zip")
                        .removeSuffix(".fb2")
                        .removeSuffix(".epub")
                        .removeSuffix(".txt")
                        .ifBlank { "Книга" }
                    val lower = displayName.lowercase()
                    val stream = openStream() ?: throw IllegalStateException("Не удалось открыть файл")
                    val parsed = stream.use { input ->
                        when {
                            lower.endsWith(".epub") -> EpubParser.parse(input, baseTitle)
                            lower.endsWith(".fb2") || lower.endsWith(".fb2.zip") ->
                                Fb2Parser.parse(input, baseTitle)
                            lower.endsWith(".txt") -> TxtParser.parse(input, baseTitle)
                            else -> {
                                val mime = mimeType.lowercase()
                                when {
                                    "epub" in mime -> EpubParser.parse(input, baseTitle)
                                    "fb2" in mime || "zip" in mime -> Fb2Parser.parse(input, baseTitle)
                                    else -> TxtParser.parse(input, baseTitle)
                                }
                            }
                        }
                    }
                    saveParsedDocumentAction(parsed)
                }
            }
            isImportingFlow.value = false
            result.onSuccess { id ->
                _events.tryEmit(LibraryEvent.OpenDocument(id))
            }.onFailure { err ->
                _events.tryEmit(
                    LibraryEvent.ShowMessage("Ошибка импорта: ${err.message ?: "неизвестная ошибка"}"),
                )
            }
        }
    }

    fun deleteDocument(docId: Long) {
        cancelDownloadForDoc(docId)
        cancelTtsForDoc(docId)
        stopPlaybackForDoc(docId)
        viewModelScope.launch(ioDispatcher) {
            if (deleteDelayMs > 0L) {
                delay(deleteDelayMs)
            }
            deleteDocumentAction(docId)
        }
    }

    fun toggleHeroPlayback(doc: DocumentEntity) {
        if (uiState.value.playbackState.documentId == doc.id) {
            togglePlayPauseAction(doc.id, doc.currentParagraphIndex)
        } else {
            playDocumentAction(doc.id, doc.currentParagraphIndex)
        }
    }

    fun toggleMiniPlayer() {
        togglePlayPauseAction(null, 0)
    }

    fun nextParagraph() {
        nextParagraphAction()
    }

    fun stopPlayback() {
        stopPlaybackAction()
    }

    companion object {
        fun factory(app: VoxaReaderApp): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return LibraryViewModel(
                        documentsFlow = app.database.documentDao().observeAllDocuments(),
                        settingsFlow = app.settingsRepository.settingsFlow,
                        modelStateFlow = app.supertonicModelManager.state,
                        playbackStateFlow = app.playbackController.state,
                        downloadStateFlow = app.audioDownloadManager.state,
                        importUrlAction = { url -> app.webArticleImporter.importUrl(url) },
                        saveParsedDocumentAction = { parsed -> app.saveParsedDocument(parsed) },
                        deleteDocumentAction = { docId ->
                            app.audioCacheManager.deleteDocumentCache(docId)
                            app.database.documentDao().deleteDocumentById(docId)
                        },
                        cancelDownloadForDoc = { docId -> app.audioDownloadManager.cancelIfDocument(docId) },
                        cancelTtsForDoc = { docId -> app.ttsOrchestrator.cancelPendingForDocument(docId) },
                        stopPlaybackForDoc = { docId -> app.playbackController.stopIfDocument(docId) },
                        playDocumentAction = { docId, index -> app.playbackController.playDocument(docId, index) },
                        togglePlayPauseAction = { docId, index -> app.playbackController.togglePlayPause(docId, index) },
                        nextParagraphAction = { app.playbackController.nextParagraph() },
                        stopPlaybackAction = { app.playbackController.stop() },
                        refreshModelStateAction = { app.supertonicModelManager.refreshState() },
                    ) as T
                }
            }
    }
}
