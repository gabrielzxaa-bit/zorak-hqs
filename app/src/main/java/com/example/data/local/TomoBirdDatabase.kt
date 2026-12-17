package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        MangaEntity::class,
        ChapterEntity::class,
        BookmarkEntity::class,
        DownloadTaskEntity::class,
        SourceConfigEntity::class,
        ReadingHistoryEntity::class,
        RankingReadEventEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class TomoBirdDatabase : RoomDatabase() {
    abstract fun mangaDao(): MangaDao
    abstract fun chapterDao(): ChapterDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun downloadDao(): DownloadDao
    abstract fun sourceConfigDao(): SourceConfigDao
    abstract fun historyDao(): HistoryDao
    abstract fun rankingReadEventDao(): RankingReadEventDao

    companion object {
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE mangas ADD COLUMN isAdult INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `ranking_read_events` (
                        `chapterHash` TEXT NOT NULL,
                        `recordedAt` INTEGER NOT NULL,
                        `synced` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`chapterHash`)
                    )
                    """.trimIndent()
                )
            }
        }

        @Volatile
        private var INSTANCE: TomoBirdDatabase? = null

        fun getInstance(context: Context): TomoBirdDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    TomoBirdDatabase::class.java,
                    "tomobird.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
