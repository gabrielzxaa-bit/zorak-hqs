package com.example.data.network

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/**
 * Shared cookie jar bridging Android [CookieManager] (WebView) and OkHttp.
 * Drops cookies belonging to hosts blocked by [AdBlockEngine] when configured.
 */
class PersistentCookieJar(
    private val adBlockEngine: AdBlockEngine? = null
) : CookieJar {

    private val cookieManager: CookieManager?
        get() = runCatching { CookieManager.getInstance() }.getOrNull()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        if (adBlockEngine?.shouldBlockHost(url.host) == true) return
        val cm = cookieManager ?: return
        val urlStr = url.toString()
        cookies.forEach { cookie ->
            val domainToCheck = cookie.domain.ifBlank { url.host }
            if (adBlockEngine?.shouldBlockHost(domainToCheck) != true) {
                runCatching { cm.setCookie(urlStr, cookie.toString()) }
            }
        }
        runCatching { cm.flush() }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        if (adBlockEngine?.shouldBlockHost(url.host) == true) return emptyList()
        val cm = cookieManager ?: return emptyList()
        val raw = runCatching { cm.getCookie(url.toString()) }.getOrNull() ?: return emptyList()
        return raw.split(";")
            .mapNotNull { part ->
                val trimmed = part.trim()
                if (trimmed.isEmpty()) null else Cookie.parse(url, trimmed)
            }
    }

    fun getRawCookies(url: String): String {
        val cm = cookieManager ?: return ""
        return runCatching { cm.getCookie(url).orEmpty() }.getOrDefault("")
    }

    fun hasCloudflareClearance(url: String): Boolean {
        val raw = getRawCookies(url)
        return raw.contains("cf_clearance=", ignoreCase = true) ||
            raw.contains("__cf_bm=", ignoreCase = true)
    }

    fun syncFromWebView() {
        runCatching { cookieManager?.flush() }
    }

    fun clearAll() {
        runCatching {
            val cm = cookieManager ?: return
            cm.removeAllCookies(null)
            cm.flush()
        }
    }
}
