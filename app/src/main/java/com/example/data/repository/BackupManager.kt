package com.example.data.repository

import android.content.Context
import android.net.Uri
import com.example.data.local.AppPreferences
import com.example.data.local.BookmarkEntity
import com.example.data.local.ChapterEntity
import com.example.data.local.LibraryViewMode
import com.example.data.local.MangaEntity
import com.example.data.local.OrientationLock
import com.example.data.local.ReaderColorFilter
import com.example.data.local.ReaderMode
import com.example.data.local.ReadingDirection
import com.example.data.local.ReadingHistoryEntity
import com.example.data.local.TomoBirdDatabase
import com.example.data.local.UserSettings
import com.example.data.network.DnsProvider
import com.example.data.sources.SourceDefinition
import com.example.data.sources.SourceRegistry
import com.example.ui.theme.AppThemeMode
import com.example.util.AppConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class ZorakBackupPayload(
    val schemaVersion: Int = 1,
    val appName: String = AppConstants.APP_NAME,
    val exportedAt: Long = System.currentTimeMillis(),
    val library: List<BackupManga> = emptyList(),
    val chapters: List<BackupChapter> = emptyList(),
    val bookmarks: List<BackupBookmark> = emptyList(),
    val history: List<BackupHistory> = emptyList(),
    val customSources: List<SourceDefinition> = emptyList(),
    val preferences: BackupPreferences? = null
)

@Serializable
data class BackupManga(
    val id: String,
    val sourceId: String,
    val url: String,
    val title: String,
    val coverUrl: String = "",
    val author: String = "",
    val artist: String = "",
    val description: String = "",
    val status: String = "Desconhecido",
    val genres: String = "",
    val addedAt: Long = 0L,
    val lastUpdatedAt: Long = 0L,
    val lastReadAt: Long = 0L,
    val lastReadChapterId: String? = null,
    val lastReadChapterTitle: String? = null,
    val lastReadPage: Int = 0,
    val isAdult: Boolean = false,
    val readingStatus: String = "READING"
)

@Serializable
data class BackupChapter(
    val id: String,
    val mangaId: String,
    val sourceId: String,
    val url: String,
    val title: String,
    val chapterNumber: Float = -1f,
    val scanlator: String = "",
    val language: String = "",
    val uploadedAt: Long = 0L,
    val isRead: Boolean = false,
    val lastPageRead: Int = 0,
    val totalPages: Int = 0
)

@Serializable
data class BackupBookmark(
    val mangaId: String,
    val mangaTitle: String,
    val mangaCoverUrl: String,
    val chapterId: String,
    val chapterTitle: String,
    val pageIndex: Int,
    val totalPages: Int,
    val note: String = "",
    val createdAt: Long = 0L
)

@Serializable
data class BackupHistory(
    val mangaId: String,
    val mangaTitle: String,
    val mangaCoverUrl: String,
    val sourceId: String,
    val chapterId: String,
    val chapterTitle: String,
    val pageIndex: Int,
    val totalPages: Int,
    val readAt: Long = 0L,
    val mangaUrl: String = "",
    val chapterUrl: String = "",
    val chapterNumber: Float = -1f
)

@Serializable
data class BackupPreferences(
    val themeMode: String = AppThemeMode.DARK_ESPRESSO.name,
    val libraryColumns: Int = 3,
    val libraryViewMode: String = LibraryViewMode.GRID.name,
    val preferredLanguage: String = "pt-br",
    val updateIntervalHours: Int = 12,
    val updateWifiOnly: Boolean = false,
    val notificationsEnabled: Boolean = true,
    val maxConcurrentDownloads: Int = 2,
    val downloadWifiOnly: Boolean = true,
    val preloadPageCount: Int = 2,
    val readerMode: String = ReaderMode.PAGED_HORIZONTAL.name,
    val readingDirection: String = ReadingDirection.RTL.name,
    val autoSplitDoublePages: Boolean = false,
    val autoCropBorders: Boolean = false,
    val readerColorFilter: String = ReaderColorFilter.NORMAL.name,
    val orientationLock: String = OrientationLock.AUTO.name,
    val keepScreenOn: Boolean = true,
    val volumeKeysNavigate: Boolean = true,
    val remoteSourcesRepoUrl: String = "",
    val globalUserAgent: String = UserSettings.DEFAULT_USER_AGENT,
    val readerBrightness: Float = -1f,
    val tapZonesEnabled: Boolean = true,
    val adBlockEnabled: Boolean = true,
    val dnsProvider: String = DnsProvider.ADGUARD_DEFAULT.name,
    val customDohUrl: String = "",
    val webViewBlockPopups: Boolean = true,
    val adBlockWhitelist: List<String> = emptyList(),
    val adBlockBlacklist: List<String> = emptyList(),
    val updateManifestUrl: String = AppConstants.DEFAULT_UPDATE_MANIFEST_URL,
    val autoCheckUpdatesOnStart: Boolean = true,
    val allowAdultContent: Boolean = false,
    val discreetAdultMode: Boolean = false
)

