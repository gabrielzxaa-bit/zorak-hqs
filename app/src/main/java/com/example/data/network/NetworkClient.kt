package com.example.data.network

import com.example.data.local.UserSettings
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.util.Locale
import java.util.concurrent.TimeUnit

class HttpStatusException(
    val code: Int,
    val requestUrl: String,
    message: String = "HTTP $code ao acessar $requestUrl"
) : IOException(message) {
    val requiresWebViewBypass: Boolean
        get() = code == 403 || code == 503 || code == 429
}

/**
 * Sinaliza que a fonte exigiu verificação anti-bot interativa (Cloudflare/Turnstile/Captcha)
 * que não pôde ser resolvida automaticamente em segundo plano.
 */
class AntiBotChallengeException(
    val challengeUrl: String,
    val httpCode: Int? = null,
    message: String = "Proteção anti-bot (Cloudflare/Captcha) detectada. Resolva no WebView interno para carregar o capítulo."
) : IOException(message)

data class WebViewFetchResult(
    val html: String,
    val finalUrl: String,
    val isChallengePage: Boolean
)

fun interface WebViewHtmlFetcher {
    suspend fun fetchRenderedHtml(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Long
    ): WebViewFetchResult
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
    internal val allowLocalhostForTesting: Boolean = false,
    initialWebViewHtmlFetcher: WebViewHtmlFetcher? = null
) {
    @Volatile
    private var _userAgent: String = UserSettings.DEFAULT_USER_AGENT

    var userAgent: String
        get() = _userAgent
        set(value) {
            _userAgent = sanitizeUserAgent(value)
        }

    @Volatile
    var webViewHtmlFetcher: WebViewHtmlFetcher? = initialWebViewHtmlFetcher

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
        if (original.header("User-Agent").isNullOrBlank()) {
            builder.header("User-Agent", effectiveUserAgent())
        }
        if (original.header("Accept-Language").isNullOrBlank()) {
            builder.header("Accept-Language", DEFAULT_ACCEPT_LANGUAGE)
        }
        chain.proceed(builder.build())
    }

    /**
     * Garante que redirects para hosts de CDN distintos do host original não carreguem um
     * cabeçalho `Origin` incompatível, preservando `Referer`, `Accept`, `User-Agent` e cookies.
     */
    private val crossHostSanitizerInterceptor = Interceptor { chain ->
        val req = chain.request()
        val origin = req.header("Origin")
        val cleaned = if (!origin.isNullOrBlank()) {
            val originHost = origin.toHttpUrlOrNull()?.host
            if (!originHost.isNullOrBlank() &&
                !originHost.equals(req.url.host, ignoreCase = true) &&
                req.method.equals("GET", ignoreCase = true) &&
                req.header("Accept")?.contains("image/", ignoreCase = true) == true
            ) {
                req.newBuilder().removeHeader("Origin").build()
            } else {
                req
            }
        } else {
            req
        }
        chain.proceed(cleaned)
    }

    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .dns(switchableDns)
        .cookieJar(cookieJar)
        .addInterceptor(adBlockInterceptor)
        .addInterceptor(userAgentInterceptor)
        .addNetworkInterceptor(crossHostSanitizerInterceptor)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun effectiveUserAgent(): String = sanitizeUserAgent(_userAgent)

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

    /**
     * Baixa uma imagem de página de capítulo garantindo:
     * - `Accept: image/avif,image/webp,image/apng,image/*,*/*;q=0.8`
     * - `User-Agent` consistente com WebView/OkHttp (ou override explícito da fonte)
     * - `Referer` preservado
     * - Cookies compartilhados pelo [PersistentCookieJar]
     * - Isenção absoluta de bloqueio pelo [AdBlockEngine] / [AdBlockInterceptor]
     */
    fun executeImageRaw(
        url: String,
        headers: Map<String, String> = emptyMap(),
        refererFallback: String? = null
    ): Response {
        val imageHeaders = buildImageHeaders(
            baseHeaders = headers,
            refererFallback = refererFallback,
            userAgent = effectiveUserAgent(),
            includeAdBlockBypass = true
        )
        return executeRaw(url, imageHeaders)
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
        const val IMAGE_ACCEPT_HEADER = "image/avif,image/webp,image/apng,image/*,*/*;q=0.8"
        const val HTML_ACCEPT_HEADER =
            "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8"
        const val DEFAULT_ACCEPT_LANGUAGE = "pt-BR,pt;q=0.9,en-US;q=0.8,en;q=0.7"
        const val HEADER_SKIP_ADBLOCK = "X-Zorak-Skip-AdBlock"
        const val DEFAULT_WEBVIEW_TIMEOUT_MS = 15_000L

        private val ANTI_BOT_TITLE_MARKERS = listOf(
            "just a moment",
            "attention required! | cloudflare",
            "checking your browser",
            "one more step",
            "access denied |",
            "ddos-guard",
            "please wait... | cloudflare",
            "verify you are human"
        )

        private val ANTI_BOT_BODY_MARKERS = listOf(
            "cf-browser-verification",
            "cf_chl_opt",
            "_cf_chl_tk",
            "challenges.cloudflare.com/turnstile",
            "cdn-cgi/challenge-platform",
            "cf-challenge-running",
            "id=\"challenge-form\"",
            "id=\"challenge-running\"",
            "id=\"cf-please-wait\"",
            "class=\"cf-turnstile\"",
            "data-sitekey=",
            "ddos-guard.net"
        )

        fun sanitizeUserAgent(raw: String?): String =
            raw?.trim()?.takeIf { it.isNotBlank() } ?: UserSettings.DEFAULT_USER_AGENT

        /**
         * Monta cabeçalhos apropriados para download de imagens de páginas, removendo
         * cabeçalhos incompatíveis (como `Accept: application/json`) e garantindo
         * `Accept: image/...`, `User-Agent` e `Referer`.
         */
        fun buildImageHeaders(
            baseHeaders: Map<String, String>,
            refererFallback: String? = null,
            userAgent: String = UserSettings.DEFAULT_USER_AGENT,
            includeAdBlockBypass: Boolean = true
        ): Map<String, String> {
            val result = LinkedHashMap<String, String>()
            var hasReferer = false
            var hasUserAgent = false
            var existingAccept: String? = null

            baseHeaders.forEach { (rawKey, rawValue) ->
                val key = rawKey.trim()
                val value = rawValue.trim()
                if (key.isEmpty() || value.isEmpty()) return@forEach
                when {
                    key.equals("Accept", ignoreCase = true) -> {
                        existingAccept = value
                    }
                    key.equals("Referer", ignoreCase = true) -> {
                        hasReferer = true
                        result["Referer"] = value
                    }
                    key.equals("User-Agent", ignoreCase = true) -> {
                        hasUserAgent = true
                        result["User-Agent"] = value
                    }
                    key.equals("Origin", ignoreCase = true) -> {
                        // Omitir Origin em requisições simples de imagem (evita 403 em CDNs cross-origin)
                    }
                    else -> result[key] = value
                }
            }

            result["Accept"] = existingAccept
                ?.takeIf { it.contains("image/", ignoreCase = true) }
                ?: IMAGE_ACCEPT_HEADER

            if (!hasUserAgent) {
                result["User-Agent"] = sanitizeUserAgent(userAgent)
            }
            if (!hasReferer && !refererFallback.isNullOrBlank()) {
                val safeRef = refererFallback.trim()
                if (safeRef.startsWith("http://", ignoreCase = true) ||
                    safeRef.startsWith("https://", ignoreCase = true)
                ) {
                    result["Referer"] = safeRef
                }
            }
            if (includeAdBlockBypass) {
                result[HEADER_SKIP_ADBLOCK] = "1"
            }
            return result
        }

        fun isAntiBotChallengeHtml(html: String): Boolean {
            if (html.isBlank()) return false
            val lower = html.lowercase(Locale.ROOT)
            val titleStart = lower.indexOf("<title")
            val titleEnd = if (titleStart >= 0) lower.indexOf("</title>", titleStart) else -1
            val titleText = if (titleStart >= 0 && titleEnd > titleStart) {
                lower.substring(titleStart, titleEnd)
            } else {
                ""
            }
            if (titleText.isNotEmpty() && ANTI_BOT_TITLE_MARKERS.any { titleText.contains(it) }) {
                return true
            }
            // Se houver página muito grande com tags de leitor reais, evitar falso-positivo por
            // scripts de captcha em rodapé/comentários; exigir marcadores inequívocos de challenge.
            val hasHardChallengeMarker =
                lower.contains("cf_chl_opt") ||
                    lower.contains("cf-browser-verification") ||
                    lower.contains("cdn-cgi/challenge-platform") ||
                    lower.contains("id=\"challenge-form\"") ||
                    lower.contains("id=\"challenge-running\"") ||
                    lower.contains("challenges.cloudflare.com/turnstile")
            if (hasHardChallengeMarker) return true

            if (lower.length < 25_000 && ANTI_BOT_BODY_MARKERS.any { lower.contains(it) }) {
                return true
            }
            return false
        }

        fun isLikelyNonImageContentType(contentType: String?): Boolean {
            val ct = contentType?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (ct.isEmpty()) return false
            return ct.startsWith("text/html") ||
                ct.startsWith("application/xhtml") ||
                ct.startsWith("application/json") ||
                ct.startsWith("text/plain")
        }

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
