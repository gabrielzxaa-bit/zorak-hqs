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
    version = 4,
    exportSchema = false
)
abstract class TomoBirdDatabase : RoomDatabase() {
    abstract fun mangaDao(): MangaDao
    abstract fun chapterDao(): ChapterDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun downloadDao(): DownloadDao
    abstract fun sourceConfigDao(): SourceConfigDao
    abstract fun readingHistoryDao(): ReadingHistoryDao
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

        const val MIGRATION_2_3_SQL: String =
            "ALTER TABLE mangas ADD COLUMN reading_status TEXT NOT NULL DEFAULT 'READING'"

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(MIGRATION_2_3_SQL)
            }
        }

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE mangas ADD COLUMN newChaptersCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE mangas ADD COLUMN lastNewChapterAt INTEGER NOT NULL DEFAULT 0")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `reading_history_new` (
                        `mangaId` TEXT NOT NULL,
                        `sourceId` TEXT NOT NULL,
                        `mangaUrl` TEXT NOT NULL,
                        `mangaTitle` TEXT NOT NULL,
                        `mangaCoverUrl` TEXT NOT NULL,
                        `chapterId` TEXT NOT NULL,
                        `chapterUrl` TEXT NOT NULL,
                        `chapterTitle` TEXT NOT NULL,
                        `chapterNumber` REAL NOT NULL,
                        `lastPageIndex` INTEGER NOT NULL,
                        `totalPages` INTEGER NOT NULL,
                        `lastReadAt` INTEGER NOT NULL,
                        PRIMARY KEY(`mangaId`)
                    )
                    """.trimIndent()
                )

                val hasOldHistoryTable = db.query(
                    "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'reading_history'"
                ).use { cursor -> cursor.moveToFirst() }

                if (hasOldHistoryTable) {
                    val columns = mutableSetOf<String>()
                    db.query("PRAGMA table_info(`reading_history`)").use { cursor ->
                        val nameIdx = cursor.getColumnIndex("name")
                        while (cursor.moveToNext()) {
                            if (nameIdx >= 0) columns.add(cursor.getString(nameIdx))
                        }
                    }
                    val hasChaptersTable = db.query(
                        "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'chapters'"
                    ).use { cursor -> cursor.moveToFirst() }

                    val pageCol = if ("lastPageIndex" in columns) "h.`lastPageIndex`" else "h.`pageIndex`"
                    val readAtCol = if ("lastReadAt" in columns) "h.`lastReadAt`" else "h.`readAt`"
                    val mangaUrlExpr = if ("mangaUrl" in columns) {
                        "h.`mangaUrl`"
                    } else {
                        "COALESCE(m.`url`, '')"
                    }
                    val chapterUrlExpr = when {
                        "chapterUrl" in columns -> "h.`chapterUrl`"
                        hasChaptersTable -> "COALESCE(c.`url`, '')"
                        else -> "''"
                    }
                    val chapterNumExpr = when {
                        "chapterNumber" in columns -> "h.`chapterNumber`"
                        hasChaptersTable -> "COALESCE(c.`chapterNumber`, -1.0)"
                        else -> "-1.0"
                    }
                    val mangaJoin = if ("mangaUrl" !in columns) {
                        "LEFT JOIN `mangas` m ON m.`id` = h.`mangaId`"
                    } else {
                        ""
                    }
                    val chapterJoin = if (hasChaptersTable && ("chapterUrl" !in columns || "chapterNumber" !in columns)) {
                        "LEFT JOIN `chapters` c ON c.`id` = h.`chapterId`"
                    } else {
                        ""
                    }

                    db.execSQL(
                        """
                        INSERT OR REPLACE INTO `reading_history_new` (
                            `mangaId`, `sourceId`, `mangaUrl`, `mangaTitle`, `mangaCoverUrl`,
                            `chapterId`, `chapterUrl`, `chapterTitle`, `chapterNumber`,
                            `lastPageIndex`, `totalPages`, `lastReadAt`
                        )
                        SELECT
                            h.`mangaId`,
                            h.`sourceId`,
                            $mangaUrlExpr,
                            h.`mangaTitle`,
                            h.`mangaCoverUrl`,
                            h.`chapterId`,
                            $chapterUrlExpr,
                            h.`chapterTitle`,
                            $chapterNumExpr,
                            $pageCol,
                            h.`totalPages`,
                            $readAtCol
                        FROM `reading_history` h
                        $mangaJoin
                        $chapterJoin
                        """.trimIndent()
                    )
                    db.execSQL("DROP TABLE `reading_history`")
                }

                db.execSQL("ALTER TABLE `reading_history_new` RENAME TO `reading_history`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_reading_history_lastReadAt` ON `reading_history` (`lastReadAt`)"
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
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
