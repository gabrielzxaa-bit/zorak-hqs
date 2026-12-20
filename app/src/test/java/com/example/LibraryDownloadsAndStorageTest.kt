package com.example

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.NetworkType
import com.example.data.local.BookmarkEntity
import com.example.data.local.ChapterEntity
import com.example.data.local.DownloadStatus
import com.example.data.local.MangaEntity
import com.example.data.local.SourceConfigEntity
import com.example.data.local.TomoBirdDatabase
import com.example.data.network.AdBlockEngine
import com.example.data.network.DnsProvider
import com.example.data.network.NetworkClient
import com.example.data.repository.MangaRepository
import com.example.data.repository.NaturalStringComparator
import com.example.data.repository.StorageManager
import com.example.data.sources.SourceDefinition
import com.example.data.sources.SourceManga
import com.example.data.sources.SourcePreset
import com.example.data.sources.SourceRegistry
import com.example.data.sources.SourceSelectors
import com.example.worker.ChapterDownloadWorker
import com.example.worker.LibraryUpdateWorker
import com.example.worker.NotificationHelper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LibraryDownloadsAndStorageTest {

    private lateinit var context: Context
    private lateinit var db: TomoBirdDatabase
    private lateinit var storageManager: StorageManager
    private lateinit var networkClient: NetworkClient
    private lateinit var sourceRegistry: SourceRegistry
    private lateinit var repository: MangaRepository
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "downloads").deleteRecursively()
        context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }

        db = Room.inMemoryDatabaseBuilder(context, TomoBirdDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        storageManager = StorageManager(context)
        networkClient = NetworkClient(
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
            storageManager = storageManager
        )
    }

    @After
    fun tearDown() {
        db.close()
        File(context.filesDir, "downloads").deleteRecursively()
        context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
    }

    @Test
    fun `natural sorting and macOS zip filtering work properly`() {
        val names = listOf("page10.jpg", "page2.jpg", "page1.jpg", "page11.jpg")
        assertEquals(
            listOf("page1.jpg", "page2.jpg", "page10.jpg", "page11.jpg"),
            names.sortedWith(NaturalStringComparator)
        )

        assertTrue(StorageManager.isSupportedImageName("001.jpg"))
        assertTrue(StorageManager.isSupportedImageName("Cap 1/02.webp"))
        assertFalse(StorageManager.isSupportedImageName("__MACOSX/Cap 1/02.jpg"))
        assertFalse(StorageManager.isSupportedImageName("__MACOSX/._01.jpg"))
        assertFalse(StorageManager.isSupportedImageName("Cap 1/.DS_Store"))
        assertFalse(StorageManager.isSupportedImageName("readme.txt"))
    }

    @Test
    fun `importCbzOrZip sorts out-of-order entries naturally, skips macOS metadata, and rejects Zip-Slip`() = runTest {
        val cbzFile = File(context.cacheDir, "Test_Manga.cbz")
        ZipOutputStream(FileOutputStream(cbzFile)).use { zos ->
            fun addEntry(name: String, content: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray())
                zos.closeEntry()
            }
            addEntry("__MACOSX/._page1.jpg", "garbage")
            addEntry("page10.jpg", "PAGE_TEN")
            addEntry("page2.jpg", "PAGE_TWO")
            addEntry("page1.jpg", "PAGE_ONE")
        }

        val res = storageManager.importCbzOrZip(Uri.fromFile(cbzFile))
        assertTrue("Expected CBZ import success, got: ${res.exceptionOrNull()}", res.isSuccess)
        val imported = res.getOrThrow()
        assertEquals("Test Manga", imported.title)
        assertEquals(1, imported.chapters.size)
        assertEquals(3, imported.chapters.first().pageCount)

        val pages = storageManager.getLocalPagesForDir(imported.chapters.first().localDirPath)
        assertEquals(3, pages.size)
        assertEquals("PAGE_ONE", pages[0].readText())
        assertEquals("PAGE_TWO", pages[1].readText())
        assertEquals("PAGE_TEN", pages[2].readText())

        // Zip-Slip rejection test
        val maliciousZip = File(context.cacheDir, "evil.cbz")
        ZipOutputStream(FileOutputStream(maliciousZip)).use { zos ->
            zos.putNextEntry(ZipEntry("../../outside.jpg"))
            zos.write("EVIL".toByteArray())
            zos.closeEntry()
        }
        val evilRes = storageManager.importCbzOrZip(Uri.fromFile(maliciousZip))
        assertTrue("Zip-Slip archive must fail", evilRes.isFailure)
        assertTrue(evilRes.exceptionOrNull() is SecurityException)
    }

    @Test
    fun `importCbzOrZip splits multi-folder archive into naturally ordered chapters`() = runTest {
        val multiZip = File(context.cacheDir, "Multi_Volume.zip")
        ZipOutputStream(FileOutputStream(multiZip)).use { zos ->
            fun addEntry(name: String, content: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray())
                zos.closeEntry()
            }
            addEntry("Cap 10/1.jpg", "C10_P1")
            addEntry("Cap 2/2.jpg", "C2_P2")
            addEntry("Cap 2/1.jpg", "C2_P1")
            addEntry("Cap 1/1.jpg", "C1_P1")
        }

        val imported = storageManager.importCbzOrZip(Uri.fromFile(multiZip)).getOrThrow()
        assertEquals(3, imported.chapters.size)
        assertEquals(listOf("Cap 1", "Cap 2", "Cap 10"), imported.chapters.map { it.title })
        val cap2Pages = storageManager.getLocalPagesForDir(imported.chapters[1].localDirPath)
        assertEquals(listOf("C2_P1", "C2_P2"), cap2Pages.map { it.readText() })
    }

    @Test
    fun `migrateMangaSource preserves read chapters, partial lastPageRead, history and remapped bookmarks`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when {
                    request.path.orEmpty().contains("/manga/target-slug") -> MockResponse().setBody(
                        """
                        <html><body>
                          <h1 class="title">Obra Destino</h1>
                          <div class="desc">Sinopse destino</div>
                          <ul class="chapters">
                            <li><a href="/ch/3">Capítulo 3</a></li>
                            <li><a href="/ch/2">Capítulo 2</a></li>
                            <li><a href="/ch/1">Capítulo 1</a></li>
                          </ul>
                        </body></html>
                        """.trimIndent()
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val targetDef = SourceDefinition(
                id = "target_src",
                name = "Fonte Destino",
                baseUrl = baseUrl,
                language = "pt-br",
                preset = SourcePreset.GENERIC_CSS,
                selectors = SourceSelectors(
                    detailTitle = "h1.title",
                    detailDescription = "div.desc",
                    chapterItem = "ul.chapters li",
                    chapterUrl = "a",
                    chapterTitle = "a"
                )
            )
            db.sourceConfigDao().upsertSource(
                SourceConfigEntity(
                    id = targetDef.id,
                    name = targetDef.name,
                    baseUrl = targetDef.baseUrl,
                    language = targetDef.language,
                    preset = targetDef.preset.name,
                    isNative = false,
                    enabled = true,
                    definitionJson = json.encodeToString(targetDef)
                )
            )
            sourceRegistry.initialize()

            val oldMangaId = "old_src::/old/manga"
            val oldCh1Id = "old_src::/old/ch1"
            val oldCh2Id = "old_src::/old/ch2"
            val oldCh3Id = "old_src::/old/ch3"

            db.mangaDao().upsertManga(
                MangaEntity(
                    id = oldMangaId,
                    sourceId = "old_src",
                    url = "https://old.example/manga",
                    title = "Obra Antiga",
                    inLibrary = true,
                    addedAt = 1000L,
                    lastReadAt = 5000L,
                    lastReadChapterId = oldCh2Id,
                    lastReadChapterTitle = "Capítulo 2",
                    lastReadPage = 7
                )
            )
            db.chapterDao().upsertChapters(
                listOf(
                    ChapterEntity(
                        id = oldCh1Id,
                        mangaId = oldMangaId,
                        sourceId = "old_src",
                        url = "https://old.example/ch1",
                        title = "Capítulo 1",
                        chapterNumber = 1f,
                        isRead = true,
                        lastPageRead = 19,
                        totalPages = 20
                    ),
                    ChapterEntity(
                        id = oldCh2Id,
                        mangaId = oldMangaId,
                        sourceId = "old_src",
                        url = "https://old.example/ch2",
                        title = "Capítulo 2",
                        chapterNumber = 2f,
                        isRead = false,
                        lastPageRead = 7,
                        totalPages = 18
                    ),
                    ChapterEntity(
                        id = oldCh3Id,
                        mangaId = oldMangaId,
                        sourceId = "old_src",
                        url = "https://old.example/ch3",
                        title = "Capítulo 3",
                        chapterNumber = 3f,
                        isRead = false
                    )
                )
            )
            db.bookmarkDao().insertBookmark(
                BookmarkEntity(
                    mangaId = oldMangaId,
                    mangaTitle = "Obra Antiga",
                    mangaCoverUrl = "",
                    chapterId = oldCh2Id,
                    chapterTitle = "Capítulo 2",
                    pageIndex = 5,
                    totalPages = 18,
                    note = "Cena épica"
                )
            )

            // Guard against migrating onto same manga
            val sameRes = repository.migrateMangaSource(
                oldMangaId,
                SourceManga(sourceId = "old_src", url = "/old/manga", title = "Obra Antiga", coverUrl = "")
            )
            assertTrue(sameRes.isFailure)

            // Real migration to target_src
            val targetCandidate = SourceManga(
                sourceId = "target_src",
                url = "$baseUrl/manga/target-slug",
                title = "Obra Destino",
                coverUrl = ""
            )
            val migrationRes = repository.migrateMangaSource(oldMangaId, targetCandidate)
            assertTrue("Migration failed: ${migrationRes.exceptionOrNull()}", migrationRes.isSuccess)
            val newMangaId = migrationRes.getOrThrow()

            val oldMangaAfter = db.mangaDao().getManga(oldMangaId)!!
            assertFalse("Old manga should leave library", oldMangaAfter.inLibrary)

            val newManga = db.mangaDao().getManga(newMangaId)!!
            assertTrue(newManga.inLibrary)
            assertEquals("target_src::$baseUrl/ch/2", newManga.lastReadChapterId)
            assertEquals(7, newManga.lastReadPage)
            assertEquals(2, newManga.unreadCount) // Ch2 (partial) and Ch3 unread

            val newChapters = db.chapterDao().getChaptersForManga(newMangaId).associateBy { it.chapterNumber }
            assertTrue(newChapters[1f]!!.isRead)
            assertFalse(newChapters[2f]!!.isRead)
            assertEquals(7, newChapters[2f]!!.lastPageRead)
            assertFalse(newChapters[3f]!!.isRead)

            val bookmarks = db.bookmarkDao().getBookmarksForManga(newMangaId)
            assertEquals(1, bookmarks.size)
            assertEquals("target_src::$baseUrl/ch/2", bookmarks.first().chapterId)
            assertEquals("Capítulo 2", bookmarks.first().chapterTitle)

            val history = db.readingHistoryDao().getAllHistory()
            assertEquals(1, history.size)
            assertEquals(newMangaId, history.first().mangaId)
            assertEquals(7, history.first().lastPageIndex)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `download queue supports prioritize, pause, resume, cleanup of partials, and offline-first reading`() = runTest {
        val manga = MangaEntity(
            id = "src1::m1",
            sourceId = "src1",
            url = "https://example.com/m1",
            title = "Manga Teste",
            inLibrary = true,
            lastUpdatedAt = 123456L
        )
        val ch1 = ChapterEntity(id = "src1::c1", mangaId = manga.id, sourceId = "src1", url = "https://example.com/c1", title = "Cap 1", chapterNumber = 1f)
        val ch2 = ChapterEntity(id = "src1::c2", mangaId = manga.id, sourceId = "src1", url = "https://example.com/c2", title = "Cap 2", chapterNumber = 2f)
        db.mangaDao().upsertManga(manga)
        db.chapterDao().upsertChapters(listOf(ch1, ch2))

        repository.enqueueChapterDownload(manga, ch1)
        repository.enqueueChapterDownload(manga, ch2)
        repository.prioritizeDownload(ch2.id)

        val next = db.downloadDao().getNextQueuedTask()
        assertEquals(ch2.id, next?.chapterId)

        // Pause and resume individual + global
        repository.pauseDownload(ch2.id)
        assertEquals(DownloadStatus.PAUSED.name, db.downloadDao().getTask(ch2.id)?.status)
        repository.resumeDownload(ch2.id)
        assertEquals(DownloadStatus.QUEUED.name, db.downloadDao().getTask(ch2.id)?.status)

        repository.pauseAllDownloads()
        assertEquals(0, db.downloadDao().getQueuedTasks().size)
        repository.resumeAllDownloads()
        assertEquals(2, db.downloadDao().getQueuedTasks().size)

        // Removing incomplete task deletes partial directory
        val partialDir = storageManager.getChapterDir("src1", manga.id, ch1.id)
        File(partialDir, "0001.jpg").writeText("partial")
        assertTrue(partialDir.exists())
        repository.removeDownloadTask(ch1.id, deleteFiles = false)
        assertFalse("Partial download dir must be cleaned up on removal", partialDir.exists())

        // Offline-first reading loads local files even when source is not registered
        val offlineDir = storageManager.getChapterDir("src1", manga.id, ch2.id)
        File(offlineDir, "0001.jpg").writeText("IMG1")
        File(offlineDir, "0002.jpg").writeText("IMG2")
        db.chapterDao().updateDownloadState(ch2.id, true, offlineDir.absolutePath)

        val offlinePages = repository.loadChapterPages(ch2.id)
        assertTrue(offlinePages.isSuccess)
        val pages = offlinePages.getOrThrow()
        assertEquals(2, pages.size)
        assertTrue(pages.all { it.isLocalFile })

        // Recalculating counters without updatedAt preserves original lastUpdatedAt
        repository.markChapterReadState(manga.id, ch2.id, true)
        assertEquals(123456L, db.mangaDao().getManga(manga.id)?.lastUpdatedAt)
    }

    @Test
    fun `storage stats and one-key clean-up clear cache and read downloads while preserving unread and local`() = runTest {
        // Populate cache
        val thumbFile = File(context.cacheDir, "thumb_cache.bin").apply { writeBytes(ByteArray(4096)) }

        // Populate online read chapter, online unread chapter, and local read chapter
        val onlineManga = MangaEntity(id = "src1::m1", sourceId = "src1", url = "u", title = "Online", inLibrary = true)
        val localManga = MangaEntity(id = "local::m1", sourceId = SourceRegistry.LOCAL_SOURCE_ID, url = "local::m1", title = "Local", inLibrary = true, isLocal = true)
        db.mangaDao().upsertManga(onlineManga)
        db.mangaDao().upsertManga(localManga)

        val readDir = storageManager.getChapterDir("src1", onlineManga.id, "src1::read")
        File(readDir, "0001.jpg").writeBytes(ByteArray(2048))
        val unreadDir = storageManager.getChapterDir("src1", onlineManga.id, "src1::unread")
        File(unreadDir, "0001.jpg").writeBytes(ByteArray(1024))
        val localDir = storageManager.getChapterDir(SourceRegistry.LOCAL_SOURCE_ID, localManga.id, "local::ch1")
        File(localDir, "0001.jpg").writeBytes(ByteArray(3072))

        db.chapterDao().upsertChapters(
            listOf(
                ChapterEntity(id = "src1::read", mangaId = onlineManga.id, sourceId = "src1", url = "u1", title = "C1", isRead = true, isDownloaded = true, localPath = readDir.absolutePath),
                ChapterEntity(id = "src1::unread", mangaId = onlineManga.id, sourceId = "src1", url = "u2", title = "C2", isRead = false, isDownloaded = true, localPath = unreadDir.absolutePath),
                ChapterEntity(id = "local::ch1", mangaId = localManga.id, sourceId = SourceRegistry.LOCAL_SOURCE_ID, url = localDir.absolutePath, title = "L1", isRead = true, isDownloaded = true, localPath = localDir.absolutePath)
            )
        )

        val statsBefore = repository.calculateDetailedStorageStats()
        assertEquals(4096L, statsBefore.cacheBytes)
        assertEquals(6144L, statsBefore.downloadsBytes)
        assertEquals(3072L, statsBefore.localImportsBytes)
        assertEquals(2048L, statsBefore.readDownloadsBytes)
        assertEquals(1, statsBefore.readDownloadsCount)

        val cacheFreed = storageManager.clearAppCache()
        assertFalse("Cached file must be deleted", thumbFile.exists())
        assertTrue("Expected cache bytes to be freed, got $cacheFreed", cacheFreed >= 4000L)

        val readCleaned = repository.cleanUpReadDownloadedChaptersDetailed()
        assertEquals(1, readCleaned.chaptersRemoved)
        assertEquals(2048L, readCleaned.bytesFreed)

        assertFalse("Read online chapter dir should be deleted", readDir.exists())
        assertTrue("Unread online chapter dir must stay intact", unreadDir.exists())
        assertTrue("Local imported chapter dir must never be deleted by clean-up", localDir.exists())
        assertFalse(db.chapterDao().getChapter("src1::read")!!.isDownloaded)
        assertTrue(db.chapterDao().getChapter("src1::unread")!!.isDownloaded)
        assertTrue(db.chapterDao().getChapter("local::ch1")!!.isDownloaded)
    }

    @Test
    fun `worker constraints and Android 13 grouped notifications behave as configured`() {
        val wifiUpdateReq = LibraryUpdateWorker.buildPeriodicWorkRequest(intervalHours = 6, wifiOnly = true)
        assertEquals(NetworkType.UNMETERED, wifiUpdateReq.workSpec.constraints.requiredNetworkType)
        assertEquals(6L * 60 * 60 * 1000, wifiUpdateReq.workSpec.intervalDuration)

        val anyNetUpdateReq = LibraryUpdateWorker.buildPeriodicWorkRequest(intervalHours = 24, wifiOnly = false)
        assertEquals(NetworkType.CONNECTED, anyNetUpdateReq.workSpec.constraints.requiredNetworkType)

        val wifiDownloadReq = ChapterDownloadWorker.buildWorkRequest(wifiOnly = true)
        assertEquals(NetworkType.UNMETERED, wifiDownloadReq.workSpec.constraints.requiredNetworkType)

        val anyNetDownloadReq = ChapterDownloadWorker.buildWorkRequest(wifiOnly = false)
        assertEquals(NetworkType.CONNECTED, anyNetDownloadReq.workSpec.constraints.requiredNetworkType)

        // Android 13+ notification permission check & grouped notifications
        val app = context as Application
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val shadowNm = shadowOf(nm)

        // Without POST_NOTIFICATIONS granted on API 34, nothing is posted
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        NotificationHelper.showNewChaptersNotification(
            context = context,
            newCount = 3,
            sampleTitles = listOf("One Piece", "Jujutsu Kaisen"),
            updatedMangaCounts = mapOf("One Piece" to 2, "Jujutsu Kaisen" to 1)
        )
        assertEquals(0, shadowNm.allNotifications.size)

        // With POST_NOTIFICATIONS granted, posts 2 grouped child notifications + 1 summary
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        NotificationHelper.createChannels(context)
        NotificationHelper.showNewChaptersNotification(
            context = context,
            newCount = 3,
            sampleTitles = listOf("One Piece", "Jujutsu Kaisen"),
            updatedMangaCounts = mapOf("One Piece" to 2, "Jujutsu Kaisen" to 1)
        )
        val posted = shadowNm.allNotifications
        assertEquals(3, posted.size)
        assertTrue(posted.all { it.group == NotificationHelper.GROUP_KEY_UPDATES })
        val summaries = posted.filter { (it.flags and Notification.FLAG_GROUP_SUMMARY) != 0 }
        assertEquals(1, summaries.size)
    }

    @Test
    fun `newChapterCountsFlow tracks unread newly discovered chapters per manga`() = runTest {
        val manga = MangaEntity(id = "src1::m2", sourceId = "src1", url = "u", title = "Manga Novo", inLibrary = true)
        db.mangaDao().upsertManga(manga)
        db.chapterDao().upsertChapters(
            listOf(
                ChapterEntity(id = "src1::n1", mangaId = manga.id, sourceId = "src1", url = "u1", title = "Cap 1", isNew = true, isRead = false),
                ChapterEntity(id = "src1::n2", mangaId = manga.id, sourceId = "src1", url = "u2", title = "Cap 2", isNew = true, isRead = false),
                ChapterEntity(id = "src1::n3", mangaId = manga.id, sourceId = "src1", url = "u3", title = "Cap 3", isNew = true, isRead = true)
            )
        )

        val counts = repository.newChapterCountsFlow.first()
        assertEquals(2, counts[manga.id])

        repository.markChapterReadState(manga.id, "src1::n1", true)
        val countsAfter = repository.newChapterCountsFlow.first()
        assertEquals(1, countsAfter[manga.id])
    }
}
