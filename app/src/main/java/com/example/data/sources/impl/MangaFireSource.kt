package com.example.data.sources.impl

import com.example.data.network.NetworkClient
import com.example.data.sources.MangaSource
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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import org.jsoup.Jsoup
import java.util.Locale

class MangaFireSource(
    private val networkClient: NetworkClient,
    private val preferredLanguageProvider: () -> String = { "pt-br" },
    apiBaseUrl: String = DEFAULT_BASE_URL
) : MangaSource {

    override val id: String = SOURCE_ID
    override val name: String = "MangaFire"
    override val baseUrl: String = apiBaseUrl.trimEnd('/')
    override val language: String = "pt-br"
    override val supportsLatest: Boolean = true
    override val headers: Map<String, String> = mapOf(
        "Accept" to "application/json",
        "Referer" to "${this.baseUrl}/",
        "Accept-Language" to "pt-BR,pt;q=0.9,en;q=0.8"
    )

    private val imageHeaders: Map<String, String> = mapOf(
        "Referer" to "${this.baseUrl}/"
    )

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun getPopular(page: Int): SourcePageResult = withContext(Dispatchers.IO) {
        val safePage = page.coerceAtLeast(1)
        val lang = resolveLangCode(preferredLanguageProvider())
        val params = buildList {
            add("order[views_30d]" to "desc")
            if (lang != null) add("languages[]" to lang)
            add("page" to safePage.toString())
            add("limit" to PAGE_SIZE.toString())
        }
        val url = buildSignedApiUrl("/titles", params)
        parseCatalogResponse(networkClient.executeGet(url, headers))
    }

    override suspend fun getLatest(page: Int): SourcePageResult = withContext(Dispatchers.IO) {
        val safePage = page.coerceAtLeast(1)
        val lang = resolveLangCode(preferredLanguageProvider())
        val params = buildList {
            add("order[chapter_updated_at]" to "desc")
            if (lang != null) add("languages[]" to lang)
            add("page" to safePage.toString())
            add("limit" to PAGE_SIZE.toString())
        }
        val url = buildSignedApiUrl("/titles", params)
        parseCatalogResponse(networkClient.executeGet(url, headers))
    }

    override suspend fun search(
        query: String,
        page: Int,
        filters: SearchFilters
    ): SourcePageResult = withContext(Dispatchers.IO) {
        val safePage = page.coerceAtLeast(1)
        val lang = resolveLangCode(filters.language.ifBlank { preferredLanguageProvider() })
        val params = buildList {
            if (query.isNotBlank()) {
                add("keyword" to query.trim())
            }
            if (lang != null) {
                add("languages[]" to lang)
            }
            mapStatusFilter(filters.status)?.let { statusParam ->
                add("statuses[]" to statusParam)
            }
            when (filters.sortBy) {
                "latest" -> add("order[chapter_updated_at]" to "desc")
                "popular" -> if (query.isBlank()) add("order[views_30d]" to "desc")
                else -> if (query.isBlank()) add("order[views_30d]" to "desc")
            }
            add("page" to safePage.toString())
            add("limit" to PAGE_SIZE.toString())
        }
        val url = buildSignedApiUrl("/titles", params)
        parseCatalogResponse(networkClient.executeGet(url, headers))
    }

    override suspend fun getMangaDetails(url: String): SourceMangaDetails = withContext(Dispatchers.IO) {
        val hid = extractHid(url)
        val apiUrl = buildSignedApiUrl("/titles/$hid")
        val root = json.parseToJsonElement(networkClient.executeGet(apiUrl, headers)).jsonObject
        val data = root["data"] as? JsonObject
            ?: throw IllegalStateException("Resposta inválida do MangaFire para obra $hid.")

        val slug = (data["slug"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val canonicalUrl = buildTitleUrl(hid, slug)
        val title = (data["title"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty().ifBlank { "Sem título" }
        val cover = extractPosterUrl(data["poster"] as? JsonObject)
        val author = extractEntityNames(data["authors"] as? JsonArray).joinToString(", ")
        val artist = extractEntityNames(data["artists"] as? JsonArray).joinToString(", ")
        val synopsisHtml = (data["synopsisHtml"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val description = if (synopsisHtml.isNotBlank()) {
            Jsoup.parseBodyFragment(synopsisHtml).text().trim()
        } else ""
        val status = translateStatus((data["status"] as? JsonPrimitive)?.contentOrNull)
        val genres = buildList {
            addAll(extractEntityNames(data["genres"] as? JsonArray))
            addAll(extractEntityNames(data["demographics"] as? JsonArray))
            addAll(extractEntityNames(data["themes"] as? JsonArray))
        }.distinct()
        val isAdult = detectAdultFromObject(data, genres)

        SourceMangaDetails(
            sourceId = id,
            url = canonicalUrl,
            title = title,
            coverUrl = cover,
            author = author,
            artist = artist,
            description = description,
            status = status,
            genres = genres,
            isAdult = isAdult
        )
    }

    override suspend fun getChapters(mangaUrl: String): List<SourceChapter> = withContext(Dispatchers.IO) {
        val hid = extractHid(mangaUrl)
        val primaryLang = resolveLangCode(preferredLanguageProvider()) ?: "pt-br"
        val primary = fetchAllChaptersForLanguage(hid, primaryLang)
        if (primary.isNotEmpty() || primaryLang == "en") {
            return@withContext primary
        }
        fetchAllChaptersForLanguage(hid, "en")
    }

    override suspend fun getPageUrls(chapterUrl: String): List<SourcePage> = withContext(Dispatchers.IO) {
        val chapterId = extractChapterId(chapterUrl)
        val apiUrl = buildSignedApiUrl("/chapters/$chapterId")
        val root = json.parseToJsonElement(networkClient.executeGet(apiUrl, headers)).jsonObject
        val data = root["data"] as? JsonObject ?: return@withContext emptyList()
        val pagesArr = (data["pages"] as? JsonArray).orEmpty()

        pagesArr.mapNotNull { el ->
            when (el) {
                is JsonPrimitive -> el.contentOrNull?.trim()
                is JsonObject -> (el["url"] as? JsonPrimitive)?.contentOrNull?.trim()
                else -> null
            }?.takeIf { it.isNotBlank() }
        }.distinct().mapIndexed { idx, imgUrl ->
            SourcePage(
                index = idx,
                imageUrl = imgUrl,
                headers = imageHeaders
            )
        }
    }

    private fun fetchAllChaptersForLanguage(hid: String, langCode: String): List<SourceChapter> {
        val chapters = mutableListOf<SourceChapter>()
        var page = 1
        var lastPage = 1

        while (page <= lastPage && page <= MAX_CHAPTER_PAGES) {
            val url = buildSignedApiUrl(
                apiPath = "/titles/$hid/chapters",
                params = listOf(
                    "language" to langCode,
                    "sort" to "number",
                    "order" to "desc",
                    "page" to page.toString(),
                    "limit" to CHAPTER_PAGE_SIZE.toString()
                )
            )
            val root = json.parseToJsonElement(networkClient.executeGet(url, headers)).jsonObject
            val meta = root["meta"] as? JsonObject
            lastPage = (meta?.get("lastPage") as? JsonPrimitive)?.intOrNull ?: 1
            val items = (root["items"] as? JsonArray).orEmpty()
            if (items.isEmpty()) break

            items.forEach { el ->
                val obj = el as? JsonObject ?: return@forEach
                val chapId = (obj["id"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                if (chapId.isBlank()) return@forEach

                val number = (obj["number"] as? JsonPrimitive)?.let { p ->
                    p.floatOrNull ?: p.contentOrNull?.toFloatOrNull()
                } ?: -1f
                val numberText = if (number >= 0f) {
                    if (number % 1f == 0f) number.toInt().toString() else number.toString()
                } else ""
                val rawName = (obj["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val type = (obj["type"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val createdAtSec = (obj["createdAt"] as? JsonPrimitive)?.longOrNull ?: 0L

                val title = buildString {
                    if (numberText.isNotBlank()) {
                        append("Cap. $numberText")
                        if (rawName.isNotBlank()) append(" — $rawName")
                    } else {
                        append(rawName.ifBlank { "Capítulo $chapId" })
                    }
                }

                chapters.add(
                    SourceChapter(
                        sourceId = id,
                        url = "$baseUrl/title/$hid/chapter/$chapId",
                        title = title,
                        chapterNumber = number,
                        scanlator = listOfNotNull(
                            type.takeIf { it.isNotBlank() },
                            langCode.uppercase(Locale.ROOT)
                        ).joinToString(" • "),
                        language = langCode,
                        uploadedAt = if (createdAtSec > 0L) createdAtSec * 1000L else 0L
                    )
                )
            }
            page++
        }
        return chapters
    }

    private fun parseCatalogResponse(rawBody: String): SourcePageResult {
        val root = json.parseToJsonElement(rawBody).jsonObject
        val itemsArr = (root["items"] as? JsonArray).orEmpty()
        val meta = root["meta"] as? JsonObject
        val hasNext = (meta?.get("hasNext") as? JsonPrimitive)?.booleanOrNull ?: false

        val items = itemsArr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val hid = (obj["hid"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val title = (obj["title"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (hid.isBlank() || title.isBlank()) return@mapNotNull null

            val slug = (obj["slug"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val cover = extractPosterUrl(obj["poster"] as? JsonObject)
            val status = translateStatus((obj["status"] as? JsonPrimitive)?.contentOrNull)
            val itemGenres = buildList {
                addAll(extractEntityNames(obj["genres"] as? JsonArray))
                addAll(extractEntityNames(obj["demographics"] as? JsonArray))
                addAll(extractEntityNames(obj["themes"] as? JsonArray))
                addAll(extractEntityNames(obj["tags"] as? JsonArray))
            }
            val isAdult = detectAdultFromObject(obj, itemGenres)

            SourceManga(
                sourceId = id,
                url = buildTitleUrl(hid, slug),
                title = title,
                coverUrl = cover,
                subtitle = status,
                isAdult = isAdult
            )
        }.distinctBy { it.url }

        return SourcePageResult(
            items = items,
            hasNextPage = hasNext && items.isNotEmpty()
        )
    }

    internal fun buildSignedApiUrl(
        apiPath: String,
        params: List<Pair<String, String>> = emptyList()
    ): String {
        val normalizedPath = if (apiPath.startsWith("/")) apiPath else "/$apiPath"
        val sortedParams = params.sortedBy { it.first }
        val signTarget = buildString {
            append(normalizedPath)
            if (sortedParams.isNotEmpty()) {
                append('?')
                var lastKey = ""
                var arrayIndex = 0
                append(
                    sortedParams.joinToString("&") { (key, value) ->
                        val canonicalKey = if (key.endsWith("[]")) {
                            if (lastKey != key) arrayIndex = 0
                            lastKey = key
                            key.dropLast(2) + "[${arrayIndex++}]"
                        } else {
                            key
                        }
                        "$canonicalKey=$value"
                    }
                )
            }
        }
        val vrf = VrfSigner.sign(signTarget)
        val builder = "$baseUrl/api$normalizedPath".toHttpUrl().newBuilder()
        sortedParams.forEach { (k, v) -> builder.addQueryParameter(k, v) }
        builder.addQueryParameter("vrf", vrf)
        return builder.build().toString()
    }

    private fun buildTitleUrl(hid: String, slug: String): String =
        if (slug.isNotBlank()) "$baseUrl/title/$hid-$slug" else "$baseUrl/title/$hid"

    private fun extractHid(urlOrHid: String): String {
        val clean = urlOrHid.trim().substringBefore("?").substringBefore("#").trimEnd('/')
        val segment = if (clean.contains("/title/")) {
            clean.substringAfter("/title/").substringBefore("/")
        } else {
            clean.substringAfterLast("/")
        }
        return when {
            segment.contains(".") -> segment.substringAfterLast(".")
            segment.contains("-") -> segment.substringBefore("-")
            else -> segment
        }
    }

    private fun extractChapterId(urlOrId: String): String {
        val clean = urlOrId.trim().substringBefore("?").substringBefore("#").trimEnd('/')
        val tail = clean.substringAfterLast("/")
        return tail.substringBefore("-")
    }

    private fun extractPosterUrl(poster: JsonObject?): String {
        if (poster == null) return ""
        return (poster["large"] as? JsonPrimitive)?.contentOrNull?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: (poster["medium"] as? JsonPrimitive)?.contentOrNull?.trim()
                ?.takeIf { it.isNotBlank() }
            ?: (poster["small"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    }

    private fun detectAdultFromObject(obj: JsonObject, genres: List<String>): Boolean {
        val explicitFlag = (obj["isAdult"] as? JsonPrimitive)?.booleanOrNull == true ||
            (obj["adult"] as? JsonPrimitive)?.booleanOrNull == true ||
            (obj["nsfw"] as? JsonPrimitive)?.booleanOrNull == true
        val rating = (obj["contentRating"] as? JsonPrimitive)?.contentOrNull
            ?: (obj["ageRating"] as? JsonPrimitive)?.contentOrNull
            ?: (obj["rating"] as? JsonPrimitive)?.contentOrNull
        return AdultContentFilter.isAdultMetadata(
            tags = genres,
            contentRating = rating,
            explicitAdultFlag = explicitFlag
        )
    }

    private fun extractEntityNames(array: JsonArray?): List<String> {
        if (array == null) return emptyList()
        return array.mapNotNull { el ->
            when (el) {
                is JsonPrimitive -> el.contentOrNull?.trim()
                is JsonObject -> (el["title"] as? JsonPrimitive)?.contentOrNull?.trim()
                    ?: (el["name"] as? JsonPrimitive)?.contentOrNull?.trim()
                else -> null
            }?.takeIf { it.isNotBlank() }
        }
    }

    private fun resolveLangCode(raw: String?): String? = when (raw?.lowercase(Locale.ROOT)?.trim()) {
        "all" -> null
        "pt-br", "pt_br", "pt", "", null -> "pt-br"
        "es", "es-419", "es-la" -> "es-la"
        "en" -> "en"
        else -> raw.lowercase(Locale.ROOT).trim()
    }

    private fun mapStatusFilter(status: String): String? = when (status.lowercase(Locale.ROOT).trim()) {
        "ongoing" -> "releasing"
        "completed" -> "finished"
        "hiatus" -> "on_hiatus"
        "cancelled", "canceled" -> "discontinued"
        else -> null
    }

    private fun translateStatus(raw: String?): String = when (raw?.lowercase(Locale.ROOT)?.trim()) {
        "releasing", "ongoing" -> "Em andamento"
        "finished", "completed" -> "Concluído"
        "on_hiatus", "hiatus" -> "Em hiato"
        "discontinued", "cancelled" -> "Cancelado"
        else -> "Desconhecido"
    }

    internal object VrfSigner {
        private const val TABLE_1 =
            "yINlmUNho8VYJT+ibTIP+9ESiULpVEtMOoD6U6lRE0R/xwXo/Xp9NrUgC4cw/Lmo33vUyjUE40kUoEWIr/fxfNNcq2s79ShQ5NhNrFnJ4hXPwOu/SuXzIbuTQKGFvfm08E9jvCfqAtoDqvQq3dVWPQFmJjgvkISBeXY3BgANR+yVnjGbcxZ47d6kLNfZPIayTq3/YGySb1KuVZodWp/WGNAO5pfMcpaK53Hhs0allBszaMaxuouOwdxbwgxIw6YunSsXjI05Yi0j9j4eHKfSXR8Ifo/Od+8iamRfCXTyvm7NGRGYdcQ0ywcK/u6RXhrbcCm4t2eCtrDgQVecJGkQ+A=="
        private const val KEY_1 = "0Ec58JOY3uBzJK9m3zqIOpdlF7UFiax9DmA="

        private const val TABLE_2 =
            "IUFltCxD3Oc2cwCgkJffthaOg9cgPUb0LgW6H/VtfcF0kc5F25t+aWj6JH9VOhOaY0rAFdUxlDnl5BLNvwEJvQtP5qcw7vdb/K+chnbwnspSHT8mz5lqwz41TezG0hkO06FTjJZhsyNuFLDpD2ZZxQj/QIRcF90zpmQ7Byu483WsQqUE0C342HL+JXngRB6fRzxRyVTaKu83h7UYTJ0QMt6ixFh6S3F8gqkKwrGTL3jHNBsD45UnifK8+RGtishQV2K3rujLKEkiZxpr2dYcudFW4oFsDKhad3CLBvuyTqsCo4B7mL5IKQ1vXo/MOOvq1I1d8ar9X6Ttu5KF4fZgiA=="
        private const val KEY_2 = "AAdjb1iPY8CiDmq9H34tKTBF8a3oDQ=="

        private const val TABLE_3 =
            "NQHlu1/wVO5EmkwQymF810qqY2xG1k2obcas4Z9mCsPEIFl9pRIjFxbJ7ybMHbBckT5Ton85E0FOeHezbh/mjlEYpmpnlXOS8dgrqeq2KfxImTh1YK9y0PeMNhzA1OQzSY9brYOJq/l2QnE/hwOeZIhPixVSKIUlDb5vLcH6RWKxkIEMuP0bDwIqQ71AJJaEaMJL7A6YtyIwoRT+L5v4aZzodN/0+3nOGsfblFjgxSfPzVDjNFeNl5P26+kEC/8AHgdrpAbt3hHz3HrRN1Y6e+JHgF7ncFWnoF0y3THL1S71WgWGCa6KtSzTCCG58n68nTyj2T3Sshk7utqCtMi/ZQ=="
        private const val KEY_3 = "DELOJgPsVaCcblDtTGMdHzM="

        private data class Stage(val table: ByteArray, val key: ByteArray, val iv: Int)

        private val stages: List<Stage> by lazy {
            listOf(
                Stage(decodeB64(TABLE_1), decodeB64(KEY_1), 0x5A),
                Stage(decodeB64(TABLE_2), decodeB64(KEY_2), 0x35),
                Stage(decodeB64(TABLE_3), decodeB64(KEY_3), 0xBA)
            )
        }

        private fun decodeB64(value: String): ByteArray =
            value.decodeBase64()?.toByteArray()
                ?: throw IllegalStateException("Falha ao decodificar tabela VRF do MangaFire.")

        fun sign(path: String): String {
            var data = path.toByteArray(Charsets.UTF_8)
            for (stage in stages) {
                data = applyStage(data, stage.table, stage.key, stage.iv)
            }
            return ByteString.of(*data).base64Url().trimEnd('=')
        }

        private fun applyStage(
            input: ByteArray,
            table: ByteArray,
            key: ByteArray,
            iv: Int
        ): ByteArray {
            val out = ByteArray(input.size)
            var prev = iv
            val keySize = key.size
            for (i in input.indices) {
                val idx = (input[i].toInt() xor key[i % keySize].toInt() xor prev) and 0xFF
                prev = table[idx].toInt() and 0xFF
                out[i] = prev.toByte()
            }
            return out
        }
    }

    companion object {
        const val SOURCE_ID = "mangafire"
        const val DEFAULT_BASE_URL = "https://mangafire.to"
        private const val PAGE_SIZE = 30
        private const val CHAPTER_PAGE_SIZE = 200
        private const val MAX_CHAPTER_PAGES = 10
    }
}
