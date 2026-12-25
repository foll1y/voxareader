package com.voxareader.app.ui.reader

sealed interface ReaderCacheBannerState {
    data object Hidden : ReaderCacheBannerState

    data class ManualDownload(
        val title: String,
        val detail: String,
        val progress: Float,
    ) : ReaderCacheBannerState

    data class AutoBuffering(
        val title: String,
        val detail: String,
        val progress: Float?,
        val isActive: Boolean,
        val isFullyCached: Boolean,
    ) : ReaderCacheBannerState
}

object PlaybackCacheUiFormatter {

    fun buildBannerState(
        isDownloadingThisDoc: Boolean,
        downloadDone: Int,
        downloadTotal: Int,
        isThisDocActive: Boolean,
        isBufferingAhead: Boolean,
        bufferedAheadCount: Int,
        bufferTargetCount: Int,
        cachedParagraphsCount: Int,
        totalParagraphs: Int,
    ): ReaderCacheBannerState {
        if (isDownloadingThisDoc) {
            val total = downloadTotal.coerceAtLeast(1)
            val done = downloadDone.coerceIn(0, total)
            val progress = (done.toFloat() / total.toFloat()).coerceIn(0f, 1f)
            val pct = (progress * 100f).toInt()
            return ReaderCacheBannerState.ManualDownload(
                title = "Кэширование аудио: $done/$total абз.",
                detail = "$pct%",
                progress = progress,
            )
        }

        if (!isThisDocActive || totalParagraphs <= 0) {
            return ReaderCacheBannerState.Hidden
        }

        val cached = cachedParagraphsCount.coerceIn(0, totalParagraphs)
        val fullyCached = cached >= totalParagraphs
        val target = maxOf(bufferTargetCount, bufferedAheadCount)

        return when {
            isBufferingAhead -> {
                val title = if (target > 0) {
                    "Кэширование буфера: +$bufferedAheadCount/$target абз."
                } else {
                    "Кэширование буфера…"
                }
                val progress = if (target > 0 && bufferedAheadCount > 0) {
                    (bufferedAheadCount.toFloat() / target.toFloat()).coerceIn(0f, 1f)
                } else {
                    null
                }
                ReaderCacheBannerState.AutoBuffering(
                    title = title,
                    detail = "Кэш $cached/$totalParagraphs",
                    progress = progress,
                    isActive = true,
                    isFullyCached = false,
                )
            }
            fullyCached -> ReaderCacheBannerState.AutoBuffering(
                title = "Статья полностью в кэше",
                detail = "$totalParagraphs/$totalParagraphs абз.",
                progress = 1f,
                isActive = false,
                isFullyCached = true,
            )
            bufferedAheadCount > 0 -> {
                val progress = if (target > 0) {
                    (bufferedAheadCount.toFloat() / target.toFloat()).coerceIn(0f, 1f)
                } else {
                    1f
                }
                ReaderCacheBannerState.AutoBuffering(
                    title = "Буфер готов: +$bufferedAheadCount абз.",
                    detail = "Кэш $cached/$totalParagraphs",
                    progress = progress,
                    isActive = false,
                    isFullyCached = false,
                )
            }
            else -> ReaderCacheBannerState.Hidden
        }
    }

    fun formatLibraryCacheBadge(cachedCount: Int, totalParagraphs: Int): String? {
        if (cachedCount <= 0) return null
        if (totalParagraphs > 0 && cachedCount >= totalParagraphs) return "Весь кэш"
        if (totalParagraphs > 0) return "Кэш ${cachedCount.coerceAtMost(totalParagraphs)}/$totalParagraphs"
        return "Кэш $cachedCount"
    }
}
