package com.example.data.ranking

import com.example.data.local.AppPreferences
import com.example.data.local.RankingReadEventDao
import com.example.data.local.RankingReadEventEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.MessageDigest

data class RankingSyncSummary(
    val batchesSent: Int = 0,
    val hashesMarkedSynced: Int = 0,
    val acceptedByServer: Int = 0,
    val ignoredDuplicates: Int = 0,
    val skippedDisabled: Boolean = false
)

class RankingSyncManager(
    private val preferences: AppPreferences,
    private val rankingReadEventDao: RankingReadEventDao,
    private val apiClient: RankingApiClient
) {
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()

    /**
     * Records an organically read chapter into local Room `ranking_read_events` ONLY when
     * both anti-cheat conditions hold:
     *  (a) Reader reached >= 70% of pages (or the last page for chapters with <= 3 pages).
     *  (b) Real reading dwell time on the chapter >= 15 seconds.
     *
     * Never called from manual `setChapterRead` or `markAllChaptersRead`.
     */
    suspend fun recordOrganicChapterRead(
        sourceId: String,
        mangaUrl: String,
        chapterUrl: String,
        furthestOriginalPageIndex: Int,
        totalPages: Int,
        elapsedReadingMs: Long,
        triggerSync: Boolean = true
    ): Boolean = withContext(Dispatchers.IO) {
        if (sourceId.isBlank() || mangaUrl.isBlank() || chapterUrl.isBlank()) return@withContext false
        if (!isOrganicReadQualified(furthestOriginalPageIndex, totalPages, elapsedReadingMs)) {
            return@withContext false
        }

        val chapterHash = computeChapterHash(
            sourceId = sourceId,
            mangaUrl = mangaUrl,
            chapterUrl = chapterUrl
        )
        val insertedRowId = rankingReadEventDao.insertIfAbsent(
            RankingReadEventEntity(
                chapterHash = chapterHash,
                recordedAt = System.currentTimeMillis(),
                synced = false
            )
        )
        if (insertedRowId == -1L) {
            return@withContext false
        }

        if (triggerSync) {
            syncScope.launch {
                runCatching { syncPendingEvents() }
                    .onFailure { if (it is CancellationException) throw it }
            }
        }
        true
    }

    /**
     * Synchronizes pending local chapter hashes (`synced = 0`) in batches of up to 50 via POST /v1/sync.
     * Marks hashes as `synced = 1` only after a 200 OK response; preserves `synced = 0` on error.
     */
    suspend fun syncPendingEvents(): Result<RankingSyncSummary> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            try {
                val settings = preferences.settingsFlow.first()
                if (!settings.rankingEnabled || !settings.rankingOtaEnabled) {
                    return@withLock Result.success(RankingSyncSummary(skippedDisabled = true))
                }
                val identity = preferences.ensureRankingIdentity()
                val baseUrl = settings.rankingApiBaseUrl

                var batchesSent = 0
                var totalMarked = 0
                var totalAccepted = 0
                var totalDuplicates = 0

                while (true) {
                    val pending = rankingReadEventDao.getPendingEvents(RankingApiClient.MAX_HASHES_PER_REQUEST)
                    if (pending.isEmpty()) break

                    val hashes = pending.map { it.chapterHash }
                    val res = apiClient.sync(
                        apiBaseUrl = baseUrl,
                        identity = identity,
                        chapterHashes = hashes
                    )
                    if (res.isFailure) {
                        return@withLock Result.failure(res.exceptionOrNull() ?: IllegalStateException("Falha ao sincronizar ranking."))
                    }
                    val body = res.getOrThrow()
                    rankingReadEventDao.markSynced(hashes)
                    batchesSent++
                    totalMarked += hashes.size
                    totalAccepted += body.accepted
                    totalDuplicates += body.ignoredDuplicates

                    if (pending.size < RankingApiClient.MAX_HASHES_PER_REQUEST) {
                        break
                    }
                }

                Result.success(
                    RankingSyncSummary(
                        batchesSent = batchesSent,
                        hashesMarkedSynced = totalMarked,
                        acceptedByServer = totalAccepted,
                        ignoredDuplicates = totalDuplicates
                    )
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    /**
     * Validates a new nickname (2..20 chars), persists it locally, and syncs it immediately
     * via POST /v1/sync with an empty `chapterHashes` list.
     */
    suspend fun updateNicknameAndSync(rawNickname: String): Result<RankingSyncResponse> =
        withContext(Dispatchers.IO) {
            try {
                val clean = AppPreferences.sanitizeNickname(rawNickname)
                if (clean.length !in 2..20) {
                    return@withContext Result.failure(
                        IllegalArgumentException("O apelido deve ter entre 2 e 20 caracteres.")
                    )
                }
                val settings = preferences.settingsFlow.first()
                if (!settings.rankingEnabled || !settings.rankingOtaEnabled) {
                    return@withContext Result.failure(
                        IllegalStateException("O Ranking de Leitores está desativado.")
                    )
                }
                val currentIdentity = preferences.ensureRankingIdentity()
                preferences.setRankingNickname(clean)
                val updatedIdentity = currentIdentity.copy(nickname = clean)

                apiClient.sync(
                    apiBaseUrl = settings.rankingApiBaseUrl,
                    identity = updatedIdentity,
                    chapterHashes = emptyList()
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun fetchLeaderboard(period: RankingPeriod): Result<RankingLeaderboardResponse> =
        withContext(Dispatchers.IO) {
            try {
                val settings = preferences.settingsFlow.first()
                if (!settings.rankingEnabled || !settings.rankingOtaEnabled) {
                    return@withContext Result.failure(
                        IllegalStateException("O Ranking de Leitores está desativado.")
                    )
                }
                val identity = preferences.ensureRankingIdentity()
                apiClient.fetchLeaderboard(
                    apiBaseUrl = settings.rankingApiBaseUrl,
                    period = period,
                    readerId = identity.readerId
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    companion object {
        const val MIN_ORGANIC_READ_MS = 15_000L
        const val MIN_PROGRESS_RATIO = 0.70
        const val SHORT_CHAPTER_MAX_PAGES = 3

        fun isOrganicReadQualified(
            furthestOriginalPageIndex: Int,
            totalPages: Int,
            elapsedReadingMs: Long
        ): Boolean {
            if (totalPages <= 0 || furthestOriginalPageIndex < 0) return false
            if (elapsedReadingMs < MIN_ORGANIC_READ_MS) return false

            val clampedIndex = furthestOriginalPageIndex.coerceAtMost(totalPages - 1)
            return if (totalPages <= SHORT_CHAPTER_MAX_PAGES) {
                clampedIndex >= totalPages - 1
            } else {
                val progressRatio = (clampedIndex + 1).toDouble() / totalPages.toDouble()
                progressRatio >= MIN_PROGRESS_RATIO
            }
        }

        fun computeChapterHash(
            sourceId: String,
            mangaUrl: String,
            chapterUrl: String
        ): String {
            val raw = "${sourceId.trim()}|${mangaUrl.trim()}|${chapterUrl.trim()}"
            val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
            val chars = CharArray(digest.size * 2)
            val hexDigits = "0123456789abcdef"
            for (i in digest.indices) {
                val v = digest[i].toInt() and 0xFF
                chars[i * 2] = hexDigits[v ushr 4]
                chars[i * 2 + 1] = hexDigits[v and 0x0F]
            }
            return String(chars)
        }
    }
}
