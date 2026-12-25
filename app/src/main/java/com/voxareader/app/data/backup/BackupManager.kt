package com.voxareader.app.data.backup

import androidx.room.withTransaction
import com.voxareader.app.data.db.BookmarkEntity
import com.voxareader.app.data.db.ChapterEntity
import com.voxareader.app.data.db.DocumentEntity
import com.voxareader.app.data.db.ParagraphEntity
import com.voxareader.app.data.db.PronunciationRuleEntity
import com.voxareader.app.data.db.VoxaDatabase
import com.voxareader.app.parser.TextPreprocessor
import com.voxareader.app.util.BoundedInputStream
import com.voxareader.app.util.InputSizeLimits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.InputStream
import java.io.OutputStream

@Serializable
data class BackupPayload(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val exportedAt: Long = System.currentTimeMillis(),
    val documents: List<BackupDocument> = emptyList(),
    val pronunciationRules: List<BackupPronunciationRule> = emptyList(),
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 2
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
    val contentFingerprint: String? = null,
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
    val rulesSkippedInvalid: Int = 0,
)

internal interface BackupStorage {
    suspend fun <T> runInTransaction(block: suspend () -> T): T
    suspend fun getAllDocuments(): List<DocumentEntity>
    suspend fun getChapters(documentId: Long): List<ChapterEntity>
    suspend fun getParagraphs(documentId: Long): List<ParagraphEntity>
    suspend fun updateContentFingerprint(documentId: Long, fingerprint: String)
    suspend fun updateProgress(documentId: Long, paragraphIndex: Int, chapterIndex: Int, timestamp: Long)
    suspend fun insertFullDocument(
        document: DocumentEntity,
        chapters: List<ChapterEntity>,
        paragraphs: List<ParagraphEntity>,
    ): Long
    suspend fun getBookmarksForDocument(documentId: Long): List<BookmarkEntity>
    suspend fun insertBookmark(bookmark: BookmarkEntity): Long
    suspend fun getAllRules(): List<PronunciationRuleEntity>
    suspend fun insertRule(rule: PronunciationRuleEntity): Long
}

private class RoomBackupStorage(private val database: VoxaDatabase) : BackupStorage {
    private val docDao = database.documentDao()
    private val bmDao = database.bookmarkDao()
    private val ruleDao = database.pronunciationRuleDao()

    override suspend fun <T> runInTransaction(block: suspend () -> T): T =
        database.withTransaction { block() }

    override suspend fun getAllDocuments(): List<DocumentEntity> = docDao.getAllDocuments()

    override suspend fun getChapters(documentId: Long): List<ChapterEntity> = docDao.getChapters(documentId)

    override suspend fun getParagraphs(documentId: Long): List<ParagraphEntity> = docDao.getParagraphs(documentId)

    override suspend fun updateContentFingerprint(documentId: Long, fingerprint: String) =
        docDao.updateContentFingerprint(documentId, fingerprint)

    override suspend fun updateProgress(
        documentId: Long,
        paragraphIndex: Int,
        chapterIndex: Int,
        timestamp: Long,
    ) = docDao.updateProgress(documentId, paragraphIndex, chapterIndex, timestamp)

    override suspend fun insertFullDocument(
        document: DocumentEntity,
        chapters: List<ChapterEntity>,
        paragraphs: List<ParagraphEntity>,
    ): Long = docDao.insertFullDocument(document, chapters, paragraphs)

    override suspend fun getBookmarksForDocument(documentId: Long): List<BookmarkEntity> =
        bmDao.getBookmarksForDocument(documentId)

    override suspend fun insertBookmark(bookmark: BookmarkEntity): Long = bmDao.insert(bookmark)

    override suspend fun getAllRules(): List<PronunciationRuleEntity> = ruleDao.getAllRules()

    override suspend fun insertRule(rule: PronunciationRuleEntity): Long = ruleDao.insert(rule)
}

object BackupManager {

    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encodeBackup(payload: BackupPayload): String = json.encodeToString(payload)

    fun decodeBackup(rawJson: String): BackupPayload {
        val payload = json.decodeFromString(BackupPayload.serializer(), rawJson)
        validateSchemaVersion(payload.schemaVersion)
        return payload
    }

