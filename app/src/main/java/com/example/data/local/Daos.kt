package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface MangaDao {
    @Query(
        """
        SELECT * FROM mangas
        WHERE inLibrary = 1
        ORDER BY CASE WHEN newChaptersCount > 0 THEN 0 ELSE 1 END ASC,
                 lastNewChapterAt DESC,
                 lastUpdatedAt DESC,
                 title ASC
        """
    )
    fun observeLibrary(): Flow<List<MangaEntity>>

    @Query("SELECT * FROM mangas WHERE inLibrary = 1")
    suspend fun getLibraryList(): List<MangaEntity>

    @Query("SELECT * FROM mangas WHERE id = :mangaId LIMIT 1")
    fun observeManga(mangaId: String): Flow<MangaEntity?>

    @Query("SELECT * FROM mangas WHERE id = :mangaId LIMIT 1")
    suspend fun getManga(mangaId: String): MangaEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertManga(manga: MangaEntity)

    @Update
    suspend fun updateManga(manga: MangaEntity)

    @Query("UPDATE mangas SET inLibrary = :inLibrary, addedAt = :addedAt WHERE id = :mangaId")
    suspend fun setInLibrary(mangaId: String, inLibrary: Boolean, addedAt: Long)

    @Query("UPDATE mangas SET reading_status = :status WHERE id = :mangaId")
    suspend fun setReadingStatus(mangaId: String, status: String)

    @Query("UPDATE mangas SET inLibrary = 1, addedAt = :addedAt, reading_status = :status WHERE id = :mangaId")
    suspend fun addToLibraryWithStatus(mangaId: String, addedAt: Long, status: String)

    @Query(
        "UPDATE mangas SET lastReadAt = :readAt, lastReadChapterId = :chapterId, " +
            "lastReadChapterTitle = :chapterTitle, lastReadPage = :page WHERE id = :mangaId"
    )
    suspend fun updateLastRead(
        mangaId: String,
        readAt: Long,
        chapterId: String,
        chapterTitle: String,
        page: Int
    )

    @Query(
        "UPDATE mangas SET unreadCount = :unreadCount, totalChapters = :totalChapters, " +
            "downloadedCount = :downloadedCount, lastUpdatedAt = :updatedAt WHERE id = :mangaId"
    )
    suspend fun updateCounters(
        mangaId: String,
        unreadCount: Int,
        totalChapters: Int,
        downloadedCount: Int,
        updatedAt: Long
    )

    @Query(
        "UPDATE mangas SET unreadCount = :unreadCount, totalChapters = :totalChapters, " +
            "downloadedCount = :downloadedCount WHERE id = :mangaId"
    )
    suspend fun updateCountersOnly(
        mangaId: String,
        unreadCount: Int,
        totalChapters: Int,
        downloadedCount: Int
    )

    @Query(
        "UPDATE mangas SET newChaptersCount = :newChaptersCount, lastNewChapterAt = :lastNewChapterAt " +
            "WHERE id = :mangaId"
    )
    suspend fun updateNewChaptersState(
        mangaId: String,
        newChaptersCount: Int,
        lastNewChapterAt: Long
    )

    @Query("UPDATE mangas SET newChaptersCount = 0, lastNewChapterAt = 0 WHERE id = :mangaId")
    suspend fun clearNewChapters(mangaId: String)

    @Query("SELECT id FROM mangas WHERE isAdult = 1")
    fun observeAdultMangaIds(): Flow<List<String>>

    @Query("DELETE FROM mangas WHERE id = :mangaId")
    suspend fun deleteManga(mangaId: String)
}

@Dao
interface ChapterDao {
    @Query("SELECT * FROM chapters WHERE mangaId = :mangaId ORDER BY chapterNumber DESC, uploadedAt DESC, id ASC")
    fun observeChapters(mangaId: String): Flow<List<ChapterEntity>>

    @Query("SELECT * FROM chapters WHERE mangaId = :mangaId ORDER BY chapterNumber DESC, uploadedAt DESC, id ASC")
    suspend fun getChaptersForManga(mangaId: String): List<ChapterEntity>

