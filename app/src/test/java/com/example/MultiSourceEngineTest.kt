package com.example

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.SourceConfigDao
import com.example.data.local.SourceConfigEntity
import com.example.data.network.AdBlockEngine
import com.example.data.network.DnsProvider
import com.example.data.network.NetworkClient
import com.example.data.local.TomoBirdDatabase
import com.example.data.repository.MangaRepository
import com.example.data.repository.StorageManager
import com.example.data.sources.JsonConfigSource
import com.example.data.sources.ParsedHttpSource
import com.example.data.sources.SearchFilters
import com.example.data.sources.SourceDefinition
import com.example.data.sources.SourcePreset
import com.example.data.sources.SourceRegistry
import com.example.data.sources.SourceSelectors
import com.example.data.sources.impl.MangaDexSource
import com.example.data.sources.impl.NexusToonsSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MultiSourceEngineTest {

    private fun createTestNetworkClient(): NetworkClient = NetworkClient(
        adBlockEngine = AdBlockEngine(initialDefaultHosts = emptyList()),
        initialDnsProvider = DnsProvider.SYSTEM_DNS,
        allowLocalhostForTesting = true
    )

    @Test
    fun `jsonConfigSource MADARA_WP parses catalog, details, chapters, dates, lazy image fallback and relative URLs`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when {
                    request.path!!.startsWith("/manga/page/1/") -> MockResponse().setResponseCode(200).setBody(
                        """
                        <html><body>
                          <div class="page-item-detail">
                            <div class="item-thumb"><img src="data:image/gif;base64,R0lGODlhAQAB" data-lazy-src="/uploads/solo-cover.jpg" /></div>
                            <div class="post-title"><h3><a href="/manga/solo-leveling/">Solo Leveling</a></h3></div>
                          </div>
                          <div class="page-item-detail">
                            <div class="item-thumb"><img srcset="//cdn.example.org/berserk-300.jpg 300w, //cdn.example.org/berserk-600.jpg 600w" /></div>
                            <div class="post-title"><h3><a href="/manga/berserk/">Berserk</a></h3></div>
                          </div>
                          <a class="nextpostslink" href="/manga/page/2/">Next</a>
                        </body></html>
                        """.trimIndent()
                    )
                    request.path == "/manga/solo-leveling/" -> MockResponse().setResponseCode(200).setBody(
                        """
                        <html><body>
                          <div class="post-title"><h1>Solo Leveling</h1></div>
                          <div class="summary_image"><img data-original="/uploads/solo-full.jpg" /></div>
                          <div class="author-content"><a href="#">Chugong</a></div>
                          <div class="artist-content"><a href="#">DUBU</a></div>
                          <div class="summary__content"><p>Um caçador desperta o Sistema.</p></div>
                          <div class="post-status"><div class="summary-content">Concluído</div></div>
                          <div class="genres-content"><a href="#">Ação</a><a href="#">Fantasia</a></div>
                          <ul>
                            <li class="wp-manga-chapter">
                              <a href="/manga/solo-leveling/cap-179/">Capítulo 179.5 — Epílogo</a>
                              <span class="chapter-release-date">15/03/2025</span>
                            </li>
                            <li class="wp-manga-chapter">
                              <a href="/manga/solo-leveling/cap-178/">Cap. 178</a>
                              <span class="chapter-release-date">2 dias atrás</span>
                            </li>
                          </ul>
                        </body></html>
                        """.trimIndent()
                    )
                    request.path == "/manga/solo-leveling/cap-179/" -> MockResponse().setResponseCode(200).setBody(
                        """
                        <html><body>
                          <div class="reading-content">
                            <img class="wp-manga-chapter-img" src="data:image/svg+xml;base64,abc" data-src="/pages/179/01.jpg" />
                            <img class="wp-manga-chapter-img" data-cfsrc="//cdn.example.org/pages/179/02.webp" />
                            <img class="wp-manga-chapter-img" src="https://img.example.org/pages/179/03.png" />
                          </div>
                        </body></html>
                        """.trimIndent()
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val source = JsonConfigSource(
                definition = SourceDefinition(
                    id = "madara_test",
                    name = "Madara Test",
                    baseUrl = base,
                    preset = SourcePreset.MADARA_WP,
                    popularPath = "/manga/page/{page}/?m_orderby=views",
                    latestPath = "/manga/page/{page}/?m_orderby=latest",
                    searchPath = "/page/{page}/?s={query}&post_type=wp-manga"
                ),
                networkClient = createTestNetworkClient()
            )

            val popular = source.getPopular(1)
            assertEquals(2, popular.items.size)
            assertTrue(popular.hasNextPage)
            assertEquals("Solo Leveling", popular.items[0].title)
            assertEquals("$base/manga/solo-leveling/", popular.items[0].url)
            assertEquals("$base/uploads/solo-cover.jpg", popular.items[0].coverUrl)
            assertEquals("https://cdn.example.org/berserk-300.jpg", popular.items[1].coverUrl)

            val details = source.getMangaDetails(popular.items[0].url)
            assertEquals("Solo Leveling", details.title)
            assertEquals("Chugong", details.author)
            assertEquals("DUBU", details.artist)
            assertEquals("Concluído", details.status)
            assertEquals(listOf("Ação", "Fantasia"), details.genres)
            assertEquals("$base/uploads/solo-full.jpg", details.coverUrl)

            val chapters = source.getChapters(popular.items[0].url)
            assertEquals(2, chapters.size)
            assertEquals(179.5f, chapters[0].chapterNumber, 0.001f)
            assertTrue("Expected parsed chapter date > 0", chapters[0].uploadedAt > 0L)
            assertEquals(178f, chapters[1].chapterNumber, 0.001f)
            assertTrue("Expected relative chapter date > 0", chapters[1].uploadedAt > 0L)

            val pages = source.getPageUrls(chapters[0].url)
            assertEquals(3, pages.size)
            assertEquals("$base/pages/179/01.jpg", pages[0].imageUrl)
            assertEquals("https://cdn.example.org/pages/179/02.webp", pages[1].imageUrl)
            assertEquals("https://img.example.org/pages/179/03.png", pages[2].imageUrl)
            assertEquals(chapters[0].url, pages[0].headers["Referer"])
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `jsonConfigSource MANGASTREAM extracts clean div_tt titles without outer badge text`() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                <html><body>
                  <div class="bsx">
                    <a href="/manga/omniscient-reader/" title="Omniscient Reader">
                      <img data-src="/img/orv.jpg" />
                      <div class="tt">Omniscient Reader</div>
                      <span class="epxs">Cap 220</span>
                      <span class="numscore">9.8</span>
                    </a>
                  </div>
                </body></html>
                """.trimIndent()
            )
        )
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val source = JsonConfigSource(
                definition = SourceDefinition(
                    id = "themesia_test",
                    name = "Themesia Test",
                    baseUrl = base,
                    preset = SourcePreset.MANGASTREAM,
                    popularPath = "/manga/?page={page}&order=popular"
                ),
                networkClient = createTestNetworkClient()
            )

            val result = source.getPopular(1)
            assertEquals(1, result.items.size)
            assertEquals("Omniscient Reader", result.items[0].title)
            assertEquals("$base/manga/omniscient-reader/", result.items[0].url)
            assertEquals("$base/img/orv.jpg", result.items[0].coverUrl)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `jsonConfigSource GENERIC_CSS supports custom selectors and custom chapter regex`() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                <html><body>
                  <article class="card">
                    <a class="link" href="/obra/42">Vagabond</a>
                    <img class="poster" data-url="/covers/vagabond.webp" />
                  </article>
                </body></html>
                """.trimIndent()
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                <html><body>
                  <div class="ep-row"><a href="/ler/42/327">Volume 37 - Ato 327</a></div>
                </body></html>
                """.trimIndent()
            )
        )
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val source = JsonConfigSource(
                definition = SourceDefinition(
                    id = "generic_test",
                    name = "Generic Test",
                    baseUrl = base,
                    preset = SourcePreset.GENERIC_CSS,
                    popularPath = "/catalogo?p={page}",
                    selectors = SourceSelectors(
                        listItem = "article.card",
                        listTitle = "a.link",
                        listUrl = "a.link",
                        listCover = "img.poster",
                        chapterItem = "div.ep-row",
                        chapterTitle = "a",
                        chapterUrl = "a",
                        chapterNumberRegex = "Ato\\s*([0-9]+)"
                    )
                ),
                networkClient = createTestNetworkClient()
            )

            val catalog = source.getPopular(1)
            assertEquals(1, catalog.items.size)
            assertEquals("Vagabond", catalog.items[0].title)
            assertEquals("$base/covers/vagabond.webp", catalog.items[0].coverUrl)

            val chapters = source.getChapters(catalog.items[0].url)
            assertEquals(1, chapters.size)
            assertEquals(327f, chapters[0].chapterNumber, 0.001f)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `jsonConfigSource JSON_API parses catalog, details, chapters and pages end-to-end`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when {
                    request.path == "/api/popular?page=1" -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "hasNextPage": true,
                          "data": [
                            {"title": "Kingdom", "url": "/api/manga/kingdom", "cover": "/covers/kingdom.jpg"}
                          ]
                        }
                        """.trimIndent()
                    )
                    request.path == "/api/manga/kingdom" -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "data": {
                            "title": "Kingdom",
                            "cover": "/covers/kingdom-hd.jpg",
                            "author": "Yasuhisa Hara",
                            "artist": "Yasuhisa Hara",
                            "description": "Unificação da China antiga.",
                            "status": "Em andamento",
                            "genres": ["Seinen", {"name": "Histórico"}],
                            "chapters": [
                              {"title": "Cap. 800", "url": "/api/chapter/800", "chapter": 800, "publishedAt": "2025-05-01T12:00:00Z"}
                            ]
                          }
                        }
                        """.trimIndent()
                    )
                    request.path == "/api/chapter/800" -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "pages": [
                            "/imgs/800/1.jpg",
                            {"imageUrl": "https://cdn.example.org/imgs/800/2.jpg"}
                          ]
                        }
                        """.trimIndent()
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val source = JsonConfigSource(
                definition = SourceDefinition(
                    id = "json_api_test",
                    name = "JSON API Test",
                    baseUrl = base,
                    preset = SourcePreset.JSON_API,
                    popularPath = "/api/popular?page={page}",
                    selectors = SourceSelectors(
                        jsonItemsPath = "data",
                        jsonDetailsPath = "data",
                        jsonChaptersPath = "data.chapters",
                        jsonPagesPath = "pages"
                    )
                ),
                networkClient = createTestNetworkClient()
            )

            val catalog = source.getPopular(1)
            assertEquals(1, catalog.items.size)
            assertTrue(catalog.hasNextPage)
            assertEquals("$base/api/manga/kingdom", catalog.items[0].url)

            val details = source.getMangaDetails(catalog.items[0].url)
            assertEquals("Kingdom", details.title)
            assertEquals("Yasuhisa Hara", details.author)
            assertEquals("Unificação da China antiga.", details.description)
            assertEquals(listOf("Seinen", "Histórico"), details.genres)
            assertEquals("$base/covers/kingdom-hd.jpg", details.coverUrl)

            val chapters = source.getChapters(catalog.items[0].url)
            assertEquals(1, chapters.size)
            assertEquals(800f, chapters[0].chapterNumber, 0.001f)
            assertTrue(chapters[0].uploadedAt > 0L)

            val pages = source.getPageUrls(chapters[0].url)
            assertEquals(2, pages.size)
            assertEquals("$base/imgs/800/1.jpg", pages[0].imageUrl)
            assertEquals("https://cdn.example.org/imgs/800/2.jpg", pages[1].imageUrl)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `mangaDexSource parses popular, latest, search filters, details, chapters prioritizing pt-br and at-home pages`() = runTest {
        val recordedPaths = mutableListOf<String>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                recordedPaths.add(path)
                return when {
                    path.startsWith("/manga?") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "total": 40,
                          "data": [
                            {
                              "id": "m-123",
                              "attributes": {
                                "title": {"en": "One Piece", "pt-br": "One Piece BR"},
                                "status": "ongoing"
                              },
                              "relationships": [
                                {"type": "cover_art", "attributes": {"fileName": "cover.jpg"}}
                              ]
                            }
                          ]
                        }
                        """.trimIndent()
                    )
                    path.startsWith("/manga/m-123?") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "data": {
                            "id": "m-123",
                            "attributes": {
                              "title": {"en": "One Piece"},
                              "description": {"pt-br": "Aventura pirata.", "en": "Pirate adventure."},
                              "status": "ongoing",
                              "tags": [
                                {"attributes": {"name": {"en": "Adventure"}}}
                              ]
                            },
                            "relationships": [
                              {"type": "cover_art", "attributes": {"fileName": "cover.jpg"}},
                              {"type": "author", "attributes": {"name": "Eiichiro Oda"}},
                              {"type": "artist", "attributes": {"name": "Eiichiro Oda"}}
                            ]
                          }
                        }
                        """.trimIndent()
                    )
                    path.startsWith("/manga/m-123/feed?") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "total": 3,
                          "data": [
                            {
                              "id": "ch-en",
                              "attributes": {
                                "chapter": "10",
                                "volume": "2",
                                "title": "English Release",
                                "translatedLanguage": "en",
                                "pages": 20,
                                "externalUrl": null,
                                "publishAt": "2025-04-01T10:00:00+00:00"
                              },
                              "relationships": [
                                {"type": "scanlation_group", "attributes": {"name": "EN Group"}}
                              ]
                            },
                            {
                              "id": "ch-pt",
                              "attributes": {
                                "chapter": "10",
                                "volume": "2",
                                "title": "Lançamento BR",
                                "translatedLanguage": "pt-br",
                                "pages": 20,
                                "externalUrl": null,
                                "publishAt": "2025-04-01T09:00:00+00:00"
                              },
                              "relationships": [
                                {"type": "scanlation_group", "attributes": {"name": "Scan BR"}}
                              ]
                            },
                            {
                              "id": "ch-ext",
                              "attributes": {
                                "chapter": "11",
                                "title": "External Only",
                                "translatedLanguage": "en",
                                "pages": 0,
                                "externalUrl": "https://mangaplus.shueisha.co.jp/viewer/123",
                                "publishAt": "2025-04-02T09:00:00+00:00"
                              },
                              "relationships": []
                            }
                          ]
                        }
                        """.trimIndent()
                    )
                    path == "/at-home/server/ch-pt" -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "baseUrl": "https://uploads.mangadex.org",
                          "chapter": {
                            "hash": "abc123",
                            "data": ["p1.png", "p2.png"],
                            "dataSaver": ["s1.jpg"]
                          }
                        }
                        """.trimIndent()
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val source = MangaDexSource(
                networkClient = createTestNetworkClient(),
                preferredLanguageProvider = { "pt-br" },
                apiBaseUrl = server.url("/").toString()
            )

            val pop = source.getPopular(1)
            assertEquals(1, pop.items.size)
            assertTrue(pop.hasNextPage)
            assertEquals("One Piece BR", pop.items[0].title)
            assertEquals("https://uploads.mangadex.org/covers/m-123/cover.jpg.256.jpg", pop.items[0].coverUrl)
            assertTrue(recordedPaths.last().contains("availableTranslatedLanguage[]=pt-br"))
            assertTrue(recordedPaths.last().contains("hasAvailableChapters=true"))

            val latest = source.getLatest(1)
            assertEquals(1, latest.items.size)
            assertTrue(recordedPaths.last().contains("order[latestUploadedChapter]=desc"))

            val search = source.search(
                query = "One Piece",
                page = 1,
                filters = SearchFilters(status = "ongoing", language = "en", sortBy = "relevance")
            )
            assertEquals(1, search.items.size)
            assertTrue(recordedPaths.last().contains("title=One+Piece"))
            assertTrue(recordedPaths.last().contains("status[]=ongoing"))
            assertTrue(recordedPaths.last().contains("availableTranslatedLanguage[]=en"))
            assertTrue(recordedPaths.last().contains("order[relevance]=desc"))

            val details = source.getMangaDetails("m-123")
            assertEquals("Aventura pirata.", details.description)
            assertEquals("Eiichiro Oda", details.author)
            assertEquals(listOf("Adventure"), details.genres)

            val chapters = source.getChapters("m-123")
            // Capítulo 11 existe somente como link externo: permanece, sinalizado no título.
            assertEquals(3, chapters.size)
            assertEquals("ch-ext", chapters[0].url)
            assertTrue(chapters[0].title.contains("(externo)"))
            assertEquals("ch-pt", chapters[1].url) // pt-br prioritized over en for same chapter number
            assertEquals("ch-en", chapters[2].url)
            assertTrue(recordedPaths.last().contains("includeExternalUrl=1"))
            assertTrue(recordedPaths.last().contains("includeEmptyPages=1"))

            val pages = source.getPageUrls("ch-pt")
            assertEquals(2, pages.size)
            assertEquals("https://uploads.mangadex.org/data/abc123/p1.png", pages[0].imageUrl)
            assertEquals("https://mangadex.org/", pages[0].headers["Referer"])
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `sourceRegistry initializes assets, syncs enabled state into definitionJson, guards native IDs and handles import-export`() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val fakeDao = FakeSourceConfigDao()
        val registry = SourceRegistry(
            context = context,
            sourceConfigDao = fakeDao,
            networkClient = createTestNetworkClient(),
            preferredLanguageProvider = { "pt-br" }
        )

        registry.initialize()

        // Native sources (MangaDex, NexusToons) + bundled mangalivre.json + template must be registered
        assertNotNull(registry.getSourceById(MangaDexSource.SOURCE_ID))
        assertNotNull(registry.getSourceById(NexusToonsSource.SOURCE_ID))
        assertNull(registry.getSourceById("mangafire"))
        assertNotNull(registry.getSourceById("mangalivre"))
        assertNotNull(registry.getSourceById("template_madara_example"))
        assertEquals(3, registry.getActiveSources().size) // template is disabled by default

        // Enabling custom source must sync both Room column and definitionJson
        registry.setSourceEnabled("template_madara_example", true)
        val updatedEntity = fakeDao.getSource("template_madara_example")!!
        assertTrue(updatedEntity.enabled)
        val parsedDef = registry.json.decodeFromString<SourceDefinition>(updatedEntity.definitionJson)
        assertTrue("definitionJson.enabled should stay in sync", parsedDef.enabled)

        // Must reject overwriting native source ID
        val overwriteAttempt = registry.saveJsonSource(
            """{"id":"mangadex_native","name":"Fake","baseUrl":"https://evil.example"}"""
        )
        assertTrue(overwriteAttempt.isFailure)

        // Must reject invalid baseUrl during bundle import
        val invalidUrlImport = registry.importJsonBundle(
            """[{"id":"bad_url","name":"Bad","baseUrl":"ftp://invalid.example"}]"""
        )
        assertTrue(invalidUrlImport.isFailure)

        // Wrapper bundle import { "sources": [...] } + export roundtrip
        val wrapperImport = registry.importJsonBundle(
            """
            {
              "sources": [
                {"id": "site_a", "name": "Site A", "baseUrl": "https://site-a.example", "preset": "MADARA_WP"},
                {"id": "site_b", "name": "Site B", "baseUrl": "https://site-b.example", "preset": "MANGASTREAM"}
              ]
            }
            """.trimIndent()
        )
        assertEquals(2, wrapperImport.getOrThrow())
        assertNotNull(registry.getSourceById("site_a"))
        assertNotNull(registry.getSourceById("site_b"))

        val exportedJson = registry.exportAllCustomSourcesJson()
        assertTrue(exportedJson.contains("site_a"))
        assertTrue(exportedJson.contains("site_b"))
        assertFalse("Native source should not be exported as custom JSON", exportedJson.contains("mangadex_native"))
    }

    @Test
    fun `globalSearch runs across active sources in parallel and isolates failing source with WebView URL`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when {
                    request.path!!.startsWith("/ok/search") -> MockResponse().setResponseCode(200).setBody(
                        """{"data":[{"title":"Chainsaw Man","url":"/manga/csm","cover":"/img/csm.jpg"}]}"""
                    )
                    request.path!!.startsWith("/blocked/search") -> MockResponse().setResponseCode(403)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = Room.inMemoryDatabaseBuilder(context, TomoBirdDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val networkClient = createTestNetworkClient()
            val registry = SourceRegistry(
                context = context,
                sourceConfigDao = db.sourceConfigDao(),
                networkClient = networkClient,
                preferredLanguageProvider = { "pt-br" }
            )
            registry.initialize()
            registry.getActiveSources().forEach { active ->
                registry.setSourceEnabled(active.config.id, false)
            }

            registry.importJsonBundle(
                """
                [
                  {
                    "id": "src_ok",
                    "name": "Fonte OK",
                    "baseUrl": "$base",
                    "preset": "JSON_API",
                    "enabled": true,
                    "displayOrder": 1,
                    "searchPath": "/ok/search?q={query}"
                  },
                  {
                    "id": "src_cf",
                    "name": "Fonte Cloudflare",
                    "baseUrl": "$base",
                    "preset": "JSON_API",
                    "enabled": true,
                    "displayOrder": 2,
                    "searchPath": "/blocked/search?q={query}"
                  }
                ]
                """.trimIndent()
            ).getOrThrow()

            val repo = MangaRepository(
                context = context,
                db = db,
                sourceRegistry = registry,
                storageManager = StorageManager(context)
            )

            val sections = repo.globalSearch("Chainsaw", SearchFilters())
            assertEquals(2, sections.size)

            val okSection = sections.first { it.sourceId == "src_ok" }
            assertEquals("Fonte OK", okSection.sourceName)
            assertEquals(1, okSection.items.size)
            assertEquals("Chainsaw Man", okSection.items[0].title)
            assertEquals(null, okSection.error)
            assertEquals("$base/", okSection.sourceHeaders["Referer"])

            val cfSection = sections.first { it.sourceId == "src_cf" }
            assertEquals("Fonte Cloudflare", cfSection.sourceName)
            assertTrue(cfSection.items.isEmpty())
            assertNotNull(cfSection.error)
            assertTrue(cfSection.requiresWebViewUrl?.contains("/blocked/search") == true)
        } finally {
            db.close()
            server.shutdown()
        }
    }

    @Test
    fun `parsedHttpSource parses relative and formatted chapter dates cleanly`() {
        val now = 1_750_000_000_000L
        assertEquals(now, ParsedHttpSource.parseChapterDate("Hoje", now))
        assertEquals(now - 86_400_000L, ParsedHttpSource.parseChapterDate("yesterday", now))
        assertEquals(now - 3 * 3_600_000L, ParsedHttpSource.parseChapterDate("3 horas atrás", now))
        assertTrue(ParsedHttpSource.parseChapterDate("2025-01-20T15:30:00Z", now) > 0L)
        assertTrue(ParsedHttpSource.parseChapterDate("20/01/2025", now) > 0L)
        assertEquals(0L, ParsedHttpSource.parseChapterDate("sem data", now))
    }

    private class FakeSourceConfigDao : SourceConfigDao {
        private val items = MutableStateFlow<List<SourceConfigEntity>>(emptyList())

        override fun observeAllSources(): Flow<List<SourceConfigEntity>> =
            items.map { list -> list.sortedWith(compareBy<SourceConfigEntity> { it.displayOrder }.thenBy { it.name }) }

        override suspend fun getAllSources(): List<SourceConfigEntity> =
            items.value.sortedWith(compareBy<SourceConfigEntity> { it.displayOrder }.thenBy { it.name })

        override suspend fun getSource(id: String): SourceConfigEntity? =
            items.value.firstOrNull { it.id == id }

        override suspend fun upsertSource(source: SourceConfigEntity) {
            items.value = items.value.filterNot { it.id == source.id } + source
        }

        override suspend fun upsertSources(sources: List<SourceConfigEntity>) {
            val byId = items.value.associateBy { it.id }.toMutableMap()
            sources.forEach { byId[it.id] = it }
            items.value = byId.values.toList()
        }

        override suspend fun setEnabled(id: String, enabled: Boolean, now: Long) {
            items.value = items.value.map { if (it.id == id) it.copy(enabled = enabled, updatedAt = now) else it }
        }

        override suspend fun setDisplayOrder(id: String, order: Int, now: Long) {
            items.value = items.value.map { if (it.id == id) it.copy(displayOrder = order, updatedAt = now) else it }
        }

        override suspend fun deleteCustomSource(id: String) {
            items.value = items.value.filterNot { it.id == id && !it.isNative }
        }

        override suspend fun deleteNativeSource(id: String) {
            items.value = items.value.filterNot { it.id == id && it.isNative }
        }
    }
}
