package com.voxareader.app.ui.reader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voxareader.app.VoxaReaderApp
import com.voxareader.app.data.db.BookmarkEntity
import com.voxareader.app.data.db.ParagraphEntity
import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.playback.SleepTimerOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ReaderScreen(
    app: VoxaReaderApp,
    documentId: Long,
    onBack: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val document by app.database.documentDao().observeDocument(documentId)
        .collectAsStateWithLifecycle(initialValue = null)
    val chapters by app.database.documentDao().observeChapters(documentId)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val paragraphs by app.database.documentDao().observeParagraphs(documentId)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val bookmarks by app.database.bookmarkDao().observeBookmarks(documentId)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val settings by app.settingsRepository.settingsFlow
        .collectAsStateWithLifecycle(initialValue = AppSettings())
    val playbackState by app.playbackController.state.collectAsStateWithLifecycle()
    val downloadState by app.audioDownloadManager.state.collectAsStateWithLifecycle()

    val isThisDocActive = playbackState.documentId == documentId
    val activeParagraphIndex = if (isThisDocActive) {
        playbackState.paragraphIndex
    } else {
        document?.currentParagraphIndex ?: 0
    }
    val bookmarkedParagraphs = remember(bookmarks) {
        bookmarks.map { it.paragraphIndex }.toSet()
    }

    val listState = rememberLazyListState()
    var initialScrollDone by remember(documentId) { mutableStateOf(false) }

    var showTocSheet by remember { mutableStateOf(false) }
    var showBookmarksSheet by remember { mutableStateOf(false) }
    var showSpeedMenu by remember { mutableStateOf(false) }
    var showSleepMenu by remember { mutableStateOf(false) }
    var paragraphForAction by remember { mutableStateOf<ParagraphEntity?>(null) }
    var bookmarkNoteInput by remember { mutableStateOf("") }

    LaunchedEffect(documentId) {
        app.database.documentDao().touchLastOpened(documentId)
    }

    // Initial jump to saved reading position
    LaunchedEffect(paragraphs.size, document?.currentParagraphIndex) {
        if (!initialScrollDone && paragraphs.isNotEmpty() && document != null) {
            val target = (document?.currentParagraphIndex ?: 0).coerceIn(0, paragraphs.lastIndex)
            listState.scrollToItem(target)
            initialScrollDone = true
        }
    }

    // Smooth auto-scroll when active paragraph changes (only if not manually scrolling)
    LaunchedEffect(activeParagraphIndex, isThisDocActive) {
        if (isThisDocActive && paragraphs.isNotEmpty() && !listState.isScrollInProgress) {
            val target = activeParagraphIndex.coerceIn(0, paragraphs.lastIndex)
            val visible = listState.layoutInfo.visibleItemsInfo.map { it.index }
            if (target !in visible) {
                listState.animateScrollToItem(target)
            }
        }
    }

    LaunchedEffect(playbackState.errorMessage) {
        val msg = playbackState.errorMessage
        if (isThisDocActive && !msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(downloadState.message) {
        val msg = downloadState.message
        if (downloadState.documentId == documentId && !msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            app.audioDownloadManager.clearMessage()
        }
    }

    val showJumpButton by remember(activeParagraphIndex) {
        derivedStateOf {
            val visible = listState.layoutInfo.visibleItemsInfo.map { it.index }
            visible.isNotEmpty() && activeParagraphIndex !in visible
        }
    }

    fun startFrom(index: Int) {
        onRequestNotificationPermission()
        app.playbackController.playDocument(documentId, index)
    }

    fun togglePlay() {
        onRequestNotificationPermission()
        if (isThisDocActive) {
            app.playbackController.togglePlayPause(documentId, activeParagraphIndex)
        } else {
            app.playbackController.playDocument(documentId, activeParagraphIndex)
        }
    }

    fun addBookmarkAt(paragraph: ParagraphEntity, note: String = "") {
        scope.launch(Dispatchers.IO) {
            app.database.bookmarkDao().insert(
                BookmarkEntity(
                    documentId = documentId,
                    chapterIndex = paragraph.chapterIndex,
                    paragraphIndex = paragraph.paragraphIndex,
                    quote = paragraph.text.take(180),
                    note = note.trim(),
                ),
            )
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Назад")
                    }
                },
                title = {
                    Text(
                        text = document?.title ?: "Чтение",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    if (chapters.size > 1) {
                        IconButton(onClick = { showTocSheet = true }) {
                            Icon(Icons.AutoMirrored.Rounded.List, contentDescription = "Оглавление")
                        }
                    }
                    IconButton(onClick = { showBookmarksSheet = true }) {
                        Icon(Icons.Rounded.Bookmarks, contentDescription = "Закладки")
                    }
                    IconButton(onClick = {
                        if (downloadState.isDownloading && downloadState.documentId == documentId) {
                            app.audioDownloadManager.cancel()
                        } else {
                            val currentChapter = paragraphs.getOrNull(activeParagraphIndex)?.chapterIndex
                            val chapterOnly = if (chapters.size > 1) currentChapter else null
                            app.audioDownloadManager.downloadRange(documentId, chapterOnly)
                        }
                    }) {
                        Icon(Icons.Rounded.Download, contentDescription = "Скачать аудио")
                    }
                },
            )
        },
        floatingActionButton = {
            if (showJumpButton) {
                FloatingActionButton(
                    onClick = {
                        scope.launch {
                            listState.animateScrollToItem(activeParagraphIndex.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0)))
                        }
                    },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(Icons.Rounded.MyLocation, contentDescription = "К текущему месту")
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            ReaderPlayerBar(
                isPlaying = isThisDocActive && playbackState.isPlaying,
                isLoading = isThisDocActive && playbackState.isLoading,
                paragraphIndex = activeParagraphIndex,
                totalParagraphs = paragraphs.size,
                speed = playbackState.speed,
                engineBadge = if (isThisDocActive) playbackState.engineBadge else "",
                sleepTimerLabel = formatSleepRemaining(
                    playbackState.sleepTimerOption,
                    playbackState.sleepSecondsRemaining,
                ),
                onTogglePlay = ::togglePlay,
                onPrev = {
                    if (isThisDocActive) app.playbackController.previousParagraph()
                    else startFrom((activeParagraphIndex - 1).coerceAtLeast(0))
                },
                onNext = {
                    if (isThisDocActive) app.playbackController.nextParagraph()
                    else startFrom((activeParagraphIndex + 1).coerceAtMost((paragraphs.size - 1).coerceAtLeast(0)))
                },
                onBookmarkCurrent = {
                    paragraphs.getOrNull(activeParagraphIndex)?.let { p ->
                        addBookmarkAt(p)
                        scope.launch { snackbarHostState.showSnackbar("Закладка сохранена") }
                    }
                },
                onSpeedClick = { showSpeedMenu = true },
                onSleepClick = { showSleepMenu = true },
                speedDropdown = {
                    DropdownMenu(
                        expanded = showSpeedMenu,
                        onDismissRequest = { showSpeedMenu = false },
                    ) {
                        listOf(0.75f, 0.9f, 1.0f, 1.15f, 1.25f, 1.5f, 1.75f, 2.0f).forEach { sp ->
                            DropdownMenuItem(
                                text = { Text("${sp}×") },
                                onClick = {
                                    showSpeedMenu = false
                                    app.playbackController.setSpeed(sp)
                                },
                            )
                        }
                    }
                },
                sleepDropdown = {
                    DropdownMenu(
                        expanded = showSleepMenu,
                        onDismissRequest = { showSleepMenu = false },
                    ) {
                        SleepTimerOption.entries.forEach { opt ->
                            DropdownMenuItem(
                                text = { Text(opt.label) },
                                onClick = {
                                    showSleepMenu = false
                                    app.playbackController.setSleepTimer(opt)
                                },
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (downloadState.isDownloading && downloadState.documentId == documentId) {
                val p = if (downloadState.total > 0) {
                    downloadState.done.toFloat() / downloadState.total.toFloat()
                } else 0f
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Text(
                        text = "Кэширование аудио: ${downloadState.done}/${downloadState.total} абз. (нажмите значок загрузки для отмены)",
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(paragraphs, key = { it.paragraphIndex }) { paragraph ->
                    val isActive = paragraph.paragraphIndex == activeParagraphIndex
                    val hasBookmark = paragraph.paragraphIndex in bookmarkedParagraphs
                    val bgColor = when {
                        isActive -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                        else -> MaterialTheme.colorScheme.background
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(bgColor)
                            .combinedClickable(
                                onClick = { startFrom(paragraph.paragraphIndex) },
                                onLongClick = {
                                    bookmarkNoteInput = ""
                                    paragraphForAction = paragraph
                                },
                            )
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.Top) {
                            Text(
                                text = paragraph.text,
                                modifier = Modifier.weight(1f),
                                fontSize = if (paragraph.isHeading) {
                                    (settings.readerFontSizeSp + 3).sp
                                } else {
                                    settings.readerFontSizeSp.sp
                                },
                                lineHeight = if (paragraph.isHeading) {
                                    (settings.readerFontSizeSp + 10).sp
                                } else {
                                    (settings.readerFontSizeSp + 9).sp
                                },
                                fontWeight = if (paragraph.isHeading) FontWeight.Bold else FontWeight.Normal,
                                color = if (isActive) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onBackground
                                },
                            )
                            if (hasBookmark) {
                                Icon(
                                    imageVector = Icons.Rounded.Bookmark,
                                    contentDescription = "Закладка",
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier
                                        .padding(start = 6.dp, top = 2.dp)
                                        .size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    paragraphForAction?.let { p ->
        AlertDialog(
            onDismissRequest = { paragraphForAction = null },
            title = { Text("Действия с абзацем №${p.paragraphIndex + 1}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = p.text.take(180),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = bookmarkNoteInput,
                        onValueChange = { bookmarkNoteInput = it },
                        label = { Text("Заметка к закладке (необязательно)") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextButton(onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("VoxaReader", p.text))
                        paragraphForAction = null
                        scope.launch { snackbarHostState.showSnackbar("Скопировано") }
                    }) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Скопировать текст")
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    addBookmarkAt(p, bookmarkNoteInput)
                    paragraphForAction = null
                    scope.launch { snackbarHostState.showSnackbar("Закладка добавлена") }
                }) {
                    Text("В закладки")
                }
            },
            dismissButton = {
                TextButton(onClick = { paragraphForAction = null }) { Text("Закрыть") }
            },
        )
    }

    if (showTocSheet) {
        ModalBottomSheet(onDismissRequest = { showTocSheet = false }) {
            Text(
                text = "Оглавление",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                items(chapters, key = { it.id }) { chapter ->
                    ListItem(
                        headlineContent = { Text(chapter.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text("Абзацы ${chapter.startParagraphIndex + 1}–${chapter.endParagraphIndex + 1}") },
                        modifier = Modifier.combinedClickable(onClick = {
                            showTocSheet = false
                            scope.launch {
                                listState.scrollToItem(chapter.startParagraphIndex.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0)))
                            }
                            startFrom(chapter.startParagraphIndex)
                        }),
                    )
                }
            }
        }
    }

    if (showBookmarksSheet) {
        ModalBottomSheet(onDismissRequest = { showBookmarksSheet = false }) {
            Text(
                text = "Закладки (${bookmarks.size})",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            if (bookmarks.isEmpty()) {
                Text(
                    text = "Пока нет закладок. Удерживайте любой абзац или нажмите кнопку закладки внизу.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                )
            } else {
                LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                    items(bookmarks, key = { it.id }) { bm ->
                        ListItem(
                            headlineContent = {
                                Text(
                                    text = bm.quote,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            supportingContent = {
                                val chName = chapters.find { it.chapterIndex == bm.chapterIndex }?.title
                                val line = buildString {
                                    if (!chName.isNullOrBlank()) append("$chName • ")
                                    append("Абз. ${bm.paragraphIndex + 1}")
                                    if (bm.note.isNotBlank()) append("\n${bm.note}")
                                }
                                Text(line)
                            },
                            trailingContent = {
                                IconButton(onClick = {
                                    scope.launch(Dispatchers.IO) {
                                        app.database.bookmarkDao().deleteById(bm.id)
                                    }
                                }) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Удалить")
                                }
                            },
                            modifier = Modifier.combinedClickable(onClick = {
                                showBookmarksSheet = false
                                scope.launch {
                                    listState.scrollToItem(bm.paragraphIndex.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0)))
                                }
                                startFrom(bm.paragraphIndex)
                            }),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderPlayerBar(
    isPlaying: Boolean,
    isLoading: Boolean,
    paragraphIndex: Int,
    totalParagraphs: Int,
    speed: Float,
    engineBadge: String,
    sleepTimerLabel: String?,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onBookmarkCurrent: () -> Unit,
    onSpeedClick: () -> Unit,
    onSleepClick: () -> Unit,
    speedDropdown: @Composable () -> Unit,
    sleepDropdown: @Composable () -> Unit,
) {
    Surface(
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (totalParagraphs > 0) "Абзац ${paragraphIndex + 1} / $totalParagraphs" else "—",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (engineBadge.isNotBlank()) {
                    Text(
                        text = engineBadge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box {
                    AssistChip(
                        onClick = onSpeedClick,
                        label = { Text("${speed}×") },
                    )
                    speedDropdown()
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onPrev) {
                        Icon(Icons.Rounded.SkipPrevious, contentDescription = "Предыдущий абзац")
                    }
                    if (isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(horizontal = 12.dp)
                                .size(28.dp),
                            strokeWidth = 2.5.dp,
                        )
                    } else {
                        IconButton(
                            onClick = onTogglePlay,
                            modifier = Modifier.size(52.dp),
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (isPlaying) "Пауза" else "Озвучить",
                                modifier = Modifier.size(36.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    IconButton(onClick = onNext) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = "Следующий абзац")
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        IconButton(onClick = onSleepClick) {
                            Icon(
                                Icons.Rounded.Timer,
                                contentDescription = "Таймер сна",
                                tint = if (sleepTimerLabel != null) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                        sleepDropdown()
                    }
                    IconButton(onClick = onBookmarkCurrent) {
                        Icon(Icons.Rounded.BookmarkAdd, contentDescription = "Поставить закладку")
                    }
                }
            }
            if (sleepTimerLabel != null) {
                Text(
                    text = "Таймер сна: $sleepTimerLabel",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
            }
        }
    }
}

private fun formatSleepRemaining(option: SleepTimerOption, secondsRemaining: Long?): String? {
    return when (option) {
        SleepTimerOption.OFF -> null
        SleepTimerOption.END_OF_CHAPTER -> "до конца главы"
        else -> {
            val secs = secondsRemaining ?: return option.label
            val m = secs / 60
            val s = secs % 60
            "%d:%02d".format(m, s)
        }
    }
}