data class BackupExportSummary(
    val mangasCount: Int,
    val chaptersCount: Int,
    val bookmarksCount: Int,
    val sourcesCount: Int
)

data class BackupImportSummary(
    val schemaVersion: Int,
    val mangasRestored: Int,
    val chaptersRestored: Int,
    val bookmarksRestored: Int,
    val historyRestored: Int,
    val sourcesRestored: Int,
    val preferencesRestored: Boolean
)

class BackupManager(
    private val context: Context,
    private val db: TomoBirdDatabase,
    private val preferences: AppPreferences,
    private val sourceRegistry: SourceRegistry,
    private val repository: MangaRepository
) {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
        isLenient = true
    }

    suspend fun exportBackupToUri(uri: Uri): Result<BackupExportSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val libraryMangas = db.mangaDao().getLibraryList().filter { !it.isLocal }
            val chapters = db.chapterDao().getChaptersForLibrary().filter { it.sourceId != SourceRegistry.LOCAL_SOURCE_ID }
            val bookmarks = db.bookmarkDao().getAllBookmarks()
            val history = db.readingHistoryDao().getAllHistory().filter { it.sourceId != SourceRegistry.LOCAL_SOURCE_ID }
            val customSources = db.sourceConfigDao().getAllSources()
                .filter { !it.isNative && it.definitionJson.isNotBlank() }
                .mapNotNull { runCatching { json.decodeFromString<SourceDefinition>(it.definitionJson) }.getOrNull() }
            val settings = preferences.settingsFlow.first()

            val payload = ZorakBackupPayload(
                schemaVersion = 1,
                appName = AppConstants.APP_NAME,
                exportedAt = System.currentTimeMillis(),
                library = libraryMangas.map { m ->
                    BackupManga(
                        id = m.id,
                        sourceId = m.sourceId,
                        url = m.url,
                        title = m.title,
                        coverUrl = m.coverUrl,
                        author = m.author,
                        artist = m.artist,
                        description = m.description,
                        status = m.status,
                        genres = m.genres,
                        addedAt = m.addedAt,
                        lastUpdatedAt = m.lastUpdatedAt,
                        lastReadAt = m.lastReadAt,
                        lastReadChapterId = m.lastReadChapterId,
                        lastReadChapterTitle = m.lastReadChapterTitle,
                        lastReadPage = m.lastReadPage,
                        isAdult = m.isAdult,
                        readingStatus = com.example.data.local.ReadingStatus.fromStorage(m.readingStatus).name
                    )
                },
                chapters = chapters.map { c ->
                    BackupChapter(
                        id = c.id,
                        mangaId = c.mangaId,
                        sourceId = c.sourceId,
                        url = c.url,
                        title = c.title,
                        chapterNumber = c.chapterNumber,
                        scanlator = c.scanlator,
                        language = c.language,
                        uploadedAt = c.uploadedAt,
                        isRead = c.isRead,
                        lastPageRead = c.lastPageRead,
                        totalPages = c.totalPages
                    )
                },
                bookmarks = bookmarks.map { b ->
                    BackupBookmark(
                        mangaId = b.mangaId,
                        mangaTitle = b.mangaTitle,
                        mangaCoverUrl = b.mangaCoverUrl,
                        chapterId = b.chapterId,
                        chapterTitle = b.chapterTitle,
                        pageIndex = b.pageIndex,
                        totalPages = b.totalPages,
                        note = b.note,
                        createdAt = b.createdAt
                    )
                },
                history = history.map { h ->
                    BackupHistory(
                        mangaId = h.mangaId,
                        mangaTitle = h.mangaTitle,
                        mangaCoverUrl = h.mangaCoverUrl,
                        sourceId = h.sourceId,
                        chapterId = h.chapterId,
                        chapterTitle = h.chapterTitle,
                        pageIndex = h.lastPageIndex,
                        totalPages = h.totalPages,
                        readAt = h.lastReadAt,
                        mangaUrl = h.mangaUrl,
                        chapterUrl = h.chapterUrl,
                        chapterNumber = h.chapterNumber
                    )
                },
                customSources = customSources,
                preferences = BackupPreferences(
                    themeMode = settings.themeMode.name,
                    libraryColumns = settings.libraryColumns,
                    libraryViewMode = settings.libraryViewMode.name,
                    preferredLanguage = settings.preferredLanguage,
                    updateIntervalHours = settings.updateIntervalHours,
                    updateWifiOnly = settings.updateWifiOnly,
                    notificationsEnabled = settings.notificationsEnabled,
                    maxConcurrentDownloads = settings.maxConcurrentDownloads,
                    downloadWifiOnly = settings.downloadWifiOnly,
                    preloadPageCount = settings.preloadPageCount,
                    readerMode = settings.readerMode.name,
                    readingDirection = settings.readingDirection.name,
                    autoSplitDoublePages = settings.autoSplitDoublePages,
                    autoCropBorders = settings.autoCropBorders,
                    readerColorFilter = settings.readerColorFilter.name,
                    orientationLock = settings.orientationLock.name,
                    keepScreenOn = settings.keepScreenOn,
                    volumeKeysNavigate = settings.volumeKeysNavigate,
                    remoteSourcesRepoUrl = "",
                    globalUserAgent = settings.globalUserAgent,
                    readerBrightness = settings.readerBrightness,
                    tapZonesEnabled = settings.tapZonesEnabled,
                    adBlockEnabled = settings.adBlockEnabled,
                    dnsProvider = settings.dnsProvider.name,
                    customDohUrl = settings.customDohUrl,
                    webViewBlockPopups = settings.webViewBlockPopups,
                    adBlockWhitelist = settings.adBlockWhitelist.sorted(),
                    adBlockBlacklist = settings.adBlockBlacklist.sorted(),
                    updateManifestUrl = AppConstants.DEFAULT_UPDATE_MANIFEST_URL,
                    autoCheckUpdatesOnStart = settings.autoCheckUpdatesOnStart,
                    allowAdultContent = settings.allowAdultContent,
                    discreetAdultMode = settings.discreetAdultMode
                )
            )

            val serialized = json.encodeToString(payload)
            context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { writer ->
                writer.write(serialized)
            } ?: throw IllegalStateException("Não foi possível gravar o arquivo de backup.")

            BackupExportSummary(
                mangasCount = payload.library.size,
                chaptersCount = payload.chapters.size,
                bookmarksCount = payload.bookmarks.size,
                sourcesCount = payload.customSources.size
            )
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun importBackupFromUri(uri: Uri): Result<BackupImportSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val rawText = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                val sb = StringBuilder()
                val buf = CharArray(8192)
                var read: Int
                while (reader.read(buf).also { read = it } != -1) {
                    if (sb.length + read > MAX_BACKUP_CHARS) {
                        throw IllegalArgumentException("Arquivo de backup excede o tamanho máximo suportado.")
                    }
                    sb.append(buf, 0, read)
                }
                sb.toString()
            } ?: throw IllegalStateException("Não foi possível ler o arquivo selecionado.")

            val payload = json.decodeFromString<ZorakBackupPayload>(rawText.trim())
            require(payload.schemaVersion >= 1) { "Versão de backup inválida." }

            // 1. Restore custom JSON sources
            var restoredSources = 0
            payload.customSources.forEach { def ->
                val validUrl = runCatching {
                    com.example.data.network.NetworkClient.validateExternalHttpUrl(def.baseUrl)
                    true
                }.getOrDefault(false)
                if (def.id.isNotBlank() && def.name.isNotBlank() && validUrl) {
                    val encoded = json.encodeToString(def)
                    if (sourceRegistry.saveJsonSource(encoded).isSuccess) {
                        restoredSources++
                    }
                }
            }

            // 2. Restore library mangas (preserving existing local download counters)
            payload.library.forEach { bm ->
                val existing = db.mangaDao().getManga(bm.id)
                db.mangaDao().upsertManga(
                    MangaEntity(
                        id = bm.id,
                        sourceId = bm.sourceId,
                        url = bm.url,
                        title = bm.title,
                        coverUrl = bm.coverUrl,
                        author = bm.author,
                        artist = bm.artist,
                        description = bm.description,
                        status = bm.status,
                        genres = bm.genres,
                        inLibrary = true,
                        isLocal = false,
                        addedAt = bm.addedAt.takeIf { it > 0L } ?: System.currentTimeMillis(),
                        lastUpdatedAt = maxOf(bm.lastUpdatedAt, existing?.lastUpdatedAt ?: 0L),
                        lastReadAt = maxOf(bm.lastReadAt, existing?.lastReadAt ?: 0L),
                        lastReadChapterId = bm.lastReadChapterId ?: existing?.lastReadChapterId,
                        lastReadChapterTitle = bm.lastReadChapterTitle ?: existing?.lastReadChapterTitle,
                        lastReadPage = bm.lastReadPage,
                        isAdult = bm.isAdult || (existing?.isAdult == true) ||
                            com.example.util.AdultContentFilter.isAdultGenresString(bm.genres),
                        readingStatus = com.example.data.local.ReadingStatus.fromStorage(bm.readingStatus).name
                    )
                )
            }

            // 3. Restore chapter progress
            val mergedChapters = payload.chapters.map { bc ->
                val existing = db.chapterDao().getChapter(bc.id)
                ChapterEntity(
                    id = bc.id,
                    mangaId = bc.mangaId,
                    sourceId = bc.sourceId,
                    url = bc.url,
                    title = bc.title,
                    chapterNumber = bc.chapterNumber,
                    scanlator = bc.scanlator,
                    language = bc.language,
                    uploadedAt = bc.uploadedAt,
                    discoveredAt = existing?.discoveredAt ?: System.currentTimeMillis(),
                    isNew = false,
                    isRead = bc.isRead || (existing?.isRead == true),
                    lastPageRead = maxOf(bc.lastPageRead, existing?.lastPageRead ?: 0),
                    totalPages = maxOf(bc.totalPages, existing?.totalPages ?: 0),
                    isDownloaded = existing?.isDownloaded ?: false,
                    localPath = existing?.localPath
                )
            }
            if (mergedChapters.isNotEmpty()) {
                db.chapterDao().upsertChapters(mergedChapters)
            }

            // Recalculate counters per manga
            payload.library.forEach { repository.recalculateMangaCounters(it.id) }

            // 4. Restore bookmarks (avoid duplicates)
            var restoredBookmarks = 0
            payload.bookmarks.forEach { b ->
                val dup = db.bookmarkDao().findBookmark(b.chapterId, b.pageIndex)
                if (dup == null) {
                    db.bookmarkDao().insertBookmark(
                        BookmarkEntity(
                            mangaId = b.mangaId,
                            mangaTitle = b.mangaTitle,
                            mangaCoverUrl = b.mangaCoverUrl,
                            chapterId = b.chapterId,
                            chapterTitle = b.chapterTitle,
                            pageIndex = b.pageIndex,
                            totalPages = b.totalPages,
                            note = b.note,
                            createdAt = b.createdAt.takeIf { it > 0L } ?: System.currentTimeMillis()
                        )
                    )
                    restoredBookmarks++
                }
            }

            // 5. Restore reading history
            payload.history.forEach { h ->
                db.readingHistoryDao().upsert(
                    ReadingHistoryEntity(
                        mangaId = h.mangaId,
                        sourceId = h.sourceId,
                        mangaUrl = h.mangaUrl,
                        mangaTitle = h.mangaTitle,
                        mangaCoverUrl = h.mangaCoverUrl,
                        chapterId = h.chapterId,
                        chapterUrl = h.chapterUrl,
                        chapterTitle = h.chapterTitle,
                        chapterNumber = h.chapterNumber,
                        lastPageIndex = h.pageIndex,
                        totalPages = h.totalPages,
                        lastReadAt = h.readAt
                    )
                )
            }

            // 6. Restore preferences
            val prefRestored = payload.preferences != null
            payload.preferences?.let { bp ->
                preferences.restoreFromBackup(
                    UserSettings(
                        themeMode = runCatching { AppThemeMode.valueOf(bp.themeMode) }.getOrDefault(AppThemeMode.DARK_ESPRESSO),
                        libraryColumns = bp.libraryColumns.coerceIn(2, 4),
                        libraryViewMode = runCatching { LibraryViewMode.valueOf(bp.libraryViewMode) }.getOrDefault(LibraryViewMode.GRID),
                        preferredLanguage = bp.preferredLanguage,
                        updateIntervalHours = bp.updateIntervalHours,
                        updateWifiOnly = bp.updateWifiOnly,
                        notificationsEnabled = bp.notificationsEnabled,
                        maxConcurrentDownloads = bp.maxConcurrentDownloads.coerceIn(1, 5),
                        downloadWifiOnly = bp.downloadWifiOnly,
                        preloadPageCount = bp.preloadPageCount.coerceIn(0, 5),
                        readerMode = runCatching { ReaderMode.valueOf(bp.readerMode) }.getOrDefault(ReaderMode.PAGED_HORIZONTAL),
                        readingDirection = runCatching { ReadingDirection.valueOf(bp.readingDirection) }.getOrDefault(ReadingDirection.RTL),
                        autoSplitDoublePages = bp.autoSplitDoublePages,
                        autoCropBorders = bp.autoCropBorders,
                        readerColorFilter = runCatching { ReaderColorFilter.valueOf(bp.readerColorFilter) }.getOrDefault(ReaderColorFilter.NORMAL),
                        orientationLock = runCatching { OrientationLock.valueOf(bp.orientationLock) }.getOrDefault(OrientationLock.AUTO),
                        keepScreenOn = bp.keepScreenOn,
                        volumeKeysNavigate = bp.volumeKeysNavigate,
                        remoteSourcesRepoUrl = "",
                        globalUserAgent = bp.globalUserAgent.ifBlank { UserSettings.DEFAULT_USER_AGENT },
                        readerBrightness = bp.readerBrightness,
                        tapZonesEnabled = bp.tapZonesEnabled,
                        adBlockEnabled = bp.adBlockEnabled,
                        dnsProvider = runCatching { DnsProvider.valueOf(bp.dnsProvider) }.getOrDefault(DnsProvider.ADGUARD_DEFAULT),
                        customDohUrl = bp.customDohUrl,
                        webViewBlockPopups = bp.webViewBlockPopups,
                        adBlockWhitelist = bp.adBlockWhitelist.toSet(),
                        adBlockBlacklist = bp.adBlockBlacklist.toSet(),
                        updateManifestUrl = AppConstants.DEFAULT_UPDATE_MANIFEST_URL,
                        autoCheckUpdatesOnStart = bp.autoCheckUpdatesOnStart,
                        allowAdultContent = bp.allowAdultContent,
                        discreetAdultMode = bp.discreetAdultMode
                    )
                )
            }

            BackupImportSummary(
                schemaVersion = payload.schemaVersion,
                mangasRestored = payload.library.size,
                chaptersRestored = mergedChapters.size,
                bookmarksRestored = restoredBookmarks,
                historyRestored = payload.history.size,
                sourcesRestored = restoredSources,
                preferencesRestored = prefRestored
            )
        }.onFailure { if (it is CancellationException) throw it }
    }

    companion object {
        private const val MAX_BACKUP_CHARS = 15 * 1024 * 1024 // 15 MB guard
    }
}
