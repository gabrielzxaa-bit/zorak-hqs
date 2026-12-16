package com.example

import com.example.data.network.AdBlockEngine
import com.example.data.network.AdBlockInterceptor
import com.example.data.network.DnsProvider
import com.example.data.network.DnsProviderFactory
import com.example.data.network.NetworkClient
import com.example.ui.screens.webview.WebViewNavigationPolicy
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.dnsoverhttps.DnsOverHttps
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress

class AdBlockAndDnsTest {

    @Test
    fun `adBlockEngine matches exact domain and arbitrary subdomains without partial suffix false positives`() {
        val engine = AdBlockEngine(
            initialDefaultHosts = listOf("doubleclick.net", "popads.net", "exoclick.com")
        )

        assertTrue(engine.shouldBlockHost("doubleclick.net"))
        assertTrue(engine.shouldBlockHost("pubads.g.doubleclick.net"))
        assertTrue(engine.shouldBlockHost("STATS.G.DOUBLECLICK.NET."))
        assertTrue(engine.shouldBlockUrl("https://c1.popads.net/pop.js?v=1"))
        assertTrue(engine.shouldBlockUrl("https://syndication.exoclick.com/ads.php"))

        // Must NOT match partial suffix or unrelated domains
        assertFalse(engine.shouldBlockHost("notdoubleclick.net"))
        assertFalse(engine.shouldBlockHost("doubleclick.net.example.org"))
        assertFalse(engine.shouldBlockHost("mangadex.org"))
        assertFalse(engine.shouldBlockUrl("https://uploads.mangadex.org/data/page1.jpg"))
    }

    @Test
    fun `whitelist takes precedence over default hosts and user blacklist`() {
        val engine = AdBlockEngine(
            initialDefaultHosts = listOf("doubleclick.net", "adsterra.com"),
            initialBlacklist = listOf("custom-tracker.example"),
            initialWhitelist = listOf("safe.doubleclick.net", "custom-tracker.example")
        )

        assertFalse(engine.shouldBlockHost("safe.doubleclick.net"))
        assertFalse(engine.shouldBlockHost("cdn.safe.doubleclick.net"))
        assertTrue(engine.shouldBlockHost("ads.doubleclick.net"))
        assertFalse(engine.shouldBlockHost("custom-tracker.example"))
        assertTrue(engine.shouldBlockHost("adsterra.com"))
    }

    @Test
    fun `adBlockEngine respects enabled toggle and tracks persisted counter`() {
        var lastPersisted = -1L
        val engine = AdBlockEngine(
            initialDefaultHosts = listOf("popcash.net"),
            initialBlockedCount = 5L,
            onBlockedCountPersisted = { lastPersisted = it }
        )

        assertEquals(5L, engine.blockedCount.value)
        assertTrue(engine.shouldBlockHost("cdn.popcash.net"))
        assertEquals(6L, engine.recordBlock())
        assertEquals(6L, engine.blockedCount.value)
        assertEquals(6L, lastPersisted)

        engine.isEnabled = false
        assertFalse(engine.shouldBlockHost("cdn.popcash.net"))

        engine.resetBlockedCount()
        assertEquals(0L, engine.blockedCount.value)
        assertEquals(0L, lastPersisted)
    }

    @Test
    fun `parseHostsText supports hosts format, ABP format, plain domains and ignores comments`() {
        val raw = """
            # Comment line
            ! AdGuard comment
            [Adblock Plus 2.0]
            127.0.0.1 localhost
            0.0.0.0 doubleclick.net # inline comment
            127.0.0.1 popads.net popcash.net
            ||exoclick.com^
            ||monetag.com^${'$'}third-party
            @@||allowed.example.com^
            adsterra.com
        """.trimIndent()

        val parsed = AdBlockEngine.parseHostsText(raw)
        assertTrue("doubleclick.net" in parsed)
        assertTrue("popads.net" in parsed)
        assertTrue("popcash.net" in parsed)
        assertTrue("exoclick.com" in parsed)
        assertTrue("monetag.com" in parsed)
        assertTrue("adsterra.com" in parsed)
        assertFalse("localhost" in parsed)
        assertFalse("allowed.example.com" in parsed)
    }

