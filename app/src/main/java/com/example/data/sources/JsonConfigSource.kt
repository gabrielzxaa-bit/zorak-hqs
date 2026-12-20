package com.example.data.sources

import com.example.data.network.NetworkClient
import com.example.util.AdultContentFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder

@Serializable
enum class SourcePreset {
    GENERIC_CSS,
    MADARA_WP,
    MANGASTREAM,
    JSON_API
}

@Serializable
data class SourceSelectors(
    val listItem: String = "",
    val listTitle: String = "",
    val listUrl: String = "",
    val listCover: String = "",
    val listCoverAttr: String = "data-src",
    val nextPage: String = "",
    val detailTitle: String = "",
    val detailAuthor: String = "",
    val detailArtist: String = "",
    val detailDescription: String = "",
    val detailStatus: String = "",
    val detailGenres: String = "",
    val detailCover: String = "",
    val detailCoverAttr: String = "data-src",
    val chapterItem: String = "",
    val chapterTitle: String = "",
    val chapterUrl: String = "",
    val chapterDate: String = "",
    val chapterNumberRegex: String = "",
    val pageImage: String = "",
    val pageImageAttr: String = "data-src",
    // Optional dot-paths when preset == JSON_API
    val jsonItemsPath: String = "data",
    val jsonTitleField: String = "title",
    val jsonUrlField: String = "url",
    val jsonCoverField: String = "cover",
    val jsonDetailsPath: String = "",
    val jsonDescriptionField: String = "description",
    val jsonAuthorField: String = "author",
    val jsonArtistField: String = "artist",
    val jsonStatusField: String = "status",
    val jsonGenresField: String = "genres",
    val jsonChaptersPath: String = "chapters",
    val jsonChapterTitleField: String = "",
    val jsonChapterUrlField: String = "",
    val jsonChapterNumberField: String = "chapter",
    val jsonPagesPath: String = "pages",
    val jsonPageUrlField: String = ""
)

