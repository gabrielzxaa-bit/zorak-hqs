package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.data.network.AdBlockEngine
import com.example.data.network.DnsProvider
import com.example.data.network.NetworkClient
import com.example.data.sources.JsonConfigSource
import com.example.data.sources.SearchFilters
import com.example.data.sources.SourceDefinition
import com.example.data.sources.impl.MangaFireSource
import com.example.data.sources.impl.NexusToonsSource
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SitesIntegrationTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun createTestNetworkClient(): NetworkClient = NetworkClient(
        adBlockEngine = AdBlockEngine(initialDefaultHosts = emptyList()),
        initialDnsProvider = DnsProvider.SYSTEM_DNS,
        allowLocalhostForTesting = true
    )

    @Test
    fun `mangalivre asset JSON parses catalog, search, details, custom chapter-box and trimmed reader images`() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val rawAsset = context.assets.open("sources/mangalivre.json").bufferedReader().use { it.readText() }
        val bundledDef = json.decodeFromString<SourceDefinition>(rawAsset)
        assertEquals("mangalivre", bundledDef.id)
        assertEquals("https://mangalivre.to", bundledDef.baseUrl)
        assertEquals("pt-br", bundledDef.language)
        assertTrue(bundledDef.enabled)

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path == "/manga/page/1/?m_orderby=views" || path == "/manga/page/1/?m_orderby=latest" ->
                        MockResponse().setResponseCode(200).setBody(
                            """
                            <html><body>
                              <div class="page-item-detail manga">
                                <div class="item-thumb">
                                  <a href="/manga/solo-leveling/"><img src="/wp-content/uploads/solo-175x238.webp" /></a>
                                </div>
                                <div class="post-title"><h3><a href="/manga/solo-leveling/">Solo Leveling</a></h3></div>
                              </div>
                              <div class="nav-links"><div class="nav-previous"><a href="/manga/page/2/?m_orderby=views">Older Posts</a></div></div>
                            </body></html>
                            """.trimIndent()
                        )
                    path == "/page/1/?s=solo&post_type=wp-manga" ->
                        MockResponse().setResponseCode(200).setBody(
                            """
                            <html><body>
                              <div class="c-tabs-item__content">
                                <div class="tab-thumb"><a href="/manga/solo-leveling/"><img src="/wp-content/uploads/solo-193x278.webp" /></a></div>
                                <div class="tab-summary"><div class="post-title"><h3><a href="/manga/solo-leveling/">Solo Leveling</a></h3></div></div>
                              </div>
                            </body></html>
                            """.trimIndent()
                        )
                    path == "/manga/solo-leveling/" ->
                        MockResponse().setResponseCode(200).setBody(
                            """
                            <html><body>
                              <div class="post-title"><h1>Solo Leveling</h1></div>
                              <div class="summary_image"><img src="/wp-content/uploads/solo-cover.webp" /></div>
                              <div class="author-content"><a href="#">Chugong</a></div>
                              <div class="artist-content"><a href="#">Jang Sung-Rak</a>, <a href="#">REDICE Studio</a></div>
                              <div class="description-summary"><div class="summary__content"><p>O caçador mais fraco desperta.</p></div></div>
                              <div class="post-status">
                                <div class="post-content_item">
                                  <div class="summary-heading"><h5>Lançamento</h5></div>
                                  <div class="summary-content"><a href="#">2018</a></div>
                                </div>
                                <div class="post-content_item">
                                  <div class="summary-heading"><h5>Status</h5></div>
                                  <div class="summary-content">Completo</div>
                                </div>
                              </div>
                              <div class="genres-content"><a href="#">Ação</a><a href="#">Fantasia</a></div>
                              <div class="listing-chapters-wrap">
                                <div class="chapter-box">
                                  <a href="/manga/solo-leveling/capitulo-200-final/">Capitulo 200 Final</a>
                                  <div class="chapter-date">20 de julho de 2025</div>
                                </div>
                                <div class="chapter-box">
                                  <a href="/manga/solo-leveling/capitulo-199/">Capitulo 199</a>
                                  <div class="chapter-date">19 de julho de 2025</div>
                                </div>
                              </div>
                            </body></html>
                            """.trimIndent()
                        )
                    path == "/manga/solo-leveling/capitulo-200-final/" ->
                        MockResponse().setResponseCode(200).setBody(
                            """
                            <html><body>
                              <div class="reading-content">
                                <div class="page-break"><img id="image-0" src=" /wp-content/uploads/WP-manga/data/ch200/001.webp" class="wp-manga-chapter-img"></div>
                                <div class="page-break"><img id="image-1" src=" /wp-content/uploads/WP-manga/data/ch200/002.webp" class="wp-manga-chapter-img"></div>
                              </div>
                            </body></html>
                            """.trimIndent()
                        )
                    path.startsWith("/wp-content/uploads/WP-manga/data/ch200/") ->
                        MockResponse().setResponseCode(200).setHeader("Content-Type", "image/webp").setBody("RIFFWEBP")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val networkClient = createTestNetworkClient()
            val testSource = JsonConfigSource(
                definition = bundledDef.copy(
                    baseUrl = base,
                    headers = mapOf("Referer" to "$base/")
                ),
                networkClient = networkClient
            )

            val popular = testSource.getPopular(1)
            assertEquals(1, popular.items.size)
            assertTrue(popular.hasNextPage)
            assertEquals("Solo Leveling", popular.items[0].title)

            val latest = testSource.getLatest(1)
            assertEquals(1, latest.items.size)

            val search = testSource.search("solo", 1)
            assertEquals(1, search.items.size)
            assertEquals("$base/manga/solo-leveling/", search.items[0].url)

            val details = testSource.getMangaDetails(search.items[0].url)
            assertEquals("Solo Leveling", details.title)
            assertEquals("Chugong", details.author)
            assertTrue(details.artist.contains("Jang Sung-Rak"))
            assertEquals("Completo", details.status)
            assertEquals(listOf("Ação", "Fantasia"), details.genres)

            val chapters = testSource.getChapters(search.items[0].url)
            assertEquals(2, chapters.size)
            assertEquals(200f, chapters[0].chapterNumber, 0.001f)
            assertTrue(chapters[0].uploadedAt > 0L)

            val pages = testSource.getPageUrls(chapters[0].url)
            assertEquals(2, pages.size)
            assertEquals("$base/wp-content/uploads/WP-manga/data/ch200/001.webp", pages[0].imageUrl)
            assertEquals("$base/", pages[0].headers["Referer"])

            val probe = networkClient.probeUrl(pages[0].imageUrl, pages[0].headers)
            assertEquals(200, probe.code)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `nexusToonsSource decodes OrionCrypto payloads and parses popular, search, details, public chapters and pages`() = runTest {
        val encryptedDetailPayload = NexusToonsSource.OrionCryptoDecoder.encrypt(
            keyIndex = 2,
            plaintext = """
                {
                  "id": 68,
                  "slug": "pico-marcial",
                  "title": "Pico Marcial",
                  "coverImage": "https://img.nx-toons.xyz/covers/pico.png",
                  "author": "Momo",
                  "artist": "Pikapi",
                  "description": "Jornada nas artes marciais.",
                  "status": "ongoing",
                  "categories": [
                    {"category": {"name": "Ação"}},
                    {"category": {"name": "Artes Marciais"}}
                  ],
                  "chapters": [
                    {"id": 194901, "number": "3863", "title": "VIP Early", "accessLevel": "vip", "coinCost": 10, "createdAt": "2026-01-29T19:47:05Z"},
                    {"id": 194900, "number": "3862", "title": null, "accessLevel": "public", "coinCost": 0, "createdAt": "2026-01-28T19:47:05Z"},
                    {"id": 194899, "number": "3861", "title": "Batalha Final", "accessLevel": "public", "coinCost": 0, "createdAt": "2026-01-27T19:47:05Z"}
                  ]
                }
            """.trimIndent()
        )
        val server = MockWebServer()
        lateinit var base: String
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/api/mangas?") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "data": [
                            {"id": 68, "slug": "pico-marcial", "title": "Pico Marcial", "coverImage": "/covers/pico.png", "status": "ongoing"}
                          ],
                          "page": 1,
                          "pages": 5,
                          "total": 120
                        }
                        """.trimIndent()
                    )
                    path == "/api/manga/pico-marcial" -> MockResponse().setResponseCode(200).setBody(
                        """{"d":"$encryptedDetailPayload","k":2,"v":2}"""
                    )
                    path == "/api/chapter/194900" -> {
                        val encPages = NexusToonsSource.OrionCryptoDecoder.encrypt(
                            keyIndex = 4,
                            plaintext = """
                                {
                                  "id": 194900,
                                  "pages": [
                                    {"imageUrl": "$base/pages/002.webp", "pageNumber": 2},
                                    {"imageUrl": "$base/pages/001.webp", "pageNumber": 1}
                                  ]
                                }
                            """.trimIndent()
                        )
                        MockResponse().setResponseCode(200).setBody("""{"d":"$encPages","k":4,"v":2}""")
                    }
                    path.startsWith("/pages/") ->
                        MockResponse().setResponseCode(200).setHeader("Content-Type", "image/webp").setBody("WEBP")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            base = server.url("/").toString().trimEnd('/')
            val networkClient = createTestNetworkClient()
            val source = NexusToonsSource(networkClient = networkClient, apiBaseUrl = base)

            val popular = source.getPopular(1)
            assertEquals(1, popular.items.size)
            assertTrue(popular.hasNextPage)
            assertEquals("Pico Marcial", popular.items[0].title)
            assertEquals("$base/covers/pico.png", popular.items[0].coverUrl)

            val search = source.search("Pico", 1, SearchFilters())
            assertEquals(1, search.items.size)

            val details = source.getMangaDetails(popular.items[0].url)
            assertEquals("Pico Marcial", details.title)
            assertEquals("Momo", details.author)
            assertEquals("Em andamento", details.status)
            assertEquals(listOf("Ação", "Artes Marciais"), details.genres)

            val chapters = source.getChapters(popular.items[0].url)
            assertEquals(2, chapters.size) // VIP chapter filtered out
            assertEquals(3862f, chapters[0].chapterNumber, 0.001f)
            assertEquals("Cap. 3862", chapters[0].title)
            assertEquals("Cap. 3861 — Batalha Final", chapters[1].title)
            assertTrue(chapters[0].uploadedAt > 0L)

            val pages = source.getPageUrls(chapters[0].url)
            assertEquals(2, pages.size)
            // Must be sorted by pageNumber ascending
            assertEquals("$base/pages/001.webp", pages[0].imageUrl)
            assertEquals("$base/pages/002.webp", pages[1].imageUrl)
            assertEquals("$base/", pages[0].headers["Referer"])

            val probe = networkClient.probeUrl(pages[0].imageUrl, pages[0].headers)
            assertEquals(200, probe.code)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `mangaFireSource signs vrf parameters and parses catalog, details, paginated chapters and pages`() = runTest {
        val recordedUrls = mutableListOf<String>()
        val server = MockWebServer()
        lateinit var base: String
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                recordedUrls.add(path)
                val vrf = request.requestUrl?.queryParameter("vrf")
                if (path.startsWith("/api/") && vrf.isNullOrBlank()) {
                    return MockResponse().setResponseCode(403)
                }
                return when {
                    path.startsWith("/api/titles?") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "items": [
                            {
                              "hid": "52x0",
                              "slug": "solo-leveling",
                              "title": "Solo Leveling",
                              "status": "finished",
                              "poster": {"medium": "https://s.mfcdn.nl/poster/solo@300.webp"}
                            }
                          ],
                          "meta": {"lastPage": 2, "hasNext": true}
                        }
                        """.trimIndent()
                    )
                    path.startsWith("/api/titles/52x0/chapters?") -> {
                        val page = request.requestUrl?.queryParameter("page") ?: "1"
                        if (page == "1") {
                            MockResponse().setResponseCode(200).setBody(
                                """
                                {
                                  "items": [
                                    {"id": 6015407, "number": 200, "name": "Final", "language": "pt-br", "type": "unofficial", "createdAt": 1763536582}
                                  ],
                                  "meta": {"lastPage": 2, "hasNext": true}
                                }
                                """.trimIndent()
                            )
                        } else {
                            MockResponse().setResponseCode(200).setBody(
                                """
                                {
                                  "items": [
                                    {"id": 6015406, "number": 199, "name": "", "language": "pt-br", "type": "unofficial", "createdAt": 1763450182}
                                  ],
                                  "meta": {"lastPage": 2, "hasNext": false}
                                }
                                """.trimIndent()
                            )
                        }
                    }
                    path.startsWith("/api/titles/52x0?") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "data": {
                            "hid": "52x0",
                            "slug": "solo-leveling",
                            "title": "Solo Leveling",
                            "status": "finished",
                            "poster": {"large": "https://s.mfcdn.nl/poster/solo.webp"},
                            "synopsisHtml": "<p>Um caçador <b>rank E</b> desperta.</p>",
                            "authors": [{"title": "Chugong"}],
                            "artists": [{"title": "DUBU"}],
                            "genres": [{"title": "Action"}],
                            "themes": [{"title": "Dungeon"}]
                          }
                        }
                        """.trimIndent()
                    )
                    path.startsWith("/api/chapters/6015407?") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "data": {
                            "pages": [
                              {"url": "$base/mf/page1.jpg"},
                              {"url": "$base/mf/page2.jpg"}
                            ]
                          }
                        }
                        """.trimIndent()
                    )
                    path.startsWith("/mf/") ->
                        MockResponse().setResponseCode(200).setHeader("Content-Type", "image/jpeg").setBody("JPEG")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            base = server.url("/").toString().trimEnd('/')
            val networkClient = createTestNetworkClient()
            val source = MangaFireSource(
                networkClient = networkClient,
                preferredLanguageProvider = { "pt-br" },
                apiBaseUrl = base
            )

            // Verify deterministic VRF signing produces non-blank URL-safe token without padding
            val signedUrl = source.buildSignedApiUrl("/titles/52x0")
            assertTrue(signedUrl.contains("vrf="))
            assertFalse(signedUrl.substringAfter("vrf=").contains("="))

            val popular = source.getPopular(1)
            assertEquals(1, popular.items.size)
            assertTrue(popular.hasNextPage)
            assertEquals("$base/title/52x0-solo-leveling", popular.items[0].url)

            val search = source.search("Solo Leveling", 1, SearchFilters(language = "pt-br"))
            assertEquals(1, search.items.size)
            assertTrue(recordedUrls.last().contains("keyword=Solo"))

            val details = source.getMangaDetails(popular.items[0].url)
            assertEquals("Solo Leveling", details.title)
            assertEquals("Chugong", details.author)
            assertEquals("DUBU", details.artist)
            assertEquals("Concluído", details.status)
            assertEquals("Um caçador rank E desperta.", details.description)
            assertEquals(listOf("Action", "Dungeon"), details.genres)

            val chapters = source.getChapters(popular.items[0].url)
            assertEquals(2, chapters.size)
            assertEquals("Cap. 200 — Final", chapters[0].title)
            assertEquals(200f, chapters[0].chapterNumber, 0.001f)
            assertEquals(1763536582_000L, chapters[0].uploadedAt)

            val pages = source.getPageUrls(chapters[0].url)
            assertEquals(2, pages.size)
            assertEquals("$base/mf/page1.jpg", pages[0].imageUrl)
            assertEquals("$base/", pages[0].headers["Referer"])

            val probe = networkClient.probeUrl(pages[0].imageUrl, pages[0].headers)
            assertEquals(200, probe.code)
        } finally {
            server.shutdown()
        }
    }
}
