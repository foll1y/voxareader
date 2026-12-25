package com.voxareader.app.ui.library

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voxareader.app.VoxaReaderApp
import com.voxareader.app.data.db.DocumentEntity
import com.voxareader.app.data.db.SourceType
import com.voxareader.app.parser.ArticleExtractor
import com.voxareader.app.parser.EpubParser
import com.voxareader.app.parser.Fb2Parser
import com.voxareader.app.parser.TxtParser
import com.voxareader.app.parser.WebImportResult
import com.voxareader.app.ui.components.MiniPlayerBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class LibraryFilter(val label: String) {
    ALL("Все"),
    ARTICLES("Статьи"),
    BOOKS("Книги"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    app: VoxaReaderApp,
    pendingShareUrl: String?,
    pendingShareText: String?,
    onClearPendingShare: () -> Unit,
    onOpenDocument: (Long) -> Unit,
    onOpenWebView: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val documents by app.database.documentDao().observeAllDocuments()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val playbackState by app.playbackController.state.collectAsStateWithLifecycle()

    var filter by remember { mutableStateOf(LibraryFilter.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var showAddSheet by remember { mutableStateOf(false) }
    var showUrlDialog by remember { mutableStateOf(false) }
    var showPasteTextDialog by remember { mutableStateOf(false) }
    var docPendingDelete by remember { mutableStateOf<DocumentEntity?>(null) }
    var isImporting by remember { mutableStateOf(false) }

    fun importUrl(url: String) {
        isImporting = true
        scope.launch {
            when (val res = app.webArticleImporter.importUrl(url)) {
                is WebImportResult.Success -> {
                    val id = withContext(Dispatchers.IO) { app.saveParsedDocument(res.document) }
                    isImporting = false
                    onOpenDocument(id)
                }
                is WebImportResult.NeedsWebView -> {
                    isImporting = false
                    snackbarHostState.showSnackbar(res.reason)
                    onOpenWebView(res.url)
                }
                is WebImportResult.Failure -> {
                    isImporting = false
                    snackbarHostState.showSnackbar(res.message)
                }
            }
        }
    }

    LaunchedEffect(pendingShareUrl, pendingShareText) {
        when {
            !pendingShareUrl.isNullOrBlank() -> {
                val url = pendingShareUrl
                onClearPendingShare()
                importUrl(url)
            }
            !pendingShareText.isNullOrBlank() -> {
                val text = pendingShareText
                onClearPendingShare()
                val parsed = ArticleExtractor.extractFromPlainText(text)
                val id = withContext(Dispatchers.IO) { app.saveParsedDocument(parsed) }
                onOpenDocument(id)
            }
        }
    }

    val bookPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        isImporting = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val fileName = resolveDisplayName(context, uri) ?: "Книга"
                    val baseTitle = fileName
                        .removeSuffix(".zip")
                        .removeSuffix(".fb2")
                        .removeSuffix(".epub")
                        .removeSuffix(".txt")
                        .ifBlank { "Книга" }
                    val lower = fileName.lowercase()
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("Не удалось открыть файл")
                    val parsed = stream.use { input ->
                        when {
                            lower.endsWith(".epub") -> EpubParser.parse(input, baseTitle)
                            lower.endsWith(".fb2") || lower.endsWith(".fb2.zip") ->
                                Fb2Parser.parse(input, baseTitle)
                            lower.endsWith(".txt") -> TxtParser.parse(input, baseTitle)
                            else -> {
                                // Peek MIME or fallback to TXT
                                val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
                                when {
                                    "epub" in mime -> EpubParser.parse(input, baseTitle)
                                    "fb2" in mime || "zip" in mime -> Fb2Parser.parse(input, baseTitle)
                                    else -> TxtParser.parse(input, baseTitle)
                                }
                            }
                        }
                    }
                    app.saveParsedDocument(parsed)
                }
            }
            isImporting = false
            result.onSuccess { id ->
                onOpenDocument(id)
            }.onFailure { err ->
                snackbarHostState.showSnackbar("Ошибка импорта: ${err.message ?: "неизвестная ошибка"}")
            }
        }
    }

    val filteredDocs = remember(documents, filter, searchQuery) {
        documents.filter { doc ->
            val matchesFilter = when (filter) {
                LibraryFilter.ALL -> true
                LibraryFilter.ARTICLES -> doc.sourceType == SourceType.ARTICLE || doc.sourceType == SourceType.TEXT
                LibraryFilter.BOOKS -> doc.sourceType in setOf(
                    SourceType.BOOK_FB2, SourceType.BOOK_EPUB, SourceType.BOOK_TXT,
                )
            }
            val matchesQuery = searchQuery.isBlank() ||
                doc.title.contains(searchQuery, ignoreCase = true) ||
                doc.author.contains(searchQuery, ignoreCase = true)
            matchesFilter && matchesQuery
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (showSearch) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Поиск в библиотеке") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Text("VoxaReader")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        showSearch = !showSearch
                        if (!showSearch) searchQuery = ""
                    }) {
                        Icon(
                            imageVector = if (showSearch) Icons.Rounded.Close else Icons.Rounded.Search,
                            contentDescription = "Поиск",
                        )
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Rounded.Settings, contentDescription = "Настройки")
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showAddSheet = true }) {
                Icon(Icons.Rounded.Add, contentDescription = "Добавить")
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            MiniPlayerBar(
                state = playbackState,
                onOpenDocument = onOpenDocument,
                onTogglePlay = { app.playbackController.togglePlayPause() },
                onNext = { app.playbackController.nextParagraph() },
                onClose = { app.playbackController.stop() },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LibraryFilter.entries.forEach { item ->
                    FilterChip(
                        selected = filter == item,
                        onClick = { filter = item },
                        label = { Text(item.label) },
                    )
                }
            }

            if (isImporting) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Обработка и сохранение текста…", style = MaterialTheme.typography.bodyMedium)
                }
            }

            if (filteredDocs.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Rounded.AutoStories,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                        )
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = if (documents.isEmpty()) "Библиотека пуста" else "Ничего не найдено",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Нажмите «+», чтобы сохранить статью по ссылке, открыть сайт в WebView или добавить книгу FB2 / EPUB / TXT.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(filteredDocs, key = { it.id }) { doc ->
                        DocumentCard(
                            document = doc,
                            onClick = { onOpenDocument(doc.id) },
                            onDeleteClick = { docPendingDelete = doc },
                        )
                    }
                }
            }
        }
    }

    if (showAddSheet) {
        val sheetState = rememberModalBottomSheetState()
        ModalBottomSheet(
            onDismissRequest = { showAddSheet = false },
            sheetState = sheetState,
        ) {
            Column(modifier = Modifier.padding(bottom = 24.dp)) {
                Text(
                    text = "Добавить в библиотеку",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                ListItem(
                    headlineContent = { Text("Сохранить статью по ссылке") },
                    supportingContent = { Text("Быстрая загрузка; при защите откроется WebView") },
                    leadingContent = { Icon(Icons.Rounded.Link, null) },
                    modifier = Modifier.clickable {
                        showAddSheet = false
                        showUrlDialog = true
                    },
                )
                ListItem(
                    headlineContent = { Text("Открыть сайт в WebView") },
                    supportingContent = { Text("Для Cloudflare, JS-сайтов и страниц с логином") },
                    leadingContent = { Icon(Icons.Rounded.Language, null) },
                    modifier = Modifier.clickable {
                        showAddSheet = false
                        onOpenWebView("https://habr.com/ru/articles/")
                    },
                )
                ListItem(
                    headlineContent = { Text("Импортировать книгу (FB2 / EPUB / TXT)") },
                    supportingContent = { Text("Поддерживаются .fb2, .fb2.zip, .epub и .txt") },
                    leadingContent = { Icon(Icons.Rounded.Book, null) },
                    modifier = Modifier.clickable {
                        showAddSheet = false
                        bookPicker.launch(arrayOf("*/*"))
                    },
                )
                ListItem(
                    headlineContent = { Text("Вставить текст вручную") },
                    supportingContent = { Text("Сохранить заметку или фрагмент для озвучки") },
                    leadingContent = { Icon(Icons.Rounded.TextFields, null) },
                    modifier = Modifier.clickable {
                        showAddSheet = false
                        showPasteTextDialog = true
                    },
                )
            }
        }
    }

    if (showUrlDialog) {
        var urlInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showUrlDialog = false },
            title = { Text("Ссылка на статью") },
            text = {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    placeholder = { Text("https://...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showUrlDialog = false
                        importUrl(urlInput)
                    },
                    enabled = urlInput.isNotBlank(),
                ) {
                    Text("Сохранить")
                }
            },
            dismissButton = {
                TextButton(onClick = { showUrlDialog = false }) { Text("Отмена") }
            },
        )
    }

    if (showPasteTextDialog) {
        var titleInput by remember { mutableStateOf("") }
        var bodyInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPasteTextDialog = false },
            title = { Text("Вставить текст") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = titleInput,
                        onValueChange = { titleInput = it },
                        label = { Text("Название (необязательно)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = bodyInput,
                        onValueChange = { bodyInput = it },
                        label = { Text("Текст") },
                        minLines = 4,
                        maxLines = 10,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showPasteTextDialog = false
                        val parsed = ArticleExtractor.extractFromPlainText(
                            rawText = bodyInput,
                            title = titleInput.takeIf { it.isNotBlank() },
                        )
                        scope.launch {
                            val id = withContext(Dispatchers.IO) { app.saveParsedDocument(parsed) }
                            onOpenDocument(id)
                        }
                    },
                    enabled = bodyInput.isNotBlank(),
                ) {
                    Text("Сохранить")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPasteTextDialog = false }) { Text("Отмена") }
            },
        )
    }

    docPendingDelete?.let { doc ->
        AlertDialog(
            onDismissRequest = { docPendingDelete = null },
            title = { Text("Удалить из библиотеки?") },
            text = { Text("«${doc.title}» и весь его аудиокэш будут удалены с телефона.") },
            confirmButton = {
                Button(onClick = {
                    docPendingDelete = null
                    if (playbackState.documentId == doc.id) {
                        app.playbackController.stop()
                    }
                    scope.launch(Dispatchers.IO) {
                        app.audioCacheManager.deleteDocumentCache(doc.id)
                        app.database.documentDao().deleteDocumentById(doc.id)
                    }
                }) { Text("Удалить") }
            },
            dismissButton = {
                TextButton(onClick = { docPendingDelete = null }) { Text("Отмена") }
            },
        )
    }
}

