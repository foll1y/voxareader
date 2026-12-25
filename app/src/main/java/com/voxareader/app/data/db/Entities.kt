package com.voxareader.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

object SourceType {
    const val ARTICLE = "ARTICLE"
    const val BOOK_FB2 = "BOOK_FB2"
    const val BOOK_EPUB = "BOOK_EPUB"
    const val BOOK_TXT = "BOOK_TXT"
    const val TEXT = "TEXT"
}

@Entity(
    tableName = "documents",
    indices = [
        Index(value = ["contentFingerprint"]),
    ],
)
data class DocumentEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val title: String,
    val author: String = "",
    val sourceType: String,
    val sourceUrl: String? = null,
    val language: String = "ru",
    val totalParagraphs: Int = 0,
    val currentParagraphIndex: Int = 0,
    val currentChapterIndex: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val lastOpenedAt: Long = System.currentTimeMillis(),
    val audioCachedCount: Int = 0,
    @ColumnInfo(defaultValue = "")
    val contentFingerprint: String = "",
)

@Entity(
    tableName = "chapters",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["documentId", "chapterIndex"], unique = true),
    ],
)
data class ChapterEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val documentId: Long,
    val chapterIndex: Int,
    val title: String,
    val startParagraphIndex: Int,
    val endParagraphIndex: Int,
)

@Entity(
    tableName = "paragraphs",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["documentId", "paragraphIndex"], unique = true),
        Index(value = ["documentId", "chapterIndex"]),
    ],
)
data class ParagraphEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val documentId: Long,
    val paragraphIndex: Int,
    val chapterIndex: Int,
    val text: String,
    val isHeading: Boolean = false,
)

@Entity(
    tableName = "bookmarks",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["documentId", "paragraphIndex"]),
    ],
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val documentId: Long,
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val quote: String,
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "pronunciation_rules")
data class PronunciationRuleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val pattern: String,
    val replacement: String,
    val isRegex: Boolean = false,
    val enabled: Boolean = true,
)
