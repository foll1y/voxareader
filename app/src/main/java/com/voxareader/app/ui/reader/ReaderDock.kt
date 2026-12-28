package com.voxareader.app.ui.reader

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.voxareader.app.playback.SleepTimerOption
import com.voxareader.app.ui.components.EqualizerBars
import com.voxareader.app.ui.theme.voxaColors

@Composable
internal fun ReaderGlassDock(
    modifier: Modifier = Modifier,
    isPlaying: Boolean,
    isLoading: Boolean,
    isDownloading: Boolean,
    isDocCached: Boolean,
    engineLabel: String,
    isFallbackEngine: Boolean = false,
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
    onRightActionClick: () -> Unit,
) {
    val chipAccent = if (isFallbackEngine) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }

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
                color = if (isFallbackEngine) {
                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f)
                } else {
                    MaterialTheme.voxaColors.glassSurface
                },
                border = BorderStroke(
                    1.dp,
                    if (isFallbackEngine) chipAccent.copy(alpha = 0.65f) else MaterialTheme.voxaColors.glassBorder,
                ),
                shadowElevation = 6.dp,
                modifier = Modifier.weight(1f, fill = false),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    EqualizerBars(
                        isPlaying = isPlaying,
                        color = chipAccent,
                    )
                    Text(
                        text = engineLabel,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = if (isFallbackEngine) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Выбрать источник TTS",
                        tint = if (isFallbackEngine) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Spacer(Modifier.size(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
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
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
                Surface(
                    onClick = onSleepClick,
                    shape = CircleShape,
                    color = MaterialTheme.voxaColors.glassSurface,
                    border = BorderStroke(1.dp, MaterialTheme.voxaColors.glassBorder),
                    shadowElevation = 6.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(
                            horizontal = if (sleepTimerLabel != null) 11.dp else 10.dp,
                            vertical = 10.dp,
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
            }
        }

        // Row 2: Floating Glass Transport Pill (all >= 48dp touch targets)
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
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(
                    onClick = onDownloadClick,
                    modifier = Modifier.size(48.dp),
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(
                        onClick = onPrev,
                        modifier = Modifier.size(48.dp),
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
                        modifier = Modifier.size(48.dp),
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
                    onClick = onRightActionClick,
                    modifier = Modifier.size(48.dp),
                ) {
                    if (hasChapters) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.List,
                            contentDescription = "Оглавление",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp),
                        )
                    } else {
                        Text(
                            text = "Aa",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

internal fun formatSleepRemaining(option: SleepTimerOption, secondsRemaining: Long?): String? {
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
internal fun ReaderCacheStatusStrip(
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
