package com.voxareader.app.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackCacheUiFormatterTest {

    @Test
    fun manualDownloadFormatsProgressSafely() {
        val start = PlaybackCacheUiFormatter.buildBannerState(
            isDownloadingThisDoc = true,
            downloadDone = 0,
            downloadTotal = 0,
            isThisDocActive = false,
            isBufferingAhead = false,
            bufferedAheadCount = 0,
            bufferTargetCount = 0,
            cachedParagraphsCount = 0,
            totalParagraphs = 10,
        ) as ReaderCacheBannerState.ManualDownload
        assertEquals("Кэширование аудио: 0/1 абз.", start.title)
        assertEquals("0%", start.detail)
        assertEquals(0f, start.progress, 0.001f)

        val mid = PlaybackCacheUiFormatter.buildBannerState(
            isDownloadingThisDoc = true,
            downloadDone = 12,
            downloadTotal = 24,
            isThisDocActive = true,
            isBufferingAhead = true,
            bufferedAheadCount = 3,
            bufferTargetCount = 15,
            cachedParagraphsCount = 12,
            totalParagraphs = 24,
        ) as ReaderCacheBannerState.ManualDownload
        assertEquals("Кэширование аудио: 12/24 абз.", mid.title)
        assertEquals("50%", mid.detail)
        assertEquals(0.5f, mid.progress, 0.001f)

        val done = PlaybackCacheUiFormatter.buildBannerState(
            isDownloadingThisDoc = true,
            downloadDone = 24,
            downloadTotal = 24,
            isThisDocActive = false,
            isBufferingAhead = false,
            bufferedAheadCount = 0,
            bufferTargetCount = 0,
            cachedParagraphsCount = 24,
            totalParagraphs = 24,
        ) as ReaderCacheBannerState.ManualDownload
        assertEquals("Кэширование аудио: 24/24 абз.", done.title)
        assertEquals("100%", done.detail)
        assertEquals(1f, done.progress, 0.001f)
    }

    @Test
    fun autoBufferingCoversActiveReadyFullAndHiddenStates() {
        val activeIndeterminate = PlaybackCacheUiFormatter.buildBannerState(
            isDownloadingThisDoc = false,
            downloadDone = 0,
            downloadTotal = 0,
            isThisDocActive = true,
            isBufferingAhead = true,
            bufferedAheadCount = 0,
            bufferTargetCount = 15,
            cachedParagraphsCount = 1,
            totalParagraphs = 40,
        ) as ReaderCacheBannerState.AutoBuffering
        assertEquals("Кэширование буфера: +0/15 абз.", activeIndeterminate.title)
        assertEquals("Кэш 1/40", activeIndeterminate.detail)
        assertNull(activeIndeterminate.progress)
        assertTrue(activeIndeterminate.isActive)

        val activeDeterminate = PlaybackCacheUiFormatter.buildBannerState(
            isDownloadingThisDoc = false,
            downloadDone = 0,
            downloadTotal = 0,
            isThisDocActive = true,
            isBufferingAhead = true,
            bufferedAheadCount = 7,
            bufferTargetCount = 15,
            cachedParagraphsCount = 8,
            totalParagraphs = 40,
        ) as ReaderCacheBannerState.AutoBuffering
        assertEquals("Кэширование буфера: +7/15 абз.", activeDeterminate.title)
        assertEquals("Кэш 8/40", activeDeterminate.detail)
        assertEquals(7f / 15f, activeDeterminate.progress ?: -1f, 0.001f)

        val ready = PlaybackCacheUiFormatter.buildBannerState(
            isDownloadingThisDoc = false,
            downloadDone = 0,
            downloadTotal = 0,
            isThisDocActive = true,
            isBufferingAhead = false,
            bufferedAheadCount = 15,
            bufferTargetCount = 15,
            cachedParagraphsCount = 16,
            totalParagraphs = 40,
        ) as ReaderCacheBannerState.AutoBuffering
        assertEquals("Буфер готов: +15 абз.", ready.title)
        assertEquals("Кэш 16/40", ready.detail)
        assertEquals(1f, ready.progress ?: -1f, 0.001f)
        assertEquals(false, ready.isActive)
        assertEquals(false, ready.isFullyCached)

        val full = PlaybackCacheUiFormatter.buildBannerState(
            isDownloadingThisDoc = false,
            downloadDone = 0,
            downloadTotal = 0,
            isThisDocActive = true,
            isBufferingAhead = false,
            bufferedAheadCount = 0,
            bufferTargetCount = 0,
            cachedParagraphsCount = 40,
            totalParagraphs = 40,
        ) as ReaderCacheBannerState.AutoBuffering
        assertEquals("Статья полностью в кэше", full.title)
        assertEquals("40/40 абз.", full.detail)
        assertEquals(1f, full.progress ?: -1f, 0.001f)
        assertTrue(full.isFullyCached)

        val hidden = PlaybackCacheUiFormatter.buildBannerState(
            isDownloadingThisDoc = false,
            downloadDone = 0,
            downloadTotal = 0,
            isThisDocActive = false,
            isBufferingAhead = true,
            bufferedAheadCount = 5,
            bufferTargetCount = 15,
            cachedParagraphsCount = 10,
            totalParagraphs = 40,
        )
        assertEquals(ReaderCacheBannerState.Hidden, hidden)
    }

    @Test
    fun formatsLibraryCacheBadges() {
        assertNull(PlaybackCacheUiFormatter.formatLibraryCacheBadge(0, 48))
        assertEquals("Кэш 12/48", PlaybackCacheUiFormatter.formatLibraryCacheBadge(12, 48))
        assertEquals("Весь кэш", PlaybackCacheUiFormatter.formatLibraryCacheBadge(48, 48))
        assertEquals("Весь кэш", PlaybackCacheUiFormatter.formatLibraryCacheBadge(55, 48))
        assertEquals("Кэш 5", PlaybackCacheUiFormatter.formatLibraryCacheBadge(5, 0))
    }
}