    @OptIn(ExperimentalSerializationApi::class)
    fun decodeBackupFromStream(
        inputStream: InputStream,
        maxBytes: Long = InputSizeLimits.BACKUP_JSON_MAX_BYTES,
    ): BackupPayload {
        val bounded = BoundedInputStream(inputStream, maxBytes, "JSON бэкапа")
        val payload = json.decodeFromStream(BackupPayload.serializer(), bounded)
        validateSchemaVersion(payload.schemaVersion)
        return payload
    }

    private fun validateSchemaVersion(version: Int) {
        require(version in 1..BackupPayload.CURRENT_SCHEMA_VERSION) {
            "Неподдерживаемая версия бэкапа: $version"
        }
    }

    internal suspend fun exportPayload(storage: BackupStorage): BackupPayload {
        val docs = storage.getAllDocuments().map { doc ->
            val chapters = storage.getChapters(doc.id).map {
                BackupChapter(
                    chapterIndex = it.chapterIndex,
                    title = it.title,
                    startParagraphIndex = it.startParagraphIndex,
                    endParagraphIndex = it.endParagraphIndex,
                )
            }
            val paragraphEntities = storage.getParagraphs(doc.id)
            val fingerprint = doc.contentFingerprint.ifBlank {
                val computed = DocumentFingerprint.computeFromEntities(doc.sourceType, paragraphEntities)
                storage.updateContentFingerprint(doc.id, computed)
                computed
            }
            val paragraphs = paragraphEntities.map {
                BackupParagraph(
                    paragraphIndex = it.paragraphIndex,
                    chapterIndex = it.chapterIndex,
                    text = it.text,
                    isHeading = it.isHeading,
                )
            }
            val bookmarks = storage.getBookmarksForDocument(doc.id).map {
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
                sourceUrl = DocumentFingerprint.normalizeSourceUrl(doc.sourceUrl),
                language = doc.language,
                totalParagraphs = paragraphs.size,
                currentParagraphIndex = doc.currentParagraphIndex,
                currentChapterIndex = doc.currentChapterIndex,
                createdAt = doc.createdAt,
                lastOpenedAt = doc.lastOpenedAt,
                contentFingerprint = fingerprint,
                chapters = chapters,
                paragraphs = paragraphs,
                bookmarks = bookmarks,
            )
        }

        val rules = storage.getAllRules().map {
            BackupPronunciationRule(
                pattern = it.pattern,
                replacement = it.replacement,
                isRegex = it.isRegex,
                enabled = it.enabled,
            )
        }

        return BackupPayload(
            schemaVersion = BackupPayload.CURRENT_SCHEMA_VERSION,
            exportedAt = System.currentTimeMillis(),
            documents = docs,
            pronunciationRules = rules,
        )
    }

    suspend fun exportJson(database: VoxaDatabase): String = withContext(Dispatchers.IO) {
        encodeBackup(exportPayload(RoomBackupStorage(database)))
    }

    @OptIn(ExperimentalSerializationApi::class)
    suspend fun exportToStream(database: VoxaDatabase, outputStream: OutputStream) =
        withContext(Dispatchers.IO) {
            val payload = exportPayload(RoomBackupStorage(database))
            outputStream.use { out ->
                json.encodeToStream(BackupPayload.serializer(), payload, out)
                out.flush()
            }
        }

    suspend fun importFromStream(
        database: VoxaDatabase,
        inputStream: InputStream,
        maxBytes: Long = InputSizeLimits.BACKUP_JSON_MAX_BYTES,
    ): BackupImportSummary = withContext(Dispatchers.IO) {
        val payload = inputStream.use { decodeBackupFromStream(it, maxBytes) }
        importPayload(RoomBackupStorage(database), payload)
    }

    suspend fun importJson(database: VoxaDatabase, rawJson: String): BackupImportSummary =
        withContext(Dispatchers.IO) {
            val payload = decodeBackup(rawJson)
            importPayload(RoomBackupStorage(database), payload)
        }

