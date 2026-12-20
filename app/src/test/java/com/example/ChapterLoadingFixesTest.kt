package com.example

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.webkit.CookieManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import coil.request.CachePolicy
import com.example.data.local.ChapterEntity
import com.example.data.local.MangaEntity
import com.example.data.local.ReadingDirection
import com.example.data.local.TomoBirdDatabase
import com.example.data.local.UserSettings
import com.example.data.network.AdBlockEngine
import com.example.data.network.AdBlockInterceptor
import com.example.data.network.AntiBotChallengeException
import com.example.data.network.DnsProvider
import com.example.data.network.NetworkClient
import com.example.data.network.WebViewFetchResult
import com.example.data.network.WebViewHtmlFetcher
import com.example.data.repository.MangaRepository
import com.example.data.repository.StorageManager
import com.example.data.sources.JsonConfigSource
import com.example.data.sources.ScriptPageExtractor
import com.example.data.sources.SourceDefinition
import com.example.data.sources.SourcePage
import com.example.data.sources.SourcePreset
import com.example.data.sources.SourceRegistry
import com.example.ui.screens.reader.DisplayReaderPage
import com.example.ui.screens.reader.PageImageProcessor
import com.example.ui.screens.reader.buildHighQualityPageImageRequest
import kotlinx.coroutines.test.runTest
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.jsoup.Jsoup
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.net.InetAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChapterLoadingFixesTest {

    @After
    fun tearDown() {
        runCatching { CookieManager.getInstance().removeAllCookies(null) }
    }

    private fun createValidPngBytes(): ByteArray {
        val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun createTestNetworkClient(
        adBlockEngine: AdBlockEngine = AdBlockEngine(initialDefaultHosts = emptyList()),
        webViewHtmlFetcher: WebViewHtmlFetcher? = null
    ): NetworkClient = NetworkClient(
        adBlockEngine = adBlockEngine,
        initialDnsProvider = DnsProvider.SYSTEM_DNS,
        allowLocalhostForTesting = true,
        initialWebViewHtmlFetcher = webViewHtmlFetcher
    )

    @Test
    fun `script fallback extracts ts_reader run images when static HTML has no img tags`() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                <html>
                  <head><title>Cap 10</title></head>
                  <body>
                    <div id="readerarea"></div>
                    <script>
                      ts_reader.run({
                        "blog_hash": "xyz",
                        "sources": [
                          {
                            "source": "Servidor 1",
                            "images": [
                              "https:\/\/cdn.leitor.example\/cap-10\/001.webp",
                              "//cdn.leitor.example/cap-10/002.jpg",
                              "/uploads/cap 10/003.png"
                            ]
                          }
                        ]
                      });
                    </script>
                  </body>
                </html>
                """.trimIndent()
            )
        )
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val chapterUrl = "$base/manga/obra/cap-10/"
            val source = JsonConfigSource(
                definition = SourceDefinition(
                    id = "themesia_js_test",
                    name = "Themesia JS",
                    baseUrl = base,
                    preset = SourcePreset.MANGASTREAM
                ),
                networkClient = createTestNetworkClient()
            )

            val pages = source.getPageUrls(chapterUrl)
            assertEquals(3, pages.size)
            assertEquals("https://cdn.leitor.example/cap-10/001.webp", pages[0].imageUrl)
            assertEquals("https://cdn.leitor.example/cap-10/002.jpg", pages[1].imageUrl)
            assertEquals("$base/uploads/cap%2010/003.png", pages[2].imageUrl)
            assertEquals(chapterUrl, pages[0].headers["Referer"])
            assertEquals(NetworkClient.IMAGE_ACCEPT_HEADER, pages[0].headers["Accept"])
            assertEquals(UserSettings.DEFAULT_USER_AGENT, pages[0].headers["User-Agent"])
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `script fallback supports chapter_preloaded_images, JS pages array and __NEXT_DATA__`() {
        val chapterUrl = "https://site.example/manga/demo/cap-5/"

        val madaraPreloadDoc = Jsoup.parse(
            """
            <html><body>
              <div class="reading-content"></div>
              <script>
                var chapter_preloaded_images = {
                  "1": "https:\/\/img.site.example\/ch5\/page2.webp",
                  "0": "https:\/\/img.site.example\/ch5\/page1.webp"
                };
              </script>
            </body></html>
            """.trimIndent(),
            chapterUrl
        )
        assertEquals(
            listOf(
                "https://img.site.example/ch5/page1.webp",
                "https://img.site.example/ch5/page2.webp"
            ),
            ScriptPageExtractor.extractImageUrls(madaraPreloadDoc, chapterUrl)
        )

        val jsArrayDoc = Jsoup.parse(
            """
            <html><body>
              <script>
                const pages = [
                  {"url": "data:image/gif;base64,R0lGODlhAQAB"},
                  {"url": "/img/loading.gif"},
                  {"url": "//cdn.site.example/ch5/01.jpg"},
                  {"src": "/media/ch5/02.png"}
                ];
              </script>
            </body></html>
            """.trimIndent(),
            chapterUrl
        )
        assertEquals(
            listOf(
                "https://cdn.site.example/ch5/01.jpg",
                "https://site.example/media/ch5/02.png"
            ),
            ScriptPageExtractor.extractImageUrls(jsArrayDoc, chapterUrl)
        )

        val nextDataDoc = Jsoup.parse(
            """
            <html><body>
              <script id="__NEXT_DATA__" type="application/json">
                {
                  "props": {
                    "pageProps": {
                      "chapter": {
                        "chapterImages": [
                          {"imageUrl": "https://cdn.next.example/pages/1.avif"},
                          {"imageUrl": "https://cdn.next.example/pages/2.avif"}
                        ]
                      }
                    }
                  }
                }
              </script>
            </body></html>
            """.trimIndent(),
            chapterUrl
        )
        assertEquals(
            listOf(
                "https://cdn.next.example/pages/1.avif",
                "https://cdn.next.example/pages/2.avif"
            ),
            ScriptPageExtractor.extractImageUrls(nextDataDoc, chapterUrl)
        )
    }

    @Test
    fun `offscreen WebView fallback recovers pages on HTTP 403 and throws AntiBotChallengeException on captcha`() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(403).setBody("<html><title>Just a moment...</title></html>"))
        server.enqueue(MockResponse().setResponseCode(403).setBody("<html><title>Just a moment...</title></html>"))
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val chapterUrl = "$base/manga/obra/cap-1/"

            // 1. Offscreen WebView resolves JS challenge and returns post-JS DOM
            val resolvingClient = createTestNetworkClient(
                webViewHtmlFetcher = WebViewHtmlFetcher { url, _, _ ->
                    WebViewFetchResult(
                        html = """
                            <html><body>
                              <div class="reading-content">
                                <img class="wp-manga-chapter-img" src="/rendered/01.webp" />
                                <img class="wp-manga-chapter-img" src="/rendered/02.webp" />
                              </div>
                            </body></html>
                        """.trimIndent(),
                        finalUrl = url,
                        isChallengePage = false
                    )
                }
            )
            val resolvingSource = JsonConfigSource(
                definition = SourceDefinition(
                    id = "cf_resolvable",
                    name = "CF Resolvable",
                    baseUrl = base,
                    preset = SourcePreset.MADARA_WP
                ),
                networkClient = resolvingClient
            )
            val pages = resolvingSource.getPageUrls(chapterUrl)
            assertEquals(2, pages.size)
            assertEquals("$base/rendered/01.webp", pages[0].imageUrl)
            assertEquals("$base/rendered/02.webp", pages[1].imageUrl)

            // 2. Offscreen WebView hits interactive Turnstile/CAPTCHA -> throws AntiBotChallengeException
            val blockedClient = createTestNetworkClient(
                webViewHtmlFetcher = WebViewHtmlFetcher { url, _, _ ->
                    WebViewFetchResult(
                        html = "<html><title>Just a moment...</title><body><div class=\"cf-turnstile\"></div></body></html>",
                        finalUrl = url,
                        isChallengePage = true
                    )
                }
            )
            val blockedSource = JsonConfigSource(
                definition = SourceDefinition(
                    id = "cf_captcha",
                    name = "CF Captcha",
                    baseUrl = base,
                    preset = SourcePreset.MADARA_WP
                ),
                networkClient = blockedClient
            )

            var caught: Throwable? = null
            try {
                blockedSource.getPageUrls(chapterUrl)
            } catch (t: Throwable) {
                caught = t
            }
            assertTrue("Expected AntiBotChallengeException, got $caught", caught is AntiBotChallengeException)
            assertEquals(chapterUrl, (caught as AntiBotChallengeException).challengeUrl)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `image download propagates Referer, Chrome Mobile User-Agent, Accept image header and CookieManager cf_clearance`() = runTest {
        val pngBytes = createValidPngBytes()
        val recordedRequests = mutableListOf<RecordedRequest>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                recordedRequests.add(request)
                return when (request.path) {
                    "/redirect/page-1.png" -> MockResponse()
                        .setResponseCode(302)
                        .setHeader("Location", "/cdn/page-1.png")
                    "/cdn/page-1.png" -> MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Type", "image/png")
                        .setBody(Buffer().write(pngBytes))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val chapterUrl = "$base/manga/obra/cap-7/"
            val imageUrl = "$base/redirect/page-1.png"

            // Simulate WebView saving Cloudflare clearance & session cookies into Android CookieManager
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setCookie(base, "cf_clearance=cf_token_xyz; Path=/")
            cm.setCookie(base, "session_id=reader_session_42; Path=/")
            cm.flush()

            val networkClient = createTestNetworkClient()
            val processor = PageImageProcessor(networkClient)
            val sourcePage = SourcePage(
                index = 0,
                imageUrl = imageUrl,
                headers = mapOf(
                    "Referer" to chapterUrl,
                    "Accept" to "application/json", // must be replaced with image/* Accept
                    "Origin" to "https://different-origin.example"
                )
            )
            val displayPage = DisplayReaderPage(
                key = "ch7_p0",
                sourcePage = sourcePage,
                originalIndex = 0
            )

            val processed = processor.loadProcessedPage(
                page = displayPage,
                autoCrop = false,
                autoSplit = false,
                direction = ReadingDirection.RTL
            )
            assertNotNull("Expected decoded bitmap after redirect", processed)
            assertEquals(4, processed!!.bitmap.width)
            assertEquals(2, recordedRequests.size)

            val finalReq = recordedRequests.last()
            assertEquals("/cdn/page-1.png", finalReq.path)
            assertEquals(chapterUrl, finalReq.getHeader("Referer"))
            assertEquals(UserSettings.DEFAULT_USER_AGENT, finalReq.getHeader("User-Agent"))
            assertEquals(NetworkClient.IMAGE_ACCEPT_HEADER, finalReq.getHeader("Accept"))
            assertNull("Internal AdBlock bypass header must never leak over the wire", finalReq.getHeader(NetworkClient.HEADER_SKIP_ADBLOCK))
            assertNull("Origin should be stripped on simple image GET requests", finalReq.getHeader("Origin"))
            val cookieHeader = finalReq.getHeader("Cookie").orEmpty()
            assertTrue("Expected cf_clearance cookie to be sent, got: $cookieHeader", cookieHeader.contains("cf_clearance=cf_token_xyz"))
            assertTrue("Expected session_id cookie to be sent, got: $cookieHeader", cookieHeader.contains("session_id=reader_session_42"))

            // Verify Coil ImageRequest also carries required image headers and bypasses cache on retry
            val context = ApplicationProvider.getApplicationContext<Context>()
            val initialCoilReq = buildHighQualityPageImageRequest(context, sourcePage, retryNonce = 0)
            assertEquals(chapterUrl, initialCoilReq.headers["Referer"])
            assertEquals(NetworkClient.IMAGE_ACCEPT_HEADER, initialCoilReq.headers["Accept"])
            assertEquals(UserSettings.DEFAULT_USER_AGENT, initialCoilReq.headers["User-Agent"])
            assertEquals("1", initialCoilReq.headers[NetworkClient.HEADER_SKIP_ADBLOCK])
            assertEquals(CachePolicy.ENABLED, initialCoilReq.memoryCachePolicy)

            val retryCoilReq = buildHighQualityPageImageRequest(context, sourcePage, retryNonce = 1)
            assertEquals(CachePolicy.WRITE_ONLY, retryCoilReq.memoryCachePolicy)
            assertEquals(CachePolicy.WRITE_ONLY, retryCoilReq.diskCachePolicy)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `pageImageProcessor never caches HTML error responses and succeeds on subsequent retry`() = runTest {
        val pngBytes = createValidPngBytes()
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/html; charset=utf-8")
                .setBody("<html><body>Checking your browser...</body></html>")
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "image/png")
                .setBody(Buffer().write(pngBytes))
        )
        server.start()
        try {
            val imageUrl = server.url("/pages/01.png").toString()
            val processor = PageImageProcessor(createTestNetworkClient())
            val page = DisplayReaderPage(
                key = "retry_test_p0",
                sourcePage = SourcePage(index = 0, imageUrl = imageUrl),
                originalIndex = 0
            )

            // First attempt returns HTML instead of image -> must fail cleanly and NOT poison rawBytesCache
            val firstAttempt = processor.loadProcessedPage(page, autoCrop = false, autoSplit = false, direction = ReadingDirection.RTL)
            assertNull(firstAttempt)

            // Second attempt hits network again and decodes valid PNG
            val secondAttempt = processor.loadProcessedPage(page, autoCrop = false, autoSplit = false, direction = ReadingDirection.RTL)
            assertNotNull(secondAttempt)
            assertEquals(4, secondAttempt!!.bitmap.width)
            assertEquals(2, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `adBlockEngine and adBlockInterceptor never block legitimate source CDNs or chapter page image requests`() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "image/webp").setBody("WEBP_DATA"))
            server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "image/webp").setBody("CDN_DATA"))

            val engine = AdBlockEngine(
                initialDefaultHosts = listOf(
                    "doubleclick.net",
                    "uploads.mangadex.org", // built-in protected CDN must NEVER be blocked
                    "img.custom-cdn.example" // hostile/accidental hosts entry for a chapter CDN
                )
            )

            // Built-in manga CDNs are never blocked even if present in default/remote hosts lists
            assertFalse(engine.shouldBlockHost("uploads.mangadex.org"))
            assertFalse(engine.shouldBlockHost("cmdxd98sb0x3yprd.mangadex.network"))
            assertTrue(engine.shouldBlockHost("ads.doubleclick.net"))

            val loopbackDns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    listOf(InetAddress.getByName("127.0.0.1"))
            }
            val client = OkHttpClient.Builder()
                .dns(loopbackDns)
                .addInterceptor(AdBlockInterceptor(engine))
                .build()

            // 1. Ad network is still blocked with synthetic 204
            val adReq = Request.Builder().url("http://ads.doubleclick.net:${server.port}/ad.js").build()
            client.newCall(adReq).execute().use { resp ->
                assertEquals(204, resp.code)
                assertEquals("blocked", resp.header(AdBlockInterceptor.HEADER_ADBLOCK_STATUS))
            }
            assertEquals(0, server.requestCount)

            // 2. Chapter image request with HEADER_SKIP_ADBLOCK is NEVER blocked even if host is in hosts list
            val chapterImgReq = Request.Builder()
                .url("http://img.custom-cdn.example:${server.port}/chapter/01.webp")
                .header(NetworkClient.HEADER_SKIP_ADBLOCK, "1")
                .build()
            client.newCall(chapterImgReq).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("WEBP_DATA", resp.body?.string())
            }
            val recordedImgReq = server.takeRequest()
            assertNull(recordedImgReq.getHeader(NetworkClient.HEADER_SKIP_ADBLOCK))

            // 3. Registering a source CDN as protected prevents blocking on regular requests too
            engine.registerProtectedHost("https://img.custom-cdn.example/chapter/01.webp")
            assertFalse(engine.shouldBlockHost("img.custom-cdn.example"))
            val cdnReq = Request.Builder()
                .url("http://img.custom-cdn.example:${server.port}/chapter/02.webp")
                .build()
            client.newCall(cdnReq).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("CDN_DATA", resp.body?.string())
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `mangaRepository loadChapterPages replaces JSON Accept header with image Accept and protects page CDN hosts`() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"pages":["https://cdn-pages.partner-host.example/ch/001.webp"]}"""
            )
        )
        server.start()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, TomoBirdDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val adBlock = AdBlockEngine(initialDefaultHosts = listOf("cdn-pages.partner-host.example"))
            assertTrue(adBlock.shouldBlockHost("cdn-pages.partner-host.example"))

            val networkClient = createTestNetworkClient(adBlockEngine = adBlock)
            val registry = SourceRegistry(
                context = context,
                sourceConfigDao = db.sourceConfigDao(),
                networkClient = networkClient,
                preferredLanguageProvider = { "pt-br" }
            )
            registry.initialize()

            registry.saveJsonSource(
                """
                {
                  "id": "api_json_reader_test",
                  "name": "API Reader Test",
                  "baseUrl": "$base",
                  "preset": "JSON_API",
                  "headers": {
                    "Accept": "application/json",
                    "Referer": "$base/"
                  },
                  "selectors": {
                    "jsonPagesPath": "pages"
                  }
                }
                """.trimIndent()
            ).getOrThrow()

            val mangaId = "api_json_reader_test::$base/manga/1"
            val chapterId = "api_json_reader_test::$base/api/chapter/99"
            db.mangaDao().upsertManga(
                MangaEntity(
                    id = mangaId,
                    sourceId = "api_json_reader_test",
                    url = "$base/manga/1",
                    title = "Obra Teste"
                )
            )
            db.chapterDao().upsertChapters(
                listOf(
                    ChapterEntity(
                        id = chapterId,
                        mangaId = mangaId,
                        sourceId = "api_json_reader_test",
                        url = "$base/api/chapter/99",
                        title = "Cap 99",
                        chapterNumber = 99f
                    )
                )
            )

            val repo = MangaRepository(
                context = context,
                db = db,
                sourceRegistry = registry,
                storageManager = StorageManager(context)
            )

            val pages = repo.loadChapterPages(chapterId).getOrThrow()
            assertEquals(1, pages.size)
            assertEquals(NetworkClient.IMAGE_ACCEPT_HEADER, pages[0].headers["Accept"])
            assertEquals("$base/", pages[0].headers["Referer"])
            assertFalse(
                "Chapter CDN host must be protected from AdBlock after loadChapterPages",
                adBlock.shouldBlockHost("cdn-pages.partner-host.example")
            )
        } finally {
            db.close()
            server.shutdown()
        }
    }
}
