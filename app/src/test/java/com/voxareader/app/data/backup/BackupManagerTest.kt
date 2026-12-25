package com.voxareader.app.data.backup

import com.voxareader.app.data.db.SourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BackupManagerTest {

    @Test
    fun roundTripsPayloadWithBookmarksAndRulesAndExcludesSecrets() {
        val payload = BackupPayload(
            schemaVersion = 1,
            exportedAt = 1_766_660_000_000L,
            documents = listOf(
                BackupDocument(
                    title = "Статья про TTS",
                    author = "Автор",
                    sourceType = SourceType.ARTICLE,
                    sourceUrl = "https://example.com/tts",
                    language = "ru",
                    totalParagraphs = 2,
                    currentParagraphIndex = 1,
                    currentChapterIndex = 0,
                    chapters = listOf(BackupChapter(0, "Статья про TTS", 0, 1)),
                    paragraphs = listOf(
                        BackupParagraph(0, 0, "Первый абзац", isHeading = true),
                        BackupParagraph(1, 0, "Второй абзац", isHeading = false),
                    ),
                    bookmarks = listOf(
                        BackupBookmark(0, 1, "Второй абзац", note = "Важная мысль", createdAt = 12345L),
                    ),
                ),
            ),
            pronunciationRules = listOf(
                BackupPronunciationRule(pattern = "TTS", replacement = "ти-ти-эс", isRegex = false, enabled = true),
            ),
        )

        val encoded = BackupManager.encodeBackup(payload)
        assertFalse(encoded.contains("googleApiKey", ignoreCase = true))

        val decoded = BackupManager.decodeBackup(encoded)
        assertEquals(1, decoded.schemaVersion)
        assertEquals(1, decoded.documents.size)
        assertEquals("Статья про TTS", decoded.documents[0].title)
        assertEquals(1, decoded.documents[0].bookmarks.size)
        assertEquals("Важная мысль", decoded.documents[0].bookmarks[0].note)
        assertEquals(1, decoded.pronunciationRules.size)
        assertEquals("ти-ти-эс", decoded.pronunciationRules[0].replacement)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsFutureSchemaVersion() {
        BackupManager.decodeBackup("""{"schemaVersion":99,"documents":[],"pronunciationRules":[]}""")
    }
}
