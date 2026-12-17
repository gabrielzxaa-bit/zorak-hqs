package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.MangaEntity
import com.example.data.local.ReadingStatus
import com.example.data.local.ReadingStatusRules
import com.example.data.local.TomoBirdDatabase
import com.example.data.local.readingStatusEnum
import com.example.data.repository.BackupManga
import com.example.data.sources.CatalogFilterState
import com.example.data.sources.CatalogGenres
import com.example.data.sources.MangaDexFilterQuery
import com.example.data.sources.SearchFilters
import com.example.data.sources.WorkFormat
import com.example.ui.screens.explore.CatalogFeed
import com.example.ui.screens.explore.ExploreUiState
import com.example.ui.screens.explore.effectiveSearchFilters
import com.example.ui.screens.explore.withFilters
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReadingStatusAndCatalogFilterTest {

    private lateinit var db: TomoBirdDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, TomoBirdDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun manga(id: String, inLibrary: Boolean = false, status: String = "READING") = MangaEntity(
        id = id,
        sourceId = "src",
        url = id,
        title = "Obra $id",
        inLibrary = inLibrary,
        readingStatus = status
    )

    // ---------- ReadingStatus ----------

    @Test
    fun readingStatus_labelsAndSafeParsing() {
        assertEquals("Lendo", ReadingStatus.READING.label)
        assertEquals("Concluído", ReadingStatus.COMPLETED.label)
        assertEquals("Desisti", ReadingStatus.DROPPED.label)
        assertEquals(ReadingStatus.COMPLETED, ReadingStatus.fromStorage("COMPLETED"))
        assertEquals(ReadingStatus.DROPPED, ReadingStatus.fromStorage("dropped"))
        assertEquals(ReadingStatus.READING, ReadingStatus.fromStorage(null))
        assertEquals(ReadingStatus.READING, ReadingStatus.fromStorage(""))
        assertEquals(ReadingStatus.READING, ReadingStatus.fromStorage("INVALIDO"))
    }

    @Test
    fun readingStatus_backupSerializationRoundTripAndLegacyPayload() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val encoded = json.encodeToString(
            BackupManga(id = "a", sourceId = "s", url = "u", title = "T", readingStatus = "DROPPED")
        )
        val decoded = json.decodeFromString<BackupManga>(encoded)
        assertEquals("DROPPED", decoded.readingStatus)

        // Backup antigo (.zorak.json sem o campo) cai no padrão READING.
        val legacy = json.decodeFromString<BackupManga>("""{"id":"a","sourceId":"s","url":"u","title":"T"}""")
        assertEquals(ReadingStatus.READING, ReadingStatus.fromStorage(legacy.readingStatus))
    }

    @Test
    fun readingStatus_migrationSqlAddsColumnWithDefaultAndKeepsData() {
        val sqlite = SQLiteDatabase.create(null)
        try {
            sqlite.execSQL("CREATE TABLE mangas (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, inLibrary INTEGER NOT NULL)")
            sqlite.execSQL("INSERT INTO mangas (id, title, inLibrary) VALUES ('m1', 'Antiga', 1)")

            TomoBirdDatabase.MIGRATION_2_3.let {
                assertEquals(2, it.startVersion)
                assertEquals(3, it.endVersion)
            }
            sqlite.execSQL(TomoBirdDatabase.MIGRATION_2_3_SQL)

            sqlite.rawQuery("SELECT title, reading_status FROM mangas WHERE id = 'm1'", null).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("Antiga", c.getString(0))
                assertEquals("READING", c.getString(1))
            }
        } finally {
            sqlite.close()
        }
    }

    @Test
    fun readingStatus_newMangaDefaultsToReading() = runBlocking {
        db.mangaDao().upsertManga(manga("m1"))
        assertEquals(ReadingStatus.READING, db.mangaDao().getManga("m1")!!.readingStatusEnum)
    }

    @Test
    fun readingStatus_persistsExplicitChangeAndEmitsViaFlow() = runBlocking {
        db.mangaDao().upsertManga(manga("m1", inLibrary = true))
        db.mangaDao().setReadingStatus("m1", ReadingStatus.COMPLETED.name)
        assertEquals(ReadingStatus.COMPLETED, db.mangaDao().getManga("m1")!!.readingStatusEnum)

        val library = db.mangaDao().getLibraryList()
        assertEquals(ReadingStatus.COMPLETED, library.single().readingStatusEnum)
    }

    @Test
    fun readingStatus_addToLibraryWithStatusSavesNonLibraryManga() = runBlocking {
        db.mangaDao().upsertManga(manga("m2", inLibrary = false))
        db.mangaDao().addToLibraryWithStatus("m2", addedAt = 123L, status = ReadingStatus.DROPPED.name)
        val saved = db.mangaDao().getManga("m2")!!
        assertTrue(saved.inLibrary)
        assertEquals(123L, saved.addedAt)
        assertEquals(ReadingStatus.DROPPED, saved.readingStatusEnum)
    }

    @Test
    fun readingStatus_passiveUpdatesNeverOverwriteCompletedOrDropped() = runBlocking {
        // Sincronização/abertura de detalhes usa copy() sobre a entidade existente e preserva o status.
        db.mangaDao().upsertManga(manga("m3", inLibrary = true, status = "DROPPED"))
        val current = db.mangaDao().getManga("m3")!!
        db.mangaDao().upsertManga(current.copy(title = "Título atualizado", description = "nova"))
        assertEquals(ReadingStatus.DROPPED, db.mangaDao().getManga("m3")!!.readingStatusEnum)

        ReadingStatus.entries.forEach {
            assertEquals(it, ReadingStatusRules.statusAfterPassiveRefresh(it))
        }
        assertEquals(ReadingStatus.READING, ReadingStatusRules.initialStatusForNewLibraryEntry(null))
        assertEquals(ReadingStatus.COMPLETED, ReadingStatusRules.initialStatusForNewLibraryEntry(ReadingStatus.COMPLETED))
    }

    @Test
    fun readingStatus_droppedIsExcludedFromAutoUpdates() {
        assertTrue(ReadingStatusRules.shouldCheckForUpdates(ReadingStatus.READING))
        assertTrue(ReadingStatusRules.shouldCheckForUpdates(ReadingStatus.COMPLETED))
        assertFalse(ReadingStatusRules.shouldCheckForUpdates(ReadingStatus.DROPPED))

        val library = listOf(
            manga("a", true, "READING"),
            manga("b", true, "DROPPED"),
            manga("c", true, "COMPLETED")
        )
        val checked = library.filter { ReadingStatusRules.shouldCheckForUpdates(it.readingStatusEnum) }.map { it.id }
        assertEquals(listOf("a", "c"), checked)
    }

    // ---------- CatalogFilterState / MangaDex ----------

    @Test
    fun catalogFilter_activeFilterCountCountsFormatsGenresAndStatus() {
        assertEquals(0, CatalogFilterState().activeFilterCount)
        val state = CatalogFilterState(
            formats = setOf(WorkFormat.MANGA, WorkFormat.MANHWA),
            genres = setOf("action", "drama", "sci_fi"),
            status = "ongoing"
        )
        assertEquals(6, state.activeFilterCount)
        assertEquals(0, state.clear().activeFilterCount)
        assertEquals(1, CatalogFilterState().toggleFormat(WorkFormat.COMIC).activeFilterCount)
        assertEquals(0, CatalogFilterState().toggleGenre("action").toggleGenre("action").activeFilterCount)
    }

    @Test
    fun catalogFilter_formatsMapToOriginalLanguages() {
        assertEquals(listOf("ja"), WorkFormat.MANGA.originalLanguages)
        assertEquals(listOf("ko"), WorkFormat.MANHWA.originalLanguages)
        assertEquals(listOf("zh", "zh-hk"), WorkFormat.MANHUA.originalLanguages)
        assertEquals(listOf("en", "pt-br", "fr", "es"), WorkFormat.COMIC.originalLanguages)
    }

    @Test
    fun mangaDexQuery_buildsOriginalLanguageAndIncludedTags() {
        val filters = CatalogFilterState(
            formats = setOf(WorkFormat.MANGA, WorkFormat.MANHWA, WorkFormat.MANHUA),
            genres = setOf("action", "sci_fi", "drama")
        )
        val params = MangaDexFilterQuery.params(filters)
        assertEquals(
            listOf("ja", "ko", "zh", "zh-hk"),
            params.filter { it.first == "originalLanguage[]" }.map { it.second }
        )
        assertEquals(
            setOf(
                "391b0423-d847-456f-aff0-8b0cfc03066b",
                "256c8bd9-4904-4360-bf4f-508a76d67183",
                "b9af3a63-f058-46de-a9a0-e0c13906197a"
            ),
            params.filter { it.first == "includedTags[]" }.map { it.second }.toSet()
        )
        assertTrue(params.contains("includedTagsMode" to "AND"))

        val query = MangaDexFilterQuery.queryString(filters)
        assertTrue(query.contains("&originalLanguage[]=ja"))
        assertTrue(query.contains("&originalLanguage[]=ko"))
        assertTrue(query.contains("&originalLanguage[]=zh-hk"))
        assertTrue(query.contains("&includedTags[]=391b0423-d847-456f-aff0-8b0cfc03066b"))
        assertTrue(query.contains("&includedTagsMode=AND"))
    }

    @Test
    fun mangaDexQuery_emptyFiltersProduceNoParams() {
        assertTrue(MangaDexFilterQuery.params(CatalogFilterState()).isEmpty())
        assertEquals("", MangaDexFilterQuery.queryString(CatalogFilterState(status = "ongoing")))
    }

    @Test
    fun mangaDexQuery_usesRemoteTagIdsWithFallbackForMissingOnes() {
        val mapped = MangaDexFilterQuery.mapTagsByName(mapOf("action" to "remote-action-id", "Unknown" to "x"))
        assertEquals("remote-action-id", mapped["action"])
        assertEquals(CatalogGenres.byKey("drama")!!.fallbackTagId, mapped["drama"])
        val query = MangaDexFilterQuery.queryString(CatalogFilterState(genres = setOf("action")), mapped)
        assertEquals("&includedTags[]=remote-action-id&includedTagsMode=AND", query)
    }

    @Test
    fun catalogGenres_haveAllRequiredPtBrCategories() {
        val labels = CatalogGenres.all.map { it.label }
        listOf(
            "Ação", "Aventura", "Comédia", "Drama", "Fantasia", "Ficção Científica", "Romance", "Suspense",
            "Terror", "Mistério", "Isekai", "Artes Marciais", "Slice of Life", "Sobrenatural", "Psicológico",
            "Esportes", "Histórico", "Mecha", "Escolar"
        ).forEach { assertTrue("Falta $it", it in labels) }
        assertEquals(CatalogGenres.all.size, CatalogGenres.all.map { it.key }.toSet().size)
    }

    @Test
    fun exploreFilters_applyingFiltersResetsPaginationAndGrid() {
        assertEquals(0, MangaDexFilterQuery.offsetForPage(1, 24))
        assertEquals(48, MangaDexFilterQuery.offsetForPage(3, 24))

        val before = ExploreUiState(
            currentPage = 4,
            hasNextPage = true,
            isLoadingMore = true,
            errorMessage = "falha antiga"
        )
        val filters = SearchFilters(catalog = CatalogFilterState(genres = setOf("drama")))
        val after = before.withFilters(filters)
        assertEquals(1, after.currentPage)
        assertEquals(0, MangaDexFilterQuery.offsetForPage(after.currentPage, 24))
        assertTrue(after.catalogItems.isEmpty())
        assertFalse(after.hasNextPage)
        assertFalse(after.isLoadingMore)
        assertEquals(null, after.errorMessage)
        assertEquals(1, after.filters.catalog.activeFilterCount)

        val cleared = after.withFilters(SearchFilters())
        assertEquals(0, cleared.filters.catalog.activeFilterCount)
        assertEquals(1, cleared.currentPage)
    }

    @Test
    fun exploreFilters_sortAndStatusComeFromFeedAndCatalog() {
        val filters = SearchFilters(catalog = CatalogFilterState(status = "completed"))
        assertEquals("popular", effectiveSearchFilters(CatalogFeed.POPULAR, "", filters).sortBy)
        assertEquals("latest", effectiveSearchFilters(CatalogFeed.LATEST, "", filters).sortBy)
        assertEquals("relevance", effectiveSearchFilters(CatalogFeed.SEARCH, "naruto", filters).sortBy)
        assertEquals("completed", effectiveSearchFilters(CatalogFeed.POPULAR, "", filters).status)
        assertNotNull(effectiveSearchFilters(CatalogFeed.POPULAR, "", filters).catalog)
    }
}
