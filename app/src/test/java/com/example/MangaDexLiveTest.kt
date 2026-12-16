package com.example

import com.example.data.network.AdBlockEngine
import com.example.data.network.DnsProvider
import com.example.data.network.NetworkClient
import com.example.data.sources.SearchFilters
import com.example.data.sources.impl.MangaDexSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Live end-to-end validation against https://api.mangadex.org.
 * Skipped automatically during offline/sandboxed CI runs unless -DrunLiveSourceTests=true is passed.
 */
class MangaDexLiveTest {

    @Test
    fun `mangaDexSource live API end-to-end validation (popular, latest, search pt-br and en, details, chapters, at-home and HTTP 200 page)`() = runBlocking {
        assumeTrue(
            "Skipping live MangaDex API test (pass -DrunLiveSourceTests=true to run against api.mangadex.org)",
            System.getProperty("runLiveSourceTests")?.equals("true", ignoreCase = true) == true
        )

        val networkClient = NetworkClient(
            adBlockEngine = AdBlockEngine(initialDefaultHosts = emptyList()),
            initialDnsProvider = DnsProvider.SYSTEM_DNS
        )
        val source = MangaDexSource(
            networkClient = networkClient,
            preferredLanguageProvider = { "pt-br" }
        )

        val popular = source.getPopular(1)
        assertTrue("getPopular should return mangas", popular.items.isNotEmpty())

        val latest = source.getLatest(1)
        assertTrue("getLatest should return mangas", latest.items.isNotEmpty())

        val searchPtBr = source.search("Solo Leveling", 1, SearchFilters(language = "pt-br"))
        assertTrue("search(pt-br) should return mangas", searchPtBr.items.isNotEmpty())

        val searchEn = source.search("One Piece", 1, SearchFilters(language = "en"))
        assertTrue("search(en) should return mangas", searchEn.items.isNotEmpty())

        // Pick a manga from popular or search that has readable chapters
        val candidates = (popular.items.take(5) + searchPtBr.items.take(3)).distinctBy { it.url }
        var verifiedMangaTitle = ""
        var verifiedPagesCount = 0
        var verifiedImageStatus = 0

        for (candidate in candidates) {
            val details = source.getMangaDetails(candidate.url)
            assertTrue(details.title.isNotBlank())

            val chapters = source.getChapters(candidate.url)
            if (chapters.isEmpty()) continue

            val pages = source.getPageUrls(chapters.first().url)
            if (pages.isEmpty()) continue

            val probe = networkClient.probeUrl(pages.first().imageUrl, pages.first().headers)
            verifiedMangaTitle = details.title
            verifiedPagesCount = pages.size
            verifiedImageStatus = probe.code
            break
        }

        assertTrue("Expected at least one manga with chapters and pages ($verifiedMangaTitle)", verifiedPagesCount > 0)
        assertEquals("Expected HTTP 200 on first chapter page image", 200, verifiedImageStatus)
    }
}
