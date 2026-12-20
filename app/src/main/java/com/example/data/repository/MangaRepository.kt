package com.example.data.repository

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.example.data.local.AppPreferences
import com.example.data.local.BookmarkEntity
import com.example.data.local.ChapterEntity
import com.example.data.local.ChapterUpdateItem
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.MangaEntity
import com.example.data.local.MangaReadProgress
import com.example.data.local.MangaUpdateGroupItem
import com.example.data.local.ReadingHistoryEntity
import com.example.data.local.ReadingStatus
import com.example.data.local.ReadingStatusRules
import com.example.data.local.readingStatusEnum
import com.example.data.local.TomoBirdDatabase
import com.example.data.network.NetworkClient
import com.example.data.sources.SearchFilters
import com.example.data.sources.SourceManga
import com.example.data.sources.SourcePage
import com.example.data.sources.SourceRemovedException
import com.example.data.sources.SourcePageResult
import com.example.data.sources.SourceRegistry
import com.example.util.AdultContentFilter
import com.example.worker.ChapterDownloadWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.coroutineContext

data class UpdateCheckSummary(
    val checkedMangas: Int,
    val newChaptersCount: Int,
    val updatedMangaTitles: List<String>,
    val updatedMangaCounts: Map<String, Int> = emptyMap(),
    val failedCount: Int = 0,
    val containsAdultUpdates: Boolean = false
)

data class CleanUpReadResult(
    val chaptersRemoved: Int,
    val bytesFreed: Long
)

data class ChapterReadSnapshot(
    val chapterId: String,
    val isRead: Boolean,
    val isNew: Boolean
)

data class GlobalSearchSection(
    val sourceId: String,
    val sourceName: String,
    val items: List<SourceManga>,
    val sourceHeaders: Map<String, String> = emptyMap(),
    val error: String? = null,
    val requiresWebViewUrl: String? = null
)

