package com.example.data.sources.impl

import com.example.data.network.NetworkClient
import com.example.data.sources.MangaSource
import com.example.data.sources.ParsedHttpSource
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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import java.security.MessageDigest
import java.util.Locale

class NexusToonsSource(
    private val networkClient: NetworkClient,
    apiBaseUrl: String = DEFAULT_BASE_URL
) : MangaSource {

    override val id: String = SOURCE_ID
    override val name: String = "NexusToons"
    override val baseUrl: String = apiBaseUrl.trimEnd('/')
    override val language: String = "pt-br"
    override val supportsLatest: Boolean = true
    override val headers: Map<String, String> = mapOf(
        "Accept" to "application/json",
        "Referer" to "${this.baseUrl}/",
        "Accept-Language" to "pt-BR,pt;q=0.9,en;q=0.8"
    )

    private val imageHeaders: Map<String, String> = mapOf(
        "Referer" to "${this.baseUrl}/",
        "Accept" to NetworkClient.IMAGE_ACCEPT_HEADER
    )

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun getPopular(page: Int): SourcePageResult = withContext(Dispatchers.IO) {
        val safePage = page.coerceAtLeast(1)
        val url = "$baseUrl/api/mangas".toHttpUrl().newBuilder()
            .addQueryParameter("sortBy", "views")
            .addQueryParameter("page", safePage.toString())
            .addQueryParameter("limit", PAGE_SIZE.toString())
            .build()
            .toString()
        parseCatalogResponse(networkClient.executeGet(url, headers), safePage)
    }

    override suspend fun getLatest(page: Int): SourcePageResult = withContext(Dispatchers.IO) {
        val safePage = page.coerceAtLeast(1)
        val url = "$baseUrl/api/mangas".toHttpUrl().newBuilder()
            .addQueryParameter("sortBy", "lastChapterAt")
            .addQueryParameter("page", safePage.toString())
            .addQueryParameter("limit", PAGE_SIZE.toString())
            .build()
            .toString()
        parseCatalogResponse(networkClient.executeGet(url, headers), safePage)
    }

    override suspend fun search(
        query: String,
        page: Int,
        filters: SearchFilters
    ): SourcePageResult = withContext(Dispatchers.IO) {
        val safePage = page.coerceAtLeast(1)
        val builder = "$baseUrl/api/mangas".toHttpUrl().newBuilder()
            .addQueryParameter("page", safePage.toString())
            .addQueryParameter("limit", PAGE_SIZE.toString())

        if (query.isNotBlank()) {
            builder.addQueryParameter("search", query.trim())
        }
        when (filters.sortBy) {
            "latest" -> builder.addQueryParameter("sortBy", "lastChapterAt")
            "popular" -> builder.addQueryParameter("sortBy", "views")
            else -> if (query.isBlank()) builder.addQueryParameter("sortBy", "views")
        }
        if (filters.status.isNotBlank()) {
            builder.addQueryParameter("status", filters.status.lowercase(Locale.ROOT))
        }

        parseCatalogResponse(networkClient.executeGet(builder.build().toString(), headers), safePage)
    }

    override suspend fun getMangaDetails(url: String): SourceMangaDetails = withContext(Dispatchers.IO) {
        val slug = extractSlug(url)
        val apiUrl = "$baseUrl/api/manga/$slug"
        val obj = decodePayload(networkClient.executeGet(apiUrl, headers)).jsonObject

        val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "Sem título" }
        val cover = resolveImageUrl(obj["coverImage"]?.jsonPrimitive?.contentOrNull)
        val author = obj["author"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val artist = obj["artist"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val description = obj["description"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val status = translateStatus(obj["status"]?.jsonPrimitive?.contentOrNull)
        val genres = extractGenres(obj["categories"] as? JsonArray)
        val isAdult = detectAdultFromObject(obj, genres)

        SourceMangaDetails(
            sourceId = id,
            url = "$baseUrl/manga/$slug",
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
        val slug = extractSlug(mangaUrl)
        val apiUrl = "$baseUrl/api/manga/$slug"
        val obj = decodePayload(networkClient.executeGet(apiUrl, headers)).jsonObject
        val rawChapters = (obj["chapters"] as? JsonArray).orEmpty()

        val parsed = rawChapters.mapNotNull { el ->
            val ch = el as? JsonObject ?: return@mapNotNull null
            val chapId = (ch["id"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (chapId.isBlank()) return@mapNotNull null

            val accessLevel = (ch["accessLevel"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val coinCost = (ch["coinCost"] as? JsonPrimitive)?.intOrNull ?: 0
            val isPublic = (accessLevel.isBlank() || accessLevel.equals("public", ignoreCase = true)) && coinCost <= 0

            val numberStr = (ch["number"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val rawTitle = (ch["title"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val createdAt = (ch["createdAt"] as? JsonPrimitive)?.contentOrNull

            val formattedTitle = buildString {
                if (numberStr.isNotBlank()) {
                    append("Cap. $numberStr")
                    if (rawTitle.isNotBlank() && !rawTitle.equals(numberStr, ignoreCase = true)) {
                        append(" — $rawTitle")
                    }
                } else {
                    append(rawTitle.ifBlank { "Capítulo $chapId" })
                }
            }

            val chapNum = numberStr.toFloatOrNull()
                ?: ParsedHttpSource.extractChapterNumber(formattedTitle)

            val chapter = SourceChapter(
                sourceId = id,
                url = "$baseUrl/capitulo/$chapId",
                title = formattedTitle,
                chapterNumber = chapNum,
                language = language,
                uploadedAt = ParsedHttpSource.parseChapterDate(createdAt)
            )
            chapter to isPublic
        }

        val publicOnly = parsed.filter { it.second }.map { it.first }
        val result = if (publicOnly.isNotEmpty()) publicOnly else parsed.map { it.first }
        result.sortedWith(
            compareByDescending<SourceChapter> { it.chapterNumber }
                .thenByDescending { it.uploadedAt }
        )
    }

    override suspend fun getPageUrls(chapterUrl: String): List<SourcePage> = withContext(Dispatchers.IO) {
        val chapterId = extractChapterId(chapterUrl)
        val apiUrl = "$baseUrl/api/chapter/$chapterId"
        val obj = decodePayload(networkClient.executeGet(apiUrl, headers)).jsonObject
        val pagesArr = (obj["pages"] as? JsonArray).orEmpty()

        val orderedUrls = pagesArr.mapIndexedNotNull { idx, el ->
            when (el) {
                is JsonPrimitive -> {
                    val img = resolveImageUrl(el.contentOrNull)
                    if (img.isBlank()) null else (idx to img)
                }
                is JsonObject -> {
                    val img = resolveImageUrl(
                        (el["imageUrl"] as? JsonPrimitive)?.contentOrNull
                            ?: (el["url"] as? JsonPrimitive)?.contentOrNull
                            ?: (el["src"] as? JsonPrimitive)?.contentOrNull
                    )
                    val pageNum = (el["pageNumber"] as? JsonPrimitive)?.intOrNull ?: (idx + 1)
                    if (img.isBlank()) null else (pageNum to img)
                }
                else -> null
            }
        }
            .sortedBy { it.first }
            .map { it.second }
            .distinct()

        val pageHeaders = NetworkClient.buildImageHeaders(
            baseHeaders = imageHeaders,
            refererFallback = "$baseUrl/",
            userAgent = networkClient.effectiveUserAgent(),
            includeAdBlockBypass = false
        )
        orderedUrls.mapIndexed { idx, imgUrl ->
            SourcePage(
                index = idx,
                imageUrl = imgUrl,
                headers = pageHeaders
            )
        }
    }

    private fun parseCatalogResponse(rawBody: String, requestedPage: Int): SourcePageResult {
        val root = decodePayload(rawBody).jsonObject
        val data = (root["data"] as? JsonArray).orEmpty()
        val currentPage = (root["page"] as? JsonPrimitive)?.intOrNull ?: requestedPage
        val totalPages = (root["pages"] as? JsonPrimitive)?.intOrNull ?: currentPage

        val items = data.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val slug = (obj["slug"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val title = (obj["title"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (slug.isBlank() || title.isBlank()) return@mapNotNull null

            val cover = resolveImageUrl((obj["coverImage"] as? JsonPrimitive)?.contentOrNull)
            val status = translateStatus((obj["status"] as? JsonPrimitive)?.contentOrNull)
            val itemGenres = extractGenres(obj["categories"] as? JsonArray)
            val isAdult = detectAdultFromObject(obj, itemGenres)

            SourceManga(
                sourceId = id,
                url = "$baseUrl/manga/$slug",
                title = title,
                coverUrl = cover,
                subtitle = status,
                isAdult = isAdult
            )
        }.distinctBy { it.url }

        return SourcePageResult(
            items = items,
            hasNextPage = currentPage < totalPages && items.isNotEmpty()
        )
    }

    private fun decodePayload(rawBody: String): JsonElement {
        val parsed = json.parseToJsonElement(rawBody)
        val obj = parsed as? JsonObject ?: return parsed
        val encoded = (obj["d"] as? JsonPrimitive)?.contentOrNull
        val keyIdx = (obj["k"] as? JsonPrimitive)?.intOrNull
        val version = (obj["v"] as? JsonPrimitive)?.intOrNull
        if (encoded != null && keyIdx != null && (version == 1 || version == 2)) {
            val effectiveKey = if (version == 1) 0 else keyIdx
            val decrypted = OrionCryptoDecoder.decrypt(effectiveKey, encoded)
            return json.parseToJsonElement(decrypted)
        }
        return parsed
    }

    private fun extractGenres(categories: JsonArray?): List<String> {
        if (categories == null) return emptyList()
        return categories.mapNotNull { item ->
            when (item) {
                is JsonPrimitive -> item.contentOrNull?.trim()
                is JsonObject -> {
                    val nested = item["category"] as? JsonObject
                    (nested?.get("name") as? JsonPrimitive)?.contentOrNull?.trim()
                        ?: (item["name"] as? JsonPrimitive)?.contentOrNull?.trim()
                }
                else -> null
            }
        }.filter { it.isNotBlank() }.distinct()
    }

    private fun detectAdultFromObject(obj: JsonObject, genres: List<String>): Boolean {
        val explicitFlag = (obj["isAdult"] as? JsonPrimitive)?.booleanOrNull == true ||
            (obj["adult"] as? JsonPrimitive)?.booleanOrNull == true ||
            (obj["nsfw"] as? JsonPrimitive)?.booleanOrNull == true ||
            (obj["isNsfw"] as? JsonPrimitive)?.booleanOrNull == true
        val rating = (obj["contentRating"] as? JsonPrimitive)?.contentOrNull
            ?: (obj["ageRating"] as? JsonPrimitive)?.contentOrNull
            ?: (obj["rating"] as? JsonPrimitive)?.contentOrNull
        val extraTags = extractGenres(obj["genres"] as? JsonArray) + extractGenres(obj["tags"] as? JsonArray)
        return AdultContentFilter.isAdultMetadata(
            tags = genres + extraTags,
            contentRating = rating,
            explicitAdultFlag = explicitFlag
        )
    }

    private fun extractSlug(urlOrSlug: String): String {
        val clean = urlOrSlug.trim().substringBefore("?").substringBefore("#").trimEnd('/')
        return clean.substringAfterLast("/")
    }

    private fun extractChapterId(urlOrId: String): String {
        val clean = urlOrId.trim().substringBefore("?").substringBefore("#").trimEnd('/')
        return clean.substringAfterLast("/")
    }

    private fun resolveImageUrl(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isBlank()) return ""
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
        if (trimmed.startsWith("//")) return "https:$trimmed"
        return "$baseUrl/${trimmed.trimStart('/')}"
    }

    private fun translateStatus(raw: String?): String = when (raw?.lowercase(Locale.ROOT)?.trim()) {
        "ongoing", "em andamento" -> "Em andamento"
        "completed", "finished", "completo", "concluído" -> "Concluído"
        "hiatus", "on_hiatus", "em hiato" -> "Em hiato"
        "cancelled", "canceled", "discontinued", "cancelado" -> "Cancelado"
        else -> "Desconhecido"
    }

    internal object OrionCryptoDecoder {
        private const val SECRET = "OrionNexus2025CryptoKey!Secure"

        private data class KeyState(
            val key: ByteArray,
            val sbox: IntArray,
            val rsbox: IntArray
        )

        private val keyStates: List<KeyState> by lazy {
            val digest = MessageDigest.getInstance("SHA-256")
            (0 until 5).map { idx ->
                val hash = digest.digest("_orion_key_${idx}_v2_$SECRET".toByteArray(Charsets.UTF_8))
                val sbox = IntArray(256) { it }
                var j = 0
                for (a in 0 until 256) {
                    j = (j + sbox[a] + (hash[a % hash.size].toInt() and 0xFF)) and 0xFF
                    val tmp = sbox[a]
                    sbox[a] = sbox[j]
                    sbox[j] = tmp
                }
                val rsbox = IntArray(256)
                for (a in 0 until 256) {
                    rsbox[sbox[a]] = a
                }
                KeyState(key = hash, sbox = sbox, rsbox = rsbox)
            }
        }

        private fun rotateRight(value: Int, shift: Int): Int {
            val s = shift % 8
            return ((value ushr s) or (value shl (8 - s))) and 0xFF
        }

        private fun rotateLeft(value: Int, shift: Int): Int {
            val s = shift % 8
            return ((value shl s) or (value ushr (8 - s))) and 0xFF
        }

        fun decrypt(keyIndex: Int, base64Payload: String): String {
            require(keyIndex in keyStates.indices) { "Índice de chave Orion inválido: $keyIndex" }
            val state = keyStates[keyIndex]
            val key = state.key
            val rsbox = state.rsbox
            val cipher = base64Payload.decodeBase64()?.toByteArray()
                ?: throw IllegalArgumentException("Payload Base64 inválido do NexusToons.")
            val plain = ByteArray(cipher.size)
            val keyLen = key.size

            for (c in cipher.indices.reversed()) {
                var value = cipher[c].toInt() and 0xFF
                val prev = if (c > 0) (cipher[c - 1].toInt() and 0xFF) else (key[keyLen - 1].toInt() and 0xFF)
                value = value xor prev
                value = rsbox[value]
                val shift = (((key[(c + 3) % keyLen].toInt() and 0xFF) + (c and 0xFF)) and 0xFF) % 7 + 1
                value = rotateRight(value, shift)
                value = value xor (key[c % keyLen].toInt() and 0xFF)
                plain[c] = value.toByte()
            }
            return plain.toString(Charsets.UTF_8)
        }

        internal fun encrypt(keyIndex: Int, plaintext: String): String {
            require(keyIndex in keyStates.indices) { "Índice de chave Orion inválido: $keyIndex" }
            val state = keyStates[keyIndex]
            val key = state.key
            val sbox = state.sbox
            val input = plaintext.toByteArray(Charsets.UTF_8)
            val cipher = ByteArray(input.size)
            val keyLen = key.size

            for (c in input.indices) {
                var value = (input[c].toInt() and 0xFF) xor (key[c % keyLen].toInt() and 0xFF)
                val shift = (((key[(c + 3) % keyLen].toInt() and 0xFF) + (c and 0xFF)) and 0xFF) % 7 + 1
                value = rotateLeft(value, shift)
                value = sbox[value]
                val prev = if (c > 0) (cipher[c - 1].toInt() and 0xFF) else (key[keyLen - 1].toInt() and 0xFF)
                value = value xor prev
                cipher[c] = value.toByte()
            }
            return cipher.toByteString().base64()
        }
    }

    companion object {
        const val SOURCE_ID = "nexustoons"
        const val DEFAULT_BASE_URL = "https://nexustoons.com"
        private const val PAGE_SIZE = 24
    }
}
