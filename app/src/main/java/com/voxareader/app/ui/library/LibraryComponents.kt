package com.voxareader.app.ui.library

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voxareader.app.R
import com.voxareader.app.data.db.DocumentEntity
import com.voxareader.app.data.db.SourceType
import com.voxareader.app.ui.components.CircularGlassIconButton
import com.voxareader.app.ui.components.ProgressRing
import com.voxareader.app.ui.reader.PlaybackCacheUiFormatter
import com.voxareader.app.ui.theme.voxaColors
import java.net.URI
import kotlin.math.abs

@Composable
internal fun LibraryHeader(
    documentCount: Int,
    statusHint: String,
    showSearch: Boolean,
    searchQuery: String,
    onToggleSearch: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val searchFocusRequester = remember { FocusRequester() }
    LaunchedEffect(showSearch) {
        if (showSearch) {
            searchFocusRequester.requestFocus()
        }
    }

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
                val countLabel = pluralStringResource(R.plurals.materials_count, documentCount, documentCount)
                Text(
                    text = "$countLabel · $statusHint",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                CircularGlassIconButton(
                    onClick = onToggleSearch,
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
                onValueChange = onSearchQueryChange,
                placeholder = { Text("Поиск по названию или автору") },
                singleLine = true,
                shape = RoundedCornerShape(50),
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { onSearchQueryChange("") },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Очистить поиск",
                            )
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(searchFocusRequester),
            )
        }
    }
}

@Composable
internal fun LibraryEmptyState() {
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
}

@Composable
internal fun LibraryFilterRow(
    selectedFilter: LibraryFilter,
    onSelectFilter: (LibraryFilter) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LibraryFilter.entries.forEach { item ->
            val selected = selectedFilter == item
            Surface(
                onClick = { onSelectFilter(item) },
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

@Composable
internal fun HeroContinueCard(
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
                    modifier = Modifier.size(48.dp),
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
internal fun DocumentCard(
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
                modifier = Modifier.size(48.dp),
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddToLibrarySheet(
    onDismiss: () -> Unit,
    onAddUrl: () -> Unit,
    onOpenWebView: () -> Unit,
    onImportBook: () -> Unit,
    onPasteText: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
                modifier = Modifier.clickable(onClick = onAddUrl),
            )
            ListItem(
                headlineContent = { Text("Открыть сайт в WebView") },
                supportingContent = { Text("Для Cloudflare, JS-сайтов и страниц с логином") },
                leadingContent = { Icon(Icons.Rounded.Language, null, tint = MaterialTheme.colorScheme.primary) },
                modifier = Modifier.clickable(onClick = onOpenWebView),
            )
            ListItem(
                headlineContent = { Text("Импортировать книгу (FB2 / EPUB / TXT)") },
                supportingContent = { Text("Поддерживаются .fb2, .fb2.zip, .epub и .txt") },
                leadingContent = { Icon(Icons.Rounded.Book, null, tint = MaterialTheme.colorScheme.primary) },
                modifier = Modifier.clickable(onClick = onImportBook),
            )
            ListItem(
                headlineContent = { Text("Вставить текст вручную") },
                supportingContent = { Text("Сохранить заметку или фрагмент для озвучки") },
                leadingContent = { Icon(Icons.Rounded.TextFields, null, tint = MaterialTheme.colorScheme.primary) },
                modifier = Modifier.clickable(onClick = onPasteText),
            )
        }
    }
}

@Composable
internal fun AddUrlDialog(
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    var urlInput by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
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
                onClick = { onSubmit(urlInput) },
                enabled = urlInput.isNotBlank(),
            ) {
                Text("Сохранить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        },
    )
}

@Composable
internal fun PasteTextDialog(
    onDismiss: () -> Unit,
    onSubmit: (title: String?, body: String) -> Unit,
) {
    var titleInput by remember { mutableStateOf("") }
    var bodyInput by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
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
                onClick = { onSubmit(titleInput.takeIf { it.isNotBlank() }, bodyInput) },
                enabled = bodyInput.isNotBlank(),
            ) {
                Text("Сохранить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        },
    )
}

@Composable
internal fun DeleteDocumentDialog(
    document: DocumentEntity,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("Удалить из библиотеки?") },
        text = { Text("«${document.title}» и весь его аудиокэш будут удалены с телефона.") },
        confirmButton = {
            Button(onClick = onConfirm) { Text("Удалить") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        },
    )
}

internal fun sourceLabel(sourceType: String): String = when (sourceType) {
    SourceType.ARTICLE -> "Статья"
    SourceType.BOOK_FB2 -> "FB2"
    SourceType.BOOK_EPUB -> "EPUB"
    SourceType.BOOK_TXT -> "TXT"
    else -> "Текст"
}

internal fun extractHost(url: String?): String? {
    if (url.isNullOrBlank()) return null
    return runCatching { URI(url).host?.removePrefix("www.") }.getOrNull()
}

internal fun bookCoverGradient(seed: String): Brush {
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

internal fun resolveDisplayName(context: Context, uri: Uri): String? {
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
