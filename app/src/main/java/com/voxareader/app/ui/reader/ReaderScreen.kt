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
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.lifecycle.viewmodel.compose.viewModel
import com.voxareader.app.VoxaReaderApp
import com.voxareader.app.data.db.ParagraphEntity
import com.voxareader.app.playback.SleepTimerOption
import com.voxareader.app.ui.components.CircularGlassIconButton
import com.voxareader.app.ui.theme.voxaColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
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
    val viewModel: ReaderViewModel = viewModel(
        key = "reader_$documentId",
        factory = ReaderViewModel.factory(app, documentId),
    )
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val activeParagraphIndex = uiState.activeParagraphIndex
    val isThisDocActive = uiState.isThisDocActive
    val paragraphs = uiState.paragraphs
    val chapters = uiState.chapters
    val bookmarks = uiState.bookmarks
    val bookmarkedParagraphs = remember(bookmarks) { uiState.bookmarkedParagraphs }
    val settings = uiState.settings
    val playbackState = uiState.playbackState
    val downloadState = uiState.downloadState
    val cacheBannerState = uiState.cacheBannerState

    val animatedProgress by animateFloatAsState(
        targetValue = uiState.readingProgress,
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

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is ReaderEvent.ShowMessage -> snackbarHostState.showSnackbar(event.message)
            }
        }
    }

    // Initial jump to saved reading position
    LaunchedEffect(paragraphs.size, uiState.document?.currentParagraphIndex) {
        if (!initialScrollDone && paragraphs.isNotEmpty() && uiState.document != null) {
            val target = (uiState.document?.currentParagraphIndex ?: 0).coerceIn(0, paragraphs.lastIndex)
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
            viewModel.clearDownloadMessage()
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
        viewModel.playFrom(index)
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
                        text = uiState.document?.title ?: "Чтение",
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
                                if (cacheBannerState is ReaderCacheBannerState.Hidden && uiState.docCachedCount > 0) {
                                    append(" · кэш ${uiState.docCachedCount.coerceAtMost(paragraphs.size)}/${paragraphs.size}")
                                }
                                append(" · ${uiState.pausePreset.shortLabel}")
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
                        onClick = viewModel::toggleBookmarkAtCurrent,
                        contentDescription = if (uiState.isCurrentBookmarked) "Убрать закладку" else "Поставить закладку",
                        icon = if (uiState.isCurrentBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                        tint = if (uiState.isCurrentBookmarked) MaterialTheme.voxaColors.bookmark else MaterialTheme.colorScheme.onSurface,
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
                    onCancelDownload = viewModel::cancelDownload,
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
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onLongClickLabel = "Действия с абзацем",
                                onClick = {},
                                onLongClick = { paragraphForAction = paragraph },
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
                            lineHeight = (settings.readerFontSizeSp + 10).sp,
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
            isDownloading = uiState.isDownloadingThisDoc,
            isDocCached = uiState.isDocCached,
            engineLabel = uiState.chipEngineLabel,
            speed = playbackState.speed,
            sleepTimerLabel = formatSleepRemaining(
                playbackState.sleepTimerOption,
                playbackState.sleepSecondsRemaining,
            ),
            hasChapters = chapters.size > 1,
            onTtsChipClick = { showTtsSheet = true },
            onSpeedClick = { showSpeedMenu = true },
            onSleepClick = { showSleepMenu = true },
            onDownloadClick = viewModel::toggleDownloadAudio,
            onPrev = {
                onRequestNotificationPermission()
                viewModel.previousParagraph()
            },
            onTogglePlay = {
                onRequestNotificationPermission()
                viewModel.togglePlayPause()
            },
            onNext = {
                onRequestNotificationPermission()
                viewModel.nextParagraph()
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
                                viewModel.setSpeed(sp)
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
                                viewModel.setSleepTimer(opt)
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
        ParagraphActionDialog(
            paragraph = p,
            onDismiss = { paragraphForAction = null },
            onPlayFromHere = {
                paragraphForAction = null
                startFrom(p.paragraphIndex)
            },
            onCopyText = { text ->
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("VoxaReader", text))
                paragraphForAction = null
                scope.launch { snackbarHostState.showSnackbar("Скопировано") }
            },
            onSaveBookmark = { note ->
                viewModel.addBookmark(p, note)
                paragraphForAction = null
            },
        )
    }

    if (showTocSheet) {
        ReaderTocSheet(
            chapters = chapters,
            onDismiss = { showTocSheet = false },
            onSelectChapter = { chapter ->
                showTocSheet = false
                scope.launch {
                    listState.scrollToItem(
                        chapter.startParagraphIndex.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0)),
                    )
                }
                startFrom(chapter.startParagraphIndex)
            },
        )
    }

    if (showBookmarksSheet) {
        ReaderBookmarksSheet(
            bookmarks = bookmarks,
            chapters = chapters,
            onDismiss = { showBookmarksSheet = false },
            onSelectBookmark = { bm ->
                showBookmarksSheet = false
                scope.launch {
                    listState.scrollToItem(
                        bm.paragraphIndex.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0)),
                    )
                }
                startFrom(bm.paragraphIndex)
            },
            onDeleteBookmark = viewModel::deleteBookmark,
        )
    }
}
