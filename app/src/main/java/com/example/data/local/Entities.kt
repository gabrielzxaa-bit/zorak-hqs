package com.example.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "mangas",
    indices = [Index(value = ["sourceId"]), Index(value = ["inLibrary"])]
)
data class MangaEntity(
    @PrimaryKey val id: String,
    val sourceId: String,
    val url: String,
    val title: String,
    val coverUrl: String = "",
    val author: String = "",
    val artist: String = "",
    val description: String = "",
    val status: String = "Desconhecido",
    val genres: String = "",
    val inLibrary: Boolean = false,
    val isLocal: Boolean = false,
    val addedAt: Long = 0L,
    val lastUpdatedAt: Long = 0L,
    val lastReadAt: Long = 0L,
    val lastReadChapterId: String? = null,
    val lastReadChapterTitle: String? = null,
    val lastReadPage: Int = 0,
    val unreadCount: Int = 0,
    val totalChapters: Int = 0,
    val downloadedCount: Int = 0,
    @ColumnInfo(defaultValue = "0") val isAdult: Boolean = false,
    @ColumnInfo(name = "reading_status", defaultValue = "'READING'") val readingStatus: String = ReadingStatus.DEFAULT_STORAGE_VALUE,
    @ColumnInfo(defaultValue = "0") val newChaptersCount: Int = 0,
    @ColumnInfo(defaultValue = "0") val lastNewChapterAt: Long = 0L
)

@Entity(
    tableName = "chapters",
    indices = [Index(value = ["mangaId"]), Index(value = ["discoveredAt"])]
)
data class ChapterEntity(
    @PrimaryKey val id: String,
    val mangaId: String,
    val sourceId: String,
    val url: String,
    val title: String,
    val chapterNumber: Float = -1f,
    val scanlator: String = "",
    val language: String = "",
    val uploadedAt: Long = 0L,
    val discoveredAt: Long = System.currentTimeMillis(),
    val isNew: Boolean = false,
    val isRead: Boolean = false,
    val lastPageRead: Int = 0,
    val totalPages: Int = 0,
    val isDownloaded: Boolean = false,
    val localPath: String? = null
)

@Entity(
    tableName = "bookmarks",
    indices = [Index(value = ["mangaId"]), Index(value = ["createdAt"])]
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val mangaId: String,
    val mangaTitle: String,
    val mangaCoverUrl: String,
    val chapterId: String,
    val chapterTitle: String,
    val pageIndex: Int,
    val totalPages: Int,
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "download_tasks",
    indices = [Index(value = ["status"]), Index(value = ["priority"])]
)
data class DownloadTaskEntity(
    @PrimaryKey val chapterId: String,
    val mangaId: String,
    val sourceId: String,
    val mangaTitle: String,
    val mangaCoverUrl: String,
    val chapterTitle: String,
    val chapterUrl: String,
    val status: String = DownloadStatus.QUEUED.name,
    val progress: Int = 0,
    val totalPages: Int = 0,
    val priority: Int = 0,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED
}

@Entity(tableName = "source_configs")
data class SourceConfigEntity(
    @PrimaryKey val id: String,
    val name: String,
    val baseUrl: String,
    val language: String,
    val preset: String,
    val isNative: Boolean = false,
    val enabled: Boolean = true,
    val displayOrder: Int = 0,
    val definitionJson: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "reading_history",
    indices = [Index(value = ["lastReadAt"])]
)
data class ReadingHistoryEntity(
    @PrimaryKey val mangaId: String,
    val sourceId: String,
    val mangaUrl: String = "",
    val mangaTitle: String,
    val mangaCoverUrl: String = "",
    val chapterId: String,
    val chapterUrl: String = "",
    val chapterTitle: String,
    val chapterNumber: Float = -1f,
    val lastPageIndex: Int = 0,
    val totalPages: Int = 0,
    val lastReadAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "ranking_read_events")
data class RankingReadEventEntity(
    @PrimaryKey val chapterHash: String,
    val recordedAt: Long,
    @ColumnInfo(defaultValue = "0") val synced: Boolean = false
)

data class ChapterUpdateItem(
    val chapterId: String,
    val mangaId: String,
    val sourceId: String,
    val mangaTitle: String,
    val mangaCoverUrl: String,
    val chapterTitle: String,
    val chapterNumber: Float,
    val chapterUrl: String,
    val discoveredAt: Long,
    val uploadedAt: Long,
    val isNew: Boolean = false,
    val isRead: Boolean,
    val lastPageRead: Int = 0,
    val isDownloaded: Boolean,
    val scanlator: String,
    val isAdult: Boolean = false
)

data class MangaNewChaptersCount(
    val mangaId: String,
    val newCount: Int
)

data class MangaReadProgress(
    val mangaId: String,
    val readCount: Int,
    val totalCount: Int
)

data class MangaUpdateGroupItem(
    val mangaId: String,
    val sourceId: String,
    val mangaTitle: String,
    val mangaCoverUrl: String,
    val newChaptersCount: Int,
    val latestDiscoveredAt: Long,
    val latestUploadedAt: Long,
    val isAdult: Boolean = false
)
