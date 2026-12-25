package com.voxareader.app.ui.library

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voxareader.app.VoxaReaderApp
import com.voxareader.app.data.db.DocumentEntity
import com.voxareader.app.data.db.SourceType
import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.parser.ArticleExtractor
import com.voxareader.app.parser.EpubParser
import com.voxareader.app.parser.Fb2Parser
import com.voxareader.app.parser.TxtParser
import com.voxareader.app.parser.WebImportResult
import com.voxareader.app.tts.ModelDownloadState
import com.voxareader.app.ui.components.CircularGlassIconButton
import com.voxareader.app.ui.components.MiniPlayerBar
import com.voxareader.app.ui.components.ProgressRing
import com.voxareader.app.ui.components.shortEngineDisplayName
import com.voxareader.app.ui.reader.PlaybackCacheUiFormatter
import com.voxareader.app.ui.theme.voxaColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI
import kotlin.math.abs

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
    onRequestNotificationPermission: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val documents by app.database.documentDao().observeAllDocuments()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val settings by app.settingsRepository.settingsFlow
        .collectAsStateWithLifecycle(initialValue = AppSettings())
    val modelState by app.supertonicModelManager.state.collectAsStateWithLifecycle()
    val playbackState by app.playbackController.state.collectAsStateWithLifecycle()
    val downloadState by app.audioDownloadManager.state.collectAsStateWithLifecycle()

    var filter by remember { mutableStateOf(LibraryFilter.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var showAddSheet by remember { mutableStateOf(false) }
    var showUrlDialog by remember { mutableStateOf(false) }
    var showPasteTextDialog by remember { mutableStateOf(false) }
    var docPendingDelete by remember { mutableStateOf<DocumentEntity?>(null) }
    var isImporting by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        app.supertonicModelManager.refreshState()
    }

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

    val heroDoc = remember(documents, playbackState.documentId) {
        documents.firstOrNull { it.id == playbackState.documentId } ?: documents.firstOrNull()
    }
    val statusHint = if (modelState is ModelDownloadState.Ready) {
        "Supertonic 3 готов"
    } else {
        shortEngineDisplayName(settings.ttsEngine)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Obsidian Header
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "VoxaReader",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = "${documents.size} материалов · $statusHint",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularGlassIconButton(
                            onClick = {
                                showSearch = !showSearch
                                if (!showSearch) searchQuery = ""
                            },
                            contentDescription = "Поиск",
                            icon = if (showSearch) Icons.Rounded.Close else Icons.Rounded.Search,
                        )
                        CircularGlassIconButton(
                            onClick = onOpenSettings,
                            contentDescription = "Настройки",
                            icon = Icons.Rounded.Tune,
                        )
                    }
                }

                if (showSearch) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Поиск по названию или автору") },
                        singleLine = true,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            // Content
            if (documents.isEmpty() && !isImporting) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 32.dp)
                        .padding(bottom = 96.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .background(MaterialTheme.voxaColors.accentSoft),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoStories,
                                contentDescription = null,
                                modifier = Modifier.size(36.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = "Библиотека пуста",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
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
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 4.dp,
                        bottom = 112.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (isImporting) {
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

                    // Hero "Продолжить слушать" card
                    if (heroDoc != null && searchQuery.isBlank()) {
                        item(key = "hero_card") {
                            val isHeroPlaying = playbackState.documentId == heroDoc.id && playbackState.isPlaying
                            val isHeroLoading = playbackState.documentId == heroDoc.id && playbackState.isLoading
                            HeroContinueCard(
                                document = heroDoc,
                                activeParagraph = if (playbackState.documentId == heroDoc.id) {
                                    playbackState.paragraphIndex
                                } else {
                                    heroDoc.currentParagraphIndex
                                },
                                isPlaying = isHeroPlaying,
                                isLoading = isHeroLoading,
                                onOpen = { onOpenDocument(heroDoc.id) },
                                onTogglePlay = {
                                    onRequestNotificationPermission()
                                    if (playbackState.documentId == heroDoc.id) {
                                        app.playbackController.togglePlayPause(heroDoc.id, heroDoc.currentParagraphIndex)
                                    } else {
                                        app.playbackController.playDocument(heroDoc.id, heroDoc.currentParagraphIndex)
                                    }
                                },
                            )
                        }
                    }

                    // Filter Pills
                    item(key = "filters") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp, bottom = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            LibraryFilter.entries.forEach { item ->
                                val selected = filter == item
                                Surface(
                                    onClick = { filter = item },
                                    shape = CircleShape,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surface
                                    },
                                    contentColor = if (selected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    border = if (selected) {
                                        null
                                    } else {
                                        BorderStroke(1.dp, MaterialTheme.voxaColors.glassBorder)
                                    },
                                ) {
                                    Text(
                                        text = item.label,
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        ),
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                    )
                                }
                            }
                        }
                    }

                    if (filteredDocs.isEmpty()) {
                        item(key = "empty_filter") {
                            Text(
                                text = "Ничего не найдено",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 24.dp, horizontal = 4.dp),
                            )
                        }
                    } else {
                        items(filteredDocs, key = { it.id }) { doc ->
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

        // Snackbar above floating dock
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 84.dp),
        )

        // Floating Bottom Dock (Mini-Player + Circular '+' FAB)
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (playbackState.documentId != null) {
                MiniPlayerBar(
                    state = playbackState,
                    onOpenDocument = onOpenDocument,
                    onTogglePlay = { app.playbackController.togglePlayPause() },
                    onNext = { app.playbackController.nextParagraph() },
                    onClose = { app.playbackController.stop() },
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }
            Surface(
                onClick = { showAddSheet = true },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shadowElevation = 10.dp,
                modifier = Modifier.size(54.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Добавить",
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
        }
    }

    if (showAddSheet) {
        val sheetState = rememberModalBottomSheetState()
        ModalBottomSheet(
            onDismissRequest = { showAddSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(modifier = Modifier.padding(bottom = 24.dp)) {
                Text(
                    text = "Добавить в библиотеку",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                ListItem(
                    headlineContent = { Text("Сохранить статью по ссылке") },
                    supportingContent = { Text("Быстрая загрузка; при защите откроется WebView") },
                    leadingContent = { Icon(Icons.Rounded.Link, null, tint = MaterialTheme.colorScheme.primary) },
                    modifier = Modifier.clickable {
                        showAddSheet = false
                        showUrlDialog = true
                    },
                )
                ListItem(
                    headlineContent = { Text("Открыть сайт в WebView") },
                    supportingContent = { Text("Для Cloudflare, JS-сайтов и страниц с логином") },
                    leadingContent = { Icon(Icons.Rounded.Language, null, tint = MaterialTheme.colorScheme.primary) },
                    modifier = Modifier.clickable {
                        showAddSheet = false
                        onOpenWebView("https://habr.com/ru/articles/")
                    },
                )
                ListItem(
                    headlineContent = { Text("Импортировать книгу (FB2 / EPUB / TXT)") },
                    supportingContent = { Text("Поддерживаются .fb2, .fb2.zip, .epub и .txt") },
                    leadingContent = { Icon(Icons.Rounded.Book, null, tint = MaterialTheme.colorScheme.primary) },
                    modifier = Modifier.clickable {
                        showAddSheet = false
                        bookPicker.launch(arrayOf("*/*"))
                    },
                )
                ListItem(
                    headlineContent = { Text("Вставить текст вручную") },
                    supportingContent = { Text("Сохранить заметку или фрагмент для озвучки") },
                    leadingContent = { Icon(Icons.Rounded.TextFields, null, tint = MaterialTheme.colorScheme.primary) },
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
            containerColor = MaterialTheme.colorScheme.surface,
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
            containerColor = MaterialTheme.colorScheme.surface,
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
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Удалить из библиотеки?") },
            text = { Text("«${doc.title}» и весь его аудиокэш будут удалены с телефона.") },
            confirmButton = {
                Button(onClick = {
                    docPendingDelete = null
                    app.audioDownloadManager.cancelIfDocument(doc.id)
                    app.ttsOrchestrator.cancelPendingForDocument(doc.id)
                    app.playbackController.stopIfDocument(doc.id)
                    scope.launch(Dispatchers.IO) {
                        delay(150L)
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
private fun HeroContinueCard(
    document: DocumentEntity,
    activeParagraph: Int,
    isPlaying: Boolean,
    isLoading: Boolean,
    onOpen: () -> Unit,
    onTogglePlay: () -> Unit,
) {
    val gradient = Brush.linearGradient(
        colors = listOf(
            MaterialTheme.voxaColors.accentSoft,
            MaterialTheme.colorScheme.surface,
        ),
    )
    val meta = buildString {
        append("Абз. ${activeParagraph + 1}/${document.totalParagraphs.coerceAtLeast(1)}")
        val host = extractHost(document.sourceUrl)
        if (!host.isNullOrBlank()) {
            append(" · ")
            append(host)
        } else {
            append(" · ")
            append(sourceLabel(document.sourceType))
        }
        val cacheBadge = PlaybackCacheUiFormatter.formatLibraryCacheBadge(
            cachedCount = document.audioCachedCount,
            totalParagraphs = document.totalParagraphs,
        )
        if (cacheBadge != null) {
            append(" · ")
            append(cacheBadge.lowercase())
        }
    }

    Surface(
        onClick = onOpen,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, MaterialTheme.voxaColors.glassBorder),
        color = Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(gradient),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                text = "ПРОДОЛЖИТЬ СЛУШАТЬ",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.sp,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = document.title,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold,
                    lineHeight = 22.sp,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                )
                Surface(
                    onClick = onTogglePlay,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shadowElevation = 6.dp,
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (isPlaying) "Пауза" else "Слушать",
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DocumentCard(
    document: DocumentEntity,
    activeDownloadLabel: String? = null,
    onClick: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    val progress = if (document.totalParagraphs > 0) {
        ((document.currentParagraphIndex + 1).toFloat() / document.totalParagraphs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val isBook = document.sourceType in setOf(
        SourceType.BOOK_FB2,
        SourceType.BOOK_EPUB,
        SourceType.BOOK_TXT,
    )
    val isFullyCached = document.totalParagraphs > 0 && document.audioCachedCount >= document.totalParagraphs
    val cacheLabel = activeDownloadLabel ?: PlaybackCacheUiFormatter.formatLibraryCacheBadge(
        cachedCount = document.audioCachedCount,
        totalParagraphs = document.totalParagraphs,
    )

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.voxaColors.glassBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (isBook) {
                Box(
                    modifier = Modifier
                        .width(40.dp)
                        .height(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(bookCoverGradient(document.title)),
                    contentAlignment = Alignment.BottomStart,
                ) {
                    Text(
                        text = sourceLabel(document.sourceType),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.padding(5.dp),
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.voxaColors.accentSoft),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Article,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = document.title,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val baseMeta = when {
                        document.author.isNotBlank() -> document.author
                        !document.sourceUrl.isNullOrBlank() -> extractHost(document.sourceUrl) ?: sourceLabel(document.sourceType)
                        else -> sourceLabel(document.sourceType)
                    }
                    Text(
                        text = baseMeta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (cacheLabel != null) {
                        if (activeDownloadLabel != null) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(10.dp),
                                strokeWidth = 1.5.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.OfflinePin,
                                contentDescription = null,
                                tint = MaterialTheme.voxaColors.bookmark,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                        Text(
                            text = cacheLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (activeDownloadLabel != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.voxaColors.bookmark
                            },
                            maxLines = 1,
                        )
                    }
                }
            }

            ProgressRing(
                progress = progress,
                color = if (isFullyCached) MaterialTheme.voxaColors.bookmark else MaterialTheme.colorScheme.primary,
                size = 38.dp,
            )

            IconButton(
                onClick = onDeleteClick,
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Удалить",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

private fun sourceLabel(sourceType: String): String = when (sourceType) {
    SourceType.ARTICLE -> "Статья"
    SourceType.BOOK_FB2 -> "FB2"
    SourceType.BOOK_EPUB -> "EPUB"
    SourceType.BOOK_TXT -> "TXT"
    else -> "Текст"
}

private fun extractHost(url: String?): String? {
    if (url.isNullOrBlank()) return null
    return runCatching { URI(url).host?.removePrefix("www.") }.getOrNull()
}

private fun bookCoverGradient(seed: String): Brush {
    val palettes = listOf(
        listOf(Color(0xFF1D4E56), Color(0xFF0F262B)),
        listOf(Color(0xFF8D4E2A), Color(0xFF3A1F10)),
        listOf(Color(0xFF2E3366), Color(0xFF12142B)),
        listOf(Color(0xFF234B72), Color(0xFF0D2036)),
        listOf(Color(0xFF4A2E5E), Color(0xFF1D1128)),
    )
    val chosen = palettes[abs(seed.hashCode()) % palettes.size]
    return Brush.linearGradient(colors = chosen)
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
