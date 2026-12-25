package com.voxareader.app.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DocumentDao {

    @Query("SELECT * FROM documents ORDER BY lastOpenedAt DESC, createdAt DESC")
    fun observeAllDocuments(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents ORDER BY lastOpenedAt DESC, createdAt DESC")
    suspend fun getAllDocuments(): List<DocumentEntity>

    @Query("SELECT * FROM documents WHERE id = :documentId LIMIT 1")
    fun observeDocument(documentId: Long): Flow<DocumentEntity?>

    @Query("SELECT * FROM documents WHERE id = :documentId LIMIT 1")
    suspend fun getDocument(documentId: Long): DocumentEntity?

    @Query("SELECT * FROM documents WHERE sourceUrl = :url LIMIT 1")
    suspend fun findBySourceUrl(url: String): DocumentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDocument(document: DocumentEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChapters(chapters: List<ChapterEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertParagraphs(paragraphs: List<ParagraphEntity>)

    @Transaction
    suspend fun insertFullDocument(
        document: DocumentEntity,
        chapters: List<ChapterEntity>,
        paragraphs: List<ParagraphEntity>,
    ): Long {
        val docId = insertDocument(document.copy(totalParagraphs = paragraphs.size))
        insertChapters(chapters.map { it.copy(id = 0, documentId = docId) })
        paragraphs.chunked(500).forEach { chunk ->
            insertParagraphs(chunk.map { it.copy(id = 0, documentId = docId) })
        }
        return docId
    }

    @Query("SELECT * FROM chapters WHERE documentId = :documentId ORDER BY chapterIndex ASC")
    fun observeChapters(documentId: Long): Flow<List<ChapterEntity>>

    @Query("SELECT * FROM chapters WHERE documentId = :documentId ORDER BY chapterIndex ASC")
    suspend fun getChapters(documentId: Long): List<ChapterEntity>

    @Query("SELECT * FROM paragraphs WHERE documentId = :documentId ORDER BY paragraphIndex ASC")
    fun observeParagraphs(documentId: Long): Flow<List<ParagraphEntity>>

    @Query("SELECT * FROM paragraphs WHERE documentId = :documentId ORDER BY paragraphIndex ASC")
    suspend fun getParagraphs(documentId: Long): List<ParagraphEntity>

    @Query(
        "SELECT * FROM paragraphs WHERE documentId = :documentId AND paragraphIndex = :paragraphIndex LIMIT 1"
    )
    suspend fun getParagraph(documentId: Long, paragraphIndex: Int): ParagraphEntity?

    @Query(
        "SELECT * FROM paragraphs WHERE documentId = :documentId AND paragraphIndex BETWEEN :start AND :end ORDER BY paragraphIndex ASC"
    )
    suspend fun getParagraphRange(documentId: Long, start: Int, end: Int): List<ParagraphEntity>

    @Query(
        "UPDATE documents SET currentParagraphIndex = :paragraphIndex, currentChapterIndex = :chapterIndex, lastOpenedAt = :timestamp WHERE id = :documentId"
    )
    suspend fun updateProgress(
        documentId: Long,
        paragraphIndex: Int,
        chapterIndex: Int,
        timestamp: Long = System.currentTimeMillis(),
    )

    @Query("UPDATE documents SET lastOpenedAt = :timestamp WHERE id = :documentId")
    suspend fun touchLastOpened(documentId: Long, timestamp: Long = System.currentTimeMillis())

    @Query("UPDATE documents SET audioCachedCount = :count WHERE id = :documentId")
    suspend fun updateAudioCachedCount(documentId: Long, count: Int)

    @Query("UPDATE documents SET contentFingerprint = :fingerprint WHERE id = :documentId")
    suspend fun updateContentFingerprint(documentId: Long, fingerprint: String)

    @Query("UPDATE documents SET audioCachedCount = 0")
    suspend fun resetAllAudioCachedCounts()

    @Query("DELETE FROM documents WHERE id = :documentId")
    suspend fun deleteDocumentById(documentId: Long)

    @Delete
    suspend fun deleteDocument(document: DocumentEntity)
}

@Dao
interface BookmarkDao {

    @Query("SELECT * FROM bookmarks WHERE documentId = :documentId ORDER BY paragraphIndex ASC, createdAt DESC")
    fun observeBookmarks(documentId: Long): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE documentId = :documentId ORDER BY paragraphIndex ASC, createdAt DESC")
    suspend fun getBookmarksForDocument(documentId: Long): List<BookmarkEntity>

    @Query("SELECT * FROM bookmarks ORDER BY createdAt DESC")
    suspend fun getAllBookmarks(): List<BookmarkEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(bookmark: BookmarkEntity): Long

    @Update
    suspend fun update(bookmark: BookmarkEntity)

    @Query("DELETE FROM bookmarks WHERE id = :bookmarkId")
    suspend fun deleteById(bookmarkId: Long)

    @Query("DELETE FROM bookmarks WHERE documentId = :documentId AND paragraphIndex = :paragraphIndex")
    suspend fun deleteAtPosition(documentId: Long, paragraphIndex: Int)
}

@Dao
interface PronunciationRuleDao {

    @Query("SELECT * FROM pronunciation_rules ORDER BY id ASC")
    fun observeAll(): Flow<List<PronunciationRuleEntity>>

    @Query("SELECT * FROM pronunciation_rules WHERE enabled = 1 ORDER BY id ASC")
    suspend fun getEnabledRules(): List<PronunciationRuleEntity>

    @Query("SELECT * FROM pronunciation_rules ORDER BY id ASC")
    suspend fun getAllRules(): List<PronunciationRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(rule: PronunciationRuleEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(rules: List<PronunciationRuleEntity>)

    @Update
    suspend fun update(rule: PronunciationRuleEntity)

    @Query("DELETE FROM pronunciation_rules WHERE id = :id")
    suspend fun deleteById(id: Long)
}
