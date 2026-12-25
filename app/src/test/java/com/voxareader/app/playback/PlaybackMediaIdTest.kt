package com.voxareader.app.playback

import com.voxareader.app.data.prefs.ParagraphPausePreset
import com.voxareader.app.data.prefs.formatLocalBufferLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackMediaIdTest {

    @Test
    fun formatsAndParsesParagraphMediaIds() {
        val id = PlaybackService.paragraphMediaId(docId = 42L, paragraphIndex = 7)
        assertEquals("p:42:7", id)
        assertEquals(42L to 7, PlaybackService.parseParagraphMediaId(id))
    }

    @Test
    fun ignoresPauseAndMalformedMediaIds() {
        val pauseId = PlaybackService.pauseMediaId(docId = 42L, nextParagraphIndex = 8)
        assertEquals("pause:42:8", pauseId)
        assertNull(PlaybackService.parseParagraphMediaId(pauseId))
        assertNull(PlaybackService.parseParagraphMediaId(null))
        assertNull(PlaybackService.parseParagraphMediaId("p:bad:1"))
        assertNull(PlaybackService.parseParagraphMediaId("p:1:-2"))
        assertNull(PlaybackService.parseParagraphMediaId("other:1:2"))
    }

    @Test
    fun mapsPauseDurationToPreset() {
        assertEquals(ParagraphPausePreset.SEAMLESS, ParagraphPausePreset.fromMs(0))
        assertEquals(ParagraphPausePreset.SEAMLESS, ParagraphPausePreset.fromMs(100))
        assertEquals(ParagraphPausePreset.SEAMLESS, ParagraphPausePreset.fromMs(160))
        assertEquals(ParagraphPausePreset.SHORT, ParagraphPausePreset.fromMs(250))
        assertEquals(ParagraphPausePreset.SHORT, ParagraphPausePreset.fromMs(340))
        assertEquals(ParagraphPausePreset.NORMAL, ParagraphPausePreset.fromMs(450))
        assertEquals(ParagraphPausePreset.NORMAL, ParagraphPausePreset.fromMs(700))
    }

    @Test
    fun formatsLocalBufferLabels() {
        assertEquals("Вся глава", formatLocalBufferLabel(-1))
        assertEquals("5 абз.", formatLocalBufferLabel(5))
        assertEquals("27 абз.", formatLocalBufferLabel(27))
    }
}
