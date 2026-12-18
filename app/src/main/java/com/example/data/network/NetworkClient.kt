package com.example.data.network

import com.example.data.local.UserSettings
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit

class HttpStatusException(
    val code: Int,
    val requestUrl: String,
    message: String = "HTTP $code ao acessar $requestUrl"
) : IOException(message) {
    val requiresWebViewBypass: Boolean
        get() = code == 403 || code == 503 || code == 429
}

data class HttpProbeResult(
    val code: Int,
    val contentType: String,
    val contentLength: Long,
    val finalUrl: String
)

class NetworkClient(
    val adBlockEngine: AdBlockEngine = AdBlockEngine(),
    initialDnsProvider: DnsProvider = DnsProvider.ADGUARD_DEFAULT,
    initialCustomDohUrl: String = "",
    internal val allowLocalhostForTesting: Boolean = false
) {
    @Volatile
    var userAgent: String = UserSettings.DEFAULT_USER_AGENT

    @Volatile
    private var currentDnsProvider: DnsProvider = initialDnsProvider

    @Volatile
    private var currentCustomDohUrl: String = initialCustomDohUrl.trim()

    private val dnsLock = Any()

    val switchableDns: SwitchableDns = SwitchableDns(
        DnsProviderFactory.createDns(initialDnsProvider, initialCustomDohUrl)
    )

    val cookieJar = PersistentCookieJar(adBlockEngine)

    private val adBlockInterceptor = AdBlockInterceptor(adBlockEngine)

    private val userAgentInterceptor = Interceptor { chain ->
        val original = chain.request()
        val builder = original.newBuilder()
        if (original.header("User-Agent") == null) {
            builder.header("User-Agent", userAgent)
        }
        chain.proceed(builder.build())
    }

    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .dns(switchableDns)
        .cookieJar(cookieJar)
        .addInterceptor(adBlockInterceptor)
        .addInterceptor(userAgentInterceptor)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun configureDns(provider: DnsProvider, customDohUrl: String = "") {
        val normalizedCustom = customDohUrl.trim()
        synchronized(dnsLock) {
            if (provider == currentDnsProvider && normalizedCustom == currentCustomDohUrl) {
                return
            }
            val newDns = DnsProviderFactory.createDns(provider, normalizedCustom)
            switchableDns.updateDelegate(newDns)
            currentDnsProvider = provider
            currentCustomDohUrl = normalizedCustom
        }
    }

    fun executeGet(url: String, headers: Map<String, String> = emptyMap()): String {
        if (!allowLocalhostForTesting) {
            validateExternalHttpUrl(url)
        }
        val request = buildRequest(url, headers)
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw HttpStatusException(response.code, url, formatHttpError(response.code))
            }
            return response.body?.string().orEmpty()
        }
    }

    /** POST sem corpo (usado pelo endpoint AJAX de capítulos do Madara). */
    fun executePostEmpty(url: String, headers: Map<String, String> = emptyMap()): String {
        if (!allowLocalhostForTesting) {
            validateExternalHttpUrl(url)
        }
        val builder = Request.Builder().url(url)
            .post(ByteArray(0).toRequestBody(null))
        headers.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) builder.header(k, v)
        }
        builder.header("X-Requested-With", "XMLHttpRequest")
        okHttpClient.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw HttpStatusException(response.code, url, formatHttpError(response.code))
            }
            return response.body?.string().orEmpty()
        }
    }

    fun executeRaw(url: String, headers: Map<String, String> = emptyMap()): Response {
        if (!allowLocalhostForTesting) {
            validateExternalHttpUrl(url)
        }
        val request = buildRequest(url, headers)
        val response = okHttpClient.newCall(request).execute()
        if (!response.isSuccessful) {
            val code = response.code
            response.close()
            throw HttpStatusException(code, url, formatHttpError(code))
        }
        return response
    }

    fun probeUrl(url: String, headers: Map<String, String> = emptyMap()): HttpProbeResult {
        if (!allowLocalhostForTesting) {
            validateExternalHttpUrl(url)
        }
        val request = buildRequest(url, headers)
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw HttpStatusException(response.code, url, formatHttpError(response.code))
            }
            val contentType = response.header("Content-Type").orEmpty()
            val contentLength = response.body?.contentLength() ?: -1L
            return HttpProbeResult(
                code = response.code,
                contentType = contentType,
                contentLength = contentLength,
                finalUrl = response.request.url.toString()
            )
        }
    }

    private fun buildRequest(url: String, headers: Map<String, String>): Request {
        val builder = Request.Builder().url(url).get()
        headers.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) {
                builder.header(k, v)
            }
        }
        return builder.build()
    }

    fun clearCookies() {
        cookieJar.clearAll()
    }

    companion object {
        fun validateExternalHttpUrl(rawUrl: String) {
            val parsed = rawUrl.toHttpUrlOrNull()
                ?: throw IllegalArgumentException("URL inválida: $rawUrl")
            if (parsed.scheme != "https" && parsed.scheme != "http") {
                throw SecurityException("Esquema de URL não permitido: ${parsed.scheme}")
            }
            val host = parsed.host.lowercase()
            if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "169.254.169.254") {
                throw SecurityException("Acesso a endereço local bloqueado por segurança.")
            }
            runCatching {
                val addr = InetAddress.getByName(host)
                if (addr.isLoopbackAddress || addr.isLinkLocalAddress || addr.isSiteLocalAddress || addr.isAnyLocalAddress) {
                    throw SecurityException("Endereço de rede local ou privado não permitido.")
                }
            }.onFailure { err ->
                if (err is SecurityException) throw err
            }
        }

        private fun formatHttpError(code: Int): String = when (code) {
            403 -> "Acesso bloqueado (HTTP 403 / Cloudflare). Tente abrir no WebView."
            404 -> "Conteúdo não encontrado na fonte (HTTP 404)."
            429 -> "Muitas requisições (HTTP 429). Aguarde ou valide no WebView."
            503 -> "Serviço protegido ou temporariamente indisponível (HTTP 503). Tente abrir no WebView."
            in 500..599 -> "Erro interno no servidor da fonte (HTTP $code)."
            else -> "Erro de rede (HTTP $code)."
        }
    }
}