    @Test
    fun `default hosts asset file exists and contains key manga ad networks`() {
        val assetFile = File("src/main/assets/adblock/default_hosts.txt")
        assertTrue("default_hosts.txt must exist at ${assetFile.path}", assetFile.exists())

        val engine = AdBlockEngine()
        val count = engine.loadDefaultHostsFromText(assetFile.readText(Charsets.UTF_8))
        assertTrue("Expected at least 50 curated ad domains, found $count", count >= 50)

        assertTrue(engine.shouldBlockHost("pagead2.googlesyndication.com"))
        assertTrue(engine.shouldBlockHost("pubads.g.doubleclick.net"))
        assertTrue(engine.shouldBlockHost("a.realsrv.com"))
        assertTrue(engine.shouldBlockHost("c2.popads.net"))
        assertTrue(engine.shouldBlockHost("cdn.popcash.net"))
        assertTrue(engine.shouldBlockHost("adserver.juicyads.com"))
        assertTrue(engine.shouldBlockHost("cdn.propellerads.com"))
        assertTrue(engine.shouldBlockHost("pl1.adsterra.com"))
        assertTrue(engine.shouldBlockHost("jsc.mgid.com"))
        assertTrue(engine.shouldBlockHost("trc.taboola.com"))
        assertTrue(engine.shouldBlockHost("widgets.outbrain.com"))
        assertTrue(engine.shouldBlockHost("ads.monetag.com"))
        assertFalse(engine.shouldBlockHost("mangadex.org"))
        assertFalse(engine.shouldBlockHost("challenges.cloudflare.com"))
    }

