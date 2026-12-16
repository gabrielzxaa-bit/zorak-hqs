package com.example

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.NetworkType
import com.example.data.local.ChapterEntity
import com.example.data.local.MangaEntity
import com.example.data.local.TomoBirdDatabase
import com.example.data.local.UserSettings
import com.example.data.network.AdBlockEngine
import com.example.data.network.DnsProvider
import com.example.data.network.NetworkClient
import com.example.data.repository.MangaRepository
import com.example.data.repository.StorageManager
import com.example.data.sources.SourceRegistry
import com.example.worker.LibraryUpdateWorker
import com.example.worker.NotificationHelper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class V110EvolutionsTest {

    private lateinit var context: Context
    private lateinit var db: TomoBirdDatabase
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
        val sourceRegistry = SourceRegistry(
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

    @Test
    fun `readProgressFlow and observeReadProgress expose accurate readCount and totalCount per manga`() = runTest {
        val m1 = MangaEntity(id = "src::m1", sourceId = "src", url = "u1", title = "Obra A", inLibrary = true)
        val m2 = MangaEntity(id = "src::m2", sourceId = "src", url = "u2", title = "Obra B", inLibrary = true)
        db.mangaDao().upsertManga(m1)
        db.mangaDao().upsertManga(m2)

        db.chapterDao().upsertChapters(
            listOf(
                ChapterEntity(id = "m1::c1", mangaId = m1.id, sourceId = "src", url = "c1", title = "Cap 1", chapterNumber = 1f, isRead = true),
                ChapterEntity(id = "m1::c2", mangaId = m1.id, sourceId = "src", url = "c2", title = "Cap 2", chapterNumber = 2f, isRead = false),
                ChapterEntity(id = "m1::c3", mangaId = m1.id, sourceId = "src", url = "c3", title = "Cap 3", chapterNumber = 3f, isRead = true),
                ChapterEntity(id = "m2::c1", mangaId = m2.id, sourceId = "src", url = "c4", title = "Cap 1", chapterNumber = 1f, isRead = false)
            )
        )

        val allProgress = repository.readProgressFlow.first()
        assertEquals(2, allProgress[m1.id]?.readCount)
        assertEquals(3, allProgress[m1.id]?.totalCount)
        assertEquals(0, allProgress[m2.id]?.readCount)
        assertEquals(1, allProgress[m2.id]?.totalCount)

        val singleProgress = repository.observeReadProgress(m1.id).first()
        assertNotNull(singleProgress)
        assertEquals(2, singleProgress?.readCount)
        assertEquals(3, singleProgress?.totalCount)
    }

    @Test
    fun `setChapterRead toggles individual chapter read state and updates manga counters immediately`() = runTest {
        val manga = MangaEntity(id = "src::toggle", sourceId = "src", url = "u", title = "Toggle Manga", inLibrary = true)
        db.mangaDao().upsertManga(manga)
        db.chapterDao().upsertChapters(
            listOf(
                ChapterEntity(id = "t::1", mangaId = manga.id, sourceId = "src", url = "u1", title = "Cap 1", isRead = false, isNew = true),
                ChapterEntity(id = "t::2", mangaId = manga.id, sourceId = "src", url = "u2", title = "Cap 2", isRead = false, isNew = false)
            )
        )

        repository.setChapterRead(manga.id, "t::1", true)
        val afterRead = repository.observeReadProgress(manga.id).first()!!
        assertEquals(1, afterRead.readCount)
        assertEquals(2, afterRead.totalCount)
        assertTrue(db.chapterDao().getChapter("t::1")!!.isRead)
        assertFalse(db.chapterDao().getChapter("t::1")!!.isNew)
        assertEquals(1, db.mangaDao().getManga(manga.id)!!.unreadCount)

        repository.setChapterRead(manga.id, "t::1", false)
        val afterUnread = repository.observeReadProgress(manga.id).first()!!
        assertEquals(0, afterUnread.readCount)
        assertEquals(2, afterUnread.totalCount)
        assertFalse(db.chapterDao().getChapter("t::1")!!.isRead)
        assertEquals(2, db.mangaDao().getManga(manga.id)!!.unreadCount)
    }

    @Test
    fun `markAllChaptersRead updates all chapters atomically and supports undo restoration`() = runTest {
        val manga = MangaEntity(id = "src::all", sourceId = "src", url = "u", title = "All Chapters", inLibrary = true)
        db.mangaDao().upsertManga(manga)
        db.chapterDao().upsertChapters(
            listOf(
                ChapterEntity(id = "a::1", mangaId = manga.id, sourceId = "src", url = "u1", title = "Cap 1", isRead = true, isNew = false),
                ChapterEntity(id = "a::2", mangaId = manga.id, sourceId = "src", url = "u2", title = "Cap 2", isRead = false, isNew = false),
                ChapterEntity(id = "a::3", mangaId = manga.id, sourceId = "src", url = "u3", title = "Cap 3", isRead = false, isNew = true)
            )
        )

        // Mark all as read in a single transaction
        val snapshot = repository.markAllChaptersRead(manga.id, true)
        val allReadProgress = repository.observeReadProgress(manga.id).first()!!
        assertEquals(3, allReadProgress.readCount)
        assertEquals(3, allReadProgress.totalCount)
        assertEquals(0, db.mangaDao().getManga(manga.id)!!.unreadCount)

        // Undo restores exact prior state (including isNew on a::3)
        repository.restoreChaptersReadState(manga.id, snapshot)
        val restoredProgress = repository.observeReadProgress(manga.id).first()!!
        assertEquals(1, restoredProgress.readCount)
        assertEquals(3, restoredProgress.totalCount)
        assertTrue(db.chapterDao().getChapter("a::1")!!.isRead)
        assertFalse(db.chapterDao().getChapter("a::2")!!.isRead)
        assertFalse(db.chapterDao().getChapter("a::3")!!.isRead)
        assertTrue(db.chapterDao().getChapter("a::3")!!.isNew)

        // Mark all read again, then toggle to unmark all
        repository.markAllChaptersRead(manga.id, true)
        repository.markAllChaptersRead(manga.id, false)
        val noneRead = repository.observeReadProgress(manga.id).first()!!
        assertEquals(0, noneRead.readCount)
        assertEquals(3, noneRead.totalCount)
        assertEquals(3, db.mangaDao().getManga(manga.id)!!.unreadCount)
    }

    @Test
    fun `groupedUpdatesFlow groups unread new chapters per favorited manga and auto-removes when read`() = runTest {
        val favOlder = MangaEntity(
            id = "src::fav1",
            sourceId = "src",
            url = "u1",
            title = "Obra Favorita Antiga",
            coverUrl = "https://example.com/cover1.jpg",
            inLibrary = true
        )
        val favNewer = MangaEntity(
            id = "src::fav2",
            sourceId = "src",
            url = "u2",
            title = "Obra Favorita Recente",
            coverUrl = "https://example.com/cover2.jpg",
            inLibrary = true
        )
        val notFav = MangaEntity(
            id = "src::nofav",
            sourceId = "src",
            url = "u3",
            title = "Obra Não Favoritada",
            inLibrary = false
        )
        db.mangaDao().upsertManga(favOlder)
        db.mangaDao().upsertManga(favNewer)
        db.mangaDao().upsertManga(notFav)

        db.chapterDao().upsertChapters(
            listOf(
                // favOlder: 2 new unread + 1 old unread + 1 new already read => should show count = 2
                ChapterEntity(id = "f1::c1", mangaId = favOlder.id, sourceId = "src", url = "u", title = "Cap 1", isNew = false, isRead = false, discoveredAt = 1000L),
                ChapterEntity(id = "f1::c2", mangaId = favOlder.id, sourceId = "src", url = "u", title = "Cap 2", isNew = true, isRead = true, discoveredAt = 2000L),
                ChapterEntity(id = "f1::c3", mangaId = favOlder.id, sourceId = "src", url = "u", title = "Cap 3", isNew = true, isRead = false, discoveredAt = 3000L),
                ChapterEntity(id = "f1::c4", mangaId = favOlder.id, sourceId = "src", url = "u", title = "Cap 4", isNew = true, isRead = false, discoveredAt = 4000L),

                // favNewer: 1 new unread with newer timestamp => should appear FIRST with count = 1
                ChapterEntity(id = "f2::c1", mangaId = favNewer.id, sourceId = "src", url = "u", title = "Cap 10", isNew = true, isRead = false, discoveredAt = 9000L),

                // notFav: new unread chapter must NOT appear because inLibrary = false
                ChapterEntity(id = "nf::c1", mangaId = notFav.id, sourceId = "src", url = "u", title = "Cap 1", isNew = true, isRead = false, discoveredAt = 10000L)
            )
        )

        val initialUpdates = repository.groupedUpdatesFlow.first()
        assertEquals(2, initialUpdates.size)
        assertEquals(favNewer.id, initialUpdates[0].mangaId)
        assertEquals(1, initialUpdates[0].newChaptersCount)
        assertEquals(favOlder.id, initialUpdates[1].mangaId)
        assertEquals(2, initialUpdates[1].newChaptersCount)

        // Marking the single new chapter of favNewer as read automatically removes favNewer from groupedUpdatesFlow
        repository.setChapterRead(favNewer.id, "f2::c1", true)
        val afterReadingNewer = repository.groupedUpdatesFlow.first()
        assertEquals(1, afterReadingNewer.size)
        assertEquals(favOlder.id, afterReadingNewer[0].mangaId)
        assertEquals(2, afterReadingNewer[0].newChaptersCount)

        // Marking one of favOlder's new chapters as read decrements count to 1
        repository.setChapterRead(favOlder.id, "f1::c3", true)
        val afterPartialRead = repository.groupedUpdatesFlow.first()
        assertEquals(1, afterPartialRead.size)
        assertEquals(1, afterPartialRead[0].newChaptersCount)

        // Marking all chapters of favOlder as read automatically empties the Updates list
        repository.markAllChaptersRead(favOlder.id, true)
        val afterMarkAll = repository.groupedUpdatesFlow.first()
        assertTrue(afterMarkAll.isEmpty())
    }

    @Test
    fun `default background schedule uses NetworkType CONNECTED and notifications handle single, multi and zero updates`() {
        val defaultSettings = UserSettings()
        assertTrue(defaultSettings.updateIntervalHours > 0)
        assertFalse(defaultSettings.updateWifiOnly)
        assertTrue(defaultSettings.notificationsEnabled)

        val defaultRequest = LibraryUpdateWorker.buildPeriodicWorkRequest(
            intervalHours = defaultSettings.updateIntervalHours,
            wifiOnly = defaultSettings.updateWifiOnly
        )
        assertEquals(NetworkType.CONNECTED, defaultRequest.workSpec.constraints.requiredNetworkType)

        val app = context as Application
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val shadowNm = shadowOf(nm)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        NotificationHelper.createChannels(context)

        // Zero new chapters => no notification dispatched
        NotificationHelper.showNewChaptersNotification(
            context = context,
            newCount = 0,
            sampleTitles = emptyList(),
            updatedMangaCounts = emptyMap()
        )
        assertEquals(0, shadowNm.allNotifications.size)

        // Single manga update => 1 concise notification (not group summary)
        NotificationHelper.showNewChaptersNotification(
            context = context,
            newCount = 2,
            sampleTitles = listOf("Solo Leveling"),
            updatedMangaCounts = mapOf("Solo Leveling" to 2)
        )
        assertEquals(1, shadowNm.allNotifications.size)
        val singleNotif = shadowNm.allNotifications.first()
        assertEquals(0, singleNotif.flags and Notification.FLAG_GROUP_SUMMARY)
        assertNull(singleNotif.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES))

        // Multi-manga update => grouped children + InboxStyle summary notification
        nm.cancelAll()
        NotificationHelper.showNewChaptersNotification(
            context = context,
            newCount = 5,
            sampleTitles = listOf("One Piece", "Chainsaw Man"),
            updatedMangaCounts = mapOf("One Piece" to 3, "Chainsaw Man" to 2)
        )
        val multiPosted = shadowNm.allNotifications
        assertEquals(3, multiPosted.size)
        val summary = multiPosted.first { (it.flags and Notification.FLAG_GROUP_SUMMARY) != 0 }
        val inboxLines = summary.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        assertNotNull(inboxLines)
        assertEquals(2, inboxLines?.size)
    }
}
