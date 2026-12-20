package com.example

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ChapterEntity
import com.example.data.local.MangaEntity
import com.example.data.local.ReadingHistoryEntity
import com.example.data.local.ReadingStatus
import com.example.data.local.TomoBirdDatabase
import com.example.data.network.AdBlockEngine
import com.example.data.network.DnsProvider
import com.example.data.network.NetworkClient
import com.example.data.repository.MangaRepository
import com.example.data.repository.StorageManager
import com.example.data.sources.MangaSource
import com.example.data.sources.SearchFilters
import com.example.data.sources.SourceChapter
import com.example.data.sources.SourceManga
import com.example.data.sources.SourceMangaDetails
import com.example.data.sources.SourcePage
import com.example.data.sources.SourcePageResult
import com.example.data.sources.SourceRegistry
import com.example.ui.screens.history.formatHistoryProgressSubtitle
import com.example.ui.screens.history.groupHistoryByDate
import com.example.ui.screens.library.LibrarySort
import com.example.ui.screens.library.sortLibraryMangas
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NewChaptersAndReadingHistoryTest {

    private lateinit var context: Context
    private lateinit var db: TomoBirdDatabase
    private lateinit var sourceRegistry: SourceRegistry
    private lateinit var repository: MangaRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, TomoBirdDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val networkClient = NetworkClient(
            adBlockEngine = AdBlockEngine(initialDefaultHosts = emptyList()),
            initialDnsProvider = DnsProvider.SYSTEM_DNS,
            allowLocalhostForTesting = true
        )
        sourceRegistry = SourceRegistry(
            context = context,
            sourceConfigDao = db.sourceConfigDao(),
            networkClient = networkClient,
            preferredLanguageProvider = { "pt-br" }
        )
        repository = MangaRepository(
            context = context,
            db = db,
            sourceRegistry = sourceRegistry,
            storageManager = StorageManager(context)
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    // ---------- 1. Migração Room 3 -> 4 ----------

    @Test
    fun `migration 3 to 4 preserves existing data, initializes new chapter columns and upgrades reading_history`() = runTest {
        // Short DB name keeps the Robolectric temp path under Windows MAX_PATH (260 chars).
        val dbName = "m34.db"
        context.deleteDatabase(dbName)

        try {
            // Cria banco real no schema exato da versão 3
            val sqlite = context.openOrCreateDatabase(dbName, Context.MODE_PRIVATE, null)
        try {
            sqlite.execSQL(
                """
                CREATE TABLE `mangas` (
                    `id` TEXT NOT NULL,
                    `sourceId` TEXT NOT NULL,
                    `url` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `coverUrl` TEXT NOT NULL,
                    `author` TEXT NOT NULL,
                    `artist` TEXT NOT NULL,
                    `description` TEXT NOT NULL,
                    `status` TEXT NOT NULL,
                    `genres` TEXT NOT NULL,
                    `inLibrary` INTEGER NOT NULL,
                    `isLocal` INTEGER NOT NULL,
                    `addedAt` INTEGER NOT NULL,
                    `lastUpdatedAt` INTEGER NOT NULL,
                    `lastReadAt` INTEGER NOT NULL,
                    `lastReadChapterId` TEXT,
                    `lastReadChapterTitle` TEXT,
                    `lastReadPage` INTEGER NOT NULL,
                    `unreadCount` INTEGER NOT NULL,
                    `totalChapters` INTEGER NOT NULL,
                    `downloadedCount` INTEGER NOT NULL,
                    `isAdult` INTEGER NOT NULL DEFAULT 0,
                    `reading_status` TEXT NOT NULL DEFAULT 'READING',
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            sqlite.execSQL("CREATE INDEX `index_mangas_sourceId` ON `mangas` (`sourceId`)")
            sqlite.execSQL("CREATE INDEX `index_mangas_inLibrary` ON `mangas` (`inLibrary`)")

            sqlite.execSQL(
                """
                CREATE TABLE `chapters` (
                    `id` TEXT NOT NULL,
                    `mangaId` TEXT NOT NULL,
                    `sourceId` TEXT NOT NULL,
                    `url` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `chapterNumber` REAL NOT NULL,
                    `scanlator` TEXT NOT NULL,
                    `language` TEXT NOT NULL,
                    `uploadedAt` INTEGER NOT NULL,
                    `discoveredAt` INTEGER NOT NULL,
                    `isNew` INTEGER NOT NULL,
                    `isRead` INTEGER NOT NULL,
                    `lastPageRead` INTEGER NOT NULL,
                    `totalPages` INTEGER NOT NULL,
                    `isDownloaded` INTEGER NOT NULL,
                    `localPath` TEXT,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            sqlite.execSQL("CREATE INDEX `index_chapters_mangaId` ON `chapters` (`mangaId`)")
            sqlite.execSQL("CREATE INDEX `index_chapters_discoveredAt` ON `chapters` (`discoveredAt`)")

            sqlite.execSQL(
                """
                CREATE TABLE `bookmarks` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `mangaId` TEXT NOT NULL,
                    `mangaTitle` TEXT NOT NULL,
                    `mangaCoverUrl` TEXT NOT NULL,
                    `chapterId` TEXT NOT NULL,
                    `chapterTitle` TEXT NOT NULL,
                    `pageIndex` INTEGER NOT NULL,
                    `totalPages` INTEGER NOT NULL,
                    `note` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            sqlite.execSQL("CREATE INDEX `index_bookmarks_mangaId` ON `bookmarks` (`mangaId`)")
            sqlite.execSQL("CREATE INDEX `index_bookmarks_createdAt` ON `bookmarks` (`createdAt`)")

            sqlite.execSQL(
                """
                CREATE TABLE `download_tasks` (
                    `chapterId` TEXT NOT NULL,
                    `mangaId` TEXT NOT NULL,
                    `sourceId` TEXT NOT NULL,
                    `mangaTitle` TEXT NOT NULL,
                    `mangaCoverUrl` TEXT NOT NULL,
                    `chapterTitle` TEXT NOT NULL,
                    `chapterUrl` TEXT NOT NULL,
                    `status` TEXT NOT NULL,
                    `progress` INTEGER NOT NULL,
                    `totalPages` INTEGER NOT NULL,
                    `priority` INTEGER NOT NULL,
                    `errorMessage` TEXT,
                    `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`chapterId`)
                )
                """.trimIndent()
            )
            sqlite.execSQL("CREATE INDEX `index_download_tasks_status` ON `download_tasks` (`status`)")
            sqlite.execSQL("CREATE INDEX `index_download_tasks_priority` ON `download_tasks` (`priority`)")

            sqlite.execSQL(
                """
                CREATE TABLE `source_configs` (
                    `id` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `baseUrl` TEXT NOT NULL,
                    `language` TEXT NOT NULL,
                    `preset` TEXT NOT NULL,
                    `isNative` INTEGER NOT NULL,
                    `enabled` INTEGER NOT NULL,
                    `displayOrder` INTEGER NOT NULL,
                    `definitionJson` TEXT NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )

            sqlite.execSQL(
                """
                CREATE TABLE `reading_history` (
                    `mangaId` TEXT NOT NULL,
                    `mangaTitle` TEXT NOT NULL,
                    `mangaCoverUrl` TEXT NOT NULL,
                    `sourceId` TEXT NOT NULL,
                    `chapterId` TEXT NOT NULL,
                    `chapterTitle` TEXT NOT NULL,
                    `pageIndex` INTEGER NOT NULL,
                    `totalPages` INTEGER NOT NULL,
                    `readAt` INTEGER NOT NULL,
                    PRIMARY KEY(`mangaId`)
                )
                """.trimIndent()
            )
            sqlite.execSQL("CREATE INDEX `index_reading_history_readAt` ON `reading_history` (`readAt`)")

            sqlite.execSQL(
                """
                CREATE TABLE `ranking_read_events` (
                    `chapterHash` TEXT NOT NULL,
                    `recordedAt` INTEGER NOT NULL,
                    `synced` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`chapterHash`)
                )
                """.trimIndent()
            )

            // Dados existentes da v3 que devem ser preservados intactos
            sqlite.execSQL(
                """
                INSERT INTO `mangas` (
                    `id`, `sourceId`, `url`, `title`, `coverUrl`, `author`, `artist`, `description`,
                    `status`, `genres`, `inLibrary`, `isLocal`, `addedAt`, `lastUpdatedAt`, `lastReadAt`,
                    `lastReadChapterId`, `lastReadChapterTitle`, `lastReadPage`, `unreadCount`,
                    `totalChapters`, `downloadedCount`, `isAdult`, `reading_status`
                ) VALUES (
                    'src::m1', 'src', 'https://example.com/m1', 'Berserk', 'https://example.com/c.jpg',
                    'Miura', 'Miura', 'Fantasia sombria', 'Em andamento', 'Ação', 1, 0, 1000, 2000, 3000,
                    'src::ch10', 'Cap. 10', 5, 2, 10, 1, 0, 'READING'
                )
                """.trimIndent()
            )
            sqlite.execSQL(
                """
                INSERT INTO `chapters` (
                    `id`, `mangaId`, `sourceId`, `url`, `title`, `chapterNumber`, `scanlator`, `language`,
                    `uploadedAt`, `discoveredAt`, `isNew`, `isRead`, `lastPageRead`, `totalPages`,
                    `isDownloaded`, `localPath`
                ) VALUES (
                    'src::ch10', 'src::m1', 'src', 'https://example.com/m1/ch10', 'Cap. 10', 10.0,
                    'Scan', 'pt-br', 2500, 2500, 0, 0, 5, 24, 0, NULL
                )
                """.trimIndent()
            )
            sqlite.execSQL(
                """
                INSERT INTO `reading_history` (
                    `mangaId`, `mangaTitle`, `mangaCoverUrl`, `sourceId`, `chapterId`,
                    `chapterTitle`, `pageIndex`, `totalPages`, `readAt`
                ) VALUES (
                    'src::m1', 'Berserk', 'https://example.com/c.jpg', 'src', 'src::ch10',
                    'Cap. 10', 5, 24, 3000
                )
                """.trimIndent()
            )
            sqlite.version = 3
        } finally {
            sqlite.close()
        }

        // Abre via Room com MIGRATION_3_4 — dispara validação estrita do schema v4
        val migratedDb = Room.databaseBuilder(context, TomoBirdDatabase::class.java, dbName)
            .addMigrations(
                TomoBirdDatabase.MIGRATION_1_2,
                TomoBirdDatabase.MIGRATION_2_3,
                TomoBirdDatabase.MIGRATION_3_4
            )
            .allowMainThreadQueries()
            .build()

        try {
            assertEquals(3, TomoBirdDatabase.MIGRATION_3_4.startVersion)
            assertEquals(4, TomoBirdDatabase.MIGRATION_3_4.endVersion)

            val manga = migratedDb.mangaDao().getManga("src::m1")
            assertNotNull(manga)
            assertEquals("Berserk", manga!!.title)
            assertEquals("READING", manga.readingStatus)
            assertEquals(0, manga.newChaptersCount)
            assertEquals(0L, manga.lastNewChapterAt)

            val historyList = migratedDb.readingHistoryDao().getAllHistory()
            assertEquals(1, historyList.size)
            val h = historyList.single()
            assertEquals("src::m1", h.mangaId)
            assertEquals("https://example.com/m1", h.mangaUrl)
            assertEquals("https://example.com/m1/ch10", h.chapterUrl)
            assertEquals(10f, h.chapterNumber)
            assertEquals(5, h.lastPageIndex)
            assertEquals(24, h.totalPages)
            assertEquals(3000L, h.lastReadAt)

            // Confirma gravação de novos registros na tabela migrada
            migratedDb.readingHistoryDao().upsert(
                ReadingHistoryEntity(
                    mangaId = "src::m2",
                    sourceId = "src",
                    mangaUrl = "https://example.com/m2",
                    mangaTitle = "Vagabond",
                    mangaCoverUrl = "",
                    chapterId = "src::ch1",
                    chapterUrl = "https://example.com/m2/ch1",
                    chapterTitle = "Cap. 1",
                    chapterNumber = 1f,
                    lastPageIndex = 8,
                    totalPages = 30,
                    lastReadAt = 9000L
                )
            )
            val afterInsert = migratedDb.readingHistoryDao().observeHistory().first()
            assertEquals(listOf("src::m2", "src::m1"), afterInsert.map { it.mangaId })
        } finally {
            migratedDb.close()
        }
        } finally {
            context.deleteDatabase(dbName)
        }
    }

    // ---------- 2. Controle de Capítulos Novos & Ordenação Prioritária ----------

    @Test
    fun `newChaptersCount increments only on subsequent updates for non-dropped library mangas and clears on reading`() = runTest {
        val chaptersByUrl = mutableMapOf<String, List<SourceChapter>>()
        val fakeSource = object : MangaSource {
            override val id: String = "fake_src"
            override val name: String = "Fonte Teste"
            override val baseUrl: String = "https://fake.local"
            override val language: String = "pt-br"
            override val supportsLatest: Boolean = false
            override val headers: Map<String, String> = emptyMap()
            override suspend fun getPopular(page: Int) = SourcePageResult(emptyList(), false)
            override suspend fun getLatest(page: Int) = SourcePageResult(emptyList(), false)
            override suspend fun search(query: String, page: Int, filters: SearchFilters) = SourcePageResult(emptyList(), false)
            override suspend fun getMangaDetails(url: String) = SourceMangaDetails(
                sourceId = id,
                url = url,
                title = "Obra $url",
                coverUrl = ""
            )
            override suspend fun getChapters(mangaUrl: String): List<SourceChapter> =
                chaptersByUrl[mangaUrl].orEmpty()
            override suspend fun getPageUrls(chapterUrl: String): List<SourcePage> = emptyList()
        }
        sourceRegistry.registerTestSource(fakeSource)

        val activeManga = MangaEntity(
            id = "fake_src::https://fake.local/active",
            sourceId = "fake_src",
            url = "https://fake.local/active",
            title = "Obra Ativa",
            inLibrary = true,
            readingStatus = ReadingStatus.READING.name
        )
        val droppedManga = MangaEntity(
            id = "fake_src::https://fake.local/dropped",
            sourceId = "fake_src",
            url = "https://fake.local/dropped",
            title = "Obra Abandonada",
            inLibrary = true,
            readingStatus = ReadingStatus.DROPPED.name
        )
        val exploreManga = MangaEntity(
            id = "fake_src::https://fake.local/explore",
            sourceId = "fake_src",
            url = "https://fake.local/explore",
            title = "Obra Explorar",
            inLibrary = false
        )
        db.mangaDao().upsertManga(activeManga)
        db.mangaDao().upsertManga(droppedManga)
        db.mangaDao().upsertManga(exploreManga)

        // Sincronização inicial (primeira carga de capítulos) -> NÃO deve marcar como novos
        chaptersByUrl[activeManga.url] = listOf(
            SourceChapter("fake_src", "${activeManga.url}/c1", "Cap. 1", 1f),
            SourceChapter("fake_src", "${activeManga.url}/c2", "Cap. 2", 2f)
        )
        chaptersByUrl[droppedManga.url] = listOf(
            SourceChapter("fake_src", "${droppedManga.url}/c1", "Cap. 1", 1f)
        )
        chaptersByUrl[exploreManga.url] = listOf(
            SourceChapter("fake_src", "${exploreManga.url}/c1", "Cap. 1", 1f)
        )

        assertEquals(0, repository.syncMangaDetailsAndChapters(activeManga.id).getOrThrow())
        assertEquals(0, repository.syncMangaDetailsAndChapters(droppedManga.id).getOrThrow())
        assertEquals(0, repository.syncMangaDetailsAndChapters(exploreManga.id).getOrThrow())

        assertEquals(0, db.mangaDao().getManga(activeManga.id)!!.newChaptersCount)
        assertEquals(0L, db.mangaDao().getManga(activeManga.id)!!.lastNewChapterAt)

        // Atualização posterior com 2 capítulos inéditos em cada obra
        chaptersByUrl[activeManga.url] = listOf(
            SourceChapter("fake_src", "${activeManga.url}/c1", "Cap. 1", 1f),
            SourceChapter("fake_src", "${activeManga.url}/c2", "Cap. 2", 2f),
            SourceChapter("fake_src", "${activeManga.url}/c3", "Cap. 3", 3f),
            SourceChapter("fake_src", "${activeManga.url}/c4", "Cap. 4", 4f)
        )
        chaptersByUrl[droppedManga.url] = listOf(
            SourceChapter("fake_src", "${droppedManga.url}/c1", "Cap. 1", 1f),
            SourceChapter("fake_src", "${droppedManga.url}/c2", "Cap. 2", 2f)
        )
        chaptersByUrl[exploreManga.url] = listOf(
            SourceChapter("fake_src", "${exploreManga.url}/c1", "Cap. 1", 1f),
            SourceChapter("fake_src", "${exploreManga.url}/c2", "Cap. 2", 2f)
        )

        val summary = repository.checkAllLibraryUpdates(allowAdultContent = true)
        assertEquals(1, summary.checkedMangas) // Apenas activeManga (dropped é ignorado, explore não está na biblioteca)
        assertEquals(2, summary.newChaptersCount)

        // Mesmo se sincronizar diretamente uma obra DROPPED ou fora da biblioteca, não marca capítulos novos
        assertEquals(0, repository.syncMangaDetailsAndChapters(droppedManga.id).getOrThrow())
        assertEquals(0, repository.syncMangaDetailsAndChapters(exploreManga.id).getOrThrow())

        val activeAfterUpdate = db.mangaDao().getManga(activeManga.id)!!
        assertEquals(2, activeAfterUpdate.newChaptersCount)
        assertTrue(activeAfterUpdate.lastNewChapterAt > 0L)
        assertEquals(0, db.mangaDao().getManga(droppedManga.id)!!.newChaptersCount)
        assertEquals(0L, db.mangaDao().getManga(droppedManga.id)!!.lastNewChapterAt)
        assertEquals(0, db.mangaDao().getManga(exploreManga.id)!!.newChaptersCount)

        // Marcar 1 dos capítulos novos como lido -> decrementa de 2 para 1
        val ch3Id = "fake_src::${activeManga.url}/c3"
        val ch4Id = "fake_src::${activeManga.url}/c4"
        repository.setChapterRead(activeManga.id, ch3Id, true)
        assertEquals(1, db.mangaDao().getManga(activeManga.id)!!.newChaptersCount)

        // Ler o capítulo mais recente até o fim -> zera newChaptersCount e lastNewChapterAt
        repository.saveReadingProgress(
            mangaId = activeManga.id,
            chapterId = ch4Id,
            pageIndex = 19,
            totalPages = 20,
            markRead = true
        )
        val activeAfterReadingLatest = db.mangaDao().getManga(activeManga.id)!!
        assertEquals(0, activeAfterReadingLatest.newChaptersCount)
        assertEquals(0L, activeAfterReadingLatest.lastNewChapterAt)

        // Novo capítulo chega e usuário limpa manualmente com clearNewChapters
        chaptersByUrl[activeManga.url] = chaptersByUrl[activeManga.url]!! +
            SourceChapter("fake_src", "${activeManga.url}/c5", "Cap. 5", 5f)
        assertEquals(1, repository.syncMangaDetailsAndChapters(activeManga.id).getOrThrow())
        assertEquals(1, db.mangaDao().getManga(activeManga.id)!!.newChaptersCount)

        repository.clearNewChapters(activeManga.id)
        val activeAfterClear = db.mangaDao().getManga(activeManga.id)!!
        assertEquals(0, activeAfterClear.newChaptersCount)
        assertEquals(0L, activeAfterClear.lastNewChapterAt)
    }

    @Test
    fun `library priority sorting always places mangas with newChaptersCount greater than zero first by lastNewChapterAt DESC`() = runTest {
        val mAlphaNoNew = MangaEntity(
            id = "m_alpha",
            sourceId = "s",
            url = "u1",
            title = "Aaa Sem Novos",
            inLibrary = true,
            lastUpdatedAt = 9000L,
            lastReadAt = 9000L,
            unreadCount = 50,
            newChaptersCount = 0,
            lastNewChapterAt = 0L
        )
        val mOlderNew = MangaEntity(
            id = "m_old_new",
            sourceId = "s",
            url = "u2",
            title = "Zzz Novo Antigo",
            inLibrary = true,
            lastUpdatedAt = 1000L,
            lastReadAt = 1000L,
            unreadCount = 1,
            newChaptersCount = 1,
            lastNewChapterAt = 4000L
        )
        val mNewestNew = MangaEntity(
            id = "m_newest_new",
            sourceId = "s",
            url = "u3",
            title = "Mmm Novo Recente",
            inLibrary = true,
            lastUpdatedAt = 500L,
            lastReadAt = 500L,
            unreadCount = 3,
            newChaptersCount = 3,
            lastNewChapterAt = 8000L
        )
        val mBetaNoNew = MangaEntity(
            id = "m_beta",
            sourceId = "s",
            url = "u4",
            title = "Bbb Sem Novos",
            inLibrary = true,
            lastUpdatedAt = 2000L,
            lastReadAt = 100L,
            unreadCount = 5,
            newChaptersCount = 0,
            lastNewChapterAt = 0L
        )

        val input = listOf(mAlphaNoNew, mOlderNew, mNewestNew, mBetaNoNew)

        // Independentemente do critério escolhido pelo usuário, obras com novos capítulos vêm primeiro por lastNewChapterAt DESC
        assertEquals(
            listOf("m_newest_new", "m_old_new", "m_alpha", "m_beta"),
            sortLibraryMangas(input, LibrarySort.ALPHABETICAL).map { it.id }
        )
        assertEquals(
            listOf("m_newest_new", "m_old_new", "m_alpha", "m_beta"),
            sortLibraryMangas(input, LibrarySort.LAST_UPDATED).map { it.id }
        )
        assertEquals(
            listOf("m_newest_new", "m_old_new", "m_alpha", "m_beta"),
            sortLibraryMangas(input, LibrarySort.RECENT_READ).map { it.id }
        )
        assertEquals(
            listOf("m_newest_new", "m_old_new", "m_alpha", "m_beta"),
            sortLibraryMangas(input, LibrarySort.UNREAD).map { it.id }
        )

        // Também valida ordenação na query SQL do MangaDao.observeLibrary()
        input.forEach { db.mangaDao().upsertManga(it) }
        val daoOrder = db.mangaDao().observeLibrary().first().map { it.id }
        assertEquals(listOf("m_newest_new", "m_old_new", "m_alpha", "m_beta"), daoOrder)
    }

    // ---------- 3. ReadingHistoryDao + Histórico de Leitura ----------

    @Test
    fun `readingHistoryDao upserts without duplicating manga, orders by lastReadAt DESC, deletes individually and clears all`() = runTest {
        val dao = db.readingHistoryDao()
        val firstEntry = ReadingHistoryEntity(
            mangaId = "src::one_piece",
            sourceId = "src",
            mangaUrl = "https://example.com/op",
            mangaTitle = "One Piece",
            mangaCoverUrl = "https://example.com/op.jpg",
            chapterId = "src::op_ch100",
            chapterUrl = "https://example.com/op/100",
            chapterTitle = "Cap. 100",
            chapterNumber = 100f,
            lastPageIndex = 4,
            totalPages = 18,
            lastReadAt = 1000L
        )
        val secondEntry = ReadingHistoryEntity(
            mangaId = "src::vagabond",
            sourceId = "src",
            mangaUrl = "https://example.com/vg",
            mangaTitle = "Vagabond",
            mangaCoverUrl = "https://example.com/vg.jpg",
            chapterId = "src::vg_ch12",
            chapterUrl = "https://example.com/vg/12",
            chapterTitle = "Cap. 12",
            chapterNumber = 12f,
            lastPageIndex = 10,
            totalPages = 22,
            lastReadAt = 2000L
        )
        dao.upsert(firstEntry)
        dao.upsert(secondEntry)

        // Ordem por lastReadAt DESC
        assertEquals(
            listOf("src::vagabond", "src::one_piece"),
            dao.observeHistory().first().map { it.mangaId }
        )

        // Upsert na mesma obra atualiza capítulo/página/horário sem duplicar registro
        dao.upsert(
            firstEntry.copy(
                chapterId = "src::op_ch101",
                chapterUrl = "https://example.com/op/101",
                chapterTitle = "Cap. 101",
                chapterNumber = 101f,
                lastPageIndex = 11,
                totalPages = 20,
                lastReadAt = 5000L
            )
        )
        val updated = dao.observeHistory().first()
        assertEquals(2, updated.size)
        assertEquals("src::one_piece", updated[0].mangaId)
        assertEquals("src::op_ch101", updated[0].chapterId)
        assertEquals(11, updated[0].lastPageIndex)
        assertEquals(5000L, updated[0].lastReadAt)

        // Remoção individual
        dao.deleteByMangaId("src::vagabond")
        assertEquals(listOf("src::one_piece"), dao.observeHistory().first().map { it.mangaId })

        // Limpar tudo
        dao.clearAll()
        assertTrue(dao.observeHistory().first().isEmpty())
    }

    @Test
    fun `saveReadingProgress records reading history for both library and explore mangas and groups chronologically`() = runTest {
        val libManga = MangaEntity(
            id = "s::lib",
            sourceId = "s",
            url = "https://s.local/lib",
            title = "Na Biblioteca",
            inLibrary = true
        )
        val exploreManga = MangaEntity(
            id = "s::exp",
            sourceId = "s",
            url = "https://s.local/exp",
            title = "Do Explorar",
            inLibrary = false
        )
        db.mangaDao().upsertManga(libManga)
        db.mangaDao().upsertManga(exploreManga)
        db.chapterDao().upsertChapters(
            listOf(
                ChapterEntity(
                    id = "s::lib_c1",
                    mangaId = libManga.id,
                    sourceId = "s",
                    url = "https://s.local/lib/1",
                    title = "Cap. 1",
                    chapterNumber = 1f
                ),
                ChapterEntity(
                    id = "s::exp_c42",
                    mangaId = exploreManga.id,
                    sourceId = "s",
                    url = "https://s.local/exp/42",
                    title = "Cap. 42",
                    chapterNumber = 42f
                )
            )
        )

        repository.saveReadingProgress(libManga.id, "s::lib_c1", pageIndex = 3, totalPages = 15, markRead = false)
        repository.saveReadingProgress(exploreManga.id, "s::exp_c42", pageIndex = 11, totalPages = 28, markRead = false)

        val history = db.readingHistoryDao().observeHistory().first()
        assertEquals(2, history.size)
        val expHist = history.first { it.mangaId == exploreManga.id }
        assertEquals("https://s.local/exp", expHist.mangaUrl)
        assertEquals("https://s.local/exp/42", expHist.chapterUrl)
        assertEquals(42f, expHist.chapterNumber)
        assertEquals(11, expHist.lastPageIndex)
        assertEquals(28, expHist.totalPages)

        // Valida agrupamento "Hoje", "Ontem" e "dd/MM/yyyy" + formatação do subtítulo
        val tz = TimeZone.getTimeZone("UTC")
        val nowCal = Calendar.getInstance(tz).apply {
            set(2026, Calendar.MAY, 15, 16, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val todayTs = Calendar.getInstance(tz).apply {
            set(2026, Calendar.MAY, 15, 14, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val yesterdayTs = Calendar.getInstance(tz).apply {
            set(2026, Calendar.MAY, 14, 21, 15, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val olderTs = Calendar.getInstance(tz).apply {
            set(2026, Calendar.MAY, 10, 9, 5, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val todayEntry = expHist.copy(lastReadAt = todayTs)
        val yesterdayEntry = expHist.copy(mangaId = "s::y", lastReadAt = yesterdayTs)
        val olderEntry = expHist.copy(mangaId = "s::old", lastReadAt = olderTs)

        val groups = groupHistoryByDate(
            entries = listOf(olderEntry, todayEntry, yesterdayEntry),
            nowMillis = nowCal.timeInMillis,
            timeZone = tz
        )
        assertEquals(listOf("Hoje", "Ontem", "10/05/2026"), groups.map { it.label })
        assertEquals("Cap. 42 · Pág. 12/28 · 14:30", formatHistoryProgressSubtitle(todayEntry, tz))
    }
}