@Composable
private fun DocumentCard(
    document: DocumentEntity,
    onClick: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    val progress = if (document.totalParagraphs > 0) {
        ((document.currentParagraphIndex + 1).toFloat() / document.totalParagraphs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    val typeLabel = when (document.sourceType) {
        SourceType.ARTICLE -> "Статья"
        SourceType.BOOK_FB2 -> "FB2"
        SourceType.BOOK_EPUB -> "EPUB"
        SourceType.BOOK_TXT -> "TXT"
        else -> "Текст"
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    imageVector = if (document.sourceType in setOf(SourceType.ARTICLE, SourceType.TEXT)) {
                        Icons.AutoMirrored.Rounded.Article
                    } else {
                        Icons.Rounded.Book
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = document.title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = buildString {
                        append(typeLabel)
                        if (document.author.isNotBlank()) {
                            append(" • ")
                            append(document.author)
                        }
                    }
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onDeleteClick, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = "Удалить",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Позиция: ${document.currentParagraphIndex + 1} / ${document.totalParagraphs} (${(progress * 100).toInt()}%)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (document.audioCachedCount > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.OfflinePin,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.secondary,
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Кэш: ${document.audioCachedCount}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                }
            }
        }
    }
}

private fun resolveDisplayName(context: android.content.Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
    }.getOrNull()
}
