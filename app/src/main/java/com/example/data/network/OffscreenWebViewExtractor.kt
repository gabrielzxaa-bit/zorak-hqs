package com.example.data.network

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicReference

/**
 * Extrator auxiliar via [WebView] offscreen para obter o DOM final pós-JavaScript e sincronizar
 * cookies de sessão / anti-bot quando o HTTP direto falha (403/503/desafio) ou retorna 0 páginas.
 *
 * - Serializado por [Mutex] para evitar múltiplas instâncias simultâneas de Chromium na RAM.
 * - Timeout rígido e limpeza completa de recursos na thread principal (`Dispatchers.Main`).
 */
class OffscreenWebViewExtractor(
    private val context: Context,
    private val networkClient: NetworkClient,
    private val adBlockEngine: AdBlockEngine = networkClient.adBlockEngine
) : WebViewHtmlFetcher {

    private val extractionMutex = Mutex()
    private val json = Json { isLenient = true }

    @SuppressLint("SetJavaScriptEnabled")
    override suspend fun fetchRenderedHtml(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Long
    ): WebViewFetchResult = extractionMutex.withLock {
        if (!networkClient.allowLocalhostForTesting) {
            NetworkClient.validateExternalHttpUrl(url)
        }
        val sourceHost = AdBlockEngine.extractHost(url)
        val effectiveTimeout = timeoutMs.coerceIn(4_000L, 30_000L)

        var webView: WebView? = null
        try {
            val firstPageFinished = CompletableDeferred<String>()
            val latestUrl = AtomicReference(url)

            withContext(Dispatchers.Main) {
                val cm = runCatching { CookieManager.getInstance() }.getOrNull()
                runCatching { cm?.setAcceptCookie(true) }

                val wv = WebView(context.applicationContext)
                webView = wv
                runCatching { cm?.setAcceptThirdPartyCookies(wv, true) }

                wv.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    loadsImagesAutomatically = false
                    blockNetworkImage = true
                    allowFileAccess = false
                    allowContentAccess = false
                    setSupportMultipleWindows(false)
                    javaScriptCanOpenWindowsAutomatically = false
                    userAgentString = networkClient.effectiveUserAgent()
                }

                wv.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse? {
                        val reqUrl = request?.url?.toString().orEmpty()
                        val reqHost = AdBlockEngine.extractHost(reqUrl)
                        if (reqHost != null &&
                            !isAllowedSourceOrChallengeHost(reqHost, sourceHost) &&
                            adBlockEngine.shouldBlockHost(reqHost)
                        ) {
                            adBlockEngine.recordBlock()
                            return WebResourceResponse(
                                "text/plain",
                                "utf-8",
                                AdBlockInterceptor.HTTP_NO_CONTENT,
                                "No Content",
                                mapOf(AdBlockInterceptor.HEADER_ADBLOCK_STATUS to "blocked"),
                                ByteArrayInputStream(ByteArray(0))
                            )
                        }
                        return super.shouldInterceptRequest(view, request)
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val nextUrl = request?.url?.toString().orEmpty()
                        val safe = runCatching {
                            if (!networkClient.allowLocalhostForTesting) {
                                NetworkClient.validateExternalHttpUrl(nextUrl)
                            }
                            true
                        }.getOrDefault(false)
                        if (!safe) return true
                        val nextHost = AdBlockEngine.extractHost(nextUrl) ?: return true
                        return !isAllowedSourceOrChallengeHost(nextHost, sourceHost)
                    }

                    override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                        super.onPageFinished(view, loadedUrl)
                        val resolved = loadedUrl?.takeIf { it.isNotBlank() } ?: url
                        latestUrl.set(resolved)
                        networkClient.cookieJar.syncFromWebView()
                        if (!firstPageFinished.isCompleted) {
                            firstPageFinished.complete(resolved)
                        }
                    }
                }

                val safeHeaders = buildMap {
                    headers.forEach { (k, v) ->
                        if (k.isNotBlank() && v.isNotBlank() &&
                            !k.equals("User-Agent", ignoreCase = true) &&
                            !k.equals(NetworkClient.HEADER_SKIP_ADBLOCK, ignoreCase = true)
                        ) {
                            put(k, v)
                        }
                    }
                }
                wv.loadUrl(url, safeHeaders)
            }

            val result = withTimeoutOrNull(effectiveTimeout) {
                firstPageFinished.await()

                // Aguarda execução inicial de JS/lazy-load e dá chance para desafios Cloudflare
                // automáticos (não-interativos) redirecionarem para o capítulo real.
                var lastHtml = ""
                var lastIsChallenge = false
                for (attempt in 0 until MAX_DOM_POLL_ATTEMPTS) {
                    delay(if (attempt == 0) INITIAL_JS_SETTLE_MS else POLL_INTERVAL_MS)
                    val wv = webView ?: break
                    val html = captureDomHtml(wv)
                    val isChallenge = NetworkClient.isAntiBotChallengeHtml(html)
                    lastHtml = html
                    lastIsChallenge = isChallenge
                    networkClient.cookieJar.syncFromWebView()

                    if (!isChallenge && html.isNotBlank()) {
                        val hasReaderContent = html.contains("<img", ignoreCase = true) ||
                            html.contains("ts_reader", ignoreCase = true) ||
                            html.contains("__NEXT_DATA__", ignoreCase = true) ||
                            html.contains("chapter_preloaded_images", ignoreCase = true)
                        if (hasReaderContent || attempt >= 1) {
                            return@withTimeoutOrNull WebViewFetchResult(
                                html = html,
                                finalUrl = latestUrl.get(),
                                isChallengePage = false
                            )
                        }
                    }
                }
                WebViewFetchResult(
                    html = lastHtml,
                    finalUrl = latestUrl.get(),
                    isChallengePage = lastIsChallenge
                )
            }

            networkClient.cookieJar.syncFromWebView()
            result ?: WebViewFetchResult(
                html = "",
                finalUrl = latestUrl.get(),
                isChallengePage = true
            )
        } catch (ce: CancellationException) {
            throw ce
        } finally {
            val wvToDestroy = webView
            webView = null
            if (wvToDestroy != null) {
                withContext(NonCancellable + Dispatchers.Main) {
                    runCatching {
                        wvToDestroy.stopLoading()
                        wvToDestroy.webViewClient = WebViewClient()
                        wvToDestroy.loadUrl("about:blank")
                        wvToDestroy.clearHistory()
                        wvToDestroy.removeAllViews()
                        wvToDestroy.destroy()
                    }
                }
            }
        }
    }

    private suspend fun captureDomHtml(webView: WebView): String = withContext(Dispatchers.Main) {
        val deferred = CompletableDeferred<String>()
        val js = """
            (function() {
                try {
                    if (document.body && document.body.scrollHeight) {
                        window.scrollTo(0, Math.floor(document.body.scrollHeight * 0.5));
                    }
                } catch (e) {}
                return document.documentElement ? document.documentElement.outerHTML : '';
            })();
        """.trimIndent()
        runCatching {
            webView.evaluateJavascript(js) { raw ->
                if (!deferred.isCompleted) {
                    val decoded = decodeJsStringResult(raw)
                    deferred.complete(decoded)
                }
            }
        }.onFailure {
            if (!deferred.isCompleted) deferred.complete("")
        }
        withTimeoutOrNull(3_000L) { deferred.await() }.orEmpty()
    }

    private fun decodeJsStringResult(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        return runCatching {
            json.decodeFromString<String>(raw)
        }.getOrElse {
            raw.trim('"')
                .replace("\\u003C", "<")
                .replace("\\u003c", "<")
                .replace("\\u003E", ">")
                .replace("\\u003e", ">")
                .replace("\\u0026", "&")
                .replace("\\\"", "\"")
                .replace("\\n", "\n")
                .replace("\\/", "/")
        }
    }

    private fun isAllowedSourceOrChallengeHost(candidateHost: String, sourceHost: String?): Boolean {
        val candidate = candidateHost.trim().lowercase().trim('.')
        if (candidate.isEmpty()) return false
        if (candidate == "challenges.cloudflare.com" || candidate.endsWith(".challenges.cloudflare.com")) {
            return true
        }
        val source = sourceHost?.trim()?.lowercase()?.trim('.') ?: return false
        val bareSource = source.removePrefix("www.")
        return candidate == source ||
            candidate == bareSource ||
            candidate.endsWith(".$source") ||
            candidate.endsWith(".$bareSource")
    }

    companion object {
        private const val INITIAL_JS_SETTLE_MS = 900L
        private const val POLL_INTERVAL_MS = 1_100L
        private const val MAX_DOM_POLL_ATTEMPTS = 5
    }
}
