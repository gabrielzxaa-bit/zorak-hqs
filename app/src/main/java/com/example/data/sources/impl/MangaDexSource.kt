package com.example.data.sources.impl

import com.example.data.network.NetworkClient
import com.example.data.sources.ExternalChapterException
import com.example.data.sources.MangaSource
import com.example.data.sources.CatalogGenres
import com.example.data.sources.MangaDexFilterQuery
import com.example.data.sources.SearchFilters
import com.example.data.sources.SourceChapter
import com.example.data.sources.SourceManga
import com.example.data.sources.SourceMangaDetails
import com.example.data.sources.SourcePage
import com.example.data.sources.SourcePageResult
import com.example.util.AdultContentFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class MangaDexSource(
    private val networkClient: NetworkClient,
    private val preferredLanguageProvider: () -> String = { "pt-br" },
    apiBaseUrl: String = DEFAULT_BASE_URL,
    private val allowAdultContentProvider: () -> Boolean = { false }
) : MangaSource {

    override val id: String = SOURCE_ID
    override val name: String = "MangaDex"
    override val baseUrl: String = apiBaseUrl.trimEnd('/')
    override val language: String = "pt-br / en"
    override val supportsLatest: Boolean = true
    override val supportsCatalogFilters: Boolean = true
    override val headers: Map<String, String> = mapOf(
        "Accept" to "application/json",
        "Referer" to "https://mangadex.org/",
        "User-Agent" to API_USER_AGENT
    )

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Volatile private var cachedTagIds: Map<String, String>? = null
    @Volatile private var lastTagFailureAt: Long = 0L

    override suspend fun getPopular(page: Int): SourcePageResult = withContext(Dispatchers.IO) {
        val offset = ((page - 1).coerceAtLeast(0)) * PAGE_SIZE
        val langQuery = buildAvailableLangQuery()
        val ratingQuery = buildContentRatingQuery()
        val url = "$baseUrl/manga?limit=$PAGE_SIZE&offset=$offset" +
            "&hasAvailableChapters=true&order[followedCount]=desc&includes[]=cover_art" +
            "$ratingQuery$langQuery"
        parseMangaListResponse(networkClient.executeGet(url, headers), offset)
    }

    override suspend fun getLatest(page: Int): SourcePageResult = withContext(Dispatchers.IO) {
        val offset = ((page - 1).coerceAtLeast(0)) * PAGE_SIZE
        val langQuery = buildAvailableLangQuery()
        val ratingQuery = buildContentRatingQuery()
        val url = "$baseUrl/manga?limit=$PAGE_SIZE&offset=$offset" +
            "&hasAvailableChapters=true&order[latestUploadedChapter]=desc&includes[]=cover_art" +
            "$ratingQuery$langQuery"
        parseMangaListResponse(networkClient.executeGet(url, headers), offset)
    }

    override suspend fun search(
        query: String,
        page: Int,
        filters: SearchFilters
    ): SourcePageResult = withContext(Dispatchers.IO) {
        val offset = MangaDexFilterQuery.offsetForPage(page, PAGE_SIZE)
        val sb = StringBuilder("$baseUrl/manga?limit=$PAGE_SIZE&offset=$offset&includes[]=cover_art")
        sb.append(buildContentRatingQuery())
        if (query.isNotBlank()) {
            val encoded = URLEncoder.encode(query.trim(), "UTF-8")
            sb.append("&title=$encoded")
        }
        if (filters.status.isNotBlank()) {
            sb.append("&status[]=${filters.status}")
        }
        when (filters.sortBy) {
            "latest" -> sb.append("&order[latestUploadedChapter]=desc")
            "relevance" -> if (query.isNotBlank()) sb.append("&order[relevance]=desc") else sb.append("&order[followedCount]=desc")
            else -> sb.append("&order[followedCount]=desc")
        }
        if (filters.language != "all") {
            sb.append(buildAvailableLangQuery(filters.language))
        }
        if (filters.catalog.hasFormatOrGenre) {
            sb.append(MangaDexFilterQuery.queryString(filters.catalog, resolveTagIds()))
        }
        parseMangaListResponse(networkClient.executeGet(sb.toString(), headers), offset)
    }

    /**
     * Mapa chave-do-gênero -> UUID real da tag em `GET /manga/tag`, mantido em memória.
     * Em caso de falha usa a tabela embutida (e tenta de novo após [TAG_RETRY_MS]).
     */
    internal suspend fun resolveTagIds(): Map<String, String> {
        cachedTagIds?.let { return it }
        val now = System.currentTimeMillis()
        if (now - lastTagFailureAt < TAG_RETRY_MS) return CatalogGenres.fallbackTagIds
        return try {
            val body = networkClient.executeGet("$baseUrl/manga/tag", headers)
            val data = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray ?: JsonArray(emptyList())
            val byName = LinkedHashMap<String, String>()
            data.forEach { el ->
                val obj = el as? JsonObject ?: return@forEach
                val tagId = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                val nameEn = ((obj["attributes"] as? JsonObject)?.get("name") as? JsonObject)
                    ?.get("en")?.jsonPrimitive?.contentOrNull ?: return@forEach
                byName[nameEn] = tagId
            }
            val resolved = MangaDexFilterQuery.mapTagsByName(byName)
            cachedTagIds = resolved
            resolved
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Exception) {
            lastTagFailureAt = System.currentTimeMillis()
            CatalogGenres.fallbackTagIds
        }
    }

    override suspend fun getMangaDetails(url: String): SourceMangaDetails = withContext(Dispatchers.IO) {
        val mangaId = extractMangaId(url)
        val apiUrl = "$baseUrl/manga/$mangaId?includes[]=cover_art&includes[]=author&includes[]=artist"
        val root = json.parseToJsonElement(networkClient.executeGet(apiUrl, headers)).jsonObject
        val data = root["data"]?.jsonObject ?: throw IllegalStateException("Resposta inválida do MangaDex.")
        val attrs = data["attributes"]?.jsonObject ?: JsonObject(emptyMap())
        val relationships = data["relationships"]?.jsonArray ?: JsonArray(emptyList())

        val title = pickLocalizedText(attrs["title"] as? JsonObject)
            ?: pickAltTitle(attrs["altTitles"] as? JsonArray)
            ?: "Sem título"
        val description = pickLocalizedText(attrs["description"] as? JsonObject).orEmpty()
        val status = translateStatus(attrs["status"]?.jsonPrimitive?.contentOrNull)
        val coverFile = findRelationshipAttr(relationships, "cover_art", "fileName")
        val coverUrl = if (!coverFile.isNullOrBlank()) {
            "https://uploads.mangadex.org/covers/$mangaId/$coverFile.512.jpg"
        } else ""
        val author = findRelationshipAttr(relationships, "author", "name").orEmpty()
        val artist = findRelationshipAttr(relationships, "artist", "name").orEmpty()
        val genres = (attrs["tags"] as? JsonArray)?.mapNotNull { tagEl ->
            val tagAttrs = (tagEl as? JsonObject)?.get("attributes") as? JsonObject
            pickLocalizedText(tagAttrs?.get("name") as? JsonObject)
        }?.distinct().orEmpty()
        val contentRating = attrs["contentRating"]?.jsonPrimitive?.contentOrNull
        val isAdult = AdultContentFilter.isAdultMetadata(
            tags = genres,
            contentRating = contentRating
        )

        SourceMangaDetails(
            sourceId = id,
            url = mangaId,
            title = title,
            coverUrl = coverUrl,
            author = author,
            artist = artist,
            description = description,
            status = status,
            genres = genres,
            isAdult = isAdult
        )
    }

    /** Capítulo bruto do feed, antes da seleção/deduplicação por número. */
    internal data class FeedChapter(
        val chapter: SourceChapter,
        val numberKey: String,
        val pages: Int,
        val externalUrl: String?
    ) {
        val isReadable: Boolean get() = pages > 0 && externalUrl.isNullOrBlank()
        val isExternalOnly: Boolean get() = !externalUrl.isNullOrBlank()
    }

    override suspend fun getChapters(mangaUrl: String): List<SourceChapter> = withContext(Dispatchers.IO) {
        val mangaId = extractMangaId(mangaUrl)
        val preferred = preferredLanguageProvider()
        val langParams = buildFeedLangQuery(preferred)
        val collected = mutableListOf<FeedChapter>()
        var offset = 0
        var total = Int.MAX_VALUE
        var guard = 0

        // Paginação completa: a API limita `limit` a 500 e `offset + limit` a 10000.
        while (offset < total && guard < MAX_FEED_REQUESTS && offset < FEED_MAX_WINDOW) {
            guard++
            val limit = minOf(FEED_PAGE_LIMIT, FEED_MAX_WINDOW - offset)
            if (limit <= 0) break
            val feedUrl = "$baseUrl/manga/$mangaId/feed?limit=$limit&offset=$offset" +
                "$langParams&order[chapter]=asc&order[volume]=asc" +
                "${buildContentRatingQuery()}" +
                "&includeExternalUrl=1&includeEmptyPages=1" +
                "&includes[]=scanlation_group"
            val root = json.parseToJsonElement(networkClient.executeGet(feedUrl, headers)).jsonObject
            total = root["total"]?.jsonPrimitive?.intOrNull ?: 0
            val data = root["data"]?.jsonArray ?: break
            if (data.isEmpty()) break
            data.forEach { el -> parseFeedChapter(el)?.let { collected.add(it) } }
            offset += data.size
        }

        selectReadableChapters(collected).sortedWith(
            compareByDescending<SourceChapter> { it.chapterNumber }
                .thenBy { if (it.language.equals(preferred, ignoreCase = true)) 0 else 1 }
                .thenByDescending { it.uploadedAt }
        )
    }

    internal fun parseFeedChapter(el: kotlinx.serialization.json.JsonElement): FeedChapter? {
        val obj = el as? JsonObject ?: return null
        val chapId = obj["id"]?.jsonPrimitive?.contentOrNull ?: return null
        val attrs = obj["attributes"]?.jsonObject ?: return null
        val externalUrl = attrs["externalUrl"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
        val pagesCount = attrs["pages"]?.jsonPrimitive?.intOrNull ?: 0

        val chapStr = attrs["chapter"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        val volStr = attrs["volume"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        val rawTitle = attrs["title"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        val lang = attrs["translatedLanguage"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val publishAt = parseIsoDate(attrs["publishAt"]?.jsonPrimitive?.contentOrNull)
        val relationships = obj["relationships"]?.jsonArray ?: JsonArray(emptyList())
        val groupName = findRelationshipAttr(relationships, "scanlation_group", "name").orEmpty()

        val external = externalUrl != null
        val formattedTitle = buildString {
            if (volStr.isNotBlank()) append("Vol. $volStr ")
            if (chapStr.isNotBlank()) append("Cap. $chapStr") else append("One-Shot")
            if (rawTitle.isNotBlank()) append(" — $rawTitle")
            if (external) append(" (externo)")
        }
        // Capítulo "0"/prólogo é válido: só cai para 0 quando o número é ausente/ilegível.
        val number = chapStr.toFloatOrNull() ?: 0f
        val key = if (chapStr.isBlank()) "oneshot:$chapId" else "$number"

        return FeedChapter(
            chapter = SourceChapter(
                sourceId = id,
                url = chapId,
                title = formattedTitle,
                chapterNumber = number,
                scanlator = listOfNotNull(
                    groupName.takeIf { it.isNotBlank() },
                    lang.uppercase(Locale.ROOT).takeIf { it.isNotBlank() }
                ).joinToString(" • "),
                language = lang,
                uploadedAt = publishAt
            ),
            numberKey = key,
            pages = pagesCount,
            externalUrl = externalUrl
        )
    }

    /**
     * Por número de capítulo: mantém somente versões legíveis (`pages > 0` e sem `externalUrl`)
     * quando existirem; se só houver links externos, mantém-nos (sinalizados no título e
     * tratados no leitor); entradas vazias (`pages == 0` sem link) são descartadas.
     */
    internal fun selectReadableChapters(all: List<FeedChapter>): List<SourceChapter> {
        val result = mutableListOf<SourceChapter>()
        all.groupBy { it.numberKey }.values.forEach { group ->
            val readable = group.filter { it.isReadable }
            when {
                readable.isNotEmpty() -> readable.forEach { result.add(it.chapter) }
                else -> group.filter { it.isExternalOnly }.distinctBy { it.externalUrl }
                    .forEach { result.add(it.chapter) }
            }
        }
        return result
    }

    override suspend fun getPageUrls(chapterUrl: String): List<SourcePage> = withContext(Dispatchers.IO) {
        val chapterId = extractChapterId(chapterUrl)
        // Sem cache: as URLs do At-Home expiram; cada chamada (incl. "Tentar novamente") refaz o fetch.
        val atHomeUrl = "$baseUrl/at-home/server/$chapterId"
        val root = try {
            json.parseToJsonElement(networkClient.executeGet(atHomeUrl, headers)).jsonObject
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Exception) {
            throwIfExternalChapter(chapterId)
            throw e
        }
        val serverBase = root["baseUrl"]?.jsonPrimitive?.contentOrNull?.trimEnd('/')
            ?: throw IllegalStateException("Servidor de páginas indisponível no MangaDex.")
        val chapterObj = root["chapter"]?.jsonObject
            ?: throw IllegalStateException("Dados do capítulo ausentes no MangaDex.")
        val hash = chapterObj["hash"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        val dataFiles = chapterObj["data"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotBlank) }.orEmpty()
        val dataSaverFiles = chapterObj["dataSaver"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotBlank) }.orEmpty()
        if (hash.isBlank() || (dataFiles.isEmpty() && dataSaverFiles.isEmpty())) {
            throwIfExternalChapter(chapterId)
            return@withContext emptyList()
        }

        val pageHeaders = mapOf(
            "Referer" to "https://mangadex.org/",
            "User-Agent" to API_USER_AGENT,
            "Accept" to NetworkClient.IMAGE_ACCEPT_HEADER
        )
        val primary = if (dataFiles.isNotEmpty()) "data" to dataFiles else "data-saver" to dataSaverFiles
        val count = primary.second.size
        (0 until count).map { idx ->
            val fileName = primary.second[idx]
            val fallbacks = if (primary.first == "data") {
                dataSaverFiles.getOrNull(idx)?.let { listOf("$serverBase/data-saver/$hash/$it") }.orEmpty()
            } else emptyList()
            SourcePage(
                index = idx,
                imageUrl = "$serverBase/${primary.first}/$hash/$fileName",
                headers = pageHeaders,
                fallbackImageUrls = fallbacks
            )
        }
    }

    /** Se o capítulo só existe como link externo, sinaliza com [ExternalChapterException]. */
    private fun throwIfExternalChapter(chapterId: String) {
        val external = try {
            val root = json.parseToJsonElement(
                networkClient.executeGet("$baseUrl/chapter/$chapterId", headers)
            ).jsonObject
            val attrs = root["data"]?.jsonObject?.get("attributes") as? JsonObject
            val url = attrs?.get("externalUrl")?.jsonPrimitive?.contentOrNull?.trim()
            url?.takeIf { it.isNotBlank() }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Exception) {
            null
        }
        if (external != null) throw ExternalChapterException(external)
    }

    private fun parseMangaListResponse(body: String, offset: Int): SourcePageResult {
        val root = json.parseToJsonElement(body).jsonObject
        val total = root["total"]?.jsonPrimitive?.intOrNull ?: 0
        val data = root["data"]?.jsonArray ?: JsonArray(emptyList())

        val items = data.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val mangaId = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val attrs = obj["attributes"]?.jsonObject ?: JsonObject(emptyMap())
            val rels = obj["relationships"]?.jsonArray ?: JsonArray(emptyList())

            val title = pickLocalizedText(attrs["title"] as? JsonObject)
                ?: pickAltTitle(attrs["altTitles"] as? JsonArray)
                ?: return@mapNotNull null
            val coverFile = findRelationshipAttr(rels, "cover_art", "fileName")
            val coverUrl = if (!coverFile.isNullOrBlank()) {
                "https://uploads.mangadex.org/covers/$mangaId/$coverFile.256.jpg"
            } else ""
            val status = translateStatus(attrs["status"]?.jsonPrimitive?.contentOrNull)
            val contentRating = attrs["contentRating"]?.jsonPrimitive?.contentOrNull
            val tags = (attrs["tags"] as? JsonArray)?.mapNotNull { tagEl ->
                val tagAttrs = (tagEl as? JsonObject)?.get("attributes") as? JsonObject
                pickLocalizedText(tagAttrs?.get("name") as? JsonObject)
            }.orEmpty()
            val isAdult = AdultContentFilter.isAdultMetadata(
                tags = tags,
                contentRating = contentRating
            )

            SourceManga(
                sourceId = id,
                url = mangaId,
                title = title,
                coverUrl = coverUrl,
                subtitle = status,
                isAdult = isAdult
            )
        }
        return SourcePageResult(
            items = items,
            hasNextPage = (offset + items.size) < total && items.isNotEmpty()
        )
    }

    private fun buildContentRatingQuery(): String = if (allowAdultContentProvider()) {
        "&contentRating[]=safe&contentRating[]=suggestive&contentRating[]=erotica&contentRating[]=pornographic"
    } else {
        "&contentRating[]=safe&contentRating[]=suggestive"
    }

    private fun buildAvailableLangQuery(overrideLang: String? = null): String {
        val lang = overrideLang ?: preferredLanguageProvider()
        return when (lang.lowercase(Locale.ROOT)) {
            "all" -> ""
            "en" -> "&availableTranslatedLanguage[]=en"
            "es" -> "&availableTranslatedLanguage[]=es&availableTranslatedLanguage[]=es-la&availableTranslatedLanguage[]=en"
            else -> "&availableTranslatedLanguage[]=pt-br&availableTranslatedLanguage[]=en"
        }
    }

    private fun buildFeedLangQuery(preferred: String): String {
        return when (preferred.lowercase(Locale.ROOT)) {
            "all" -> ""
            "en" -> "&translatedLanguage[]=en&translatedLanguage[]=pt-br"
            "es" -> "&translatedLanguage[]=es&translatedLanguage[]=es-la&translatedLanguage[]=en"
            else -> "&translatedLanguage[]=pt-br&translatedLanguage[]=en"
        }
    }

    private fun pickLocalizedText(obj: JsonObject?): String? {
        if (obj == null || obj.isEmpty()) return null
        val pref = preferredLanguageProvider().lowercase(Locale.ROOT)
        val priority = listOf(pref, "pt-br", "pt", "en", "ja-ro", "es", "ja")
        for (key in priority) {
            val value = (obj[key] as? JsonPrimitive)?.contentOrNull?.trim()
            if (!value.isNullOrBlank()) return value
        }
        return obj.values.firstNotNullOfOrNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotBlank) }
    }

    private fun pickAltTitle(arr: JsonArray?): String? {
        if (arr == null) return null
        val pref = preferredLanguageProvider().lowercase(Locale.ROOT)
        val priority = listOf(pref, "pt-br", "en", "ja-ro")
        for (lang in priority) {
            for (item in arr) {
                val obj = item as? JsonObject ?: continue
                val value = (obj[lang] as? JsonPrimitive)?.contentOrNull?.trim()
                if (!value.isNullOrBlank()) return value
            }
        }
        return null
    }

    private fun findRelationshipAttr(rels: JsonArray, type: String, attrName: String): String? {
        for (el in rels) {
            val obj = el as? JsonObject ?: continue
            if ((obj["type"] as? JsonPrimitive)?.contentOrNull == type) {
                val attrs = obj["attributes"] as? JsonObject ?: continue
                val value = (attrs[attrName] as? JsonPrimitive)?.contentOrNull
                if (!value.isNullOrBlank()) return value
            }
        }
        return null
    }

    private fun extractMangaId(urlOrId: String): String {
        val trimmed = urlOrId.trim().trimEnd('/')
        return if (trimmed.contains("/title/")) {
            trimmed.substringAfter("/title/").substringBefore("/")
        } else {
            trimmed.substringAfterLast("/")
        }
    }

    private fun extractChapterId(urlOrId: String): String {
        val trimmed = urlOrId.trim().trimEnd('/')
        return if (trimmed.contains("/chapter/")) {
            trimmed.substringAfter("/chapter/").substringBefore("/")
        } else {
            trimmed.substringAfterLast("/")
        }
    }

    private fun translateStatus(raw: String?): String = when (raw?.lowercase(Locale.ROOT)) {
        "ongoing" -> "Em andamento"
        "completed" -> "Concluído"
        "hiatus" -> "Em hiato"
        "cancelled" -> "Cancelado"
        else -> "Desconhecido"
    }

    private fun parseIsoDate(iso: String?): Long {
        if (iso.isNullOrBlank()) return 0L
        return runCatching {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            fmt.parse(iso.take(19))?.time ?: 0L
        }.getOrDefault(0L)
    }

    companion object {
        const val SOURCE_ID = "mangadex_native"
        const val DEFAULT_BASE_URL = "https://api.mangadex.org"
        const val API_USER_AGENT = "ZorakHQs/1.0 (Android; MangaDex-API-Client)"
        private const val PAGE_SIZE = 24
        internal const val FEED_PAGE_LIMIT = 500
        internal const val FEED_MAX_WINDOW = 10_000
        private const val MAX_FEED_REQUESTS = 40
        private const val TAG_RETRY_MS = 5 * 60 * 1000L
    }
}