    @Query("SELECT * FROM chapters WHERE id = :chapterId LIMIT 1")
    suspend fun getChapter(chapterId: String): ChapterEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChapters(chapters: List<ChapterEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChapter(chapter: ChapterEntity)

    @Query(
        "UPDATE chapters SET isRead = :isRead, lastPageRead = :lastPage, totalPages = :totalPages, isNew = 0 " +
            "WHERE id = :chapterId"
    )
    suspend fun updateProgress(chapterId: String, isRead: Boolean, lastPage: Int, totalPages: Int)

    @Query(
        "UPDATE chapters SET isRead = :isRead, isNew = CASE WHEN :isRead = 1 THEN 0 ELSE isNew END " +
            "WHERE id = :chapterId"
    )
    suspend fun setChapterRead(chapterId: String, isRead: Boolean)

    @Query(
        "UPDATE chapters SET isRead = :isRead, isNew = CASE WHEN :isRead = 1 THEN 0 ELSE isNew END " +
            "WHERE mangaId = :mangaId"
    )
    suspend fun markAllChaptersRead(mangaId: String, isRead: Boolean)

    @Query("UPDATE chapters SET isRead = :isRead, isNew = :isNew WHERE id = :chapterId")
    suspend fun restoreChapterReadState(chapterId: String, isRead: Boolean, isNew: Boolean)

    @Query("UPDATE chapters SET isNew = 0 WHERE mangaId = :mangaId")
    suspend fun clearNewFlagForManga(mangaId: String)

    @Query(
        """
        SELECT mangaId AS mangaId,
               COALESCE(SUM(CASE WHEN isRead = 1 THEN 1 ELSE 0 END), 0) AS readCount,
               COUNT(*) AS totalCount
        FROM chapters
        GROUP BY mangaId
        """
    )
    fun observeReadProgressByManga(): Flow<List<MangaReadProgress>>

    @Query(
        """
        SELECT mangaId AS mangaId,
               COALESCE(SUM(CASE WHEN isRead = 1 THEN 1 ELSE 0 END), 0) AS readCount,
               COUNT(*) AS totalCount
        FROM chapters
        WHERE mangaId = :mangaId
        GROUP BY mangaId
        """
    )
    fun observeReadProgressForManga(mangaId: String): Flow<MangaReadProgress?>

    @Query("UPDATE chapters SET isDownloaded = :downloaded, localPath = :localPath WHERE id = :chapterId")
    suspend fun updateDownloadState(chapterId: String, downloaded: Boolean, localPath: String?)

    @Query("SELECT * FROM chapters WHERE isDownloaded = 1 AND isRead = 1")
    suspend fun getReadDownloadedChapters(): List<ChapterEntity>

    @Query("SELECT * FROM chapters WHERE isDownloaded = 1")
    suspend fun getAllDownloadedChapters(): List<ChapterEntity>

    @Query("SELECT c.* FROM chapters c INNER JOIN mangas m ON c.mangaId = m.id WHERE m.inLibrary = 1")
    suspend fun getChaptersForLibrary(): List<ChapterEntity>

    @Query("DELETE FROM chapters WHERE mangaId = :mangaId")
    suspend fun deleteChaptersForManga(mangaId: String)

    @Query(
        """
        SELECT c.id AS chapterId, c.mangaId AS mangaId, c.sourceId AS sourceId,
               m.title AS mangaTitle, m.coverUrl AS mangaCoverUrl,
               c.title AS chapterTitle, c.chapterNumber AS chapterNumber,
               c.url AS chapterUrl, c.discoveredAt AS discoveredAt,
               c.uploadedAt AS uploadedAt, c.isNew AS isNew, c.isRead AS isRead,
               c.lastPageRead AS lastPageRead, c.isDownloaded AS isDownloaded,
               c.scanlator AS scanlator, m.isAdult AS isAdult
        FROM chapters c
        INNER JOIN mangas m ON c.mangaId = m.id
        WHERE m.inLibrary = 1
        ORDER BY c.discoveredAt DESC, c.uploadedAt DESC
        LIMIT 120
        """
    )
    fun observeLibraryUpdates(): Flow<List<ChapterUpdateItem>>

    @Query(
        """
        SELECT c.mangaId AS mangaId, COUNT(*) AS newCount
        FROM chapters c
        INNER JOIN mangas m ON c.mangaId = m.id
        WHERE m.inLibrary = 1 AND m.reading_status != 'DROPPED' AND c.isNew = 1 AND c.isRead = 0
        GROUP BY c.mangaId
        """
    )
    fun observeNewChapterCounts(): Flow<List<MangaNewChaptersCount>>

    @Query(
        """
        SELECT c.mangaId AS mangaId,
               c.sourceId AS sourceId,
               m.title AS mangaTitle,
               m.coverUrl AS mangaCoverUrl,
               COUNT(*) AS newChaptersCount,
               MAX(c.discoveredAt) AS latestDiscoveredAt,
               MAX(c.uploadedAt) AS latestUploadedAt,
               m.isAdult AS isAdult
        FROM chapters c
        INNER JOIN mangas m ON c.mangaId = m.id
        WHERE m.inLibrary = 1 AND m.reading_status != 'DROPPED' AND c.isNew = 1 AND c.isRead = 0
        GROUP BY c.mangaId
        HAVING COUNT(*) > 0
        ORDER BY MAX(c.discoveredAt) DESC, MAX(c.uploadedAt) DESC, m.title ASC
        """
    )
    fun observeGroupedLibraryUpdates(): Flow<List<MangaUpdateGroupItem>>
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks ORDER BY createdAt DESC, id DESC")
    fun observeAllBookmarks(): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks ORDER BY createdAt DESC, id DESC")
    suspend fun getAllBookmarks(): List<BookmarkEntity>

    @Query("SELECT * FROM bookmarks WHERE chapterId = :chapterId AND pageIndex = :pageIndex LIMIT 1")
    suspend fun findBookmark(chapterId: String, pageIndex: Int): BookmarkEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBookmark(bookmark: BookmarkEntity): Long

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun deleteBookmark(id: Long)

    @Query("DELETE FROM bookmarks WHERE chapterId = :chapterId AND pageIndex = :pageIndex")
    suspend fun deleteBookmarkAt(chapterId: String, pageIndex: Int)

    @Query("SELECT * FROM bookmarks WHERE mangaId = :mangaId ORDER BY createdAt DESC, id DESC")
    suspend fun getBookmarksForManga(mangaId: String): List<BookmarkEntity>

    @Update
    suspend fun updateBookmarks(bookmarks: List<BookmarkEntity>)

    @Query("UPDATE bookmarks SET mangaId = :newMangaId, mangaTitle = :newTitle, mangaCoverUrl = :newCover WHERE mangaId = :oldMangaId")
    suspend fun migrateBookmarks(oldMangaId: String, newMangaId: String, newTitle: String, newCover: String)
}

@Dao
interface DownloadDao {
    @Query(
        """
        SELECT * FROM download_tasks
        ORDER BY
            CASE status
                WHEN 'DOWNLOADING' THEN 0
                WHEN 'QUEUED' THEN 1
                WHEN 'PAUSED' THEN 2
                WHEN 'FAILED' THEN 3
                ELSE 4
            END,
            priority DESC,
            createdAt ASC
        """
    )
    fun observeAllTasks(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks WHERE status = 'QUEUED' ORDER BY priority DESC, createdAt ASC, chapterId ASC")
    suspend fun getQueuedTasks(): List<DownloadTaskEntity>

    @Query("SELECT * FROM download_tasks WHERE status = 'QUEUED' ORDER BY priority DESC, createdAt ASC, chapterId ASC LIMIT 1")
    suspend fun getNextQueuedTask(): DownloadTaskEntity?

    @Query("SELECT * FROM download_tasks WHERE status = 'DOWNLOADING'")
    suspend fun getRunningTasks(): List<DownloadTaskEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM download_tasks WHERE status IN ('QUEUED', 'DOWNLOADING'))")
    suspend fun hasQueuedOrRunningTasks(): Boolean

