package com.example

import com.example.data.network.AdBlockEngine
import com.example.data.network.DnsProvider
import com.example.data.network.NetworkClient
import com.example.data.sources.JsonConfigSource
import com.example.data.sources.MangaSource
import com.example.data.sources.SearchFilters
import com.example.data.sources.SourceDefinition
import com.example.data.sources.impl.MangaFireSource
import com.example.data.sources.impl.NexusToonsSource
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Real live integration tests for all SITES.md sources (MangaLivre, NexusToons, MangaFire).
 * Skipped automatically during offline/sandboxed runs unless -DrunLiveSourceTests=true is passed.
 */
class SitesLiveIntegrationTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun assumeLiveTestsEnabled() {
        assumeTrue(
            "Skipping live site integration tests (pass -DrunLiveSourceTests=true to run against real sites)",
            System.getProperty("runLiveSourceTests")?.equals("true", ignoreCase = true) == true
        )
    }

    private fun createLiveNetworkClient(): NetworkClient = NetworkClient(
        adBlockEngine = AdBlockEngine(initialDefaultHosts = emptyList()),
        initialDnsProvider = DnsProvider.SYSTEM_DNS
    )

    private suspend fun verifySourceEndToEnd(
        source: MangaSource,
        networkClient: NetworkClient,
        searchQuery: String
    ) {
        val popular = source.getPopular(1)
        assertTrue("${source.name}: getPopular(1) should return items", popular.items.isNotEmpty())

        val latest = source.getLatest(1)
        assertTrue("${source.name}: getLatest(1) should return items", latest.items.isNotEmpty())

        val search = source.search(searchQuery, 1, SearchFilters(language = "pt-br"))
        assertTrue("${source.name}: search('$searchQuery') should return items", search.items.isNotEmpty())

        val candidates = (latest.items.take(3) + search.items.take(3) + popular.items.take(3))
            .distinctBy { it.url }

        var verifiedTitle = ""
        var verifiedChapterCount = 0
        var verifiedPagesCount = 0
        var verifiedImageStatus = 0
        var lastError: String? = null

        for (candidate in candidates) {
            try {
                val details = source.getMangaDetails(candidate.url)
                if (details.title.isBlank()) continue

                val chapters = source.getChapters(candidate.url)
                if (chapters.isEmpty()) continue

                for (chapter in chapters.take(3)) {
                    val pages = source.getPageUrls(chapter.url)
                    if (pages.isEmpty()) continue

                    val probe = runCatching {
                        networkClient.probeUrl(pages.first().imageUrl, pages.first().headers)
                    }.getOrNull() ?: continue

                    if (probe.code == 200) {
                        verifiedTitle = details.title
                        verifiedChapterCount = chapters.size
                        verifiedPagesCount = pages.size
                        verifiedImageStatus = probe.code
                        break
                    }
                }
                if (verifiedImageStatus == 200) break
            } catch (e: Exception) {
                lastError = "${candidate.title}: ${e.message}"
            }
        }

        assertTrue(
            "${source.name}: Expected non-empty chapters ($verifiedTitle; lastError=$lastError)",
            verifiedChapterCount > 0
        )
        assertTrue(
            "${source.name}: Expected non-empty page images ($verifiedTitle; lastError=$lastError)",
            verifiedPagesCount > 0
        )
        assertEquals(
            "${source.name}: Expected HTTP 200 on chapter page image ($verifiedTitle; lastError=$lastError)",
            200,
            verifiedImageStatus
        )
    }

    @Test
    fun `mangaLivre live integration proves search, chapters and HTTP 200 page image`() = runBlocking {
        assumeLiveTestsEnabled()
        val assetFile = File("src/main/assets/sources/mangalivre.json").takeIf { it.exists() }
            ?: File("app/src/main/assets/sources/mangalivre.json")
        assertTrue("mangalivre.json asset must exist at ${assetFile.absolutePath}", assetFile.exists())

        val definition = json.decodeFromString<SourceDefinition>(assetFile.readText())
        val networkClient = createLiveNetworkClient()
        val source = JsonConfigSource(definition, networkClient)

        verifySourceEndToEnd(
            source = source,
            networkClient = networkClient,
            searchQuery = "solo"
        )
    }

    @Test
    fun `nexusToons live integration proves search, chapters and HTTP 200 page image`() = runBlocking {
        assumeLiveTestsEnabled()
        val networkClient = createLiveNetworkClient()
        val source = NexusToonsSource(networkClient = networkClient)

        verifySourceEndToEnd(
            source = source,
            networkClient = networkClient,
            searchQuery = "solo"
        )
    }

    @Test
    fun `mangaFire live integration proves search, chapters and HTTP 200 page image`() = runBlocking {
        assumeLiveTestsEnabled()
        val networkClient = createLiveNetworkClient()
        val source = MangaFireSource(
            networkClient = networkClient,
            preferredLanguageProvider = { "pt-br" }
        )

        verifySourceEndToEnd(
            source = source,
            networkClient = networkClient,
            searchQuery = "solo"
        )
    }
}
