package com.voxareader.app.ui.library

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.voxareader.app.VoxaReaderApp
import com.voxareader.app.data.db.DocumentEntity
import com.voxareader.app.ui.components.MiniPlayerBar
import com.voxareader.app.ui.theme.voxaColors

@Composable
fun LibraryScreen(
    app: VoxaReaderApp,
    pendingShareUrl: String?,
    pendingShareText: String?,
    onClearPendingShare: () -> Unit,
    onOpenDocument: (Long) -> Unit,
    onOpenWebView: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onRequestNotificationPermission: () -> Unit = {},
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val viewModel: LibraryViewModel = viewModel(factory = LibraryViewModel.factory(app))
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var showSearch by remember { mutableStateOf(false) }
    var showAddSheet by remember { mutableStateOf(false) }
    var showUrlDialog by remember { mutableStateOf(false) }
    var showPasteTextDialog by remember { mutableStateOf(false) }
    var docPendingDelete by remember { mutableStateOf<DocumentEntity?>(null) }

    LaunchedEffect(viewModel) {
        viewModel.refreshModelState()
        viewModel.events.collect { event ->
            when (event) {
                is LibraryEvent.OpenDocument -> onOpenDocument(event.documentId)
                is LibraryEvent.OpenWebView -> onOpenWebView(event.url)
                is LibraryEvent.ShowMessage -> snackbarHostState.showSnackbar(event.message)
            }
        }
    }

    LaunchedEffect(pendingShareUrl, pendingShareText) {
        when {
            !pendingShareUrl.isNullOrBlank() -> {
                val url = pendingShareUrl
                onClearPendingShare()
                viewModel.importUrl(url)
            }
            !pendingShareText.isNullOrBlank() -> {
                val text = pendingShareText
                onClearPendingShare()
                viewModel.importPlainText(text)
            }
        }
    }

    val bookPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val fileName = resolveDisplayName(context, uri) ?: "Книга"
        val mime = context.contentResolver.getType(uri).orEmpty()
        viewModel.importBook(fileName, mime) {
            context.contentResolver.openInputStream(uri)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            LibraryHeader(
                documentCount = uiState.documents.size,
                statusHint = uiState.statusHint,
                showSearch = showSearch,
                searchQuery = uiState.searchQuery,
                onToggleSearch = {
                    showSearch = !showSearch
                    if (!showSearch) viewModel.setSearchQuery("")
                },
                onSearchQueryChange = viewModel::setSearchQuery,
                onOpenSettings = onOpenSettings,
            )

            if (uiState.documents.isEmpty() && !uiState.isImporting) {
                LibraryEmptyState()
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 4.dp,
                        bottom = if (uiState.playbackState.documentId != null) 168.dp else 96.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (uiState.isImporting) {
                        item(key = "importing_banner") {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.voxaColors.accentSoft,
                                border = BorderStroke(1.dp, MaterialTheme.voxaColors.glassBorder),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        text = "Обработка и сохранение текста…",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            }
                        }
                    }

                    val heroDoc = uiState.heroDocument
                    if (heroDoc != null && uiState.searchQuery.isBlank()) {
                        item(key = "hero_card") {
                            val playback = uiState.playbackState
                            HeroContinueCard(
                                document = heroDoc,
                                activeParagraph = if (playback.documentId == heroDoc.id) {
                                    playback.paragraphIndex
                                } else {
                                    heroDoc.currentParagraphIndex
                                },
                                isPlaying = playback.documentId == heroDoc.id && playback.isPlaying,
                                isLoading = playback.documentId == heroDoc.id && playback.isLoading,
                                onOpen = { onOpenDocument(heroDoc.id) },
                                onTogglePlay = {
                                    onRequestNotificationPermission()
                                    viewModel.toggleHeroPlayback(heroDoc)
                                },
                            )
                        }
                    }

                    item(key = "filters") {
                        LibraryFilterRow(
                            selectedFilter = uiState.filter,
                            onSelectFilter = viewModel::setFilter,
                        )
                    }

                    if (uiState.filteredDocuments.isEmpty()) {
                        item(key = "empty_filter") {
                            Text(
                                text = "Ничего не найдено",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 24.dp, horizontal = 4.dp),
                            )
                        }
                    } else {
                        items(uiState.filteredDocuments, key = { it.id }) { doc ->
                            val downloadState = uiState.downloadState
                            val activeDownloadLabel = if (
                                downloadState.isDownloading && downloadState.documentId == doc.id
                            ) {
                                "Кэш ${downloadState.done}/${downloadState.total.coerceAtLeast(1)}…"
                            } else {
                                null
                            }
                            DocumentCard(
                                document = doc,
                                activeDownloadLabel = activeDownloadLabel,
                                onClick = { onOpenDocument(doc.id) },
                                onDeleteClick = { docPendingDelete = doc },
                            )
                        }
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = if (uiState.playbackState.documentId != null) 156.dp else 88.dp),
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.End,
        ) {
            Surface(
                onClick = { showAddSheet = true },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shadowElevation = 10.dp,
                modifier = Modifier.size(56.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Добавить",
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
            if (uiState.playbackState.documentId != null) {
                MiniPlayerBar(
                    state = uiState.playbackState,
                    onOpenDocument = onOpenDocument,
                    onTogglePlay = viewModel::toggleMiniPlayer,
                    onNext = viewModel::nextParagraph,
                    onClose = viewModel::stopPlayback,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    if (showAddSheet) {
        AddToLibrarySheet(
            onDismiss = { showAddSheet = false },
            onAddUrl = {
                showAddSheet = false
                showUrlDialog = true
            },
            onOpenWebView = {
                showAddSheet = false
                onOpenWebView("https://habr.com/ru/articles/")
            },
            onImportBook = {
                showAddSheet = false
                bookPicker.launch(arrayOf("*/*"))
            },
            onPasteText = {
                showAddSheet = false
                showPasteTextDialog = true
            },
        )
    }

    if (showUrlDialog) {
        AddUrlDialog(
            onDismiss = { showUrlDialog = false },
            onSubmit = { url ->
                showUrlDialog = false
                viewModel.importUrl(url)
            },
        )
    }

    if (showPasteTextDialog) {
        PasteTextDialog(
            onDismiss = { showPasteTextDialog = false },
            onSubmit = { title, body ->
                showPasteTextDialog = false
                viewModel.importPlainText(body, title)
            },
        )
    }

    docPendingDelete?.let { doc ->
        DeleteDocumentDialog(
            document = doc,
            onDismiss = { docPendingDelete = null },
            onConfirm = {
                docPendingDelete = null
                viewModel.deleteDocument(doc.id)
            },
        )
    }
}
