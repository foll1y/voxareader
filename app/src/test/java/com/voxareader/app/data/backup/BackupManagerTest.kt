package com.voxareader.app.data.backup

import com.voxareader.app.data.db.BookmarkEntity
import com.voxareader.app.data.db.ChapterEntity
import com.voxareader.app.data.db.DocumentEntity
import com.voxareader.app.data.db.ParagraphEntity
import com.voxareader.app.data.db.PronunciationRuleEntity
import com.voxareader.app.data.db.SourceType
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class BackupManagerTest {

    private class TransactionalFakeBackupStorage(
        private val failOnInsertDocumentNumber: Int? = null,
    ) : BackupStorage {
        var nextDocId = 1L
        var nextBmId = 1L
        var nextRuleId = 1L
        var insertedDocsCount = 0

        var documents = mutableListOf<DocumentEntity>()
        var chapters = mutableMapOf<Long, MutableList<ChapterEntity>>()
        var paragraphs = mutableMapOf<Long, MutableList<ParagraphEntity>>()
        var bookmarks = mutableMapOf<Long, MutableList<BookmarkEntity>>()
        var rules = mutableListOf<PronunciationRuleEntity>()

        override suspend fun <T> runInTransaction(block: suspend () -> T): T {
            val snapDocs = documents.toMutableList()
            val snapChapters = chapters.mapValues { it.value.toMutableList() }.toMutableMap()
            val snapParagraphs = paragraphs.mapValues { it.value.toMutableList() }.toMutableMap()
            val snapBookmarks = bookmarks.mapValues { it.value.toMutableList() }.toMutableMap()
            val snapRules = rules.toMutableList()
            val snapNextDoc = nextDocId
            val snapNextBm = nextBmId
            val snapNextRule = nextRuleId
            val snapInserted = insertedDocsCount
            return try {
                block()
            } catch (e: Throwable) {
                documents = snapDocs
                chapters = snapChapters
                paragraphs = snapParagraphs
                bookmarks = snapBookmarks
                rules = snapRules
                nextDocId = snapNextDoc
                nextBmId = snapNextBm
                nextRuleId = snapNextRule
                insertedDocsCount = snapInserted
                throw e
            }
        }

        override suspend fun getAllDocuments(): List<DocumentEntity> = documents.toList()
        override suspend fun getChapters(documentId: Long): List<ChapterEntity> = chapters[documentId].orEmpty().toList()
        override suspend fun getParagraphs(documentId: Long): List<ParagraphEntity> = paragraphs[documentId].orEmpty().toList()

        override suspend fun updateContentFingerprint(documentId: Long, fingerprint: String) {
            val idx = documents.indexOfFirst { it.id == documentId }
            if (idx >= 0) documents[idx] = documents[idx].copy(contentFingerprint = fingerprint)
        }

        override suspend fun updateProgress(documentId: Long, paragraphIndex: Int, chapterIndex: Int, timestamp: Long) {
            val idx = documents.indexOfFirst { it.id == documentId }
            if (idx >= 0) {
                documents[idx] = documents[idx].copy(
                    currentParagraphIndex = paragraphIndex,
                    currentChapterIndex = chapterIndex,
                    lastOpenedAt = timestamp,
                )
            }
        }

        override suspend fun insertFullDocument(
            document: DocumentEntity,
            chapters: List<ChapterEntity>,
            paragraphs: List<ParagraphEntity>,
        ): Long {
            insertedDocsCount++
            if (failOnInsertDocumentNumber != null && insertedDocsCount == failOnInsertDocumentNumber) {
                throw IOException("Simulated mid-import crash")
            }
            val id = nextDocId++
            documents.add(document.copy(id = id, totalParagraphs = paragraphs.size))
            this.chapters[id] = chapters.map { it.copy(documentId = id) }.toMutableList()
            this.paragraphs[id] = paragraphs.map { it.copy(documentId = id) }.toMutableList()
            return id
        }

        override suspend fun getBookmarksForDocument(documentId: Long): List<BookmarkEntity> =
            bookmarks[documentId].orEmpty().toList()

        override suspend fun insertBookmark(bookmark: BookmarkEntity): Long {
            val id = nextBmId++
            bookmarks.getOrPut(bookmark.documentId) { mutableListOf() }.add(bookmark.copy(id = id))
            return id
        }

        override suspend fun getAllRules(): List<PronunciationRuleEntity> = rules.toList()

        override suspend fun insertRule(rule: PronunciationRuleEntity): Long {
            val id = nextRuleId++
            rules.add(rule.copy(id = id))
            return id
        }
    }

    private fun sampleDoc(
        title: String,
        body: String,
        sourceUrl: String? = null,
        sourceType: String = SourceType.BOOK_TXT,
        lastOpenedAt: Long = 1_000L,
        currentParagraph: Int = 0,
        bookmarks: List<BackupBookmark> = emptyList(),
    ): BackupDocument = BackupDocument(
        title = title,
        author = "Автор",
        sourceType = sourceType,
        sourceUrl = sourceUrl,
        language = "ru",
        totalParagraphs = 2,
        currentParagraphIndex = currentParagraph,
        currentChapterIndex = 0,
        lastOpenedAt = lastOpenedAt,
        chapters = listOf(BackupChapter(0, title, 0, 1)),
        paragraphs = listOf(
            BackupParagraph(0, 0, title, isHeading = true),
            BackupParagraph(1, 0, body, isHeading = false),
        ),
        bookmarks = bookmarks,
    )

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

    @Test
    fun doesNotMergeDistinctDocumentsWithSameTitleOrParagraphCount() = runTest {
        val storage = TransactionalFakeBackupStorage()
        val payload = BackupPayload(
            documents = listOf(
                sampleDoc(title = "Дневник", body = "Первая совершенно другая книга"),
                sampleDoc(title = "Дневник", body = "Вторая книга с таким же названием и 2 абзацами"),
            ),
        )
        val summary = BackupManager.importPayload(storage, payload)
        assertEquals(2, summary.documentsAdded)
        assertEquals(0, summary.documentsMerged)
        assertEquals(2, storage.documents.size)
    }

    @Test
    fun urlHandlingDistinguishesDifferentContentAndMergesIdenticalContent() = runTest {
        val storage = TransactionalFakeBackupStorage()
        val initial = BackupPayload(
            documents = listOf(
                sampleDoc(
                    title = "Статья",
                    body = "Первая версия текста",
                    sourceUrl = "HTTPS://Example.com/post/#top",
                    sourceType = SourceType.ARTICLE,
                ),
            ),
        )
        assertEquals(1, BackupManager.importPayload(storage, initial).documentsAdded)

        val differentSelectionSameUrl = BackupPayload(
            documents = listOf(
                sampleDoc(
                    title = "Статья",
                    body = "Другой выделенный фрагмент с того же URL",
                    sourceUrl = "https://example.com/post/",
                    sourceType = SourceType.ARTICLE,
                ),
            ),
        )
        val diffSummary = BackupManager.importPayload(storage, differentSelectionSameUrl)
        assertEquals(1, diffSummary.documentsAdded)
        assertEquals(0, diffSummary.documentsMerged)

        val sameContentNormalizedUrl = BackupPayload(
            documents = listOf(
                sampleDoc(
                    title = "Статья",
                    body = "Первая версия текста",
                    sourceUrl = "https://example.com/post",
                    sourceType = SourceType.ARTICLE,
                    lastOpenedAt = 5_000L,
                    currentParagraph = 1,
                ),
            ),
        )
        val mergeSummary = BackupManager.importPayload(storage, sameContentNormalizedUrl)
        assertEquals(0, mergeSummary.documentsAdded)
        assertEquals(1, mergeSummary.documentsMerged)
        assertEquals(1, storage.documents.first().currentParagraphIndex)
    }

    @Test
    fun repeatedImportIsIdempotentAndDoesNotRegressProgress() = runTest {
        val storage = TransactionalFakeBackupStorage()
        val bm = BackupBookmark(0, 1, "Текст", note = "Заметка", createdAt = 100L)
        val rule = BackupPronunciationRule("API", "эй-пи-ай")
        val firstPayload = BackupPayload(
            documents = listOf(sampleDoc("Книга", "Текст", lastOpenedAt = 5_000L, currentParagraph = 1, bookmarks = listOf(bm))),
            pronunciationRules = listOf(rule),
        )

        val s1 = BackupManager.importPayload(storage, firstPayload)
        assertEquals(1, s1.documentsAdded)
        assertEquals(1, s1.bookmarksAdded)
        assertEquals(1, s1.rulesAdded)

        val olderPayload = BackupPayload(
            documents = listOf(sampleDoc("Книга", "Текст", lastOpenedAt = 1_000L, currentParagraph = 0, bookmarks = listOf(bm))),
            pronunciationRules = listOf(rule),
        )
        val s2 = BackupManager.importPayload(storage, olderPayload)
        assertEquals(0, s2.documentsAdded)
        assertEquals(1, s2.documentsMerged)
        assertEquals(0, s2.bookmarksAdded)
        assertEquals(0, s2.rulesAdded)
        assertEquals(1, storage.documents.first().currentParagraphIndex)
    }

    @Test
    fun interruptedImportRollsBackTransactionCompletely() = runTest {
        val storage = TransactionalFakeBackupStorage(failOnInsertDocumentNumber = 2)
        val payload = BackupPayload(
            documents = listOf(
                sampleDoc("Первая", "Один"),
                sampleDoc("Вторая", "Два"),
            ),
            pronunciationRules = listOf(BackupPronunciationRule("API", "апи")),
        )
        try {
            BackupManager.importPayload(storage, payload)
            fail("Expected IOException")
        } catch (_: IOException) {
            // expected
        }
        assertTrue(storage.documents.isEmpty())
        assertTrue(storage.bookmarks.isEmpty())
        assertTrue(storage.rules.isEmpty())
    }

    @Test(expected = SerializationException::class)
    fun rejectsCorruptedJson() {
        BackupManager.decodeBackup("""{"schemaVersion":2,"documents":[broken""")
    }

    @Test
    fun importsV1BackupWithMissingOptionalFieldsAndMatchesV2Export() = runTest {
        val storage = TransactionalFakeBackupStorage()
        val v1Json = """
            {
              "schemaVersion": 1,
              "documents": [
                {
                  "title": "Старая книга",
                  "sourceType": "BOOK_TXT",
                  "paragraphs": [
                    { "paragraphIndex": 0, "chapterIndex": 0, "text": "Глава первая" },
                    { "paragraphIndex": 1, "chapterIndex": 0, "text": "Уникальный текст главы" }
                  ]
                }
              ]
            }
        """.trimIndent()
        val v1Payload = BackupManager.decodeBackup(v1Json)
        val s1 = BackupManager.importPayload(storage, v1Payload)
        assertEquals(1, s1.documentsAdded)
        assertTrue(storage.documents.first().contentFingerprint.length == 64)

        val v2Export = BackupManager.exportPayload(storage)
        assertEquals(2, v2Export.schemaVersion)
        val s2 = BackupManager.importPayload(storage, v2Export)
        assertEquals(0, s2.documentsAdded)
        assertEquals(1, s2.documentsMerged)
    }

    @Test
    fun skipsUnsafeRegexRulesFromBackupWhileImportingValidOnes() = runTest {
        val storage = TransactionalFakeBackupStorage()
        val payload = BackupPayload(
            pronunciationRules = listOf(
                BackupPronunciationRule("(a+)+$", "boom", isRegex = true),
                BackupPronunciationRule("(\\d+)\\s*мс", "$1 миллисекунд", isRegex = true),
            ),
        )
        val summary = BackupManager.importPayload(storage, payload)
        assertEquals(1, summary.rulesAdded)
        assertEquals(1, summary.rulesSkippedInvalid)
        assertEquals(1, storage.rules.size)
        assertEquals("(\\d+)\\s*мс", storage.rules.first().pattern)
    }
}
