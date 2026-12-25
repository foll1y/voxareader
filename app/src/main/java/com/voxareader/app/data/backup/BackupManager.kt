package com.voxareader.app.data.backup

import com.voxareader.app.data.db.BookmarkEntity
import com.voxareader.app.data.db.ChapterEntity
import com.voxareader.app.data.db.DocumentEntity
import com.voxareader.app.data.db.ParagraphEntity
import com.voxareader.app.data.db.PronunciationRuleEntity
import com.voxareader.app.data.db.VoxaDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class BackupPayload(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val exportedAt: Long = System.currentTimeMillis(),
    val documents: List<BackupDocument> = emptyList(),
    val pronunciationRules: List<BackupPronunciationRule> = emptyList(),
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

@Serializable
data class BackupDocument(
    val title: String,
    val author: String = "",
    val sourceType: String,
    val sourceUrl: String? = null,
    val language: String = "ru",
    val totalParagraphs: Int = 0,
    val currentParagraphIndex: Int = 0,
    val currentChapterIndex: Int = 0,
    val createdAt: Long = 0L,
    val lastOpenedAt: Long = 0L,
    val chapters: List<BackupChapter> = emptyList(),
    val paragraphs: List<BackupParagraph> = emptyList(),
    val bookmarks: List<BackupBookmark> = emptyList(),
)

@Serializable
data class BackupChapter(
    val chapterIndex: Int,
    val title: String,
    val startParagraphIndex: Int,
    val endParagraphIndex: Int,
)

@Serializable
data class BackupParagraph(
    val paragraphIndex: Int,
    val chapterIndex: Int,
    val text: String,
    val isHeading: Boolean = false,
)

@Serializable
data class BackupBookmark(
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val quote: String,
    val note: String = "",
    val createdAt: Long = 0L,
)

@Serializable
data class BackupPronunciationRule(
    val pattern: String,
    val replacement: String,
    val isRegex: Boolean = false,
    val enabled: Boolean = true,
)

data class BackupImportSummary(
    val documentsAdded: Int,
    val documentsMerged: Int,
    val bookmarksAdded: Int,
    val rulesAdded: Int,
)

object BackupManager {

    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encodeBackup(payload: BackupPayload): String = json.encodeToString(payload)

    fun decodeBackup(rawJson: String): BackupPayload {
        val payload = json.decodeFromString(BackupPayload.serializer(), rawJson)
        require(payload.schemaVersion in 1..BackupPayload.CURRENT_SCHEMA_VERSION) {
            "Неподдерживаемая версия бэкапа: ${payload.schemaVersion}"
        }
        return payload
    }

    suspend fun exportJson(database: VoxaDatabase): String = withContext(Dispatchers.IO) {
        val docDao = database.documentDao()
        val bmDao = database.bookmarkDao()
        val ruleDao = database.pronunciationRuleDao()

        val docs = docDao.getAllDocuments().map { doc ->
            val chapters = docDao.getChapters(doc.id).map {
                BackupChapter(
                    chapterIndex = it.chapterIndex,
                    title = it.title,
                    startParagraphIndex = it.startParagraphIndex,
                    endParagraphIndex = it.endParagraphIndex,
                )
            }
            val paragraphs = docDao.getParagraphs(doc.id).map {
                BackupParagraph(
                    paragraphIndex = it.paragraphIndex,
                    chapterIndex = it.chapterIndex,
                    text = it.text,
                    isHeading = it.isHeading,
                )
            }
            val bookmarks = bmDao.getBookmarksForDocument(doc.id).map {
                BackupBookmark(
                    chapterIndex = it.chapterIndex,
                    paragraphIndex = it.paragraphIndex,
                    quote = it.quote,
                    note = it.note,
                    createdAt = it.createdAt,
                )
            }
            BackupDocument(
                title = doc.title,
                author = doc.author,
                sourceType = doc.sourceType,
                sourceUrl = doc.sourceUrl,
                language = doc.language,
                totalParagraphs = paragraphs.size,
                currentParagraphIndex = doc.currentParagraphIndex,
                currentChapterIndex = doc.currentChapterIndex,
                createdAt = doc.createdAt,
                lastOpenedAt = doc.lastOpenedAt,
                chapters = chapters,
                paragraphs = paragraphs,
                bookmarks = bookmarks,
            )
        }

        val rules = ruleDao.getAllRules().map {
            BackupPronunciationRule(
                pattern = it.pattern,
                replacement = it.replacement,
                isRegex = it.isRegex,
                enabled = it.enabled,
            )
        }

        encodeBackup(
            BackupPayload(
                schemaVersion = BackupPayload.CURRENT_SCHEMA_VERSION,
                exportedAt = System.currentTimeMillis(),
                documents = docs,
                pronunciationRules = rules,
            ),
        )
    }

    suspend fun importJson(database: VoxaDatabase, rawJson: String): BackupImportSummary =
        withContext(Dispatchers.IO) {
            val payload = decodeBackup(rawJson)
            val docDao = database.documentDao()
            val bmDao = database.bookmarkDao()
            val ruleDao = database.pronunciationRuleDao()

            val existingDocs = docDao.getAllDocuments().toMutableList()
            var docsAdded = 0
            var docsMerged = 0
            var bookmarksAdded = 0

            for (bDoc in payload.documents) {
                val match = existingDocs.firstOrNull { existing ->
                    if (!bDoc.sourceUrl.isNullOrBlank() && existing.sourceUrl == bDoc.sourceUrl) {
                        true
                    } else {
                        existing.title == bDoc.title &&
                            existing.sourceType == bDoc.sourceType &&
                            existing.totalParagraphs == bDoc.paragraphs.size
                    }
                }

                val targetDocId = if (match != null) {
                    docsMerged++
                    // Update reading progress if backup is newer
                    if (bDoc.lastOpenedAt > match.lastOpenedAt) {
                        docDao.updateProgress(
                            documentId = match.id,
                            paragraphIndex = bDoc.currentParagraphIndex.coerceIn(0, (bDoc.paragraphs.size - 1).coerceAtLeast(0)),
                            chapterIndex = bDoc.currentChapterIndex.coerceAtLeast(0),
                            timestamp = bDoc.lastOpenedAt,
                        )
                    }
                    match.id
                } else {
                    val entity = DocumentEntity(
                        title = bDoc.title,
                        author = bDoc.author,
                        sourceType = bDoc.sourceType,
                        sourceUrl = bDoc.sourceUrl,
                        language = bDoc.language,
                        totalParagraphs = bDoc.paragraphs.size,
                        currentParagraphIndex = bDoc.currentParagraphIndex.coerceIn(0, (bDoc.paragraphs.size - 1).coerceAtLeast(0)),
                        currentChapterIndex = bDoc.currentChapterIndex.coerceAtLeast(0),
                        createdAt = if (bDoc.createdAt > 0L) bDoc.createdAt else System.currentTimeMillis(),
                        lastOpenedAt = if (bDoc.lastOpenedAt > 0L) bDoc.lastOpenedAt else System.currentTimeMillis(),
                        audioCachedCount = 0,
                    )
                    val chapters = bDoc.chapters.map {
                        ChapterEntity(
                            documentId = 0L,
                            chapterIndex = it.chapterIndex,
                            title = it.title,
                            startParagraphIndex = it.startParagraphIndex,
                            endParagraphIndex = it.endParagraphIndex,
                        )
                    }
                    val paragraphs = bDoc.paragraphs.map {
                        ParagraphEntity(
                            documentId = 0L,
                            paragraphIndex = it.paragraphIndex,
                            chapterIndex = it.chapterIndex,
                            text = it.text,
                            isHeading = it.isHeading,
                        )
                    }
                    val insertedId = docDao.insertFullDocument(entity, chapters, paragraphs)
                    existingDocs.add(entity.copy(id = insertedId))
                    docsAdded++
                    insertedId
                }

                val existingBookmarks = bmDao.getBookmarksForDocument(targetDocId)
                    .map { "${it.paragraphIndex}|${it.note}" }
                    .toMutableSet()
                for (bm in bDoc.bookmarks) {
                    val key = "${bm.paragraphIndex}|${bm.note}"
                    if (existingBookmarks.add(key)) {
                        bmDao.insert(
                            BookmarkEntity(
                                documentId = targetDocId,
                                chapterIndex = bm.chapterIndex,
                                paragraphIndex = bm.paragraphIndex,
                                quote = bm.quote,
                                note = bm.note,
                                createdAt = if (bm.createdAt > 0L) bm.createdAt else System.currentTimeMillis(),
                            ),
                        )
                        bookmarksAdded++
                    }
                }
            }

            val existingRuleKeys = ruleDao.getAllRules()
                .map { "${it.pattern.lowercase()}|${it.isRegex}" }
                .toMutableSet()
            var rulesAdded = 0
            for (r in payload.pronunciationRules) {
                val key = "${r.pattern.lowercase()}|${r.isRegex}"
                if (existingRuleKeys.add(key)) {
                    ruleDao.insert(
                        PronunciationRuleEntity(
                            pattern = r.pattern,
                            replacement = r.replacement,
                            isRegex = r.isRegex,
                            enabled = r.enabled,
                        ),
                    )
                    rulesAdded++
                }
            }

            BackupImportSummary(
                documentsAdded = docsAdded,
                documentsMerged = docsMerged,
                bookmarksAdded = bookmarksAdded,
                rulesAdded = rulesAdded,
            )
        }
}
