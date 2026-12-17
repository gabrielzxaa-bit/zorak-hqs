package com.example.data.ranking

import com.example.data.local.RankingIdentity
import com.example.data.network.HttpStatusException
import com.example.data.network.NetworkClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

enum class RankingPeriod(val apiValue: String, val label: String) {
    DAY("day", "Diário"),
    WEEK("week", "Semanal"),
    GLOBAL("global", "Global")
}

@Serializable
data class RankingSyncRequest(
    val readerId: String,
    val nickname: String,
    val chapterHashes: List<String>
)

@Serializable
data class RankingReaderProfile(
    val readerId: String = "",
    val nickname: String = "",
    val totalChapters: Int = 0
)

@Serializable
data class RankingPeriodKeys(
    val dayKey: String = "",
    val weekKey: String = ""
)

@Serializable
data class RankingSyncResponse(
    val ok: Boolean = false,
    val accepted: Int = 0,
    val ignoredDuplicates: Int = 0,
    val rateLimited: Int = 0,
    val reader: RankingReaderProfile? = null,
    val periods: RankingPeriodKeys? = null
)

@Serializable
data class RankingLeaderboardEntry(
    val rank: Int = 0,
    val readerId: String = "",
    val nickname: String = "",
    val chaptersRead: Int = 0
)

@Serializable
data class RankingMeEntry(
    val rank: Int? = null,
    val readerId: String = "",
    val nickname: String = "",
    val chaptersRead: Int = 0
)

@Serializable
data class RankingLeaderboardResponse(
    val period: String = "global",
    val periodKey: String = "",
    val generatedAt: Long = 0L,
    val totalUsers: Int = 0,
    val activeUsers7d: Int = 0,
    val entries: List<RankingLeaderboardEntry> = emptyList(),
    val me: RankingMeEntry? = null
)

class RankingApiClient(
    private val networkClient: NetworkClient
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        coerceInputValues = true
    }

    private val client: OkHttpClient by lazy {
        networkClient.okHttpClient.newBuilder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .callTimeout(18, TimeUnit.SECONDS)
            .build()
    }

    suspend fun sync(
        apiBaseUrl: String,
        identity: RankingIdentity,
        chapterHashes: List<String>
    ): Result<RankingSyncResponse> = withContext(Dispatchers.IO) {
        try {
            val cleanBase = validateBaseUrl(apiBaseUrl)
            require(chapterHashes.size <= MAX_HASHES_PER_REQUEST) {
                "Máximo de $MAX_HASHES_PER_REQUEST hashes por requisição."
            }
            val url = "$cleanBase/v1/sync"
            val payload = RankingSyncRequest(
                readerId = identity.readerId,
                nickname = identity.nickname,
                chapterHashes = chapterHashes
            )
            val bodyJson = json.encodeToString(payload)
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("Content-Type", "application/json; charset=utf-8")
                .header(HEADER_READER_SECRET, identity.readerSecret)
                .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw HttpStatusException(
                        code = response.code,
                        requestUrl = url,
                        message = "Ranking API retornou HTTP ${response.code}."
                    )
                }
                val parsed = json.decodeFromString<RankingSyncResponse>(rawBody)
                if (!parsed.ok) {
                    throw IllegalStateException("Resposta inválida do servidor de ranking.")
                }
                Result.success(parsed)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchLeaderboard(
        apiBaseUrl: String,
        period: RankingPeriod,
        readerId: String
    ): Result<RankingLeaderboardResponse> = withContext(Dispatchers.IO) {
        try {
            val cleanBase = validateBaseUrl(apiBaseUrl)
            val baseHttpUrl = "$cleanBase/v1/leaderboard".toHttpUrlOrNull()
                ?: throw IllegalArgumentException("URL da API de ranking inválida: $apiBaseUrl")
            val url = baseHttpUrl.newBuilder()
                .addQueryParameter("period", period.apiValue)
                .addQueryParameter("readerId", readerId)
                .build()
                .toString()

            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("Cache-Control", "no-cache")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw HttpStatusException(
                        code = response.code,
                        requestUrl = url,
                        message = "Não foi possível carregar o ranking (HTTP ${response.code})."
                    )
                }
                val parsed = json.decodeFromString<RankingLeaderboardResponse>(rawBody)
                Result.success(parsed)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun validateBaseUrl(rawUrl: String): String {
        val clean = rawUrl.trim().trimEnd('/')
        if (networkClient.allowLocalhostForTesting) {
            val parsed = clean.toHttpUrlOrNull()
                ?: throw IllegalArgumentException("URL da API de ranking inválida: $rawUrl")
            require(parsed.scheme == "http" || parsed.scheme == "https") {
                "Esquema de URL não permitido: ${parsed.scheme}"
            }
            return clean
        }
        NetworkClient.validateExternalHttpUrl(clean)
        return clean
    }

    companion object {
        const val HEADER_READER_SECRET = "X-Reader-Secret"
        const val MAX_HASHES_PER_REQUEST = 50
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