@Serializable
data class SourceDefinition(
    val id: String,
    val name: String,
    val baseUrl: String,
    val language: String = "pt-br",
    val preset: SourcePreset = SourcePreset.GENERIC_CSS,
    val enabled: Boolean = true,
    val displayOrder: Int = 10,
    val supportsLatest: Boolean = true,
    val popularPath: String = "",
    val latestPath: String = "",
    val searchPath: String = "",
    val headers: Map<String, String> = emptyMap(),
    val selectors: SourceSelectors = SourceSelectors(),
    val notes: String = ""
) {
    fun effectiveSelectors(): SourceSelectors {
        val base = when (preset) {
            SourcePreset.MADARA_WP -> SourceSelectors(
                listItem = "div.page-item-detail, div.c-tabs-item__content",
                listTitle = "div.post-title h3 a, div.post-title h4 a, .post-title a",
                listUrl = "div.post-title a",
                listCover = "div.item-thumb img, div.tab-thumb img",
                listCoverAttr = "data-src",
                nextPage = "a.nextpostslink, nav.navigation a.next",
                detailTitle = "div.post-title h1",
                detailAuthor = "div.author-content a",
                detailArtist = "div.artist-content a",
                detailDescription = "div.summary__content, div.description-summary p",
                detailStatus = "div.post-status div.summary-content",
                detailGenres = "div.genres-content a",
                detailCover = "div.summary_image img",
                detailCoverAttr = "data-src",
                chapterItem = "li.wp-manga-chapter",
                chapterTitle = "a",
                chapterUrl = "a",
                chapterDate = "span.chapter-release-date",
                pageImage = "div.reading-content img.wp-manga-chapter-img, div.page-break img",
                pageImageAttr = "data-src"
            )
            SourcePreset.MANGASTREAM -> SourceSelectors(
                listItem = "div.bsx, div.utao",
                listTitle = "div.tt, .luf h4",
                listUrl = "a",
                listCover = "img",
                listCoverAttr = "data-src",
                nextPage = "a.r, a.next.page-numbers",
                detailTitle = "h1.entry-title",
                detailAuthor = ".fmed:contains(Author) span, .imptdt:contains(Autor) i",
                detailArtist = ".fmed:contains(Artist) span",
                detailDescription = "div.entry-content[itemprop=description], div.desc p",
                detailStatus = ".imptdt:contains(Status) i",
                detailGenres = "span.mgen a",
                detailCover = "div.thumb img",
                detailCoverAttr = "data-src",
                chapterItem = "div#chapterlist li",
                chapterTitle = "span.chapternum, a",
                chapterUrl = "a",
                chapterDate = "span.chapterdate",
                pageImage = "div#readerarea img",
                pageImageAttr = "data-src"
            )
            SourcePreset.GENERIC_CSS, SourcePreset.JSON_API -> SourceSelectors()
        }
        return SourceSelectors(
            listItem = selectors.listItem.ifBlank { base.listItem },
            listTitle = selectors.listTitle.ifBlank { base.listTitle },
            listUrl = selectors.listUrl.ifBlank { base.listUrl },
            listCover = selectors.listCover.ifBlank { base.listCover },
            listCoverAttr = selectors.listCoverAttr.ifBlank { base.listCoverAttr },
            nextPage = selectors.nextPage.ifBlank { base.nextPage },
            detailTitle = selectors.detailTitle.ifBlank { base.detailTitle },
            detailAuthor = selectors.detailAuthor.ifBlank { base.detailAuthor },
            detailArtist = selectors.detailArtist.ifBlank { base.detailArtist },
            detailDescription = selectors.detailDescription.ifBlank { base.detailDescription },
            detailStatus = selectors.detailStatus.ifBlank { base.detailStatus },
            detailGenres = selectors.detailGenres.ifBlank { base.detailGenres },
            detailCover = selectors.detailCover.ifBlank { base.detailCover },
            detailCoverAttr = selectors.detailCoverAttr.ifBlank { base.detailCoverAttr },
            chapterItem = selectors.chapterItem.ifBlank { base.chapterItem },
            chapterTitle = selectors.chapterTitle.ifBlank { base.chapterTitle },
            chapterUrl = selectors.chapterUrl.ifBlank { base.chapterUrl },
            chapterDate = selectors.chapterDate.ifBlank { base.chapterDate },
            chapterNumberRegex = selectors.chapterNumberRegex,
            pageImage = selectors.pageImage.ifBlank { base.pageImage },
            pageImageAttr = selectors.pageImageAttr.ifBlank { base.pageImageAttr },
            jsonItemsPath = selectors.jsonItemsPath,
            jsonTitleField = selectors.jsonTitleField,
            jsonUrlField = selectors.jsonUrlField,
            jsonCoverField = selectors.jsonCoverField,
            jsonDetailsPath = selectors.jsonDetailsPath,
            jsonDescriptionField = selectors.jsonDescriptionField,
            jsonAuthorField = selectors.jsonAuthorField,
            jsonArtistField = selectors.jsonArtistField,
            jsonStatusField = selectors.jsonStatusField,
            jsonGenresField = selectors.jsonGenresField,
            jsonChaptersPath = selectors.jsonChaptersPath,
            jsonChapterTitleField = selectors.jsonChapterTitleField,
            jsonChapterUrlField = selectors.jsonChapterUrlField,
            jsonChapterNumberField = selectors.jsonChapterNumberField,
            jsonPagesPath = selectors.jsonPagesPath,
            jsonPageUrlField = selectors.jsonPageUrlField
        )
    }
}

