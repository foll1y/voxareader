package com.voxareader.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        DocumentEntity::class,
        ChapterEntity::class,
        ParagraphEntity::class,
        BookmarkEntity::class,
        PronunciationRuleEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class VoxaDatabase : RoomDatabase() {
    abstract fun documentDao(): DocumentDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun pronunciationRuleDao(): PronunciationRuleDao

    companion object {
        const val DB_NAME = "voxareader.db"

        @Volatile
        private var instance: VoxaDatabase? = null

        fun getInstance(context: Context): VoxaDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    VoxaDatabase::class.java,
                    DB_NAME,
                ).build().also { instance = it }
            }
        }
    }
}