    internal suspend fun importPayload(
        storage: BackupStorage,
        payload: BackupPayload,
    ): BackupImportSummary = storage.runInTransaction {
        val docsByFingerprint = HashMap<String, DocumentEntity>()
        for (existing in storage.getAllDocuments()) {
            val fp = existing.contentFingerprint.ifBlank {
                val paragraphs = storage.getParagraphs(existing.id)
                val computed = DocumentFingerprint.computeFromEntities(existing.sourceType, paragraphs)
                storage.updateContentFingerprint(existing.id, computed)
                computed
            }
            docsByFingerprint.putIfAbsent(fp, existing.copy(contentFingerprint = fp))
        }

        var docsAdded = 0
        var docsMerged = 0
        var bookmarksAdded = 0

        for (bDoc in payload.documents) {
            val normalizedUrl = DocumentFingerprint.normalizeSourceUrl(bDoc.sourceUrl)
            val incomingFp = DocumentFingerprint.computeFromBackup(bDoc.sourceType, bDoc.paragraphs)
            val match = docsByFingerprint[incomingFp]

            val maxValidIndex = (maxOf(match?.totalParagraphs ?: 0, bDoc.paragraphs.size) - 1).coerceAtLeast(0)
            val targetDocId = if (match != null) {
                docsMerged++
                if (bDoc.lastOpenedAt > match.lastOpenedAt) {
                    val clampedPara = bDoc.currentParagraphIndex.coerceIn(0, maxValidIndex)
                    val clampedCh = bDoc.currentChapterIndex.coerceAtLeast(0)
                    storage.updateProgress(
                        documentId = match.id,
                        paragraphIndex = clampedPara,
                        chapterIndex = clampedCh,
                        timestamp = bDoc.lastOpenedAt,
                    )
                    docsByFingerprint[incomingFp] = match.copy(
                        currentParagraphIndex = clampedPara,
                        currentChapterIndex = clampedCh,
                        lastOpenedAt = bDoc.lastOpenedAt,
                    )
                }
                match.id
            } else {
                val now = System.currentTimeMillis()
                val clampedPara = bDoc.currentParagraphIndex.coerceIn(0, (bDoc.paragraphs.size - 1).coerceAtLeast(0))
                val entity = DocumentEntity(
                    title = bDoc.title,
                    author = bDoc.author,
                    sourceType = bDoc.sourceType,
                    sourceUrl = normalizedUrl,
                    language = bDoc.language,
                    totalParagraphs = bDoc.paragraphs.size,
                    currentParagraphIndex = clampedPara,
                    currentChapterIndex = bDoc.currentChapterIndex.coerceAtLeast(0),
                    createdAt = if (bDoc.createdAt > 0L) bDoc.createdAt else now,
                    lastOpenedAt = if (bDoc.lastOpenedAt > 0L) bDoc.lastOpenedAt else now,
                    audioCachedCount = 0,
                    contentFingerprint = incomingFp,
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
                val insertedId = storage.insertFullDocument(entity, chapters, paragraphs)
                docsByFingerprint[incomingFp] = entity.copy(id = insertedId)
                docsAdded++
                insertedId
            }

            val existingBookmarks = storage.getBookmarksForDocument(targetDocId)
                .map { bookmarkKey(it.paragraphIndex, it.note, it.quote) }
                .toMutableSet()
            for (bm in bDoc.bookmarks) {
                val clampedBmPara = bm.paragraphIndex.coerceIn(0, maxValidIndex)
                val key = bookmarkKey(clampedBmPara, bm.note, bm.quote)
                if (existingBookmarks.add(key)) {
                    storage.insertBookmark(
                        BookmarkEntity(
                            documentId = targetDocId,
                            chapterIndex = bm.chapterIndex.coerceAtLeast(0),
                            paragraphIndex = clampedBmPara,
                            quote = bm.quote,
                            note = bm.note,
                            createdAt = if (bm.createdAt > 0L) bm.createdAt else System.currentTimeMillis(),
                        ),
                    )
                    bookmarksAdded++
                }
            }
        }

        val existingRuleKeys = storage.getAllRules()
            .map { "${it.pattern.lowercase()}|${it.isRegex}" }
            .toMutableSet()
        var rulesAdded = 0
        var rulesSkippedInvalid = 0
        for (r in payload.pronunciationRules) {
            val trimmedPattern = r.pattern.trim()
            if (TextPreprocessor.validateRule(trimmedPattern, r.replacement, r.isRegex) !is TextPreprocessor.RuleValidationResult.Valid) {
                rulesSkippedInvalid++
                continue
            }
            val key = "${trimmedPattern.lowercase()}|${r.isRegex}"
            if (existingRuleKeys.add(key)) {
                storage.insertRule(
                    PronunciationRuleEntity(
                        pattern = trimmedPattern,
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
            rulesSkippedInvalid = rulesSkippedInvalid,
        )
    }

    private fun bookmarkKey(paragraphIndex: Int, note: String, quote: String): String =
        "$paragraphIndex|$note|${quote.take(80)}"
}