class JsonConfigSource(
    val definition: SourceDefinition,
    networkClient: NetworkClient
) : ParsedHttpSource(networkClient) {

    private val sel: SourceSelectors = definition.effectiveSelectors()
    private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }

    override val id: String = definition.id
    override val name: String = definition.name
    override val baseUrl: String = definition.baseUrl.trimEnd('/')
    override val language: String = definition.language
    override val supportsLatest: Boolean = definition.supportsLatest && definition.latestPath.isNotBlank()

    override val headers: Map<String, String>
        get() = buildMap {
            put("Referer", "${baseUrl.trimEnd('/')}/")
            putAll(definition.headers)
        }

    override fun popularUrl(page: Int): String =
        formatPath(definition.popularPath.ifBlank { "/" }, page = page)

    override fun latestUrl(page: Int): String =
        formatPath(definition.latestPath.ifBlank { definition.popularPath.ifBlank { "/" } }, page = page)

    override fun searchUrl(query: String, page: Int, filters: SearchFilters): String {
        val encoded = runCatching { URLEncoder.encode(query.trim(), "UTF-8") }.getOrDefault(query.trim())
        return formatPath(definition.searchPath.ifBlank { "/?s={query}" }, page = page, query = encoded)
    }

    override suspend fun getPopular(page: Int): SourcePageResult {
        if (definition.preset == SourcePreset.JSON_API) {
            return fetchJsonCatalog(resolveUrl(popularUrl(page)))
        }
        return super.getPopular(page)
    }

    override suspend fun getLatest(page: Int): SourcePageResult {
        if (definition.preset == SourcePreset.JSON_API) {
            return fetchJsonCatalog(resolveUrl(latestUrl(page)))
        }
        return super.getLatest(page)
    }

    override suspend fun search(query: String, page: Int, filters: SearchFilters): SourcePageResult {
        if (definition.preset == SourcePreset.JSON_API) {
            return fetchJsonCatalog(resolveUrl(searchUrl(query, page, filters)))
        }
        return super.search(query, page, filters)
    }

    override suspend fun getMangaDetails(url: String): SourceMangaDetails {
        if (definition.preset == SourcePreset.JSON_API) {
            return fetchJsonDetails(resolveUrl(url))
        }
        return super.getMangaDetails(url)
    }

    override suspend fun getChapters(mangaUrl: String): List<SourceChapter> {
        if (definition.preset == SourcePreset.JSON_API) {
            return fetchJsonChapters(resolveUrl(mangaUrl))
        }
        return super.getChapters(mangaUrl)
    }

    override suspend fun getPageUrls(chapterUrl: String): List<SourcePage> {
        if (definition.preset == SourcePreset.JSON_API) {
            return fetchJsonPages(resolveUrl(chapterUrl))
        }
        return super.getPageUrls(chapterUrl)
    }

    override fun listSelector(): String = sel.listItem

    override fun nextPageSelector(): String? = sel.nextPage.takeIf { it.isNotBlank() }

    override fun parseListElement(element: Element): SourceManga? {
        val titleEl = if (sel.listTitle.isNotBlank()) element.selectFirst(sel.listTitle) else element.selectFirst("a")
        val urlEl = if (sel.listUrl.isNotBlank()) element.selectFirst(sel.listUrl) else titleEl ?: element.selectFirst("a")
        val imgEl = if (sel.listCover.isNotBlank()) element.selectFirst(sel.listCover) else element.selectFirst("img")

        val title = titleEl?.text()?.trim()
            ?.ifBlank { titleEl.attr("title").trim() }
            .orEmpty()
            .ifBlank { urlEl?.attr("title")?.trim().orEmpty() }
            .ifBlank { urlEl?.text()?.trim().orEmpty() }
        val rawUrl = urlEl?.attr("href")?.trim().orEmpty()
        if (title.isBlank() || rawUrl.isBlank()) return null

        val coverUrl = extractImageUrl(imgEl, sel.listCoverAttr)
        val badgeTexts = buildList {
            element.select(".manga-title-badges, .badge, .adult, span.adult, .mg_genres a, .genres-content a, .post-on, .meta-item")
                .forEach { badge ->
                    val txt = badge.text().trim()
                    if (txt.isNotBlank()) add(txt)
                    val cls = badge.className().trim()
                    if (cls.isNotBlank()) add(cls)
                }
            if (element.hasClass("adult") || element.hasClass("nsfw") || element.hasClass("hentai")) {
                add("adult")
            }
        }
        val isAdult = AdultContentFilter.isAdultTags(badgeTexts)
        return SourceManga(
            sourceId = id,
            url = resolveUrl(rawUrl),
            title = title,
            coverUrl = coverUrl,
            isAdult = isAdult
        )
    }

    override fun parseDetails(document: Document, url: String): SourceMangaDetails {
        val title = selectText(document, sel.detailTitle).ifBlank { document.title().trim() }
        val author = selectText(document, sel.detailAuthor)
        val artist = selectText(document, sel.detailArtist)
        val description = if (sel.detailDescription.isNotBlank()) {
            document.select(sel.detailDescription).joinToString("\n\n") { it.text().trim() }.trim()
        } else ""
        val status = selectText(document, sel.detailStatus).ifBlank { "Desconhecido" }
        val genres = if (sel.detailGenres.isNotBlank()) {
            document.select(sel.detailGenres).map { it.text().trim() }.filter { it.isNotBlank() }.distinct()
        } else emptyList()
        val coverEl = if (sel.detailCover.isNotBlank()) document.selectFirst(sel.detailCover) else null
        val cover = extractImageUrl(coverEl, sel.detailCoverAttr)
        val detailBadges = document.select(".manga-title-badges, .badge, span.adult, .post-content_item:contains(Adult), .post-content_item:contains(Classificação)")
            .map { it.text().trim() }
            .filter { it.isNotBlank() }
        val isAdult = AdultContentFilter.isAdultMetadata(
            tags = genres,
            badges = detailBadges
        )

        return SourceMangaDetails(
            sourceId = id,
            url = url,
            title = title.ifBlank { "Sem título" },
            coverUrl = cover,
            author = author,
            artist = artist,
            description = description,
            status = status,
            genres = genres,
            isAdult = isAdult
        )
    }

    override fun chapterListSelector(): String = sel.chapterItem

    override fun parseChapterElement(element: Element): SourceChapter? {
        val titleEl = if (sel.chapterTitle.isNotBlank()) element.selectFirst(sel.chapterTitle) else element.selectFirst("a")
        val urlEl = if (sel.chapterUrl.isNotBlank()) element.selectFirst(sel.chapterUrl) else titleEl ?: element.selectFirst("a")
        val title = titleEl?.text()?.trim()
            ?.ifBlank { titleEl.attr("title").trim() }
            .orEmpty()
            .ifBlank { urlEl?.text()?.trim().orEmpty() }
        val rawUrl = urlEl?.attr("href")?.trim().orEmpty()
        if (title.isBlank() || rawUrl.isBlank()) return null

        val dateText = if (sel.chapterDate.isNotBlank()) {
            element.selectFirst(sel.chapterDate)?.let { dateEl ->
                dateEl.attr("datetime").trim().ifBlank { dateEl.text().trim() }
            }.orEmpty()
        } else ""

        val chapterNum = extractChapterNumber(title, sel.chapterNumberRegex)
        return SourceChapter(
            sourceId = id,
            url = resolveUrl(rawUrl),
            title = title,
            chapterNumber = chapterNum,
            language = language,
            uploadedAt = parseChapterDate(dateText)
        )
    }

    override fun parsePageUrls(document: Document, chapterUrl: String): List<SourcePage> {
        val pageHeaders = pageHeadersFor(chapterUrl)
        val cssUrls = if (sel.pageImage.isNotBlank()) {
            document.select(sel.pageImage).mapNotNull { img ->
                val imgUrl = extractImageUrl(
                    img,
                    sel.pageImageAttr,
                    preferHighestSrcset = true,
                    resolveBase = chapterUrl
                )
                if (imgUrl.isBlank()) null else imgUrl
            }.distinct()
        } else {
            emptyList()
        }

        val resolvedUrls = if (cssUrls.isNotEmpty()) {
            cssUrls
        } else {
            ScriptPageExtractor.extractImageUrls(document, chapterUrl)
        }

        return resolvedUrls.mapIndexed { index, url ->
            SourcePage(index = index, imageUrl = url, headers = pageHeaders)
        }
    }

    override fun pageHeadersForChapter(chapterUrl: String): Map<String, String> = pageHeadersFor(chapterUrl)

    /** Referer das páginas: URL do capítulo (mesma origem da fonte), salvo override explícito na definição. */
    internal fun pageHeadersFor(chapterUrl: String): Map<String, String> {
        val refererOverride = definition.headers.entries.firstOrNull { it.key.equals("Referer", ignoreCase = true) }
        val withReferer = if (refererOverride != null ||
            !(chapterUrl.startsWith("http://", ignoreCase = true) || chapterUrl.startsWith("https://", ignoreCase = true))
        ) {
            headers
        } else {
            headers + ("Referer" to chapterUrl)
        }
        return NetworkClient.buildImageHeaders(
            baseHeaders = withReferer,
            refererFallback = "${baseUrl.trimEnd('/')}/",
            userAgent = networkClient.effectiveUserAgent(),
            includeAdBlockBypass = false
        )
    }

    override fun fetchAlternateChapterDocument(mangaUrl: String): Document? {
        if (definition.preset != SourcePreset.MADARA_WP) return null
        val ajaxUrl = mangaUrl.trimEnd('/') + "/ajax/chapters/"
        val html = networkClient.executePostEmpty(ajaxUrl, headers)
        if (html.isBlank()) return null
        return org.jsoup.Jsoup.parse(html, mangaUrl)
    }

    private suspend fun fetchJsonCatalog(url: String): SourcePageResult = withContext(Dispatchers.IO) {
        val body = networkClient.executeGet(url, headers)
        val root = jsonParser.parseToJsonElement(body)
        val array = (traverseJsonPath(root, sel.jsonItemsPath) as? JsonArray)
            ?: (root as? JsonArray)
            ?: JsonArray(emptyList())
        val items = array.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val title = (traverseJsonPath(obj, sel.jsonTitleField) as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
            val itemUrl = (traverseJsonPath(obj, sel.jsonUrlField) as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
            val cover = (traverseJsonPath(obj, sel.jsonCoverField) as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
            val itemAdultFlag = (obj["isAdult"] as? JsonPrimitive)?.booleanOrNull == true ||
                (obj["nsfw"] as? JsonPrimitive)?.booleanOrNull == true ||
                (obj["adult"] as? JsonPrimitive)?.booleanOrNull == true
            val itemRating = (obj["contentRating"] as? JsonPrimitive)?.contentOrNull
                ?: (obj["rating"] as? JsonPrimitive)?.contentOrNull
            val itemGenres = extractJsonTagList(traverseJsonPath(obj, sel.jsonGenresField))
            val isAdult = AdultContentFilter.isAdultMetadata(
                tags = itemGenres,
                contentRating = itemRating,
                explicitAdultFlag = itemAdultFlag
            )
            if (title.isBlank() || itemUrl.isBlank()) null else SourceManga(
                sourceId = id,
                url = resolveUrl(itemUrl),
                title = title,
                coverUrl = if (cover.isNotBlank()) resolveUrl(cover) else "",
                isAdult = isAdult
            )
        }.distinctBy { it.url }

        val explicitHasNext = (traverseJsonPath(root, "hasNextPage") as? JsonPrimitive)?.booleanOrNull
            ?: (traverseJsonPath(root, "pagination.hasNextPage") as? JsonPrimitive)?.booleanOrNull
            ?: (traverseJsonPath(root, "nextPage") as? JsonPrimitive)?.contentOrNull?.isNotBlank()
        SourcePageResult(items = items, hasNextPage = explicitHasNext ?: (items.size >= 15))
    }

    private suspend fun fetchJsonDetails(url: String): SourceMangaDetails = withContext(Dispatchers.IO) {
        val body = networkClient.executeGet(url, headers)
        val root = jsonParser.parseToJsonElement(body)
        val detailObj = (traverseJsonPath(root, sel.jsonDetailsPath) as? JsonObject)
            ?: (traverseJsonPath(root, "data") as? JsonObject)
            ?: (root as? JsonObject)
            ?: JsonObject(emptyMap())

        val title = (traverseJsonPath(detailObj, sel.jsonTitleField) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val coverRaw = (traverseJsonPath(detailObj, sel.jsonCoverField) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val author = (traverseJsonPath(detailObj, sel.jsonAuthorField) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val artist = (traverseJsonPath(detailObj, sel.jsonArtistField) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val description = (traverseJsonPath(detailObj, sel.jsonDescriptionField) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val status = (traverseJsonPath(detailObj, sel.jsonStatusField) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            .ifBlank { "Desconhecido" }
        val genres = extractJsonTagList(traverseJsonPath(detailObj, sel.jsonGenresField))
        val explicitAdult = (detailObj["isAdult"] as? JsonPrimitive)?.booleanOrNull == true ||
            (detailObj["nsfw"] as? JsonPrimitive)?.booleanOrNull == true ||
            (detailObj["adult"] as? JsonPrimitive)?.booleanOrNull == true
        val contentRating = (detailObj["contentRating"] as? JsonPrimitive)?.contentOrNull
            ?: (detailObj["rating"] as? JsonPrimitive)?.contentOrNull
        val isAdult = AdultContentFilter.isAdultMetadata(
            tags = genres,
            contentRating = contentRating,
            explicitAdultFlag = explicitAdult
        )

        SourceMangaDetails(
            sourceId = id,
            url = url,
            title = title.ifBlank { "Sem título" },
            coverUrl = if (coverRaw.isNotBlank()) resolveUrl(coverRaw) else "",
            author = author,
            artist = artist,
            description = description,
            status = status,
            genres = genres,
            isAdult = isAdult
        )
    }

    private suspend fun fetchJsonChapters(url: String): List<SourceChapter> = withContext(Dispatchers.IO) {
        val body = networkClient.executeGet(url, headers)
        val root = jsonParser.parseToJsonElement(body)
        val array = (traverseJsonPath(root, sel.jsonChaptersPath) as? JsonArray)
            ?: (root as? JsonArray)
            ?: JsonArray(emptyList())
        val titleField = sel.jsonChapterTitleField.ifBlank { sel.jsonTitleField }
        val urlField = sel.jsonChapterUrlField.ifBlank { sel.jsonUrlField }
        array.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val title = (traverseJsonPath(obj, titleField) as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
            val chapUrl = (traverseJsonPath(obj, urlField) as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
            if (title.isBlank() || chapUrl.isBlank()) return@mapNotNull null
            val explicitNum = if (sel.jsonChapterNumberField.isNotBlank()) {
                (traverseJsonPath(obj, sel.jsonChapterNumberField) as? JsonPrimitive)?.let { p ->
                    p.floatOrNull ?: p.contentOrNull?.toFloatOrNull()
                }
            } else null
            val dateRaw = (obj["date"] as? JsonPrimitive)?.contentOrNull
                ?: (obj["publishedAt"] as? JsonPrimitive)?.contentOrNull
                ?: (obj["uploadedAt"] as? JsonPrimitive)?.contentOrNull
            SourceChapter(
                sourceId = id,
                url = resolveUrl(chapUrl),
                title = title,
                chapterNumber = explicitNum ?: extractChapterNumber(title, sel.chapterNumberRegex),
                language = language,
                uploadedAt = parseChapterDate(dateRaw)
            )
        }.distinctBy { it.url }
    }

    private suspend fun fetchJsonPages(url: String): List<SourcePage> = withContext(Dispatchers.IO) {
        val body = networkClient.executeGet(url, headers)
        val root = jsonParser.parseToJsonElement(body)
        val array = (traverseJsonPath(root, sel.jsonPagesPath) as? JsonArray)
            ?: (root as? JsonArray)
            ?: JsonArray(emptyList())
        array.mapNotNull { el ->
            when (el) {
                is JsonPrimitive -> el.contentOrNull
                is JsonObject -> {
                    val preferred = sel.jsonPageUrlField.takeIf { it.isNotBlank() }?.let { field ->
                        (traverseJsonPath(el, field) as? JsonPrimitive)?.contentOrNull
                    }
                    preferred
                        ?: (el["url"] as? JsonPrimitive)?.contentOrNull
                        ?: (el["src"] as? JsonPrimitive)?.contentOrNull
                        ?: (el["image"] as? JsonPrimitive)?.contentOrNull
                        ?: (el["imageUrl"] as? JsonPrimitive)?.contentOrNull
                }
                else -> null
            }?.trim()?.takeIf { it.isNotBlank() && !PageUrlUtils.isPlaceholder(it) }
                ?.let { resolveUrl(it, url) }
                ?.takeIf { it.isNotBlank() }
        }.distinct().mapIndexed { idx, imgUrl ->
            SourcePage(index = idx, imageUrl = imgUrl, headers = pageHeadersFor(url))
        }
    }

    private fun extractJsonTagList(el: JsonElement?): List<String> = when (el) {
        is JsonArray -> el.mapNotNull { item ->
            when (item) {
                is JsonPrimitive -> item.contentOrNull?.trim()
                is JsonObject -> (item["name"] as? JsonPrimitive)?.contentOrNull?.trim()
                    ?: (item["title"] as? JsonPrimitive)?.contentOrNull?.trim()
                else -> null
            }?.takeIf(String::isNotBlank)
        }.distinct()
        is JsonPrimitive -> el.contentOrNull.orEmpty()
            .split(",")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        else -> emptyList()
    }

    private fun traverseJsonPath(root: JsonElement, path: String): JsonElement? {
        if (path.isBlank()) return root
        var current: JsonElement? = root
        for (segment in path.split(".")) {
            current = when (val c = current) {
                is JsonObject -> c[segment]
                is JsonArray -> segment.toIntOrNull()?.let { c.getOrNull(it) }
                else -> null
            }
            if (current == null) break
        }
        return current
    }

    private fun selectText(doc: Document, selector: String): String {
        if (selector.isBlank()) return ""
        return doc.selectFirst(selector)?.text()?.trim().orEmpty()
    }

    private fun formatPath(template: String, page: Int, query: String = ""): String {
        return template
            .replace("{page}", page.toString())
            .replace("{query}", query)
    }
}
