package com.example.data.sources

import com.example.data.network.NetworkClient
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
        doc.select(selector).mapNotNull { parseChapterElement(it) }
    }

    override suspend fun getPageUrls(chapterUrl: String): List<SourcePage> = withContext(Dispatchers.IO) {
        val resolved = resolveUrl(chapterUrl)
        val doc = fetchDocument(resolved)
        parsePageUrls(doc, resolved)
    }

    protected fun fetchDocument(url: String): Document {
        val html = networkClient.executeGet(url, headers)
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
        preferHighestSrcset: Boolean = false
    ): String {
        if (element == null) return ""
        val candidates = buildList {
            if (!preferredAttr.isNullOrBlank()) add(preferredAttr)
            add("data-src")
            add("data-lazy-src")
            add("data-original")
            add("data-cfsrc")
            add("data-url")
            add("data-full-url")
            add("data-srcset")
            add("data-lazy-srcset")
            add("srcset")
            add("src")
        }.distinct()
        for (attr in candidates) {
            val raw = element.attr(attr).trim()
            val lower = raw.lowercase(Locale.ROOT)
            if (raw.isNotBlank() &&
                !lower.startsWith("data:image") &&
                !lower.startsWith("javascript:") &&
                lower != "about:blank" &&
                !isLazyPlaceholderUrl(lower)
            ) {
                val cleaned = if (attr.endsWith("srcset", ignoreCase = true)) {
                    if (preferHighestSrcset) {
                        pickHighestResFromSrcset(raw)
                    } else {
                        raw.split(",").firstOrNull()?.trim()?.substringBefore(" ").orEmpty()
                    }
                } else {
                    raw
                }
                if (cleaned.isNotBlank()) {
                    return resolveUrl(cleaned)
                }
            }
        }
        return ""
    }

    private fun isLazyPlaceholderUrl(lowerUrl: String): Boolean {
        return lowerUrl.contains("placeholder") ||
            lowerUrl.contains("loading.gif") ||
            lowerUrl.contains("loader.gif") ||
            lowerUrl.contains("blank.gif") ||
            lowerUrl.contains("spacer.gif") ||
            lowerUrl.contains("spinner.gif")
    }

    private fun pickHighestResFromSrcset(srcset: String): String {
        val entries = srcset.split(",")
            .map { it.trim() }
            .filter { it.isNotBlank() }
        if (entries.isEmpty()) return ""
        var bestUrl = ""
        var bestScore = -1f
        for (entry in entries) {
            val parts = entry.split(Regex("\\s+"))
            val url = parts.firstOrNull().orEmpty()
            if (url.isBlank()) continue
            val descriptor = parts.getOrNull(1).orEmpty().lowercase(Locale.ROOT)
            val score = when {
                descriptor.endsWith("w") -> descriptor.dropLast(1).toFloatOrNull() ?: 0f
                descriptor.endsWith("x") -> (descriptor.dropLast(1).toFloatOrNull() ?: 1f) * 10_000f
                else -> 0f
            }
            if (score >= bestScore) {
                bestScore = score
                bestUrl = url
            }
        }
        return bestUrl
    }

    protected fun resolveUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
        if (trimmed.startsWith("//")) return "https:$trimmed"
        return runCatching {
            URI(baseUrl.trimEnd('/') + "/").resolve(trimmed).toString()
        }.getOrElse {
            "${baseUrl.trimEnd('/')}/${trimmed.trimStart('/')}"
        }
    }

    companion object {
        private val DEFAULT_CHAPTER_REGEX =
            Regex("(?:cap[ií]tulo|cap\\.?|ch\\.?|chapter|ep\\.?|#)\\s*([0-9]+(?:\\.[0-9]+)?)", RegexOption.IGNORE_CASE)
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
            return FALLBACK_NUMBER_REGEX.find(title)?.groupValues?.getOrNull(1)?.toFloatOrNull() ?: -1f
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
