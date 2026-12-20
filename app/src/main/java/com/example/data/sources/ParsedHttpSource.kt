package com.example.data.sources

import com.example.data.network.AntiBotChallengeException
import com.example.data.network.HttpStatusException
import com.example.data.network.NetworkClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

abstract class ParsedHttpSource(
    protected val networkClient: NetworkClient
) : MangaSource {

    override val headers: Map<String, String>
        get() = mapOf("Referer" to "${baseUrl.trimEnd('/')}/")

    protected open fun popularUrl(page: Int): String = baseUrl
    protected open fun latestUrl(page: Int): String = baseUrl
    protected open fun searchUrl(query: String, page: Int, filters: SearchFilters): String = baseUrl

    protected abstract fun listSelector(): String
    protected abstract fun parseListElement(element: Element): SourceManga?
    protected open fun nextPageSelector(): String? = null

    protected abstract fun parseDetails(document: Document, url: String): SourceMangaDetails
    protected abstract fun chapterListSelector(): String
    protected abstract fun parseChapterElement(element: Element): SourceChapter?
    protected abstract fun parsePageUrls(document: Document, chapterUrl: String): List<SourcePage>

    override suspend fun getPopular(page: Int): SourcePageResult = withContext(Dispatchers.IO) {
        val url = resolveUrl(popularUrl(page))
        val doc = fetchDocument(url)
        parseCatalogDocument(doc)
    }

    override suspend fun getLatest(page: Int): SourcePageResult = withContext(Dispatchers.IO) {
        val url = resolveUrl(latestUrl(page))
        val doc = fetchDocument(url)
        parseCatalogDocument(doc)
    }

    override suspend fun search(
        query: String,
        page: Int,
        filters: SearchFilters
    ): SourcePageResult = withContext(Dispatchers.IO) {
        val url = resolveUrl(searchUrl(query, page, filters))
        val doc = fetchDocument(url)
        parseCatalogDocument(doc)
    }

    override suspend fun getMangaDetails(url: String): SourceMangaDetails = withContext(Dispatchers.IO) {
        val resolved = resolveUrl(url)
        val doc = fetchDocument(resolved)
        parseDetails(doc, resolved)
    }

    override suspend fun getChapters(mangaUrl: String): List<SourceChapter> = withContext(Dispatchers.IO) {
        val resolved = resolveUrl(mangaUrl)
        val doc = fetchDocument(resolved)
        val selector = chapterListSelector()
        if (selector.isBlank()) return@withContext emptyList()
        var chapters = doc.select(selector).mapNotNull { parseChapterElement(it) }
        if (chapters.isEmpty()) {
            val alternate = try {
                fetchAlternateChapterDocument(resolved)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                null
            }
            if (alternate != null) {
                chapters = alternate.select(selector).mapNotNull { parseChapterElement(it) }
            }
        }
        chapters.distinctBy { it.url }
    }

    /** Hook para fontes cujas listas de capitulos chegam via AJAX (ex.: Madara). */
    protected open fun fetchAlternateChapterDocument(mangaUrl: String): Document? = null

    override suspend fun getPageUrls(chapterUrl: String): List<SourcePage> = withContext(Dispatchers.IO) {
        val resolved = resolveUrl(chapterUrl)
        val htmlHeaders = buildHtmlRequestHeaders()
        var directHttpFailure: HttpStatusException? = null
        var rawHtml: String? = null

        try {
            rawHtml = networkClient.executeGet(resolved, htmlHeaders)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: HttpStatusException) {
            if (!e.requiresWebViewBypass) throw e
            directHttpFailure = e
        }

        val directWasChallenge = rawHtml != null && NetworkClient.isAntiBotChallengeHtml(rawHtml)
        if (rawHtml != null && !directWasChallenge) {
            val doc = Jsoup.parse(rawHtml, resolved)
            val directPages = parsePagesWithScriptFallback(doc, resolved)
            if (directPages.isNotEmpty()) {
                return@withContext directPages
            }
        }

        // Fallback via WebView offscreen para obter DOM pós-JS e cookies de sessão / anti-bot
        val fetcher = networkClient.webViewHtmlFetcher
        if (fetcher != null) {
            val rendered = try {
                fetcher.fetchRenderedHtml(
                    url = resolved,
                    headers = htmlHeaders,
                    timeoutMs = NetworkClient.DEFAULT_WEBVIEW_TIMEOUT_MS
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                null
            }

            if (rendered != null) {
                if (rendered.isChallengePage) {
                    throw AntiBotChallengeException(
                        challengeUrl = resolved,
                        httpCode = directHttpFailure?.code
                    )
                }
                if (rendered.html.isNotBlank()) {
                    val renderedDoc = Jsoup.parse(rendered.html, rendered.finalUrl.ifBlank { resolved })
                    val renderedPages = parsePagesWithScriptFallback(renderedDoc, resolved)
                    if (renderedPages.isNotEmpty()) {
                        return@withContext renderedPages
                    }
                }
            }

            if (directHttpFailure != null || directWasChallenge) {
                throw AntiBotChallengeException(
                    challengeUrl = resolved,
                    httpCode = directHttpFailure?.code
                )
            }
        } else {
            if (directHttpFailure != null) throw directHttpFailure
            if (directWasChallenge) {
                throw AntiBotChallengeException(challengeUrl = resolved)
            }
        }

        emptyList()
    }

    protected open fun pageHeadersForChapter(chapterUrl: String): Map<String, String> {
        val referer = if (chapterUrl.startsWith("http://", ignoreCase = true) ||
            chapterUrl.startsWith("https://", ignoreCase = true)
        ) {
            chapterUrl
        } else {
            "${baseUrl.trimEnd('/')}/"
        }
        return NetworkClient.buildImageHeaders(
            baseHeaders = headers + ("Referer" to referer),
            refererFallback = referer,
            userAgent = networkClient.effectiveUserAgent(),
            includeAdBlockBypass = false
        )
    }

    protected fun parsePagesWithScriptFallback(document: Document, chapterUrl: String): List<SourcePage> {
        val cssPages = parsePageUrls(document, chapterUrl)
        if (cssPages.isNotEmpty()) return cssPages
        val scriptUrls = ScriptPageExtractor.extractImageUrls(document, chapterUrl)
        if (scriptUrls.isEmpty()) return emptyList()
        val pageHeaders = pageHeadersForChapter(chapterUrl)
        return scriptUrls.mapIndexed { idx, imgUrl ->
            SourcePage(index = idx, imageUrl = imgUrl, headers = pageHeaders)
        }
    }

    private fun buildHtmlRequestHeaders(): Map<String, String> {
        val hasAccept = headers.keys.any { it.equals("Accept", ignoreCase = true) }
        return if (hasAccept) headers else headers + ("Accept" to NetworkClient.HTML_ACCEPT_HEADER)
    }

    protected fun fetchDocument(url: String): Document {
        val html = networkClient.executeGet(url, buildHtmlRequestHeaders())
        return Jsoup.parse(html, url)
    }

    private fun parseCatalogDocument(doc: Document): SourcePageResult {
        val selector = listSelector()
        val items = if (selector.isBlank()) {
            emptyList()
        } else {
            doc.select(selector).mapNotNull { parseListElement(it) }.distinctBy { it.url }
        }
        val nextSel = nextPageSelector()
        val hasNext = !nextSel.isNullOrBlank() && doc.select(nextSel).isNotEmpty()
        return SourcePageResult(items = items, hasNextPage = hasNext)
    }

    protected fun extractImageUrl(
        element: Element?,
        preferredAttr: String? = null,
        preferHighestSrcset: Boolean = false,
        resolveBase: String? = null
    ): String = PageUrlUtils.extractImageUrl(
        element,
        resolveBase ?: (baseUrl.trimEnd('/') + "/"),
        preferredAttr,
        preferHighestSrcset
    )

    protected fun resolveUrl(raw: String, resolveBase: String? = null): String =
        PageUrlUtils.normalize(raw, resolveBase ?: (baseUrl.trimEnd('/') + "/"))

    companion object {
        private val DEFAULT_CHAPTER_REGEX =
            Regex("(?:cap[ií]tulo|cap\\.?|ch\\.?|chapter|ep\\.?|#)\\s*([0-9]+(?:\\.[0-9]+)?)", RegexOption.IGNORE_CASE)
        private val PROLOGUE_REGEX =
            Regex("\\b(pr[óo]logo|prologue|prolog|introdu[çc][ãa]o|intro|pilot|piloto)\\b", RegexOption.IGNORE_CASE)
        private val FALLBACK_NUMBER_REGEX = Regex("([0-9]+(?:\\.[0-9]+)?)")

        private val RELATIVE_DATE_REGEX =
            Regex("([0-9]+)\\s*(seg(?:undo)?s?|sec(?:ond)?s?|min(?:uto|ute)?s?|hora?s?|hour?s?|dia?s?|day?s?|semana?s?|week?s?|m[eê]s(?:es)?|month?s?|ano?s?|year?s?)", RegexOption.IGNORE_CASE)

        fun extractChapterNumber(title: String, customRegex: String? = null): Float {
            if (!customRegex.isNullOrBlank()) {
                runCatching {
                    val match = Regex(customRegex, RegexOption.IGNORE_CASE).find(title)
                    val value = match?.groupValues?.getOrNull(1)?.toFloatOrNull()
                    if (value != null) return value
                }
            }
            DEFAULT_CHAPTER_REGEX.find(title)?.groupValues?.getOrNull(1)?.toFloatOrNull()?.let { return it }
            FALLBACK_NUMBER_REGEX.find(title)?.groupValues?.getOrNull(1)?.toFloatOrNull()?.let { return it }
            // Capítulos sem número explícito: prólogo/introdução são tratados como capítulo 0.
            if (PROLOGUE_REGEX.containsMatchIn(title)) return 0f
            return -1f
        }

        fun parseChapterDate(raw: String?, nowMs: Long = System.currentTimeMillis()): Long {
            val text = raw?.trim().orEmpty()
            if (text.isBlank()) return 0L
            val lower = text.lowercase(Locale.ROOT)
            if (lower.contains("hoje") || lower.contains("today") || lower.contains("agora") || lower.contains("just now")) {
                return nowMs
            }
            if (lower.contains("ontem") || lower.contains("yesterday")) {
                return nowMs - 86_400_000L
            }
            RELATIVE_DATE_REGEX.find(lower)?.let { match ->
                val amount = match.groupValues.getOrNull(1)?.toLongOrNull() ?: return@let
                val unit = match.groupValues.getOrNull(2).orEmpty()
                val multiplierMs = when {
                    unit.startsWith("seg") || unit.startsWith("sec") -> 1_000L
                    unit.startsWith("min") -> 60_000L
                    unit.startsWith("hor") || unit.startsWith("hour") -> 3_600_000L
                    unit.startsWith("dia") || unit.startsWith("day") -> 86_400_000L
                    unit.startsWith("sem") || unit.startsWith("week") -> 7L * 86_400_000L
                    unit.startsWith("m") -> 30L * 86_400_000L
                    unit.startsWith("ano") || unit.startsWith("year") -> 365L * 86_400_000L
                    else -> 0L
                }
                if (multiplierMs > 0L) return (nowMs - amount * multiplierMs).coerceAtLeast(0L)
            }

            val ptBr = Locale.forLanguageTag("pt-BR")
            val patterns = listOf(
                "yyyy-MM-dd'T'HH:mm:ss" to Locale.US,
                "yyyy-MM-dd" to Locale.US,
                "dd/MM/yyyy" to ptBr,
                "dd-MM-yyyy" to ptBr,
                "MM/dd/yyyy" to Locale.US,
                "MMMM dd, yyyy" to Locale.US,
                "MMM dd, yyyy" to Locale.US,
                "dd 'de' MMMM 'de' yyyy" to ptBr,
                "dd 'de' MMM 'de' yyyy" to ptBr
            )
            for ((pattern, locale) in patterns) {
                val parsed = runCatching {
                    val fmt = SimpleDateFormat(pattern, locale).apply {
                        isLenient = false
                        timeZone = TimeZone.getTimeZone("UTC")
                    }
                    val input = if (pattern.contains("'T'")) text.take(19) else text
                    fmt.parse(input)?.time
                }.getOrNull()
                if (parsed != null && parsed > 0L) return parsed
            }
            return 0L
        }
    }
}
