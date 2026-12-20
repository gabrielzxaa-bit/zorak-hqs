package com.example.data.network

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Shared cookie jar bridging Android [CookieManager] (WebView) and OkHttp.
 * Drops cookies belonging to hosts blocked by [AdBlockEngine] when configured,
 * and maintains a thread-safe in-memory fallback when Android [CookieManager]
 * is unavailable (e.g. headless JVM unit tests).
 */
class PersistentCookieJar(
    private val adBlockEngine: AdBlockEngine? = null
) : CookieJar {

    private val memoryStore = ConcurrentHashMap<String, MutableList<Cookie>>()

    private val cookieManager: CookieManager?
        get() = runCatching {
            CookieManager.getInstance().also { cm ->
                runCatching { cm.setAcceptCookie(true) }
            }
        }.getOrNull()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        if (adBlockEngine?.shouldBlockHost(url.host) == true) return
        val allowed = cookies.filter { cookie ->
            val domainToCheck = cookie.domain.ifBlank { url.host }
            adBlockEngine?.shouldBlockHost(domainToCheck) != true
        }
        if (allowed.isEmpty()) return

        val cm = cookieManager
        if (cm != null) {
            val urlStr = url.toString()
            allowed.forEach { cookie ->
                runCatching { cm.setCookie(urlStr, cookie.toString()) }
            }
            runCatching { cm.flush() }
        } else {
            saveInMemory(url, allowed)
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        if (adBlockEngine?.shouldBlockHost(url.host) == true) return emptyList()
        val cm = cookieManager
        if (cm != null) {
            val raw = runCatching { cm.getCookie(url.toString()) }.getOrNull()
            if (raw.isNullOrBlank()) return emptyList()
            return parseRawCookieHeader(url, raw)
        }
        return loadFromMemory(url)
    }

    fun setCookie(url: String, cookieHeader: String) {
        val parsedUrl = url.toHttpUrlOrNull() ?: return
        if (adBlockEngine?.shouldBlockHost(parsedUrl.host) == true) return
        val cm = cookieManager
        if (cm != null) {
            runCatching {
                cm.setCookie(url, cookieHeader)
                cm.flush()
            }
        } else {
            val parsed = Cookie.parse(parsedUrl, cookieHeader)
                ?: parseSingleCookieFallback(parsedUrl, cookieHeader.substringBefore(";").trim())
            if (parsed != null) {
                saveInMemory(parsedUrl, listOf(parsed))
            }
        }
    }

    fun getRawCookies(url: String): String {
        val cm = cookieManager
        if (cm != null) {
            return runCatching { cm.getCookie(url).orEmpty() }.getOrDefault("")
        }
        val parsedUrl = url.toHttpUrlOrNull() ?: return ""
        return loadFromMemory(parsedUrl).joinToString("; ") { "${it.name}=${it.value}" }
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
        memoryStore.clear()
        runCatching {
            val cm = cookieManager ?: return
            cm.removeAllCookies(null)
            cm.flush()
        }
    }

    private fun parseRawCookieHeader(url: HttpUrl, raw: String): List<Cookie> {
        val result = ArrayList<Cookie>()
        val seenNames = HashSet<String>()
        raw.split(";").forEach { part ->
            val trimmed = part.trim()
            if (trimmed.isEmpty()) return@forEach
            val parsed = Cookie.parse(url, trimmed) ?: parseSingleCookieFallback(url, trimmed)
            if (parsed != null && seenNames.add(parsed.name)) {
                result.add(parsed)
            }
        }
        return result
    }

    private fun parseSingleCookieFallback(url: HttpUrl, nameValue: String): Cookie? {
        val eqIdx = nameValue.indexOf('=')
        if (eqIdx <= 0) return null
        val name = nameValue.substring(0, eqIdx).trim()
        val value = nameValue.substring(eqIdx + 1).trim()
        if (name.isEmpty()) return null
        return runCatching {
            Cookie.Builder()
                .name(name)
                .value(value)
                .domain(url.host)
                .path("/")
                .build()
        }.getOrNull()
    }

    private fun saveInMemory(url: HttpUrl, cookies: List<Cookie>) {
        val now = System.currentTimeMillis()
        cookies.forEach { cookie ->
            val key = cookie.domain.lowercase().trimStart('.')
            val list = memoryStore.computeIfAbsent(key) { mutableListOf() }
            synchronized(list) {
                list.removeAll { it.name == cookie.name && it.path == cookie.path }
                if (cookie.expiresAt > now) {
                    list.add(cookie)
                }
            }
        }
    }

    private fun loadFromMemory(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        val matched = ArrayList<Cookie>()
        memoryStore.values.forEach { list ->
            synchronized(list) {
                list.removeAll { it.expiresAt <= now }
                list.forEach { cookie ->
                    if (cookie.matches(url)) {
                        matched.add(cookie)
                    }
                }
            }
        }
        return matched
    }
}
