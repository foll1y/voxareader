package com.voxareader.app.data.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.voxareader.app.data.backup.BackupBookmark
import com.voxareader.app.data.backup.BackupDocument
import com.voxareader.app.data.backup.BackupManager
import com.voxareader.app.data.backup.BackupParagraph
import com.voxareader.app.data.backup.BackupPayload
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VoxaDatabaseMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        VoxaDatabase::class.java,
    )

    @Test
    fun migrate1To2_addsContentFingerprintColumnAndIndex() {
        helper.createDatabase(TEST_DB, 1).use { db ->
            val values = ContentValues().apply {
                put("title", "Тестовая книга")
                put("author", "Автор")
                put("sourceType", SourceType.BOOK_TXT)
                putNull("sourceUrl")
                put("language", "ru")
                put("totalParagraphs", 1)
                put("currentParagraphIndex", 0)
                put("currentChapterIndex", 0)
                put("createdAt", 1_700_000_000_000L)
                put("lastOpenedAt", 1_700_000_000_000L)
                put("audioCachedCount", 0)
            }
            db.insert("documents", SQLiteDatabase.CONFLICT_FAIL, values)
        }

        helper.runMigrationsAndValidate(
            TEST_DB,
            2,
            true,
            VoxaDatabase.MIGRATION_1_2,
        ).use { db ->
            db.query("SELECT title, contentFingerprint FROM documents").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("Тестовая книга", cursor.getString(0))
                assertEquals("", cursor.getString(1))
            }

            var hasFingerprintIndex = false
            db.query("PRAGMA index_list('documents')").use { cursor ->
                val nameCol = cursor.getColumnIndexOrThrow("name")
                while (cursor.moveToNext()) {
                    if (cursor.getString(nameCol) == "index_documents_contentFingerprint") {
                        hasFingerprintIndex = true
                        break
                    }
                }
            }
            assertTrue("Expected index_documents_contentFingerprint to exist", hasFingerprintIndex)
        }
    }

    @Test
    fun backupImport_onRealRoomDatabase_isTransactionalAndDeduplicatesByFingerprint() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, VoxaDatabase::class.java).build()
        try {
            val payload = BackupPayload(
                documents = listOf(
                    BackupDocument(
                        title = "Одинаковое название",
                        author = "Автор",
                        sourceType = SourceType.BOOK_TXT,
                        totalParagraphs = 1,
                        paragraphs = listOf(
                            BackupParagraph(0, 0, "Первый вариант текста книги."),
                        ),
                        bookmarks = listOf(
                            BackupBookmark(0, 0, "Первый вариант", "Заметка 1"),
                        ),
                    ),
                    BackupDocument(
                        title = "Одинаковое название",
                        author = "Автор",
                        sourceType = SourceType.BOOK_TXT,
                        totalParagraphs = 1,
                        paragraphs = listOf(
                            BackupParagraph(0, 0, "Второй совершенно другой текст."),
                        ),
                        bookmarks = listOf(
                            BackupBookmark(0, 0, "Второй совершенно", "Заметка 2"),
                        ),
                    ),
                ),
            )
            val json = BackupManager.encodeBackup(payload)

            val firstImport = BackupManager.importJson(db, json)
            assertEquals(2, firstImport.documentsAdded)
            assertEquals(0, firstImport.documentsMerged)
            assertEquals(2, firstImport.bookmarksAdded)

            val docs = db.documentDao().getAllDocuments()
            assertEquals(2, docs.size)
            assertTrue(docs.all { it.contentFingerprint.isNotBlank() })
            assertNotEquals(docs[0].contentFingerprint, docs[1].contentFingerprint)

            val secondImport = BackupManager.importJson(db, json)
            assertEquals(0, secondImport.documentsAdded)
            assertEquals(2, secondImport.documentsMerged)
            assertEquals(0, secondImport.bookmarksAdded)

            assertEquals(2, db.documentDao().getAllDocuments().size)
            val totalBookmarks = docs.sumOf { db.bookmarkDao().getBookmarksForDocument(it.id).size }
            assertEquals(2, totalBookmarks)
        } finally {
            db.close()
        }
    }

    companion object {
        private const val TEST_DB = "migration-test.db"
    }
}
