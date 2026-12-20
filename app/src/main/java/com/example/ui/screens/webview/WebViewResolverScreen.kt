package com.example.ui.screens.webview

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.network.AdBlockEngine
import com.example.data.network.AdBlockInterceptor
import com.example.data.network.NetworkClient
import java.io.ByteArrayInputStream

object WebViewNavigationPolicy {
    private val ALLOWED_CHALLENGE_HOSTS = setOf(
        "challenges.cloudflare.com"
    )

    fun isSameSourceOrChallengeHost(candidateHost: String?, sourceHost: String?): Boolean {
        val candidate = candidateHost?.trim()?.lowercase()?.trim('.') ?: return false
        if (candidate.isEmpty()) return false

        if (ALLOWED_CHALLENGE_HOSTS.any { allowed ->
                candidate == allowed || candidate.endsWith(".$allowed")
            }
        ) {
            return true
        }

        val source = sourceHost?.trim()?.lowercase()?.trim('.') ?: return false
        if (source.isEmpty()) return false

        val bareSource = source.removePrefix("www.")
        return candidate == source ||
            candidate == bareSource ||
            candidate.endsWith(".$source") ||
            candidate.endsWith(".$bareSource")
    }

    fun shouldBlockNavigation(
        targetUrl: String,
        sourceHost: String?,
        adBlockEngine: AdBlockEngine,
        blockExternalPopups: Boolean
    ): Boolean {
        val isSafeExternal = runCatching {
            NetworkClient.validateExternalHttpUrl(targetUrl)
            true
        }.getOrDefault(false)
        if (!isSafeExternal) return true

        val targetHost = AdBlockEngine.extractHost(targetUrl) ?: return true
        val isProtectedHost = isSameSourceOrChallengeHost(targetHost, sourceHost)

        if (!isProtectedHost && adBlockEngine.shouldBlockHost(targetHost)) {
            return true
        }

        if (blockExternalPopups && !isProtectedHost) {
            return true
        }

        return false
    }

    fun shouldInterceptResource(
        resourceUrl: String,
        sourceHost: String?,
        adBlockEngine: AdBlockEngine
    ): Boolean {
        val resourceHost = AdBlockEngine.extractHost(resourceUrl) ?: return false
        if (isSameSourceOrChallengeHost(resourceHost, sourceHost)) {
            return false
        }
        return adBlockEngine.shouldBlockHost(resourceHost)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebViewResolverScreen(
    url: String,
    title: String,
    networkClient: NetworkClient,
    adBlockEngine: AdBlockEngine = networkClient.adBlockEngine,
    blockPopups: Boolean = true,
    onDone: () -> Unit,
    onBack: () -> Unit
) {
    var currentUrl by remember(url) { mutableStateOf(url) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var hasClearance by remember { mutableStateOf(networkClient.cookieJar.hasCloudflareClearance(url)) }
    var sessionBlockedAds by remember(url) { mutableIntStateOf(0) }
    var sessionBlockedPopups by remember(url) { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    val safeStartUrl = remember(url) {
        val isSafe = runCatching {
            NetworkClient.validateExternalHttpUrl(url)
            true
        }.getOrDefault(false)
        if (isSafe) url else "about:blank"
    }

    val sourceHost = remember(safeStartUrl) {
        AdBlockEngine.extractHost(safeStartUrl)
    }

    BackHandler {
        networkClient.cookieJar.syncFromWebView()
        onBack()
    }

    DisposableEffect(Unit) {
        onDispose {
            networkClient.cookieJar.syncFromWebView()
            webViewRef?.apply {
                stopLoading()
                destroy()
            }
            webViewRef = null
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = title.ifBlank { "Resolver Cloudflare / Anti-Bot" },
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val totalBlockedSession = sessionBlockedAds + sessionBlockedPopups
                        Text(
                            text = if (totalBlockedSession > 0) {
                                "$currentUrl • $totalBlockedSession bloqueado(s)"
                            } else {
                                currentUrl
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            networkClient.cookieJar.syncFromWebView()
                            onBack()
                        },
                        modifier = Modifier.testTag("webview_resolver_back")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { webViewRef?.reload() },
                        modifier = Modifier.testTag("webview_resolver_reload")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "Recarregar página")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = if (hasClearance) Icons.Default.CheckCircle else Icons.Default.Shield,
                        contentDescription = null,
                        tint = if (hasClearance) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (hasClearance) "Cookies Cloudflare (cf_clearance) detectados!" else "Resolva o desafio na página acima",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = buildString {
                                append("Cookies sincronizados com o OkHttp.")
                                if (adBlockEngine.isEnabled || blockPopups) {
                                    append(" AdBlock")
                                    if (blockPopups) append(" + Anti-Pop-up")
                                    append(" ativo.")
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = {
                            networkClient.cookieJar.syncFromWebView()
                            onDone()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = MaterialTheme.colorScheme.onTertiary
                        ),
                        modifier = Modifier.testTag("webview_resolver_sync_done")
                    ) {
                        Text("Concluir")
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (loadProgress in 1..99) {
                LinearProgressIndicator(
                    progress = { loadProgress / 100f },
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.fillMaxWidth().height(3.dp)
                )
            }

            AndroidView(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.setSupportMultipleWindows(false)
                        settings.javaScriptCanOpenWindowsAutomatically = false
                        settings.userAgentString = networkClient.effectiveUserAgent()

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                loadProgress = newProgress
                            }
                        }

                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): WebResourceResponse? {
                                val reqUrl = request?.url?.toString().orEmpty()
                                if (reqUrl.isNotBlank() &&
                                    WebViewNavigationPolicy.shouldInterceptResource(
                                        resourceUrl = reqUrl,
                                        sourceHost = sourceHost,
                                        adBlockEngine = adBlockEngine
                                    )
                                ) {
                                    adBlockEngine.recordBlock()
                                    view?.post { sessionBlockedAds++ }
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
                                val blocked = WebViewNavigationPolicy.shouldBlockNavigation(
                                    targetUrl = nextUrl,
                                    sourceHost = sourceHost,
                                    adBlockEngine = adBlockEngine,
                                    blockExternalPopups = blockPopups
                                )
                                if (blocked) {
                                    val nextHost = AdBlockEngine.extractHost(nextUrl)
                                    if (nextHost != null && adBlockEngine.shouldBlockHost(nextHost)) {
                                        adBlockEngine.recordBlock()
                                    }
                                    view?.post { sessionBlockedPopups++ }
                                }
                                return blocked
                            }

                            override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                                super.onPageFinished(view, loadedUrl)
                                if (!loadedUrl.isNullOrBlank()) {
                                    currentUrl = loadedUrl
                                    networkClient.cookieJar.syncFromWebView()
                                    hasClearance = networkClient.cookieJar.hasCloudflareClearance(loadedUrl) ||
                                        networkClient.cookieJar.hasCloudflareClearance(url)
                                }
                            }
                        }

                        webViewRef = this
                        loadUrl(safeStartUrl)
                    }
                }
            )
        }
    }
}