    @Test
    fun `adBlockInterceptor returns synthetic HTTP 204 for blocked hosts and forwards allowed requests`() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("manga-content"))
            server.enqueue(MockResponse().setResponseCode(200).setBody("whitelisted-content"))

            val engine = AdBlockEngine(
                initialDefaultHosts = listOf("doubleclick.net", "popads.net"),
                initialWhitelist = listOf("safe.popads.net")
            )

            val localLoopbackDns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    listOf(InetAddress.getByName("127.0.0.1"))
            }
            val client = OkHttpClient.Builder()
                .dns(localLoopbackDns)
                .addInterceptor(AdBlockInterceptor(engine))
                .build()

            // 1. Blocked subdomain must return synthetic 204 without hitting MockWebServer
            val blockedReq = Request.Builder()
                .url("http://ads.doubleclick.net:${server.port}/banner.js")
                .build()
            client.newCall(blockedReq).execute().use { resp ->
                assertEquals(204, resp.code)
                assertEquals("blocked", resp.header(AdBlockInterceptor.HEADER_ADBLOCK_STATUS))
                assertEquals("", resp.body?.string().orEmpty())
            }
            assertEquals(0, server.requestCount)
            assertEquals(1L, engine.blockedCount.value)

            // 2. Allowed manga host must reach MockWebServer and return 200
            val allowedReq = Request.Builder()
                .url("http://mangadex.org:${server.port}/chapter/1")
                .build()
            client.newCall(allowedReq).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("manga-content", resp.body?.string())
            }
            assertEquals(1, server.requestCount)
            assertEquals(1L, engine.blockedCount.value)

            // 3. Whitelisted subdomain of a blocked root must also pass through
            val whitelistedReq = Request.Builder()
                .url("http://safe.popads.net:${server.port}/ok")
                .build()
            client.newCall(whitelistedReq).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("whitelisted-content", resp.body?.string())
            }
            assertEquals(2, server.requestCount)
            assertEquals(1L, engine.blockedCount.value)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `dnsProviderFactory creates expected DoH instances and NetworkClient switches DNS live`() {
        assertTrue(DnsProviderFactory.createDns(DnsProvider.ADGUARD_DEFAULT) is DnsOverHttps)
        assertTrue(DnsProviderFactory.createDns(DnsProvider.ADGUARD_FAMILY) is DnsOverHttps)
        assertTrue(DnsProviderFactory.createDns(DnsProvider.CLOUDFLARE_SECURITY) is DnsOverHttps)
        assertSame(Dns.SYSTEM, DnsProviderFactory.createDns(DnsProvider.SYSTEM_DNS))
        assertSame(Dns.SYSTEM, DnsProviderFactory.createDns(DnsProvider.CUSTOM_DOH, "http://invalid-not-https.example/dns"))
        assertTrue(DnsProviderFactory.createDns(DnsProvider.CUSTOM_DOH, "https://dns.quad9.net/dns-query") is DnsOverHttps)

        assertTrue(DnsProviderFactory.isValidDohUrl("https://dns.adguard-dns.com/dns-query"))
        assertFalse(DnsProviderFactory.isValidDohUrl("http://dns.adguard-dns.com/dns-query"))
        assertFalse(DnsProviderFactory.isValidDohUrl("not-a-url"))

        val client = NetworkClient(initialDnsProvider = DnsProvider.ADGUARD_DEFAULT)
        val initialDns = client.switchableDns.current()
        assertTrue(initialDns is DnsOverHttps)

        client.configureDns(DnsProvider.SYSTEM_DNS)
        assertSame(Dns.SYSTEM, client.switchableDns.current())

        client.configureDns(DnsProvider.CLOUDFLARE_SECURITY)
        val updatedDns = client.switchableDns.current()
        assertTrue(updatedDns is DnsOverHttps)
        assertNotSame(initialDns, updatedDns)

        // Loopback hostnames must always delegate to system DNS rather than failing in DoH private-host guard
        val loopbackAddresses = client.switchableDns.lookup("localhost")
        assertTrue(loopbackAddresses.isNotEmpty())
        assertTrue(loopbackAddresses.all { it.isLoopbackAddress })
    }

    @Test
    fun `webViewNavigationPolicy allows source and cloudflare challenge while blocking ads and popups`() {
        val engine = AdBlockEngine(initialDefaultHosts = listOf("popads.net", "exoclick.com"))
        val sourceHost = "www.mangasite.example"

        // Allowed hosts: source, subdomains, root without www, and challenges.cloudflare.com
        assertFalse(
            WebViewNavigationPolicy.shouldBlockNavigation(
                targetUrl = "https://www.mangasite.example/manga/one-piece",
                sourceHost = sourceHost,
                adBlockEngine = engine,
                blockExternalPopups = true
            )
        )
        assertFalse(
            WebViewNavigationPolicy.shouldBlockNavigation(
                targetUrl = "https://cdn.mangasite.example/verify",
                sourceHost = sourceHost,
                adBlockEngine = engine,
                blockExternalPopups = true
            )
        )
        assertFalse(
            WebViewNavigationPolicy.shouldBlockNavigation(
                targetUrl = "https://challenges.cloudflare.com/turnstile/v0/api.js",
                sourceHost = sourceHost,
                adBlockEngine = engine,
                blockExternalPopups = true
            )
        )

        // Blocked: external pop-up redirect & ad domains
        assertTrue(
            WebViewNavigationPolicy.shouldBlockNavigation(
                targetUrl = "https://external-spam-bet.example/promo",
                sourceHost = sourceHost,
                adBlockEngine = engine,
                blockExternalPopups = true
            )
        )
        assertTrue(
            WebViewNavigationPolicy.shouldBlockNavigation(
                targetUrl = "https://serve.popads.net/click",
                sourceHost = sourceHost,
                adBlockEngine = engine,
                blockExternalPopups = false
            )
        )

        // Resource interception
        assertTrue(
            WebViewNavigationPolicy.shouldInterceptResource(
                resourceUrl = "https://a.exoclick.com/banner.js",
                sourceHost = sourceHost,
                adBlockEngine = engine
            )
        )
        assertFalse(
            WebViewNavigationPolicy.shouldInterceptResource(
                resourceUrl = "https://challenges.cloudflare.com/cdn-cgi/challenge-platform/scripts/jsd/main.js",
                sourceHost = sourceHost,
                adBlockEngine = engine
            )
        )
    }
}
