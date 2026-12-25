package com.voxareader.app.ui.reader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voxareader.app.VoxaReaderApp
import com.voxareader.app.data.db.BookmarkEntity
import com.voxareader.app.data.db.ParagraphEntity
import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.data.prefs.ParagraphPausePreset
import com.voxareader.app.playback.SleepTimerOption
import com.voxareader.app.ui.components.CircularGlassIconButton
import com.voxareader.app.ui.components.EqualizerBars
import com.voxareader.app.ui.components.shortEngineDisplayName
import com.voxareader.app.ui.theme.voxaColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ReaderScreen(
    app: VoxaReaderApp,
    documentId: Long,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit = {},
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
    val isCurrentBookmarked = activeParagraphIndex in bookmarkedParagraphs
    val pausePreset = ParagraphPausePreset.fromMs(settings.paragraphPauseMs)
    val readingProgress = if (paragraphs.isNotEmpty()) {
        ((activeParagraphIndex + 1).toFloat() / paragraphs.size.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val animatedProgress by animateFloatAsState(
        targetValue = readingProgress,
        animationSpec = tween(durationMillis = 280),
        label = "readerProgress",
    )

    val listState = rememberLazyListState()
    var initialScrollDone by remember(documentId) { mutableStateOf(false) }

    var showTocSheet by remember { mutableStateOf(false) }
    var showBookmarksSheet by remember { mutableStateOf(false) }
    var showTtsSheet by remember { mutableStateOf(false) }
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

    fun toggleBookmarkAtCurrent() {
        val p = paragraphs.getOrNull(activeParagraphIndex) ?: return
        if (isCurrentBookmarked) {
            scope.launch(Dispatchers.IO) {
                app.database.bookmarkDao().deleteAtPosition(documentId, activeParagraphIndex)
            }
            scope.launch { snackbarHostState.showSnackbar("Закладка удалена") }
        } else {
            addBookmarkAt(p)
            scope.launch { snackbarHostState.showSnackbar("Закладка сохранена") }
        }
    }

    val isDownloadingThisDoc = downloadState.isDownloading && downloadState.documentId == documentId
    val docCachedCount = document?.audioCachedCount ?: 0
    val isDocCached = docCachedCount > 0 &&
        paragraphs.isNotEmpty() &&
        docCachedCount >= paragraphs.size
    val cacheBannerState = PlaybackCacheUiFormatter.buildBannerState(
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
    val chipEngineLabel = if (isThisDocActive && playbackState.engineBadge.contains("резерв")) {
        playbackState.engineBadge
    } else {
        shortEngineDisplayName(settings.ttsEngine)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Minimal Obsidian Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularGlassIconButton(
                    onClick = onBack,
                    contentDescription = "Назад",
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    size = 38.dp,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = document?.title ?: "Чтение",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = if (paragraphs.isNotEmpty()) {
                            buildString {
                                append("Абз. ${activeParagraphIndex + 1} из ${paragraphs.size}")
                                if (cacheBannerState is ReaderCacheBannerState.Hidden && docCachedCount > 0) {
                                    append(" · кэш ${docCachedCount.coerceAtMost(paragraphs.size)}/${paragraphs.size}")
                                }
                                append(" · ${pausePreset.shortLabel}")
                            }
                        } else {
                            "Загрузка…"
                        },
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CircularGlassIconButton(
                        onClick = ::toggleBookmarkAtCurrent,
                        contentDescription = if (isCurrentBookmarked) "Убрать закладку" else "Поставить закладку",
                        icon = if (isCurrentBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                        tint = if (isCurrentBookmarked) MaterialTheme.voxaColors.bookmark else MaterialTheme.colorScheme.onSurface,
                        size = 38.dp,
                    )
                    CircularGlassIconButton(
                        onClick = { showBookmarksSheet = true },
                        contentDescription = "Список закладок",
                        icon = Icons.Rounded.Bookmarks,
                        tint = if (bookmarks.isNotEmpty()) MaterialTheme.voxaColors.bookmark else MaterialTheme.colorScheme.onSurfaceVariant,
                        size = 38.dp,
                    )
                }
            }

            // Hairline reading progress bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(MaterialTheme.voxaColors.glassBorder),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(animatedProgress)
                        .background(MaterialTheme.colorScheme.primary),
                )
            }

            // Live caching / buffering status strip
            AnimatedVisibility(
                visible = cacheBannerState !is ReaderCacheBannerState.Hidden,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                ReaderCacheStatusStrip(
                    state = cacheBannerState,
                    onCancelDownload = { app.audioDownloadManager.cancel() },
                )
            }

            // Focus-Reading Paragraphs
            val accentBarColor = MaterialTheme.colorScheme.primary
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 168.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(paragraphs, key = { it.paragraphIndex }) { paragraph ->
                    val isActive = paragraph.paragraphIndex == activeParagraphIndex
                    val hasBookmark = paragraph.paragraphIndex in bookmarkedParagraphs
                    val targetAlpha = when {
                        isActive || !settings.focusReadingDimming -> 1f
                        paragraph.isHeading -> 0.80f
                        else -> 0.50f
                    }
                    val paraAlpha by animateFloatAsState(
                        targetValue = targetAlpha,
                        animationSpec = tween(durationMillis = 200),
                        label = "paraAlpha",
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .alpha(paraAlpha)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isActive) MaterialTheme.voxaColors.accentSoft else Color.Transparent)
                            .drawBehind {
                                if (isActive) {
                                    val barWidth = 3.dp.toPx()
                                    val vPad = 8.dp.toPx()
                                    drawRoundRect(
                                        color = accentBarColor,
                                        topLeft = Offset(0f, vPad),
                                        size = Size(barWidth, (size.height - vPad * 2f).coerceAtLeast(0f)),
                                        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
                                    )
                                }
                            }
                            .combinedClickable(
                                onClick = { startFrom(paragraph.paragraphIndex) },
                                onLongClick = {
                                    bookmarkNoteInput = ""
                                    paragraphForAction = paragraph
                                },
                            )
                            .padding(start = 13.dp, end = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = paragraph.text,
                            modifier = Modifier
                                .weight(1f)
                                .padding(vertical = 9.dp),
                            fontSize = if (paragraph.isHeading) {
                                (settings.readerFontSizeSp + 3).sp
                            } else {
                                settings.readerFontSizeSp.sp
                            },
                            lineHeight = if (paragraph.isHeading) {
                                (settings.readerFontSizeSp + 10).sp
                            } else {
                                (settings.readerFontSizeSp + 10).sp
                            },
                            fontWeight = if (paragraph.isHeading) FontWeight.Bold else FontWeight.Normal,
                            color = MaterialTheme.colorScheme.onBackground,
                        )

                        if (hasBookmark) {
                            Icon(
                                imageVector = Icons.Rounded.Bookmark,
                                contentDescription = "Закладка",
                                tint = MaterialTheme.voxaColors.bookmark,
                                modifier = Modifier
                                    .padding(start = 6.dp)
                                    .size(16.dp),
                            )
                        }
                    }
                }
            }
        }

        // Jump back to active paragraph pill
        AnimatedVisibility(
            visible = showJumpButton,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 16.dp, bottom = 140.dp),
        ) {
            Surface(
                onClick = {
                    scope.launch {
                        listState.animateScrollToItem(
                            activeParagraphIndex.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0)),
                        )
                    }
                },
                shape = CircleShape,
                color = MaterialTheme.voxaColors.glassSurface,
                border = BorderStroke(1.dp, MaterialTheme.voxaColors.glassBorder),
                shadowElevation = 8.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MyLocation,
                        contentDescription = "К текущему месту",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "К тексту",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        // Snackbar positioned above floating dock
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 136.dp),
        )

        // Floating Obsidian Glass Dock
        ReaderGlassDock(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            isPlaying = isThisDocActive && playbackState.isPlaying,
            isLoading = isThisDocActive && playbackState.isLoading,
            isDownloading = isDownloadingThisDoc,
            isDocCached = isDocCached,
            engineLabel = chipEngineLabel,
            speed = playbackState.speed,
            sleepTimerLabel = formatSleepRemaining(
                playbackState.sleepTimerOption,
                playbackState.sleepSecondsRemaining,
            ),
            hasChapters = chapters.size > 1,
            onTtsChipClick = { showTtsSheet = true },
            onSpeedClick = { showSpeedMenu = true },
            onSleepClick = { showSleepMenu = true },
            onDownloadClick = {
                if (isDownloadingThisDoc) {
                    app.audioDownloadManager.cancel()
                } else {
                    val currentChapter = paragraphs.getOrNull(activeParagraphIndex)?.chapterIndex
                    val chapterOnly = if (chapters.size > 1) currentChapter else null
                    app.audioDownloadManager.downloadRange(documentId, chapterOnly)
                }
            },
            onPrev = {
                if (isThisDocActive) app.playbackController.previousParagraph()
                else startFrom((activeParagraphIndex - 1).coerceAtLeast(0))
            },
            onTogglePlay = ::togglePlay,
            onNext = {
                if (isThisDocActive) app.playbackController.nextParagraph()
                else startFrom((activeParagraphIndex + 1).coerceAtMost((paragraphs.size - 1).coerceAtLeast(0)))
            },
            onListClick = {
                if (chapters.size > 1) showTocSheet = true else showBookmarksSheet = true
            },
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
    }

    if (showTtsSheet) {
        ReaderTtsSheet(
            app = app,
            settings = settings,
            onDismiss = { showTtsSheet = false },
            onOpenSettings = onOpenSettings,
        )
    }

    paragraphForAction?.let { p ->
        AlertDialog(
            onDismissRequest = { paragraphForAction = null },
            containerColor = MaterialTheme.colorScheme.surface,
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
        ModalBottomSheet(
            onDismissRequest = { showTocSheet = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Text(
                text = "Оглавление",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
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
                                listState.scrollToItem(
                                    chapter.startParagraphIndex.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0)),
                                )
                            }
                            startFrom(chapter.startParagraphIndex)
                        }),
                    )
                }
            }
        }
    }

    if (showBookmarksSheet) {
        ModalBottomSheet(
            onDismissRequest = { showBookmarksSheet = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Text(
                text = "Закладки (${bookmarks.size})",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            if (bookmarks.isEmpty()) {
                Text(
                    text = "Пока нет закладок. Нажмите иконку закладки вверху или удерживайте любой абзац.",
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
                                    listState.scrollToItem(
                                        bm.paragraphIndex.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0)),
                                    )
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
private fun ReaderGlassDock(
    modifier: Modifier = Modifier,
    isPlaying: Boolean,
    isLoading: Boolean,
    isDownloading: Boolean,
    isDocCached: Boolean,
    engineLabel: String,
    speed: Float,
    sleepTimerLabel: String?,
    hasChapters: Boolean,
    onTtsChipClick: () -> Unit,
    onSpeedClick: () -> Unit,
    onSleepClick: () -> Unit,
    onDownloadClick: () -> Unit,
    onPrev: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onListClick: () -> Unit,
    speedDropdown: @Composable () -> Unit,
    sleepDropdown: @Composable () -> Unit,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Row 1: Floating mini-chips (TTS picker left, speed + sleep right)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                onClick = onTtsChipClick,
                shape = CircleShape,
                color = MaterialTheme.voxaColors.glassSurface,
                border = BorderStroke(1.dp, MaterialTheme.voxaColors.glassBorder),
                shadowElevation = 6.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    EqualizerBars(
                        isPlaying = isPlaying,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = engineLabel,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Выбрать источник TTS",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box {
                    Surface(
                        onClick = onSpeedClick,
                        shape = CircleShape,
                        color = MaterialTheme.voxaColors.glassSurface,
                        border = BorderStroke(1.dp, MaterialTheme.voxaColors.glassBorder),
                        shadowElevation = 6.dp,
                    ) {
                        Text(
                            text = "${speed}×",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                        )
                    }
                    speedDropdown()
                }
                Box {
                    Surface(
                        onClick = onSleepClick,
                        shape = CircleShape,
                        color = MaterialTheme.voxaColors.glassSurface,
                        border = BorderStroke(1.dp, MaterialTheme.voxaColors.glassBorder),
                        shadowElevation = 6.dp,
                    ) {
                        Row(
                            modifier = Modifier.padding(
                                horizontal = if (sleepTimerLabel != null) 10.dp else 8.dp,
                                vertical = 7.dp,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Bedtime,
                                contentDescription = "Таймер сна",
                                tint = if (sleepTimerLabel != null) {
                                    MaterialTheme.voxaColors.bookmark
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(17.dp),
                            )
                            if (sleepTimerLabel != null) {
                                Text(
                                    text = sleepTimerLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.voxaColors.bookmark,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    sleepDropdown()
                }
            }
        }

        // Row 2: Floating Glass Transport Pill
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.voxaColors.glassSurface,
            border = BorderStroke(1.dp, MaterialTheme.voxaColors.glassBorder),
            shadowElevation = 12.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(
                    onClick = onDownloadClick,
                    modifier = Modifier.size(40.dp),
                ) {
                    if (isDownloading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.voxaColors.bookmark,
                        )
                    } else {
                        Icon(
                            imageVector = if (isDocCached) Icons.Rounded.OfflinePin else Icons.Rounded.Download,
                            contentDescription = if (isDownloading) "Отменить загрузку" else "Скачать аудио в кэш",
                            tint = if (isDocCached) MaterialTheme.voxaColors.bookmark else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    IconButton(
                        onClick = onPrev,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipPrevious,
                            contentDescription = "Предыдущий абзац",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(26.dp),
                        )
                    }

                    Surface(
                        onClick = onTogglePlay,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        shadowElevation = 8.dp,
                        modifier = Modifier.size(52.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (isLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    strokeWidth = 2.5.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            } else {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (isPlaying) "Пауза" else "Озвучить",
                                    modifier = Modifier.size(28.dp),
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = onNext,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipNext,
                            contentDescription = "Следующий абзац",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }

                IconButton(
                    onClick = onListClick,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = if (hasChapters) Icons.AutoMirrored.Rounded.List else Icons.Rounded.Bookmarks,
                        contentDescription = if (hasChapters) "Оглавление" else "Закладки",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

private fun formatSleepRemaining(option: SleepTimerOption, secondsRemaining: Long?): String? {
    return when (option) {
        SleepTimerOption.OFF -> null
        SleepTimerOption.END_OF_CHAPTER -> "глава"
        else -> {
            val secs = secondsRemaining ?: return option.label
            val m = secs / 60
            val s = secs % 60
            "%d:%02d".format(m, s)
        }
    }
}

@Composable
private fun ReaderCacheStatusStrip(
    state: ReaderCacheBannerState,
    onCancelDownload: () -> Unit,
) {
    if (state is ReaderCacheBannerState.Hidden) return

    val borderColor = MaterialTheme.voxaColors.glassBorder
    val bgColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(bgColor)
            .drawBehind {
                drawLine(
                    color = borderColor,
                    start = Offset(0f, size.height),
                    end = Offset(size.width, size.height),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            .padding(horizontal = 16.dp, vertical = 7.dp),
    ) {
        when (state) {
            is ReaderCacheBannerState.ManualDownload -> {
                val accent = MaterialTheme.voxaColors.bookmark
                val animatedProgress by animateFloatAsState(
                    targetValue = state.progress.coerceIn(0f, 1f),
                    animationSpec = tween(durationMillis = 220),
                    label = "manualDownloadProgress",
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        strokeWidth = 1.6.dp,
                        color = accent,
                    )
                    Text(
                        text = state.title,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = state.detail,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = accent,
                        maxLines = 1,
                    )
                    Text(
                        text = "Отмена",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onCancelDownload)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Spacer(Modifier.height(5.dp))
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(50)),
                    color = accent,
                    trackColor = borderColor,
                )
            }
            is ReaderCacheBannerState.AutoBuffering -> {
                val accent = if (state.isActive) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.voxaColors.bookmark
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (state.isActive) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.6.dp,
                            color = accent,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.OfflinePin,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    Text(
                        text = state.title,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = state.detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.isFullyCached) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(5.dp))
                val targetProgress = state.progress
                if (targetProgress == null) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(50)),
                        color = accent,
                        trackColor = borderColor,
                    )
                } else {
                    val animatedBufferProgress by animateFloatAsState(
                        targetValue = targetProgress.coerceIn(0f, 1f),
                        animationSpec = tween(durationMillis = 240),
                        label = "autoBufferProgress",
                    )
                    LinearProgressIndicator(
                        progress = { animatedBufferProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(50)),
                        color = accent,
                        trackColor = borderColor,
                    )
                }
            }
            ReaderCacheBannerState.Hidden -> Unit
        }
    }
}