    @Query("UPDATE download_tasks SET status = 'QUEUED', updatedAt = :now WHERE status = 'DOWNLOADING'")
    suspend fun requeueInterruptedTasks(now: Long = System.currentTimeMillis())

    @Query("SELECT * FROM download_tasks WHERE chapterId = :chapterId LIMIT 1")
    suspend fun getTask(chapterId: String): DownloadTaskEntity?

    @Query("SELECT COALESCE(MAX(priority), 0) FROM download_tasks")
    suspend fun getMaxPriority(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTask(task: DownloadTaskEntity)

    @Query("UPDATE download_tasks SET status = :status, errorMessage = :errorMessage, updatedAt = :now WHERE chapterId = :chapterId")
    suspend fun updateStatus(chapterId: String, status: String, errorMessage: String? = null, now: Long = System.currentTimeMillis())

    @Query("UPDATE download_tasks SET progress = :progress, totalPages = :totalPages, updatedAt = :now WHERE chapterId = :chapterId")
    suspend fun updateProgress(chapterId: String, progress: Int, totalPages: Int, now: Long = System.currentTimeMillis())

    @Query("UPDATE download_tasks SET priority = :priority, status = 'QUEUED', errorMessage = NULL, updatedAt = :now WHERE chapterId = :chapterId")
    suspend fun prioritizeTask(chapterId: String, priority: Int, now: Long = System.currentTimeMillis())

    @Query("UPDATE download_tasks SET status = 'PAUSED', updatedAt = :now WHERE status IN ('QUEUED', 'DOWNLOADING')")
    suspend fun pauseAllActive(now: Long = System.currentTimeMillis())

    @Query("UPDATE download_tasks SET status = 'QUEUED', errorMessage = NULL, updatedAt = :now WHERE status IN ('PAUSED', 'FAILED')")
    suspend fun resumeAllPaused(now: Long = System.currentTimeMillis())

    @Query("DELETE FROM download_tasks WHERE chapterId = :chapterId")
    suspend fun deleteTask(chapterId: String)

    @Query("DELETE FROM download_tasks WHERE status = 'COMPLETED'")
    suspend fun clearCompleted()
}

@Dao
interface SourceConfigDao {
    @Query("SELECT * FROM source_configs ORDER BY displayOrder ASC, name ASC")
    fun observeAllSources(): Flow<List<SourceConfigEntity>>

