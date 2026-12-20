package com.example

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppPreferences
import com.example.data.local.ChapterEntity
import com.example.data.local.MangaEntity
import com.example.data.local.RankingIdentity
import com.example.data.local.RankingReadEventEntity
import com.example.data.local.ReadingHistoryEntity
import com.example.data.local.TomoBirdDatabase
import com.example.data.network.AdBlockEngine
import com.example.data.network.DnsProvider
import com.example.data.network.NetworkClient
import com.example.data.ranking.RankingApiClient
import com.example.data.ranking.RankingPeriod
import com.example.data.ranking.RankingSyncManager
import com.example.data.repository.MangaRepository
import com.example.data.repository.StorageManager
import com.example.data.sources.SourceRegistry
import com.example.data.sources.impl.MangaDexSource
import com.example.data.update.UpdateManifestParser
import com.example.util.AdultContentFilter
import com.example.util.AppConstants
import com.example.worker.NotificationHelper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class V120RankingAndAdultFilterTest {

    private lateinit var context: Context
    private lateinit var db: TomoBirdDatabase
    private lateinit var preferences: AppPreferences
    private lateinit var networkClient: NetworkClient
    private lateinit var repository: MangaRepository
    private lateinit var rankingApiClient: RankingApiClient
    private lateinit var rankingSyncManager: RankingSyncManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, TomoBirdDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        preferences = AppPreferences(context)
        networkClient = NetworkClient(
            adBlockEngine = AdBlockEngine(initialDefaultHosts = emptyList()),
            initialDnsProvider = DnsProvider.SYSTEM_DNS,
            allowLocalhostForTesting = true
        )
        val sourceRegistry = SourceRegistry(
            context = context,
            sourceConfigDao = db.sourceConfigDao(),
            networkClient = networkClient,
            preferredLanguageProvider = { "pt-br" },
            allowAdultContentProvider = { false }
        )
        repository = MangaRepository(
            context = context,
            db = db,
            sourceRegistry = sourceRegistry,
            storageManager = StorageManager(context),
            preferences = preferences
        )
        rankingApiClient = RankingApiClient(networkClient)
        rankingSyncManager = RankingSyncManager(
            preferences = preferences,
            rankingReadEventDao = db.rankingReadEventDao(),
            apiClient = rankingApiClient
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    // -------------------------------------------------------------------------
    // 1. Room MIGRATION_1_2
    // -------------------------------------------------------------------------

    @Test
    fun `MIGRATION_1_2 preserves v1 mangas and chapters and creates isAdult and ranking_read_events`() = runTest {
        // Short DB name keeps the Robolectric temp path under Windows MAX_PATH (260 chars) including -journal/-wal.
        val dbName = "m12.db"
        context.deleteDatabase(dbName)

        try {
            // Create a real Room v1 schema on disk with existing user data
            val v1Db = context.openOrCreateDatabase(dbName, Context.MODE_PRIVATE, null)
            try {
                v1Db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `mangas` (
                        `id` TEXT NOT NULL, `sourceId` TEXT NOT NULL, `url` TEXT NOT NULL,
                        `title` TEXT NOT NULL, `coverUrl` TEXT NOT NULL, `author` TEXT NOT NULL,
                        `artist` TEXT NOT NULL, `description` TEXT NOT NULL, `status` TEXT NOT NULL,
                        `genres` TEXT NOT NULL, `inLibrary` INTEGER NOT NULL, `isLocal` INTEGER NOT NULL,
                        `addedAt` INTEGER NOT NULL, `lastUpdatedAt` INTEGER NOT NULL, `lastReadAt` INTEGER NOT NULL,
                        `lastReadChapterId` TEXT, `lastReadChapterTitle` TEXT, `lastReadPage` INTEGER NOT NULL,
                        `unreadCount` INTEGER NOT NULL, `totalChapters` INTEGER NOT NULL, `downloadedCount` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                v1Db.execSQL("CREATE INDEX IF NOT EXISTS `index_mangas_sourceId` ON `mangas` (`sourceId`)")
                v1Db.execSQL("CREATE INDEX IF NOT EXISTS `index_mangas_inLibrary` ON `mangas` (`inLibrary`)")
                v1Db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `chapters` (
                        `id` TEXT NOT NULL, `mangaId` TEXT NOT NULL, `sourceId` TEXT NOT NULL,
                        `url` TEXT NOT NULL, `title` TEXT NOT NULL, `chapterNumber` REAL NOT NULL,
                        `scanlator` TEXT NOT NULL, `language` TEXT NOT NULL, `uploadedAt` INTEGER NOT NULL,
                        `discoveredAt` INTEGER NOT NULL, `isNew` INTEGER NOT NULL, `isRead` INTEGER NOT NULL,
                        `lastPageRead` INTEGER NOT NULL, `totalPages` INTEGER NOT NULL,
                        `isDownloaded` INTEGER NOT NULL, `localPath` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                v1Db.execSQL("CREATE INDEX IF NOT EXISTS `index_chapters_mangaId` ON `chapters` (`mangaId`)")
                v1Db.execSQL("CREATE INDEX IF NOT EXISTS `index_chapters_discoveredAt` ON `chapters` (`discoveredAt`)")
                v1Db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `bookmarks` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `mangaId` TEXT NOT NULL,
                        `mangaTitle` TEXT NOT NULL, `mangaCoverUrl` TEXT NOT NULL, `chapterId` TEXT NOT NULL,
                        `chapterTitle` TEXT NOT NULL, `pageIndex` INTEGER NOT NULL, `totalPages` INTEGER NOT NULL,
                        `note` TEXT NOT NULL, `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                v1Db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookmarks_mangaId` ON `bookmarks` (`mangaId`)")
                v1Db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookmarks_createdAt` ON `bookmarks` (`createdAt`)")
                v1Db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `download_tasks` (
                        `chapterId` TEXT NOT NULL, `mangaId` TEXT NOT NULL, `sourceId` TEXT NOT NULL,
                        `mangaTitle` TEXT NOT NULL, `mangaCoverUrl` TEXT NOT NULL, `chapterTitle` TEXT NOT NULL,
                        `chapterUrl` TEXT NOT NULL, `status` TEXT NOT NULL, `progress` INTEGER NOT NULL,
                        `totalPages` INTEGER NOT NULL, `priority` INTEGER NOT NULL, `errorMessage` TEXT,
                        `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`chapterId`)
                    )
                    """.trimIndent()
                )
                v1Db.execSQL("CREATE INDEX IF NOT EXISTS `index_download_tasks_status` ON `download_tasks` (`status`)")
                v1Db.execSQL("CREATE INDEX IF NOT EXISTS `index_download_tasks_priority` ON `download_tasks` (`priority`)")
                v1Db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `source_configs` (
                        `id` TEXT NOT NULL, `name` TEXT NOT NULL, `baseUrl` TEXT NOT NULL,
                        `language` TEXT NOT NULL, `preset` TEXT NOT NULL, `isNative` INTEGER NOT NULL,
                        `enabled` INTEGER NOT NULL, `displayOrder` INTEGER NOT NULL,
                        `definitionJson` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                v1Db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `reading_history` (
                        `mangaId` TEXT NOT NULL, `mangaTitle` TEXT NOT NULL, `mangaCoverUrl` TEXT NOT NULL,
                        `sourceId` TEXT NOT NULL, `chapterId` TEXT NOT NULL, `chapterTitle` TEXT NOT NULL,
                        `pageIndex` INTEGER NOT NULL, `totalPages` INTEGER NOT NULL, `readAt` INTEGER NOT NULL,
                        PRIMARY KEY(`mangaId`)
                    )
                    """.trimIndent()
                )
                v1Db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_history_readAt` ON `reading_history` (`readAt`)")

                // Seed v1 rows
                v1Db.execSQL(
                    """
                    INSERT INTO mangas (
                        id, sourceId, url, title, coverUrl, author, artist, description, status, genres,
                        inLibrary, isLocal, addedAt, lastUpdatedAt, lastReadAt, lastReadChapterId,
                        lastReadChapterTitle, lastReadPage, unreadCount, totalChapters, downloadedCount
                    ) VALUES (
                        'mangadex_native::m-v1', 'mangadex_native', 'm-v1', 'Obra Legada v1', '',
                        'Autor', 'Artista', 'Desc', 'Em andamento', 'Ação, Aventura',
                        1, 0, 1000, 2000, 3000, 'mangadex_native::c-1', 'Cap. 1', 5, 1, 2, 0
                    )
                    """.trimIndent()
                )
                v1Db.execSQL(
                    """
                    INSERT INTO chapters (
                        id, mangaId, sourceId, url, title, chapterNumber, scanlator, language,
                        uploadedAt, discoveredAt, isNew, isRead, lastPageRead, totalPages, isDownloaded, localPath
                    ) VALUES (
                        'mangadex_native::c-1', 'mangadex_native::m-v1', 'mangadex_native', 'c-1',
                        'Cap. 1', 1.0, 'Scan', 'pt-br', 1000, 1000, 0, 1, 12, 12, 0, NULL
                    )
                    """.trimIndent()
                )
                v1Db.execSQL("PRAGMA user_version = 1")
            } finally {
                v1Db.close()
            }

            // Open with Room + full migration chain 1 -> 2 -> 3 -> 4
            val migratedDb = Room.databaseBuilder(context, TomoBirdDatabase::class.java, dbName)
                .addMigrations(
                    TomoBirdDatabase.MIGRATION_1_2,
                    TomoBirdDatabase.MIGRATION_2_3,
                    TomoBirdDatabase.MIGRATION_3_4
                )
                .allowMainThreadQueries()
                .build()

            try {
                val preservedManga = migratedDb.mangaDao().getManga("mangadex_native::m-v1")
                assertNotNull(preservedManga)
                assertEquals("Obra Legada v1", preservedManga?.title)
                assertTrue(preservedManga?.inLibrary == true)
                assertFalse(preservedManga?.isAdult == true)

                val preservedChapter = migratedDb.chapterDao().getChapter("mangadex_native::c-1")
                assertNotNull(preservedChapter)
                assertEquals("Cap. 1", preservedChapter?.title)
                assertTrue(preservedChapter?.isRead == true)

                // Verify ranking_read_events table exists and works
                val hash = RankingSyncManager.computeChapterHash("mangadex_native", "m-v1", "c-1")
                val rowId = migratedDb.rankingReadEventDao().insertIfAbsent(
                    RankingReadEventEntity(chapterHash = hash, recordedAt = 123456L, synced = false)
                )
                assertTrue(rowId > 0L)
                val pending = migratedDb.rankingReadEventDao().getPendingEvents(50)
                assertEquals(1, pending.size)
                assertEquals(hash, pending.first().chapterHash)
                assertFalse(pending.first().synced)
            } finally {
                migratedDb.close()
            }
        } finally {
            context.deleteDatabase(dbName)
        }
    }

    // -------------------------------------------------------------------------
    // 2. AdultContentFilter, MangaDex ratings, reactive hiding & discreet notification
    // -------------------------------------------------------------------------

    @Test
    fun `AdultContentFilter normalizes accents and tags while keeping suggestive and ecchi allowed`() {
        assertTrue(AdultContentFilter.isAdultKeyword("Pornográfico"))
        assertTrue(AdultContentFilter.isAdultKeyword("ADULTO"))
        assertTrue(AdultContentFilter.isAdultKeyword("+18"))
        assertTrue(AdultContentFilter.isAdultKeyword("18+"))
        assertTrue(AdultContentFilter.isAdultKeyword("Hentai"))
        assertTrue(AdultContentFilter.isAdultKeyword("Erótica"))
        assertTrue(AdultContentFilter.isAdultKeyword("NSFW"))
        assertTrue(AdultContentFilter.isAdultKeyword("Doujinshi"))
        assertTrue(AdultContentFilter.isAdultKeyword("Smut"))
        assertTrue(AdultContentFilter.isAdultKeyword("Mature"))

        // Suggestive & Ecchi must remain outside the strict +18 block
        assertFalse(AdultContentFilter.isAdultKeyword("Suggestive"))
        assertFalse(AdultContentFilter.isAdultKeyword("Ecchi"))
        assertFalse(AdultContentFilter.isAdultKeyword("Ação"))
        assertFalse(AdultContentFilter.isAdultKeyword("Comédia"))

        // MangaDex ratings
        assertFalse(AdultContentFilter.isMangaDexAdultRating("safe"))
        assertFalse(AdultContentFilter.isMangaDexAdultRating("suggestive"))
        assertTrue(AdultContentFilter.isMangaDexAdultRating("erotica"))
        assertTrue(AdultContentFilter.isMangaDexAdultRating("pornographic"))
    }

    @Test
    fun `MangaDexSource adjusts contentRating query params and flags erotica and pornographic items`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val responseJson = """
                {
                  "total": 2,
                  "data": [
                    {
                      "id": "m-safe",
                      "attributes": {
                        "title": { "pt-br": "Aventura Segura" },
                        "status": "ongoing",
                        "contentRating": "suggestive",
                        "tags": []
                      },
                      "relationships": []
                    },
                    {
                      "id": "m-adult",
                      "attributes": {
                        "title": { "pt-br": "Obra Adulta" },
                        "status": "ongoing",
                        "contentRating": "erotica",
                        "tags": []
                      },
                      "relationships": []
                    }
                  ]
                }
            """.trimIndent()

            // Case 1: allowAdultContent == false
            server.enqueue(MockResponse().setResponseCode(200).setBody(responseJson))
            val safeSource = MangaDexSource(
                networkClient = networkClient,
                preferredLanguageProvider = { "pt-br" },
                apiBaseUrl = baseUrl,
                allowAdultContentProvider = { false }
            )
            safeSource.getPopular(1)
            val safeReq = server.takeRequest()
            val safePath = safeReq.path.orEmpty()
            assertTrue(safePath.contains("contentRating[]=safe"))
            assertTrue(safePath.contains("contentRating[]=suggestive"))
            assertFalse(safePath.contains("contentRating[]=erotica"))
            assertFalse(safePath.contains("contentRating[]=pornographic"))

            // Case 2: allowAdultContent == true
            server.enqueue(MockResponse().setResponseCode(200).setBody(responseJson))
            val adultSource = MangaDexSource(
                networkClient = networkClient,
                preferredLanguageProvider = { "pt-br" },
                apiBaseUrl = baseUrl,
                allowAdultContentProvider = { true }
            )
            val res = adultSource.getPopular(1)
            val adultReq = server.takeRequest()
            val adultPath = adultReq.path.orEmpty()
            assertTrue(adultPath.contains("contentRating[]=erotica"))
            assertTrue(adultPath.contains("contentRating[]=pornographic"))

            assertEquals(2, res.items.size)
            assertFalse(res.items.first { it.url == "m-safe" }.isAdult)
            assertTrue(res.items.first { it.url == "m-adult" }.isAdult)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `libraryFlow groupedUpdatesFlow and historyFlow hide adult mangas reactively without deleting data`() = runTest {
        preferences.setAllowAdultContent(false)

        val normal = MangaEntity(
            id = "src::normal",
            sourceId = "src",
            url = "u-normal",
            title = "Obra Normal",
            inLibrary = true,
            isAdult = false
        )
        val adult = MangaEntity(
            id = "src::adult",
            sourceId = "src",
            url = "u-adult",
            title = "Obra Adulta 18+",
            inLibrary = true,
            isAdult = true
        )
        db.mangaDao().upsertManga(normal)
        db.mangaDao().upsertManga(adult)
        db.chapterDao().upsertChapters(
            listOf(
                ChapterEntity(
                    id = "c::normal",
                    mangaId = normal.id,
                    sourceId = "src",
                    url = "c1",
                    title = "Cap 1",
                    isNew = true,
                    isRead = false
                ),
                ChapterEntity(
                    id = "c::adult",
                    mangaId = adult.id,
                    sourceId = "src",
                    url = "c2",
                    title = "Cap 1",
                    isNew = true,
                    isRead = false
                )
            )
        )
        db.readingHistoryDao().upsert(
            ReadingHistoryEntity(
                mangaId = adult.id,
                sourceId = "src",
                mangaUrl = adult.url,
                mangaTitle = adult.title,
                mangaCoverUrl = "",
                chapterId = "c::adult",
                chapterUrl = "c2",
                chapterTitle = "Cap 1",
                chapterNumber = 1f,
                lastPageIndex = 0,
                totalPages = 10
            )
        )

        // When allowAdultContent == false -> hidden everywhere
        assertEquals(listOf(normal.id), repository.libraryFlow.first().map { it.id })
        assertEquals(listOf(normal.id), repository.groupedUpdatesFlow.first().map { it.mangaId })
        assertTrue(repository.historyFlow.first().isEmpty())

        // Re-enable -> reappears intact without data loss
        preferences.setAllowAdultContent(true)
        assertEquals(setOf(normal.id, adult.id), repository.libraryFlow.first().map { it.id }.toSet())
        assertEquals(setOf(normal.id, adult.id), repository.groupedUpdatesFlow.first().map { it.mangaId }.toSet())
        assertEquals(listOf(adult.id), repository.historyFlow.first().map { it.mangaId })
    }

    @Test
    fun `NotificationHelper masks adult titles in discreet mode`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val shadowNm = shadowOf(nm)
        nm.cancelAll()

        NotificationHelper.showNewChaptersNotification(
            context = context,
            newCount = 3,
            sampleTitles = listOf("Segredo Adulto 18+", "Outra Obra"),
            updatedMangaCounts = mapOf("Segredo Adulto 18+" to 2, "Outra Obra" to 1),
            maskTitles = true
        )

        val posted = shadowNm.allNotifications
        assertEquals(1, posted.size)
        val extras = posted.first().extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        assertEquals(AppConstants.APP_NAME, title)
        assertEquals(NotificationHelper.DISCREET_UPDATES_TEXT, text)
        assertFalse(text.contains("Segredo Adulto"))
        assertFalse(title.contains("Segredo Adulto"))
    }

    // -------------------------------------------------------------------------
    // 3. Anti-Cheat Organic Reading Rules & Manual Read Exclusion
    // -------------------------------------------------------------------------

    @Test
    fun `anti-cheat enforces 70 percent pages and 15 seconds, deduplicates hashes, and ignores manual read toggles`() = runTest {
        // 10-page chapter: page index 6 = 7th page = 70%
        assertTrue(RankingSyncManager.isOrganicReadQualified(furthestOriginalPageIndex = 6, totalPages = 10, elapsedReadingMs = 15_000L))
        // < 15s blocked even at last page
        assertFalse(RankingSyncManager.isOrganicReadQualified(furthestOriginalPageIndex = 9, totalPages = 10, elapsedReadingMs = 14_999L))
        // < 70% blocked even at 60s
        assertFalse(RankingSyncManager.isOrganicReadQualified(furthestOriginalPageIndex = 5, totalPages = 10, elapsedReadingMs = 60_000L))
        // Short chapter (<= 3 pages): requires last page (index 2 of 3) + >= 15s
        assertFalse(RankingSyncManager.isOrganicReadQualified(furthestOriginalPageIndex = 1, totalPages = 3, elapsedReadingMs = 20_000L))
        assertTrue(RankingSyncManager.isOrganicReadQualified(furthestOriginalPageIndex = 2, totalPages = 3, elapsedReadingMs = 15_000L))

        // Manual read actions must NEVER record ranking events
        val manga = MangaEntity(id = "src::m1", sourceId = "src", url = "https://ex/m1", title = "Manga", inLibrary = true)
        db.mangaDao().upsertManga(manga)
        db.chapterDao().upsertChapters(
            listOf(
                ChapterEntity(id = "src::c1", mangaId = manga.id, sourceId = "src", url = "https://ex/c1", title = "Cap 1"),
                ChapterEntity(id = "src::c2", mangaId = manga.id, sourceId = "src", url = "https://ex/c2", title = "Cap 2")
            )
        )
        repository.setChapterRead(manga.id, "src::c1", true)
        repository.markAllChaptersRead(manga.id, true)
        assertEquals(0, db.rankingReadEventDao().countAll())

        // Organic read qualified -> recorded once and deduplicated on repeat
        val firstInserted = rankingSyncManager.recordOrganicChapterRead(
            sourceId = "src",
            mangaUrl = "https://ex/m1",
            chapterUrl = "https://ex/c1",
            furthestOriginalPageIndex = 7,
            totalPages = 10,
            elapsedReadingMs = 18_000L,
            triggerSync = false
        )
        val secondInserted = rankingSyncManager.recordOrganicChapterRead(
            sourceId = "src",
            mangaUrl = "https://ex/m1",
            chapterUrl = "https://ex/c1",
            furthestOriginalPageIndex = 9,
            totalPages = 10,
            elapsedReadingMs = 30_000L,
            triggerSync = false
        )
        assertTrue(firstInserted)
        assertFalse(secondInserted)
        assertEquals(1, db.rankingReadEventDao().countAll())

        val expectedHash = RankingSyncManager.computeChapterHash("src", "https://ex/m1", "https://ex/c1")
        assertEquals(64, expectedHash.length)
        assertNotNull(db.rankingReadEventDao().getByHash(expectedHash))
    }

    // -------------------------------------------------------------------------
    // 4. Ranking HTTP Client with MockWebServer
    // -------------------------------------------------------------------------

    @Test
    fun `RankingApiClient sync sends X-Reader-Secret and leaderboard parses totalUsers entries and me`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val identity = RankingIdentity(
                readerId = "11111111-2222-4333-8444-555555555555",
                readerSecret = "a".repeat(64),
                nickname = "ZorakReader"
            )
            val hash1 = RankingSyncManager.computeChapterHash("mangadex_native", "m1", "c1")

            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "ok": true,
                      "accepted": 1,
                      "ignoredDuplicates": 0,
                      "rateLimited": 0,
                      "reader": { "readerId": "${identity.readerId}", "nickname": "ZorakReader", "totalChapters": 42 },
                      "periods": { "dayKey": "2026-12-16", "weekKey": "2026-W51" }
                    }
                    """.trimIndent()
                )
            )

            val syncResult = rankingApiClient.sync(baseUrl, identity, listOf(hash1))
            assertTrue(syncResult.isSuccess)
            val syncBody = syncResult.getOrThrow()
            assertEquals(1, syncBody.accepted)
            assertEquals(42, syncBody.reader?.totalChapters)

            val syncReq = server.takeRequest()
            assertEquals("POST", syncReq.method)
            assertEquals("/v1/sync", syncReq.path)
            assertEquals(identity.readerSecret, syncReq.getHeader(RankingApiClient.HEADER_READER_SECRET))
            val reqJson = Json.parseToJsonElement(syncReq.body.readUtf8()).jsonObject
            assertEquals(identity.readerId, reqJson["readerId"]?.jsonPrimitive?.content)
            assertEquals("ZorakReader", reqJson["nickname"]?.jsonPrimitive?.content)

            // Leaderboard GET
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "period": "week",
                      "periodKey": "2026-W51",
                      "generatedAt": 1765910000000,
                      "totalUsers": 1250,
                      "activeUsers7d": 384,
                      "entries": [
                        { "rank": 1, "readerId": "r-1", "nickname": "Lenda", "chaptersRead": 190 },
                        { "rank": 2, "readerId": "r-2", "nickname": "Mestre", "chaptersRead": 145 }
                      ],
                      "me": { "rank": 73, "readerId": "${identity.readerId}", "nickname": "ZorakReader", "chaptersRead": 12 }
                    }
                    """.trimIndent()
                )
            )

            val lbResult = rankingApiClient.fetchLeaderboard(baseUrl, RankingPeriod.WEEK, identity.readerId)
            assertTrue(lbResult.isSuccess)
            val lb = lbResult.getOrThrow()
            assertEquals(1250, lb.totalUsers)
            assertEquals(384, lb.activeUsers7d)
            assertEquals(2, lb.entries.size)
            assertEquals("Lenda", lb.entries.first().nickname)
            assertEquals(73, lb.me?.rank)
            assertEquals(12, lb.me?.chaptersRead)

            val lbReq = server.takeRequest()
            assertEquals("GET", lbReq.method)
            assertTrue(lbReq.path.orEmpty().startsWith("/v1/leaderboard?"))
            assertTrue(lbReq.path.orEmpty().contains("period=week"))
            assertTrue(lbReq.path.orEmpty().contains("readerId=${identity.readerId}"))
        } finally {
            server.shutdown()
        }
    }

    // -------------------------------------------------------------------------
    // 5. OTA Manifest `ranking` block preservation via update_manifest.py
    // -------------------------------------------------------------------------

    @Test
    fun `update_manifest_py preserves ranking block and UpdateManifestParser parses it`() {
        val repoRoot = findRepoRoot()
        val scriptFile = File(repoRoot, ".github/scripts/update_manifest.py")
        val prodManifest = File(repoRoot, "update-manifest.json")
        assertTrue("update_manifest.py deve existir", scriptFile.exists())
        assertTrue("update-manifest.json deve existir", prodManifest.exists())

        // Verify current production manifest parses with ranking block
        val parsedProd = UpdateManifestParser.parse(prodManifest.readText(Charsets.UTF_8))
        assertNotNull(parsedProd.ranking)
        assertTrue(parsedProd.ranking?.enabled == true)
        assertEquals(AppConstants.DEFAULT_RANKING_API_URL, parsedProd.ranking?.apiBaseUrl)

        // Execute update_manifest.py on a temporary copy and confirm ranking stays preserved without donation
        val tempManifest = File.createTempFile("zorak_manifest_test_", ".json")
        try {
            tempManifest.writeText(prodManifest.readText(Charsets.UTF_8), Charsets.UTF_8)
            val pythonCmd = resolvePythonCommand()
            val process = ProcessBuilder(
                pythonCmd,
                scriptFile.absolutePath,
                "--manifest", tempManifest.absolutePath,
                "--version-code", "10200",
                "--version-name", "1.2.0",
                "--mandatory", "false",
                "--changelog", "v1.2.0 test release",
                "--apk-url", "https://github.com/gabrielzxaa-bit/zorak-hqs/releases/download/v1.2.0/zorak-hqs-v1.2.0.apk",
                "--sha256", "b".repeat(64)
            )
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().readText()
            val exitCode = process.waitFor()
            assertEquals("update_manifest.py falhou: $output", 0, exitCode)

            val updatedRoot = Json.parseToJsonElement(tempManifest.readText(Charsets.UTF_8)).jsonObject
            val rankingObj = updatedRoot["ranking"]?.jsonObject
            assertNotNull("Bloco ranking deve ser preservado", rankingObj)
            assertEquals(true, rankingObj?.get("enabled")?.jsonPrimitive?.booleanOrNull)
            assertEquals(
                AppConstants.DEFAULT_RANKING_API_URL,
                rankingObj?.get("apiBaseUrl")?.jsonPrimitive?.content
            )
            assertEquals(10200, updatedRoot["app"]?.jsonObject?.get("versionCode")?.jsonPrimitive?.content?.toInt())
        } finally {
            tempManifest.delete()
        }
    }

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(5) {
            val current = dir
            if (current != null && File(current, "update-manifest.json").exists()) {
                return current
            }
            dir = current?.parentFile
        }
        return File(System.getProperty("user.dir") ?: ".").absoluteFile
    }

    private fun resolvePythonCommand(): String {
        for (candidate in listOf("python", "python3", "py")) {
            val ok = runCatching {
                val p = ProcessBuilder(candidate, "--version").start()
                p.waitFor() == 0
            }.getOrDefault(false)
            if (ok) return candidate
        }
        return "python"
    }
}
