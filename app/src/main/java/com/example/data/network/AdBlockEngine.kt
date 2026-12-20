package com.example.data.network

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.net.URI
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

data class AdBlockRuleStats(
    val defaultCount: Int = 0,
    val remoteCount: Int = 0,
    val blacklistCount: Int = 0,
    val whitelistCount: Int = 0,
    val totalBlockedDomains: Int = 0
)

class AdBlockEngine(
    initialDefaultHosts: Collection<String> = emptyList(),
    initialRemoteHosts: Collection<String> = emptyList(),
    initialBlacklist: Collection<String> = emptyList(),
    initialWhitelist: Collection<String> = emptyList(),
    initialBlockedCount: Long = 0L,
    enabled: Boolean = true,
    private val onBlockedCountPersisted: ((Long) -> Unit)? = null
) {
    private val lock = ReentrantReadWriteLock()
    private val defaultHosts = HashSet<String>()
    private val remoteHosts = HashSet<String>()
    private val userBlacklist = HashSet<String>()
    private val userWhitelist = HashSet<String>()
    private val protectedContentHosts = HashSet<String>()
    private val mergedBlockedHosts = HashSet<String>()

    @Volatile
    var isEnabled: Boolean = enabled

    private val _blockedCount = MutableStateFlow(initialBlockedCount.coerceAtLeast(0L))
    val blockedCount: StateFlow<Long> = _blockedCount.asStateFlow()

    private val _ruleStats = MutableStateFlow(AdBlockRuleStats())
    val ruleStats: StateFlow<AdBlockRuleStats> = _ruleStats.asStateFlow()

    init {
        lock.write {
            DEFAULT_PROTECTED_HOSTS.mapNotNullTo(protectedContentHosts) { normalizeDomain(it) }
            initialDefaultHosts.mapNotNullTo(defaultHosts) { normalizeDomain(it) }
            initialRemoteHosts.mapNotNullTo(remoteHosts) { normalizeDomain(it) }
            initialBlacklist.mapNotNullTo(userBlacklist) { normalizeDomain(it) }
            initialWhitelist.mapNotNullTo(userWhitelist) { normalizeDomain(it) }
            rebuildMergedSetLocked()
        }
    }

    suspend fun initializeFromDisk(context: Context) = withContext(Dispatchers.IO) {
        val assetDomains = runCatching {
            context.assets.open(DEFAULT_HOSTS_ASSET_PATH).bufferedReader(Charsets.UTF_8).use { reader ->
                parseHostsText(reader.readText())
            }
        }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptySet())

        val remoteFile = remoteHostsFile(context)
        val cachedRemoteDomains = if (remoteFile.exists()) {
            runCatching {
                parseHostsText(remoteFile.readText(Charsets.UTF_8))
            }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptySet())
        } else {
            emptySet()
        }

        lock.write {
            defaultHosts.clear()
            defaultHosts.addAll(assetDomains)
            remoteHosts.clear()
            remoteHosts.addAll(cachedRemoteDomains)
            rebuildMergedSetLocked()
        }
    }

    fun loadDefaultHostsFromText(rawHostsText: String): Int {
        val parsed = parseHostsText(rawHostsText)
        lock.write {
            defaultHosts.clear()
            defaultHosts.addAll(parsed)
            rebuildMergedSetLocked()
        }
        return parsed.size
    }

    suspend fun updateRemoteHosts(rawHostsText: String, context: Context? = null): Int = withContext(Dispatchers.IO) {
        val parsed = parseHostsText(rawHostsText)
        if (context != null) {
            val file = remoteHostsFile(context)
            file.parentFile?.mkdirs()
            file.writeText(rawHostsText, Charsets.UTF_8)
        }
        lock.write {
            remoteHosts.clear()
            remoteHosts.addAll(parsed)
            rebuildMergedSetLocked()
        }
        parsed.size
    }

    fun updateUserRules(whitelist: Collection<String>, blacklist: Collection<String>) {
        val normalizedWhitelist = whitelist.mapNotNull { normalizeDomain(it) }
        val normalizedBlacklist = blacklist.mapNotNull { normalizeDomain(it) }
        lock.write {
            userWhitelist.clear()
            userWhitelist.addAll(normalizedWhitelist)
            userBlacklist.clear()
            userBlacklist.addAll(normalizedBlacklist)
            rebuildMergedSetLocked()
        }
    }

    fun syncPersistedBlockedCount(persistedCount: Long) {
        val safe = persistedCount.coerceAtLeast(0L)
        _blockedCount.update { current -> maxOf(current, safe) }
    }

    fun resetBlockedCount() {
        _blockedCount.value = 0L
        onBlockedCountPersisted?.invoke(0L)
    }

    fun recordBlock(): Long {
        var updated = 0L
        _blockedCount.update { current ->
            updated = current + 1L
            updated
        }
        onBlockedCountPersisted?.invoke(updated)
        return updated
    }

    fun registerProtectedHost(rawHostOrUrl: String?) {
        if (rawHostOrUrl.isNullOrBlank()) return
        val normalized = normalizeDomain(rawHostOrUrl) ?: return
        lock.write {
            protectedContentHosts.add(normalized)
        }
    }

    fun registerProtectedHosts(hostsOrUrls: Collection<String>) {
        val normalized = hostsOrUrls.mapNotNull { normalizeDomain(it) }
        if (normalized.isEmpty()) return
        lock.write {
            protectedContentHosts.addAll(normalized)
        }
    }

    fun isProtectedContentHost(rawHost: String?): Boolean {
        if (rawHost.isNullOrBlank()) return false
        val host = normalizeDomain(rawHost) ?: return false
        return lock.read { matchesDomainSet(host, protectedContentHosts) }
    }

    fun shouldBlockHost(rawHost: String?): Boolean {
        if (!isEnabled || rawHost.isNullOrBlank()) return false
        val host = normalizeDomain(rawHost) ?: return false
        return lock.read {
            if (matchesDomainSet(host, userWhitelist) || matchesDomainSet(host, protectedContentHosts)) {
                false
            } else {
                matchesDomainSet(host, mergedBlockedHosts)
            }
        }
    }

    fun shouldBlockUrl(rawUrl: String?): Boolean {
        if (!isEnabled || rawUrl.isNullOrBlank()) return false
        val host = extractHost(rawUrl) ?: return false
        return shouldBlockHost(host)
    }

    fun isWhitelistedHost(rawHost: String?): Boolean {
        if (rawHost.isNullOrBlank()) return false
        val host = normalizeDomain(rawHost) ?: return false
        return lock.read { matchesDomainSet(host, userWhitelist) }
    }

    private fun rebuildMergedSetLocked() {
        mergedBlockedHosts.clear()
        mergedBlockedHosts.addAll(defaultHosts)
        mergedBlockedHosts.addAll(remoteHosts)
        mergedBlockedHosts.addAll(userBlacklist)
        _ruleStats.value = AdBlockRuleStats(
            defaultCount = defaultHosts.size,
            remoteCount = remoteHosts.size,
            blacklistCount = userBlacklist.size,
            whitelistCount = userWhitelist.size,
            totalBlockedDomains = mergedBlockedHosts.size
        )
    }

    companion object {
        const val DEFAULT_HOSTS_ASSET_PATH = "adblock/default_hosts.txt"
        private const val REMOTE_HOSTS_FILENAME = "remote_hosts.txt"

        private val DEFAULT_PROTECTED_HOSTS = setOf(
            "mangadex.org",
            "mangadex.network",
            "uploads.mangadex.org",
            "nexustoons.com",
            "nx-toons.xyz",
            "mangalivre.to",
            "challenges.cloudflare.com"
        )

        private val IGNORED_HOST_TOKENS = setOf(
            "localhost",
            "localhost.localdomain",
            "local",
            "broadcasthost",
            "ip6-localhost",
            "ip6-loopback",
            "ip6-localnet",
            "ip6-mcastprefix",
            "ip6-allnodes",
            "ip6-allrouters",
            "ip6-allhosts",
            "0.0.0.0",
            "127.0.0.1",
            "::1"
        )

        private val VALID_DOMAIN_REGEX = Regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$")

        fun remoteHostsFile(context: Context): File =
            File(File(context.filesDir, "adblock"), REMOTE_HOSTS_FILENAME)

        fun extractHost(rawUrl: String): String? {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return null
            val okHttpHost = trimmed.toHttpUrlOrNull()?.host
            if (!okHttpHost.isNullOrBlank()) return okHttpHost
            val uriHost = runCatching { URI(trimmed).host }.getOrNull()
            if (!uriHost.isNullOrBlank()) return uriHost
            return null
        }

        fun normalizeDomain(input: String): String? {
            var candidate = input.trim().lowercase()
            if (candidate.isEmpty()) return null

            // Accept full URLs pasted by the user
            if (candidate.startsWith("http://") || candidate.startsWith("https://")) {
                candidate = extractHost(candidate)?.lowercase() ?: return null
            } else if (candidate.startsWith("||")) {
                // AdBlock Plus / AdGuard syntax: ||example.com^ or ||example.com^$third-party
                candidate = candidate.removePrefix("||")
                    .substringBefore("^")
                    .substringBefore("$")
                    .substringBefore("/")
            } else {
                candidate = candidate.substringBefore("/").substringBefore("?").substringBefore("#")
            }

            // Strip optional port and leading/trailing dots
            candidate = candidate.substringBefore(":").trim('.')
            if (candidate.startsWith("*.")) {
                candidate = candidate.removePrefix("*.")
            }

            if (candidate.isEmpty() || candidate in IGNORED_HOST_TOKENS) return null
            if (!VALID_DOMAIN_REGEX.matches(candidate)) return null
            return candidate
        }

        fun parseHostsText(rawText: String): Set<String> {
            val result = HashSet<String>()
            rawText.lineSequence().forEach { rawLine ->
                val withoutComment = rawLine
                    .substringBefore("#")
                    .trim()
                if (withoutComment.isEmpty() ||
                    withoutComment.startsWith("!") ||
                    withoutComment.startsWith("[") ||
                    withoutComment.startsWith("@@")
                ) {
                    return@forEach
                }

                val parts = withoutComment.split(Regex("\\s+")).filter { it.isNotBlank() }
                if (parts.isEmpty()) return@forEach

                val hostCandidates = if (parts.size >= 2 && isIpPrefix(parts[0])) {
                    parts.drop(1)
                } else {
                    listOf(parts[0])
                }

                hostCandidates.forEach { token ->
                    normalizeDomain(token)?.let { result.add(it) }
                }
            }
            return result
        }

        private fun isIpPrefix(token: String): Boolean =
            token == "0.0.0.0" || token == "127.0.0.1" || token == "::" || token == "::1"

        internal fun matchesDomainSet(normalizedHost: String, domainSet: Set<String>): Boolean {
            if (domainSet.isEmpty()) return false
            var current = normalizedHost
            while (true) {
                if (current in domainSet) return true
                val dotIdx = current.indexOf('.')
                if (dotIdx < 0 || dotIdx >= current.lastIndex) return false
                current = current.substring(dotIdx + 1)
            }
        }
    }
}
