package com.voxareader.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.voxareader.app.playback.PlaybackUiState
import com.voxareader.app.ui.theme.voxaColors

@Composable
fun MiniPlayerBar(
    state: PlaybackUiState,
    onOpenDocument: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onNext: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val docId = state.documentId ?: return
    val progress = if (state.totalParagraphs > 0) {
        ((state.paragraphIndex + 1).toFloat() / state.totalParagraphs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val sourceBadge = formatActiveSourceBadge(state)
    val accentColor = if (state.isFallbackEngine) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onOpenDocument(docId) },
        shape = RoundedCornerShape(24.dp),
        shadowElevation = 10.dp,
        color = MaterialTheme.voxaColors.glassSurface,
        border = BorderStroke(
            width = 1.dp,
            color = if (state.isFallbackEngine) accentColor.copy(alpha = 0.55f) else MaterialTheme.voxaColors.glassBorder,
        ),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                EqualizerBars(
                    isPlaying = state.isPlaying,
                    color = accentColor,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.documentTitle,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = buildString {
                        append("${state.paragraphIndex + 1}/${state.totalParagraphs.coerceAtLeast(1)}")
                        if (sourceBadge.isNotBlank()) {
                            append(" · ")
                            append(sourceBadge)
                        }
                        if (state.isBufferingAhead && state.bufferTargetCount > 0) {
                            append(" · кэш +${state.bufferedAheadCount}/${state.bufferTargetCount}")
                        } else if (state.bufferedAheadCount > 0) {
                            append(" · буфер +${state.bufferedAheadCount}")
                        }
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.isFallbackEngine) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (state.isLoading) {
                    Box(
                        modifier = Modifier.size(48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = accentColor,
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onTogglePlay),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (state.isPlaying) "Пауза" else "Играть",
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Закрыть плеер",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .background(MaterialTheme.voxaColors.glassBorder),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .height(2.5.dp)
                        .background(accentColor),
                )
            }
        }
    }
}