    @Query("SELECT * FROM source_configs ORDER BY displayOrder ASC, name ASC")
    suspend fun getAllSources(): List<SourceConfigEntity>

    @Query("SELECT * FROM source_configs WHERE id = :id LIMIT 1")
    suspend fun getSource(id: String): SourceConfigEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSource(source: SourceConfigEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSources(sources: List<SourceConfigEntity>)

    @Query("UPDATE source_configs SET enabled = :enabled, updatedAt = :now WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean, now: Long = System.currentTimeMillis())

    @Query("UPDATE source_configs SET displayOrder = :order, updatedAt = :now WHERE id = :id")
    suspend fun setDisplayOrder(id: String, order: Int, now: Long = System.currentTimeMillis())

    @Query("DELETE FROM source_configs WHERE id = :id AND isNative = 0")
    suspend fun deleteCustomSource(id: String)

    @Query("DELETE FROM source_configs WHERE id = :id AND isNative = 1")
    suspend fun deleteNativeSource(id: String)
}

@Dao
interface ReadingHistoryDao {
    @Query("SELECT * FROM reading_history ORDER BY lastReadAt DESC, mangaId ASC")
    fun observeHistory(): Flow<List<ReadingHistoryEntity>>

    @Query("SELECT * FROM reading_history ORDER BY lastReadAt DESC, mangaId ASC")
    suspend fun getAllHistory(): List<ReadingHistoryEntity>

    @Query("SELECT * FROM reading_history ORDER BY lastReadAt DESC, mangaId ASC LIMIT 1")
    fun observeLatestRead(): Flow<ReadingHistoryEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: ReadingHistoryEntity)

    @Query("DELETE FROM reading_history WHERE mangaId = :mangaId")
    suspend fun deleteByMangaId(mangaId: String)

    @Query("DELETE FROM reading_history")
    suspend fun clearAll()
}

@Dao
interface RankingReadEventDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(event: RankingReadEventEntity): Long

    @Query("SELECT * FROM ranking_read_events WHERE synced = 0 ORDER BY recordedAt ASC LIMIT :limit")
    suspend fun getPendingEvents(limit: Int = 50): List<RankingReadEventEntity>

    @Query("SELECT COUNT(*) FROM ranking_read_events WHERE synced = 0")
    suspend fun countPendingEvents(): Int

    @Query("UPDATE ranking_read_events SET synced = 1 WHERE chapterHash IN (:hashes)")
    suspend fun markSynced(hashes: List<String>)

    @Query("SELECT * FROM ranking_read_events WHERE chapterHash = :chapterHash LIMIT 1")
    suspend fun getByHash(chapterHash: String): RankingReadEventEntity?

    @Query("SELECT COUNT(*) FROM ranking_read_events")
    suspend fun countAll(): Int
}
