package com.voxareader.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        DocumentEntity::class,
        ChapterEntity::class,
        ParagraphEntity::class,
        BookmarkEntity::class,
        PronunciationRuleEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class VoxaDatabase : RoomDatabase() {
    abstract fun documentDao(): DocumentDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun pronunciationRuleDao(): PronunciationRuleDao

    companion object {
        const val DB_NAME = "voxareader.db"

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE documents ADD COLUMN contentFingerprint TEXT NOT NULL DEFAULT ''",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_documents_contentFingerprint ON documents(contentFingerprint)",
                )
            }
        }

        @Volatile
        private var instance: VoxaDatabase? = null

        fun getInstance(context: Context): VoxaDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    VoxaDatabase::class.java,
                    DB_NAME,
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