class MangaRepository(
    private val context: Context,
    private val db: TomoBirdDatabase,
    private val sourceRegistry: SourceRegistry,
    private val storageManager: StorageManager,
    private val preferences: AppPreferences? = null
) {
    private val allowAdultFlow: Flow<Boolean> =
        preferences?.settingsFlow?.map { it.allowAdultContent }?.distinctUntilChanged()
            ?: flowOf(false)

    val adultMangaIdsFlow: Flow<Set<String>> = db.mangaDao().observeAdultMangaIds()
        .map { it.toSet() }

    val libraryFlow: Flow<List<MangaEntity>> = combine(
        db.mangaDao().observeLibrary(),
        allowAdultFlow
    ) { list, allowAdult ->
        if (allowAdult) list else list.filter { !it.isAdult }
    }
    val readProgressFlow: Flow<Map<String, MangaReadProgress>> = db.chapterDao().observeReadProgressByManga()
        .map { list -> list.associateBy { it.mangaId } }
    val newChapterCountsFlow: Flow<Map<String, Int>> = db.chapterDao().observeNewChapterCounts()
        .map { list -> list.associate { it.mangaId to it.newCount } }
    val groupedUpdatesFlow: Flow<List<MangaUpdateGroupItem>> = combine(
        db.chapterDao().observeGroupedLibraryUpdates(),
        allowAdultFlow
    ) { list, allowAdult ->
        if (allowAdult) list else list.filter { !it.isAdult }
    }
    val updatesFlow: Flow<List<ChapterUpdateItem>> = combine(
        db.chapterDao().observeLibraryUpdates(),
        allowAdultFlow
    ) { list, allowAdult ->
        if (allowAdult) list else list.filter { !it.isAdult }
    }
    val historyFlow: Flow<List<ReadingHistoryEntity>> = combine(
        db.readingHistoryDao().observeHistory(),
        adultMangaIdsFlow,
        allowAdultFlow
    ) { list, adultIds, allowAdult ->
        if (allowAdult) list else list.filter { it.mangaId !in adultIds }
    }
    val latestReadFlow: Flow<ReadingHistoryEntity?> = historyFlow.map { it.firstOrNull() }
    val bookmarksFlow: Flow<List<BookmarkEntity>> = combine(
        db.bookmarkDao().observeAllBookmarks(),
        adultMangaIdsFlow,
        allowAdultFlow
    ) { list, adultIds, allowAdult ->
        if (allowAdult) list else list.filter { it.mangaId !in adultIds }
    }
    val downloadsFlow: Flow<List<DownloadTaskEntity>> = db.downloadDao().observeAllTasks()

    fun observeManga(mangaId: String): Flow<MangaEntity?> = db.mangaDao().observeManga(mangaId)
    fun observeChapters(mangaId: String): Flow<List<ChapterEntity>> = db.chapterDao().observeChapters(mangaId)
    fun observeReadProgress(mangaId: String): Flow<MangaReadProgress?> = db.chapterDao().observeReadProgressForManga(mangaId)

    suspend fun getManga(mangaId: String): MangaEntity? = withContext(Dispatchers.IO) {
        db.mangaDao().getManga(mangaId)
    }

    suspend fun getChapter(chapterId: String): ChapterEntity? = withContext(Dispatchers.IO) {
        db.chapterDao().getChapter(chapterId)
    }

    suspend fun getChaptersList(mangaId: String): List<ChapterEntity> = withContext(Dispatchers.IO) {
        db.chapterDao().getChaptersForManga(mangaId)
    }

    private suspend fun isAdultAllowedNow(): Boolean =
        runCatching { preferences?.settingsFlow?.first()?.allowAdultContent }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull() ?: false

    suspend fun ensureMangaPreviewSaved(sourceManga: SourceManga): MangaEntity = withContext(Dispatchers.IO) {
        val existing = db.mangaDao().getManga(sourceManga.compositeId)
        if (existing != null) {
            if (sourceManga.isAdult && !existing.isAdult) {
                val updated = existing.copy(isAdult = true)
                db.mangaDao().upsertManga(updated)
                return@withContext updated
            }
            return@withContext existing
        }
        val entity = MangaEntity(
            id = sourceManga.compositeId,
            sourceId = sourceManga.sourceId,
            url = sourceManga.url,
            title = sourceManga.title,
            coverUrl = sourceManga.coverUrl,
            status = sourceManga.subtitle.ifBlank { "Desconhecido" },
            isAdult = sourceManga.isAdult
        )
        db.mangaDao().upsertManga(entity)
        entity
    }

    suspend fun fetchPopular(sourceId: String, page: Int): SourcePageResult = withContext(Dispatchers.IO) {
        val source = sourceRegistry.getSourceById(sourceId)
            ?: throw IllegalStateException("Fonte '$sourceId' não encontrada.")
        val allowAdult = isAdultAllowedNow()
        val result = source.getPopular(page)
        if (allowAdult) result else result.copy(items = result.items.filter { !it.isAdult })
    }

    suspend fun fetchLatest(sourceId: String, page: Int): SourcePageResult = withContext(Dispatchers.IO) {
        val source = sourceRegistry.getSourceById(sourceId)
            ?: throw IllegalStateException("Fonte '$sourceId' não encontrada.")
        val allowAdult = isAdultAllowedNow()
        val result = source.getLatest(page)
        if (allowAdult) result else result.copy(items = result.items.filter { !it.isAdult })
    }

    suspend fun searchInSource(
        sourceId: String,
        query: String,
        page: Int,
        filters: SearchFilters
    ): SourcePageResult = withContext(Dispatchers.IO) {
        val source = sourceRegistry.getSourceById(sourceId)
            ?: throw IllegalStateException("Fonte '$sourceId' não encontrada.")
        val allowAdult = isAdultAllowedNow()
        val result = source.search(query, page, filters)
        if (allowAdult) result else result.copy(items = result.items.filter { !it.isAdult })
    }

    suspend fun globalSearch(query: String, filters: SearchFilters): List<GlobalSearchSection> =
        withContext(Dispatchers.IO) {
            val active = sourceRegistry.getActiveSources()
            val allowAdult = isAdultAllowedNow()
            coroutineScope {
                active.map { reg ->
                    async {
                        try {
                            val result = reg.source.search(query, 1, filters)
                            val filteredItems = if (allowAdult) result.items else result.items.filter { !it.isAdult }
                            GlobalSearchSection(
                                sourceId = reg.config.id,
                                sourceName = reg.config.name,
                                items = filteredItems,
                                sourceHeaders = reg.source.headers
                            )
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            val webUrl = (e as? com.example.data.network.HttpStatusException)
                                ?.takeIf { it.requiresWebViewBypass }
                                ?.requestUrl
                                ?: reg.source.baseUrl.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                            GlobalSearchSection(
                                sourceId = reg.config.id,
                                sourceName = reg.config.name,
                                items = emptyList(),
                                sourceHeaders = reg.source.headers,
                                error = e.message ?: "Erro ao buscar em ${reg.config.name}",
                                requiresWebViewUrl = webUrl
                            )
                        }
                    }
                }.awaitAll()
            }
        }

    suspend fun syncMangaDetailsAndChapters(mangaId: String): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val current = db.mangaDao().getManga(mangaId)
                ?: return@withContext Result.failure(IllegalArgumentException("Mangá não encontrado."))
            if (current.isLocal) {
                recalculateMangaCounters(mangaId)
                return@withContext Result.success(0)
            }
            val source = sourceRegistry.getSourceById(current.sourceId)
                ?: return@withContext Result.failure(SourceRemovedException(current.sourceId))

            val details = source.getMangaDetails(current.url)
            val fetchedChapters = source.getChapters(current.url)
            val existingChapters = db.chapterDao().getChaptersForManga(mangaId).associateBy { it.id }
            val hadPreviousChapters = existingChapters.isNotEmpty()
            val shouldTrackNewChapters = current.inLibrary &&
                ReadingStatusRules.shouldCheckForUpdates(current.readingStatusEnum)
            val now = System.currentTimeMillis()
            var newlyDiscovered = 0

            val mergedChapters = fetchedChapters.map { srcChap ->
                val cid = srcChap.compositeId
                val prev = existingChapters[cid]
                if (prev != null) {
                    prev.copy(
                        title = srcChap.title,
                        chapterNumber = srcChap.chapterNumber,
                        scanlator = srcChap.scanlator,
                        language = srcChap.language,
                        uploadedAt = if (srcChap.uploadedAt > 0L) srcChap.uploadedAt else prev.uploadedAt
                    )
                } else {
                    val markNew = hadPreviousChapters && shouldTrackNewChapters
                    if (markNew) newlyDiscovered++
                    ChapterEntity(
                        id = cid,
                        mangaId = mangaId,
                        sourceId = current.sourceId,
                        url = srcChap.url,
                        title = srcChap.title,
                        chapterNumber = srcChap.chapterNumber,
                        scanlator = srcChap.scanlator,
                        language = srcChap.language,
                        uploadedAt = if (srcChap.uploadedAt > 0L) srcChap.uploadedAt else now,
                        discoveredAt = now,
                        isNew = markNew
                    )
                }
            }

            if (mergedChapters.isNotEmpty()) {
                db.chapterDao().upsertChapters(mergedChapters)
            }

            val resolvedLastUpdatedAt = if (newlyDiscovered > 0 || current.lastUpdatedAt == 0L) {
                now
            } else {
                current.lastUpdatedAt
            }

            val detectedAdult = current.isAdult ||
                details.isAdult ||
                AdultContentFilter.isAdultTags(details.genres)

            val resolvedNewCount = if (newlyDiscovered > 0) {
                current.newChaptersCount + newlyDiscovered
            } else {
                current.newChaptersCount
            }
            val resolvedLastNewChapterAt = if (newlyDiscovered > 0) {
                now
            } else {
                current.lastNewChapterAt
            }

            val updatedManga = current.copy(
                title = details.title.ifBlank { current.title },
                coverUrl = details.coverUrl.ifBlank { current.coverUrl },
                author = details.author.ifBlank { current.author },
                artist = details.artist.ifBlank { current.artist },
                description = details.description.ifBlank { current.description },
                status = details.status.ifBlank { current.status },
                genres = if (details.genres.isNotEmpty()) details.genres.joinToString(", ") else current.genres,
                lastUpdatedAt = resolvedLastUpdatedAt,
                isAdult = detectedAdult,
                newChaptersCount = resolvedNewCount,
                lastNewChapterAt = resolvedLastNewChapterAt
            )
            db.mangaDao().upsertManga(updatedManga)
            recalculateMangaCounters(
                mangaId = mangaId,
                updatedAt = resolvedLastUpdatedAt,
                newChaptersAddedAt = if (newlyDiscovered > 0) now else null
            )
            Result.success(newlyDiscovered)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun checkAllLibraryUpdates(allowAdultContent: Boolean? = null): UpdateCheckSummary =
        withContext(Dispatchers.IO) {
            val effectiveAllowAdult = allowAdultContent ?: isAdultAllowedNow()
            val library = db.mangaDao().getLibraryList()
                .filter { !it.isLocal && ReadingStatusRules.shouldCheckForUpdates(it.readingStatusEnum) && (effectiveAllowAdult || !it.isAdult) }
                // Obras de fontes removidas (ex.: MangaFire) são ignoradas silenciosamente.
                .filter { sourceRegistry.getSourceById(it.sourceId) != null }
            var totalNew = 0
            var failedCount = 0
            var containsAdultUpdates = false
            val updatedTitles = mutableListOf<String>()
            val updatedCounts = LinkedHashMap<String, Int>()
            library.forEach { manga ->
                coroutineContext.ensureActive()
                val result = syncMangaDetailsAndChapters(manga.id)
                if (result.isFailure) {
                    failedCount++
                } else {
                    val count = result.getOrDefault(0)
                    if (count > 0) {
                        val refreshedManga = db.mangaDao().getManga(manga.id)
                        val isAdultManga = refreshedManga?.isAdult ?: manga.isAdult
                        if (!effectiveAllowAdult && isAdultManga) {
                            return@forEach
                        }
                        if (isAdultManga) {
                            containsAdultUpdates = true
                        }
                        totalNew += count
                        updatedTitles.add(manga.title)
                        updatedCounts[manga.title] = (updatedCounts[manga.title] ?: 0) + count
                    }
                }
            }
            UpdateCheckSummary(
                checkedMangas = library.size,
                newChaptersCount = totalNew,
                updatedMangaTitles = updatedTitles,
                updatedMangaCounts = updatedCounts,
                failedCount = failedCount,
                containsAdultUpdates = containsAdultUpdates
            )
        }

    suspend fun toggleLibrary(mangaId: String): Boolean = withContext(Dispatchers.IO) {
        val manga = db.mangaDao().getManga(mangaId) ?: return@withContext false
        val newState = !manga.inLibrary
        if (newState) {
            db.mangaDao().addToLibraryWithStatus(
                mangaId = mangaId,
                addedAt = System.currentTimeMillis(),
                status = ReadingStatusRules.initialStatusForNewLibraryEntry(null).name
            )
        } else {
            db.withTransaction {
                db.mangaDao().setInLibrary(mangaId = mangaId, inLibrary = false, addedAt = 0L)
                db.chapterDao().clearNewFlagForManga(mangaId)
                db.mangaDao().clearNewChapters(mangaId)
            }
        }
        newState
    }

    /**
     * Define o status de leitura por ação explícita do usuário. Se a obra ainda não estiver
     * na biblioteca, ela é salva automaticamente com o status escolhido.
     */
    suspend fun setReadingStatus(mangaId: String, status: ReadingStatus): Boolean = withContext(Dispatchers.IO) {
        val manga = db.mangaDao().getManga(mangaId) ?: return@withContext false
        db.withTransaction {
            if (manga.inLibrary) {
                db.mangaDao().setReadingStatus(mangaId, status.name)
            } else {
                db.mangaDao().addToLibraryWithStatus(
                    mangaId = mangaId,
                    addedAt = System.currentTimeMillis(),
                    status = status.name
                )
            }
            if (!ReadingStatusRules.shouldCheckForUpdates(status)) {
                db.chapterDao().clearNewFlagForManga(mangaId)
                db.mangaDao().clearNewChapters(mangaId)
            }
        }
        true
    }

    suspend fun migrateMangaSource(
        oldMangaId: String,
        targetCandidate: SourceManga
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val newMangaId = targetCandidate.compositeId
            if (newMangaId == oldMangaId) {
                return@withContext Result.failure(IllegalArgumentException("A obra já pertence a esta fonte."))
            }

            val oldManga = db.mangaDao().getManga(oldMangaId)
                ?: return@withContext Result.failure(IllegalArgumentException("Obra original não encontrada."))
            val oldChapters = db.chapterDao().getChaptersForManga(oldMangaId)
            val oldChaptersById = oldChapters.associateBy { it.id }
            val chapterProgressComparator = compareBy<ChapterEntity> { it.isRead }
                .thenBy { it.lastPageRead }
                .thenBy { it.id }
            val oldChaptersByNumber = oldChapters
                .filter { it.chapterNumber >= 0f }
                .groupBy { it.chapterNumber }
                .mapValues { (_, list) ->
                    list.maxWithOrNull(chapterProgressComparator) ?: list.first()
                }
            val oldChaptersByNormTitle = oldChapters
                .groupBy { normalizeTitleKey(it.title) }
                .mapValues { (_, list) ->
                    list.maxWithOrNull(chapterProgressComparator) ?: list.first()
                }

            val readNumbers = oldChapters
                .filter { it.isRead && it.chapterNumber >= 0f }
                .map { it.chapterNumber }
                .toSet()
            val maxReadNumber = readNumbers.maxOrNull() ?: -1f
            val oldLastReadChapter = oldManga.lastReadChapterId?.let { oldChaptersById[it] }

            val targetSource = sourceRegistry.getSourceById(targetCandidate.sourceId)
                ?: return@withContext Result.failure(IllegalStateException("Fonte destino indisponível."))
            val details = targetSource.getMangaDetails(targetCandidate.url)
            val targetChapters = targetSource.getChapters(targetCandidate.url)
            val now = System.currentTimeMillis()

            val newManga = MangaEntity(
                id = newMangaId,
                sourceId = targetCandidate.sourceId,
                url = targetCandidate.url,
                title = details.title.ifBlank { targetCandidate.title },
                coverUrl = details.coverUrl.ifBlank { targetCandidate.coverUrl },
                author = details.author.ifBlank { oldManga.author },
                artist = details.artist.ifBlank { oldManga.artist },
                description = details.description.ifBlank { oldManga.description },
                status = details.status.ifBlank { oldManga.status },
                genres = if (details.genres.isNotEmpty()) details.genres.joinToString(", ") else oldManga.genres,
                inLibrary = true,
                isLocal = false,
                addedAt = if (oldManga.addedAt > 0L) oldManga.addedAt else now,
                lastUpdatedAt = now,
                lastReadAt = oldManga.lastReadAt,
                lastReadChapterTitle = oldManga.lastReadChapterTitle,
                lastReadPage = oldManga.lastReadPage,
                readingStatus = oldManga.readingStatus,
                isAdult = oldManga.isAdult || details.isAdult || AdultContentFilter.isAdultTags(details.genres)
            )

            val existingTargetChapters = db.chapterDao().getChaptersForManga(newMangaId).associateBy { it.id }

            val mappedChapters = targetChapters.map { ch ->
                val matchedOld = (if (ch.chapterNumber >= 0f) oldChaptersByNumber[ch.chapterNumber] else null)
                    ?: oldChaptersByNormTitle[normalizeTitleKey(ch.title)]
                val existingTarget = existingTargetChapters[ch.compositeId]
                val wasRead = (matchedOld?.isRead == true) ||
                    (existingTarget?.isRead == true) ||
                    (ch.chapterNumber in readNumbers) ||
                    (maxReadNumber >= 0f && ch.chapterNumber >= 0f && ch.chapterNumber <= maxReadNumber)
                val preservedPage = maxOf(matchedOld?.lastPageRead ?: 0, existingTarget?.lastPageRead ?: 0)
                val preservedTotal = maxOf(matchedOld?.totalPages ?: 0, existingTarget?.totalPages ?: 0)

                ChapterEntity(
                    id = ch.compositeId,
                    mangaId = newMangaId,
                    sourceId = targetCandidate.sourceId,
                    url = ch.url,
                    title = ch.title,
                    chapterNumber = ch.chapterNumber,
                    scanlator = ch.scanlator,
                    language = ch.language,
                    uploadedAt = if (ch.uploadedAt > 0L) ch.uploadedAt else now,
                    discoveredAt = existingTarget?.discoveredAt ?: now,
                    isNew = false,
                    isRead = wasRead,
                    lastPageRead = preservedPage,
                    totalPages = preservedTotal,
                    isDownloaded = existingTarget?.isDownloaded ?: false,
                    localPath = existingTarget?.localPath
                )
            }

            db.mangaDao().upsertManga(newManga)
            if (mappedChapters.isNotEmpty()) {
                db.chapterDao().upsertChapters(mappedChapters)
            }

            // Preserve last read chapter pointer & history (prefer exact lastReadChapter match, even if partially read)
            val matchedLastChapter = findBestMatchingChapter(
                sourceChapter = oldLastReadChapter,
                fallbackNumber = maxReadNumber,
                fallbackTitle = oldManga.lastReadChapterTitle,
                candidates = mappedChapters
            ) ?: mappedChapters.lastOrNull()

            if (matchedLastChapter != null && oldManga.lastReadAt > 0L) {
                val resolvedLastPage = oldManga.lastReadPage.coerceAtLeast(matchedLastChapter.lastPageRead)
                db.mangaDao().updateLastRead(
                    mangaId = newMangaId,
                    readAt = oldManga.lastReadAt,
                    chapterId = matchedLastChapter.id,
                    chapterTitle = matchedLastChapter.title,
                    page = resolvedLastPage
                )
                db.readingHistoryDao().upsert(
                    ReadingHistoryEntity(
                        mangaId = newMangaId,
                        sourceId = newManga.sourceId,
                        mangaUrl = newManga.url,
                        mangaTitle = newManga.title,
                        mangaCoverUrl = newManga.coverUrl,
                        chapterId = matchedLastChapter.id,
                        chapterUrl = matchedLastChapter.url,
                        chapterTitle = matchedLastChapter.title,
                        chapterNumber = matchedLastChapter.chapterNumber,
                        lastPageIndex = resolvedLastPage,
                        totalPages = matchedLastChapter.totalPages,
                        lastReadAt = oldManga.lastReadAt
                    )
                )
            }

            // Migrate bookmarks remapping BOTH mangaId AND chapterId/chapterTitle
            val oldBookmarks = db.bookmarkDao().getBookmarksForManga(oldMangaId)
            if (oldBookmarks.isNotEmpty()) {
                val migratedBookmarks = oldBookmarks.map { bm ->
                    val oldBmChapter = oldChaptersById[bm.chapterId]
                    val targetBmChapter = findBestMatchingChapter(
                        sourceChapter = oldBmChapter,
                        fallbackNumber = oldBmChapter?.chapterNumber ?: -1f,
                        fallbackTitle = bm.chapterTitle,
                        candidates = mappedChapters
                    )
                    bm.copy(
                        mangaId = newMangaId,
                        mangaTitle = newManga.title,
                        mangaCoverUrl = newManga.coverUrl,
                        chapterId = targetBmChapter?.id ?: bm.chapterId,
                        chapterTitle = targetBmChapter?.title ?: bm.chapterTitle
                    )
                }
                db.bookmarkDao().updateBookmarks(migratedBookmarks)
            }

            db.readingHistoryDao().deleteByMangaId(oldMangaId)
            db.mangaDao().setInLibrary(oldMangaId, false, 0L)
            db.chapterDao().clearNewFlagForManga(oldMangaId)
            db.mangaDao().clearNewChapters(oldMangaId)
            recalculateMangaCounters(newMangaId, updatedAt = now)
            Result.success(newMangaId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun findBestMatchingChapter(
        sourceChapter: ChapterEntity?,
        fallbackNumber: Float,
        fallbackTitle: String?,
        candidates: List<ChapterEntity>
    ): ChapterEntity? {
        if (candidates.isEmpty()) return null
        if (sourceChapter != null && sourceChapter.chapterNumber >= 0f) {
            candidates.firstOrNull { it.chapterNumber == sourceChapter.chapterNumber }?.let { return it }
        }
        val titleKey = normalizeTitleKey(sourceChapter?.title ?: fallbackTitle.orEmpty())
        if (titleKey.isNotBlank()) {
            candidates.firstOrNull { normalizeTitleKey(it.title) == titleKey }?.let { return it }
        }
        if (fallbackNumber >= 0f) {
            candidates.firstOrNull { it.chapterNumber == fallbackNumber }?.let { return it }
            // Closest chapter <= fallbackNumber
            candidates.filter { it.chapterNumber in 0f..fallbackNumber }
                .maxByOrNull { it.chapterNumber }
                ?.let { return it }
        }
        return null
    }

    private fun normalizeTitleKey(raw: String): String =
        raw.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ").trim()

    suspend fun loadChapterPages(chapterId: String): Result<List<SourcePage>> = withContext(Dispatchers.IO) {
        try {
            val chapter = db.chapterDao().getChapter(chapterId)
                ?: return@withContext Result.failure(IllegalArgumentException("Capítulo não encontrado."))

            // Offline-first check: downloaded or local imported chapter
            if (chapter.isDownloaded || chapter.sourceId == SourceRegistry.LOCAL_SOURCE_ID) {
                val localFiles = storageManager.getLocalPagesForDir(chapter.localPath)
                if (localFiles.isNotEmpty()) {
                    return@withContext Result.success(
                        localFiles.mapIndexed { idx, file ->
                            SourcePage(
                                index = idx,
                                imageUrl = file.absolutePath,
                                isLocalFile = true
                            )
                        }
                    )
                }
            }

            val source = sourceRegistry.getSourceById(chapter.sourceId)
                ?: return@withContext Result.failure(SourceRemovedException(chapter.sourceId))
            val defaultHeaders = source.headers
            val refererFallback = chapter.url.takeIf {
                it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
            } ?: "${source.baseUrl.trimEnd('/')}/"
            val userAgent = sourceRegistry.effectiveUserAgent()
            val pages = source.getPageUrls(chapter.url).map { page ->
                if (page.isLocalFile) {
                    page
                } else {
                    val merged = NetworkClient.buildImageHeaders(
                        baseHeaders = defaultHeaders + page.headers,
                        refererFallback = refererFallback,
                        userAgent = userAgent,
                        includeAdBlockBypass = false
                    )
                    page.copy(headers = merged)
                }
            }
            if (pages.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("Nenhuma página encontrada neste capítulo."))
            }
            // Garante que hosts de páginas e CDNs legítimas deste capítulo nunca sejam bloqueados pelo AdBlock
            val pageUrls = pages.filterNot { it.isLocalFile }.flatMap { page ->
                buildList {
                    add(page.imageUrl)
                    addAll(page.fallbackImageUrls)
                }
            }
            if (pageUrls.isNotEmpty()) {
                sourceRegistry.adBlockEngine.registerProtectedHosts(pageUrls)
            }
            Result.success(pages)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun saveReadingProgress(
        mangaId: String,
        chapterId: String,
        pageIndex: Int,
        totalPages: Int,
        markRead: Boolean
    ) = withContext(Dispatchers.IO) {
        val manga = db.mangaDao().getManga(mangaId) ?: return@withContext
        val chapter = db.chapterDao().getChapter(chapterId) ?: return@withContext
        val now = System.currentTimeMillis()
        val isCompleted = markRead || (totalPages > 0 && pageIndex >= totalPages - 1)
        db.withTransaction {
            db.chapterDao().updateProgress(
                chapterId = chapterId,
                isRead = isCompleted || chapter.isRead,
                lastPage = pageIndex,
                totalPages = totalPages
            )
            if (isCompleted) {
                val chapters = db.chapterDao().getChaptersForManga(mangaId)
                if (isLatestChapter(chapter, chapters)) {
                    db.chapterDao().clearNewFlagForManga(mangaId)
                }
            }
            db.mangaDao().updateLastRead(
                mangaId = mangaId,
                readAt = now,
                chapterId = chapterId,
                chapterTitle = chapter.title,
                page = pageIndex
            )
            db.readingHistoryDao().upsert(
                ReadingHistoryEntity(
                    mangaId = mangaId,
                    sourceId = manga.sourceId,
                    mangaUrl = manga.url,
                    mangaTitle = manga.title,
                    mangaCoverUrl = manga.coverUrl,
                    chapterId = chapterId,
                    chapterUrl = chapter.url,
                    chapterTitle = chapter.title,
                    chapterNumber = chapter.chapterNumber,
                    lastPageIndex = pageIndex,
                    totalPages = totalPages,
                    lastReadAt = now
                )
            )
            recalculateMangaCountersInternal(mangaId)
        }
    }

    suspend fun clearNewChapters(mangaId: String) = withContext(Dispatchers.IO) {
        db.withTransaction {
            db.chapterDao().clearNewFlagForManga(mangaId)
            db.mangaDao().clearNewChapters(mangaId)
        }
    }

    suspend fun setChapterRead(mangaId: String, chapterId: String, isRead: Boolean) =
        withContext(Dispatchers.IO) {
            db.withTransaction {
                db.chapterDao().setChapterRead(chapterId, isRead)
                recalculateMangaCountersInternal(mangaId)
            }
        }

    suspend fun markChapterReadState(mangaId: String, chapterId: String, isRead: Boolean) =
        setChapterRead(mangaId, chapterId, isRead)

    suspend fun markAllChaptersRead(mangaId: String, isRead: Boolean): List<ChapterReadSnapshot> =
        withContext(Dispatchers.IO) {
            db.withTransaction {
                val previous = db.chapterDao().getChaptersForManga(mangaId).map { ch ->
                    ChapterReadSnapshot(
                        chapterId = ch.id,
                        isRead = ch.isRead,
                        isNew = ch.isNew
                    )
                }
                db.chapterDao().markAllChaptersRead(mangaId, isRead)
                recalculateMangaCountersInternal(mangaId)
                previous
            }
        }

    suspend fun restoreChaptersReadState(mangaId: String, snapshot: List<ChapterReadSnapshot>) =
        withContext(Dispatchers.IO) {
            if (snapshot.isEmpty()) return@withContext
            db.withTransaction {
                snapshot.forEach { entry ->
                    db.chapterDao().restoreChapterReadState(
                        chapterId = entry.chapterId,
                        isRead = entry.isRead,
                        isNew = entry.isNew
                    )
                }
                recalculateMangaCountersInternal(mangaId)
            }
        }

    suspend fun toggleBookmark(
        mangaId: String,
        chapterId: String,
        pageIndex: Int,
        totalPages: Int,
        note: String = ""
    ): Boolean = withContext(Dispatchers.IO) {
        val existing = db.bookmarkDao().findBookmark(chapterId, pageIndex)
        if (existing != null) {
            db.bookmarkDao().deleteBookmark(existing.id)
            false
        } else {
            val manga = db.mangaDao().getManga(mangaId) ?: return@withContext false
            val chapter = db.chapterDao().getChapter(chapterId) ?: return@withContext false
            db.bookmarkDao().insertBookmark(
                BookmarkEntity(
                    mangaId = mangaId,
                    mangaTitle = manga.title,
                    mangaCoverUrl = manga.coverUrl,
                    chapterId = chapterId,
                    chapterTitle = chapter.title,
                    pageIndex = pageIndex,
                    totalPages = totalPages,
                    note = note
                )
            )
            true
        }
    }

    suspend fun isPageBookmarked(chapterId: String, pageIndex: Int): Boolean = withContext(Dispatchers.IO) {
        db.bookmarkDao().findBookmark(chapterId, pageIndex) != null
    }

    suspend fun deleteBookmark(id: Long) = withContext(Dispatchers.IO) {
        db.bookmarkDao().deleteBookmark(id)
    }

    suspend fun deleteHistoryEntry(mangaId: String) = withContext(Dispatchers.IO) {
        db.readingHistoryDao().deleteByMangaId(mangaId)
    }

    suspend fun clearReadingHistory() = withContext(Dispatchers.IO) {
        db.readingHistoryDao().clearAll()
    }

    // --- Downloads ---

    private suspend fun isDownloadWifiOnly(): Boolean {
        return runCatching { preferences?.settingsFlow?.first()?.downloadWifiOnly }
            .getOrNull() ?: true
    }

    private suspend fun triggerDownloadWorker(replaceExisting: Boolean = false) {
        val wifiOnly = isDownloadWifiOnly()
        runCatching {
            ChapterDownloadWorker.enqueue(
                context = context,
                wifiOnly = wifiOnly,
                replaceExisting = replaceExisting
            )
        }
    }

    suspend fun enqueueChapterDownload(manga: MangaEntity, chapter: ChapterEntity) =
        withContext(Dispatchers.IO) {
            if (chapter.isDownloaded) return@withContext
            val existing = db.downloadDao().getTask(chapter.id)
            if (existing != null &&
                (existing.status == DownloadStatus.DOWNLOADING.name || existing.status == DownloadStatus.QUEUED.name)
            ) {
                triggerDownloadWorker()
                return@withContext
            }
            val task = DownloadTaskEntity(
                chapterId = chapter.id,
                mangaId = manga.id,
                sourceId = manga.sourceId,
                mangaTitle = manga.title,
                mangaCoverUrl = manga.coverUrl,
                chapterTitle = chapter.title,
                chapterUrl = chapter.url,
                status = DownloadStatus.QUEUED.name,
                progress = existing?.progress ?: 0,
                totalPages = existing?.totalPages ?: 0,
                priority = existing?.priority ?: 0
            )
            db.downloadDao().upsertTask(task)
            triggerDownloadWorker()
        }

    suspend fun enqueueChapterDownloadById(mangaId: String, chapterId: String) = withContext(Dispatchers.IO) {
        val manga = db.mangaDao().getManga(mangaId) ?: return@withContext
        val chapter = db.chapterDao().getChapter(chapterId) ?: return@withContext
        enqueueChapterDownload(manga, chapter)
    }

    suspend fun prioritizeDownload(chapterId: String) = withContext(Dispatchers.IO) {
        val maxPrio = db.downloadDao().getMaxPriority()
        db.downloadDao().prioritizeTask(chapterId, maxPrio + 1)
        triggerDownloadWorker()
    }

    suspend fun pauseDownload(chapterId: String) = withContext(Dispatchers.IO) {
        db.downloadDao().updateStatus(chapterId, DownloadStatus.PAUSED.name)
    }

    suspend fun resumeDownload(chapterId: String) = withContext(Dispatchers.IO) {
        db.downloadDao().updateStatus(chapterId, DownloadStatus.QUEUED.name, null)
        triggerDownloadWorker()
    }

    suspend fun removeDownloadTask(chapterId: String, deleteFiles: Boolean = false) =
        withContext(Dispatchers.IO) {
            val existingTask = db.downloadDao().getTask(chapterId)
            val chapter = db.chapterDao().getChapter(chapterId)
            db.downloadDao().deleteTask(chapterId)

            val wasCompleted = existingTask?.status == DownloadStatus.COMPLETED.name || (chapter?.isDownloaded == true)
            val shouldCleanupFiles = deleteFiles || !wasCompleted

            if (shouldCleanupFiles) {
                val pathToDelete = chapter?.localPath?.takeIf { it.isNotBlank() }
                    ?: existingTask?.let {
                        storageManager.findChapterDir(it.sourceId, it.mangaId, it.chapterId).absolutePath
                    }
                if (!pathToDelete.isNullOrBlank()) {
                    storageManager.deleteDirectorySafe(pathToDelete)
                }
                if (chapter != null && chapter.isDownloaded) {
                    db.chapterDao().updateDownloadState(chapterId, false, null)
                    recalculateMangaCounters(chapter.mangaId)
                }
            }
        }

    suspend fun pauseAllDownloads() = withContext(Dispatchers.IO) {
        db.downloadDao().pauseAllActive()
    }

    suspend fun resumeAllDownloads() = withContext(Dispatchers.IO) {
        db.downloadDao().resumeAllPaused()
        triggerDownloadWorker()
    }

    suspend fun clearCompletedDownloads() = withContext(Dispatchers.IO) {
        db.downloadDao().clearCompleted()
    }

    suspend fun deleteDownloadedChapter(mangaId: String, chapterId: String) = withContext(Dispatchers.IO) {
        val chapter = db.chapterDao().getChapter(chapterId) ?: return@withContext
        val pathToDelete = chapter.localPath?.takeIf { it.isNotBlank() }
            ?: storageManager.findChapterDir(chapter.sourceId, chapter.mangaId, chapter.id).absolutePath
        storageManager.deleteDirectorySafe(pathToDelete)
        db.chapterDao().updateDownloadState(chapterId, false, null)
        db.downloadDao().deleteTask(chapterId)
        recalculateMangaCounters(mangaId)
    }

    suspend fun calculateDetailedStorageStats(): StorageStats = withContext(Dispatchers.IO) {
        val readDownloadedPaths = db.chapterDao().getReadDownloadedChapters()
            .filter { it.sourceId != SourceRegistry.LOCAL_SOURCE_ID }
            .mapNotNull { it.localPath?.takeIf { path -> path.isNotBlank() } }
        storageManager.calculateStorageStats(readDownloadedPaths)
    }

    suspend fun cleanUpReadDownloadedChaptersDetailed(): CleanUpReadResult = withContext(Dispatchers.IO) {
        val readDownloaded = db.chapterDao().getReadDownloadedChapters()
        var deleted = 0
        var bytesFreed = 0L
        val affectedMangas = mutableSetOf<String>()
        readDownloaded.forEach { ch ->
            if (ch.sourceId != SourceRegistry.LOCAL_SOURCE_ID) {
                bytesFreed += storageManager.directorySizeBytes(ch.localPath)
                storageManager.deleteDirectorySafe(ch.localPath)
                db.chapterDao().updateDownloadState(ch.id, false, null)
                db.downloadDao().deleteTask(ch.id)
                affectedMangas.add(ch.mangaId)
                deleted++
            }
        }
        affectedMangas.forEach { recalculateMangaCounters(it) }
        CleanUpReadResult(chaptersRemoved = deleted, bytesFreed = bytesFreed)
    }

    suspend fun cleanUpReadDownloadedChapters(): Int =
        cleanUpReadDownloadedChaptersDetailed().chaptersRemoved

    // --- Local CBZ / ZIP / Folder Import ---

    suspend fun importLocalCbz(uri: Uri): Result<MangaEntity> = withContext(Dispatchers.IO) {
        storageManager.importCbzOrZip(uri).map { saveLocalImport(it) }
    }

    suspend fun importLocalFolder(treeUri: Uri): Result<MangaEntity> = withContext(Dispatchers.IO) {
        storageManager.importImageFolder(treeUri).map { saveLocalImport(it) }
    }

    private suspend fun saveLocalImport(import: LocalImportResult): MangaEntity {
        val now = System.currentTimeMillis()
        val manga = MangaEntity(
            id = import.mangaId,
            sourceId = SourceRegistry.LOCAL_SOURCE_ID,
            url = import.mangaId,
            title = import.title,
            coverUrl = import.coverPath,
            author = "Arquivo Local",
            description = "Mangá importado localmente para leitura 100% offline.",
            status = "Local",
            inLibrary = true,
            isLocal = true,
            addedAt = now,
            lastUpdatedAt = now,
            unreadCount = import.chapters.size,
            totalChapters = import.chapters.size,
            downloadedCount = import.chapters.size
        )
        val chapters = import.chapters.map { ch ->
            ChapterEntity(
                id = ch.chapterId,
                mangaId = import.mangaId,
                sourceId = SourceRegistry.LOCAL_SOURCE_ID,
                url = ch.localDirPath,
                title = ch.title,
                chapterNumber = ch.chapterNumber,
                scanlator = "Local",
                uploadedAt = now,
                discoveredAt = now,
                totalPages = ch.pageCount,
                isDownloaded = true,
                localPath = ch.localDirPath
            )
        }
        db.mangaDao().upsertManga(manga)
        db.chapterDao().upsertChapters(chapters)
        return manga
    }

    suspend fun recalculateMangaCounters(
        mangaId: String,
        updatedAt: Long? = null,
        newChaptersAddedAt: Long? = null
    ) = withContext(Dispatchers.IO) {
        recalculateMangaCountersInternal(mangaId, updatedAt, newChaptersAddedAt)
    }

    private fun isLatestChapter(target: ChapterEntity, chapters: List<ChapterEntity>): Boolean {
        if (chapters.isEmpty()) return false
        val latest = chapters.maxWithOrNull(
            compareBy<ChapterEntity> { it.chapterNumber }
                .thenBy { it.uploadedAt }
                .thenBy { it.discoveredAt }
                .thenBy { it.id }
        ) ?: return false
        return latest.id == target.id
    }

    private suspend fun recalculateMangaCountersInternal(
        mangaId: String,
        updatedAt: Long? = null,
        newChaptersAddedAt: Long? = null
    ) {
        val chapters = db.chapterDao().getChaptersForManga(mangaId)
        val unread = chapters.count { !it.isRead }
        val downloaded = chapters.count { it.isDownloaded }
        val manga = db.mangaDao().getManga(mangaId) ?: return
        if (updatedAt != null) {
            db.mangaDao().updateCounters(
                mangaId = mangaId,
                unreadCount = unread,
                totalChapters = chapters.size,
                downloadedCount = downloaded,
                updatedAt = maxOf(manga.lastUpdatedAt, updatedAt)
            )
        } else {
            db.mangaDao().updateCountersOnly(
                mangaId = mangaId,
                unreadCount = unread,
                totalChapters = chapters.size,
                downloadedCount = downloaded
            )
        }

        val activeNewUnread = if (manga.inLibrary && ReadingStatusRules.shouldCheckForUpdates(manga.readingStatusEnum)) {
            chapters.count { it.isNew && !it.isRead }
        } else {
            0
        }
        val resolvedLastNewAt = when {
            activeNewUnread <= 0 -> 0L
            newChaptersAddedAt != null && newChaptersAddedAt > 0L -> maxOf(manga.lastNewChapterAt, newChaptersAddedAt)
            manga.lastNewChapterAt > 0L -> manga.lastNewChapterAt
            else -> chapters.filter { it.isNew && !it.isRead }.maxOfOrNull { it.discoveredAt }
                ?: System.currentTimeMillis()
        }
        if (manga.newChaptersCount != activeNewUnread || manga.lastNewChapterAt != resolvedLastNewAt) {
            db.mangaDao().updateNewChaptersState(
                mangaId = mangaId,
                newChaptersCount = activeNewUnread,
                lastNewChapterAt = resolvedLastNewAt
            )
        }
    }
}
