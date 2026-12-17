package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.network.AdBlockEngine
import com.example.data.network.DnsProvider
import com.example.data.update.DonationConfig
import com.example.data.update.RankingOtaConfig
import com.example.ui.theme.AppThemeMode
import com.example.util.AppConstants
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "tomobird_settings")

enum class LibraryViewMode { GRID, LIST }

enum class ReaderMode(val label: String) {
    PAGED_HORIZONTAL("Horizontal Paginado"),
    WEBTOON_VERTICAL("Vertical Webtoon"),
    DOUBLE_PAGE_LANDSCAPE("2 Páginas Paisagem")
}

enum class ReadingDirection(val label: String) {
    RTL("Direita para Esquerda (Mangá)"),
    LTR("Esquerda para Direita (HQ)")
}

enum class ReaderColorFilter(val label: String) {
    NORMAL("Normal"),
    SEPIA_BROWN("Sépia Marrom"),
    NIGHT_DIM("Noturno Escuro")
}

enum class OrientationLock(val label: String) {
    AUTO("Automático"),
    PORTRAIT("Retrato"),
    LANDSCAPE("Paisagem")
}

data class PixDonationData(
    val pixKey: String = AppConstants.PIX_KEY,
    val pixKeyType: String = AppConstants.PIX_KEY_TYPE,
    val recipientName: String = AppConstants.PIX_RECIPIENT_NAME,
    val city: String = AppConstants.PIX_CITY
)

data class RankingIdentity(
    val readerId: String,
    val readerSecret: String,
    val nickname: String
)

data class UserSettings(
    val themeMode: AppThemeMode = AppThemeMode.DARK_ESPRESSO,
    val libraryColumns: Int = 3,
    val libraryViewMode: LibraryViewMode = LibraryViewMode.GRID,
    val preferredLanguage: String = "pt-br",
    val updateIntervalHours: Int = 12, // 0 = Manual, 3, 6, 12, 24
    val updateWifiOnly: Boolean = false,
    val notificationsEnabled: Boolean = true,
    val notificationPermissionRequested: Boolean = false,
    val maxConcurrentDownloads: Int = 2, // 1..5
    val downloadWifiOnly: Boolean = true,
    val preloadPageCount: Int = 2, // 0..5
    val readerMode: ReaderMode = ReaderMode.PAGED_HORIZONTAL,
    val readingDirection: ReadingDirection = ReadingDirection.RTL,
    val autoSplitDoublePages: Boolean = false,
    val autoCropBorders: Boolean = false,
    val readerColorFilter: ReaderColorFilter = ReaderColorFilter.NORMAL,
    val orientationLock: OrientationLock = OrientationLock.AUTO,
    val keepScreenOn: Boolean = true,
    val volumeKeysNavigate: Boolean = true,
    val remoteSourcesRepoUrl: String = "",
    val globalUserAgent: String = DEFAULT_USER_AGENT,
    val legalConsentAccepted: Boolean = false,
    val readerBrightness: Float = -1f, // -1f = brilho do sistema, 0.05f..1.0f = manual
    val tapZonesEnabled: Boolean = true,
    val adBlockEnabled: Boolean = true,
    val dnsProvider: DnsProvider = DnsProvider.ADGUARD_DEFAULT,
    val customDohUrl: String = "",
    val webViewBlockPopups: Boolean = true,
    val adBlockBlockedCount: Long = 0L,
    val adBlockWhitelist: Set<String> = emptySet(),
    val adBlockBlacklist: Set<String> = emptySet(),
    val updateManifestUrl: String = AppConstants.DEFAULT_UPDATE_MANIFEST_URL,
    val installedSourcesVersion: Int = 0,
    val installedAdblockVersion: Int = 0,
    val autoCheckUpdatesOnStart: Boolean = true,
    val ignoredAppVersionCode: Int = 0,
    val donationPix: PixDonationData = PixDonationData(),
    val allowAdultContent: Boolean = false,
    val discreetAdultMode: Boolean = false,
    val rankingEnabled: Boolean = true,
    val rankingOtaEnabled: Boolean = true,
    val rankingApiBaseUrl: String = AppConstants.DEFAULT_RANKING_API_URL,
    val rankingReaderId: String = "",
    val rankingReaderSecret: String = "",
    val rankingNickname: String = ""
) {
    companion object {
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }
}

class AppPreferences(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LIBRARY_COLUMNS = intPreferencesKey("library_columns")
        val LIBRARY_VIEW_MODE = stringPreferencesKey("library_view_mode")
        val PREFERRED_LANGUAGE = stringPreferencesKey("preferred_language")
        val UPDATE_INTERVAL_HOURS = intPreferencesKey("update_interval_hours")
        val UPDATE_WIFI_ONLY = booleanPreferencesKey("update_wifi_only")
        val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        val NOTIFICATION_PERMISSION_REQUESTED = booleanPreferencesKey("notification_permission_requested")
        val MAX_CONCURRENT_DOWNLOADS = intPreferencesKey("max_concurrent_downloads")
        val DOWNLOAD_WIFI_ONLY = booleanPreferencesKey("download_wifi_only")
        val PRELOAD_PAGE_COUNT = intPreferencesKey("preload_page_count")
        val READER_MODE = stringPreferencesKey("reader_mode")
        val READING_DIRECTION = stringPreferencesKey("reading_direction")
        val AUTO_SPLIT = booleanPreferencesKey("auto_split_double_pages")
        val AUTO_CROP = booleanPreferencesKey("auto_crop_borders")
        val READER_COLOR_FILTER = stringPreferencesKey("reader_color_filter")
        val ORIENTATION_LOCK = stringPreferencesKey("orientation_lock")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val VOLUME_KEYS_NAV = booleanPreferencesKey("volume_keys_navigate")
        val REMOTE_REPO_URL = stringPreferencesKey("remote_sources_repo_url")
        val GLOBAL_USER_AGENT = stringPreferencesKey("global_user_agent")
        val LEGAL_CONSENT_ACCEPTED = booleanPreferencesKey("legal_consent_accepted")
        val READER_BRIGHTNESS = floatPreferencesKey("reader_brightness")
        val TAP_ZONES_ENABLED = booleanPreferencesKey("tap_zones_enabled")
        val ADBLOCK_ENABLED = booleanPreferencesKey("adblock_enabled")
        val DNS_PROVIDER = stringPreferencesKey("dns_provider")
        val CUSTOM_DOH_URL = stringPreferencesKey("custom_doh_url")
        val WEBVIEW_BLOCK_POPUPS = booleanPreferencesKey("webview_block_popups")
        val ADBLOCK_BLOCKED_COUNT = longPreferencesKey("adblock_blocked_count")
        val ADBLOCK_WHITELIST = stringSetPreferencesKey("adblock_whitelist")
        val ADBLOCK_BLACKLIST = stringSetPreferencesKey("adblock_blacklist")
        val UPDATE_MANIFEST_URL = stringPreferencesKey("update_manifest_url")
        val INSTALLED_SOURCES_VERSION = intPreferencesKey("installed_sources_version")
        val INSTALLED_ADBLOCK_VERSION = intPreferencesKey("installed_adblock_version")
        val AUTO_CHECK_UPDATES_ON_START = booleanPreferencesKey("auto_check_updates_on_start")
        val IGNORED_APP_VERSION_CODE = intPreferencesKey("ignored_app_version_code")
        val DONATION_PIX_KEY = stringPreferencesKey("donation_pix_key")
        val DONATION_PIX_KEY_TYPE = stringPreferencesKey("donation_pix_key_type")
        val DONATION_RECIPIENT_NAME = stringPreferencesKey("donation_recipient_name")
        val DONATION_CITY = stringPreferencesKey("donation_city")
        val ALLOW_ADULT_CONTENT = booleanPreferencesKey("allow_adult_content")
        val DISCREET_ADULT_MODE = booleanPreferencesKey("discreet_adult_mode")
        val RANKING_ENABLED = booleanPreferencesKey("ranking_enabled")
        val RANKING_OTA_ENABLED = booleanPreferencesKey("ranking_ota_enabled")
        val RANKING_API_BASE_URL = stringPreferencesKey("ranking_api_base_url")
        val RANKING_READER_ID = stringPreferencesKey("ranking_reader_id")
        val RANKING_READER_SECRET = stringPreferencesKey("ranking_reader_secret")
        val RANKING_NICKNAME = stringPreferencesKey("ranking_nickname")
    }

    val settingsFlow: Flow<UserSettings> = context.dataStore.data.map { prefs ->
        UserSettings(
            themeMode = prefs[Keys.THEME_MODE]?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() }
                ?: AppThemeMode.DARK_ESPRESSO,
            libraryColumns = (prefs[Keys.LIBRARY_COLUMNS] ?: 3).coerceIn(2, 4),
            libraryViewMode = prefs[Keys.LIBRARY_VIEW_MODE]?.let { runCatching { LibraryViewMode.valueOf(it) }.getOrNull() }
                ?: LibraryViewMode.GRID,
            preferredLanguage = prefs[Keys.PREFERRED_LANGUAGE] ?: "pt-br",
            updateIntervalHours = prefs[Keys.UPDATE_INTERVAL_HOURS] ?: 12,
            updateWifiOnly = prefs[Keys.UPDATE_WIFI_ONLY] ?: false,
            notificationsEnabled = prefs[Keys.NOTIFICATIONS_ENABLED] ?: true,
            notificationPermissionRequested = prefs[Keys.NOTIFICATION_PERMISSION_REQUESTED] ?: false,
            maxConcurrentDownloads = (prefs[Keys.MAX_CONCURRENT_DOWNLOADS] ?: 2).coerceIn(1, 5),
            downloadWifiOnly = prefs[Keys.DOWNLOAD_WIFI_ONLY] ?: true,
            preloadPageCount = (prefs[Keys.PRELOAD_PAGE_COUNT] ?: 2).coerceIn(0, 5),
            readerMode = prefs[Keys.READER_MODE]?.let { runCatching { ReaderMode.valueOf(it) }.getOrNull() }
                ?: ReaderMode.PAGED_HORIZONTAL,
            readingDirection = prefs[Keys.READING_DIRECTION]?.let { runCatching { ReadingDirection.valueOf(it) }.getOrNull() }
                ?: ReadingDirection.RTL,
            autoSplitDoublePages = prefs[Keys.AUTO_SPLIT] ?: false,
            autoCropBorders = prefs[Keys.AUTO_CROP] ?: false,
            readerColorFilter = prefs[Keys.READER_COLOR_FILTER]?.let { runCatching { ReaderColorFilter.valueOf(it) }.getOrNull() }
                ?: ReaderColorFilter.NORMAL,
            orientationLock = prefs[Keys.ORIENTATION_LOCK]?.let { runCatching { OrientationLock.valueOf(it) }.getOrNull() }
                ?: OrientationLock.AUTO,
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: true,
            volumeKeysNavigate = prefs[Keys.VOLUME_KEYS_NAV] ?: true,
            remoteSourcesRepoUrl = prefs[Keys.REMOTE_REPO_URL] ?: "",
            globalUserAgent = prefs[Keys.GLOBAL_USER_AGENT]?.takeIf { it.isNotBlank() }
                ?: UserSettings.DEFAULT_USER_AGENT,
            legalConsentAccepted = prefs[Keys.LEGAL_CONSENT_ACCEPTED] ?: false,
            readerBrightness = prefs[Keys.READER_BRIGHTNESS] ?: -1f,
            tapZonesEnabled = prefs[Keys.TAP_ZONES_ENABLED] ?: true,
            adBlockEnabled = prefs[Keys.ADBLOCK_ENABLED] ?: true,
            dnsProvider = prefs[Keys.DNS_PROVIDER]?.let { runCatching { DnsProvider.valueOf(it) }.getOrNull() }
                ?: DnsProvider.ADGUARD_DEFAULT,
            customDohUrl = prefs[Keys.CUSTOM_DOH_URL] ?: "",
            webViewBlockPopups = prefs[Keys.WEBVIEW_BLOCK_POPUPS] ?: true,
            adBlockBlockedCount = (prefs[Keys.ADBLOCK_BLOCKED_COUNT] ?: 0L).coerceAtLeast(0L),
            adBlockWhitelist = prefs[Keys.ADBLOCK_WHITELIST] ?: emptySet(),
            adBlockBlacklist = prefs[Keys.ADBLOCK_BLACKLIST] ?: emptySet(),
            updateManifestUrl = AppConstants.DEFAULT_UPDATE_MANIFEST_URL,
            installedSourcesVersion = (prefs[Keys.INSTALLED_SOURCES_VERSION] ?: 0).coerceAtLeast(0),
            installedAdblockVersion = (prefs[Keys.INSTALLED_ADBLOCK_VERSION] ?: 0).coerceAtLeast(0),
            autoCheckUpdatesOnStart = prefs[Keys.AUTO_CHECK_UPDATES_ON_START] ?: true,
            ignoredAppVersionCode = (prefs[Keys.IGNORED_APP_VERSION_CODE] ?: 0).coerceAtLeast(0),
            donationPix = resolveDonationPix(
                pixKey = prefs[Keys.DONATION_PIX_KEY],
                pixKeyType = prefs[Keys.DONATION_PIX_KEY_TYPE],
                recipientName = prefs[Keys.DONATION_RECIPIENT_NAME],
                city = prefs[Keys.DONATION_CITY]
            ),
            allowAdultContent = prefs[Keys.ALLOW_ADULT_CONTENT] ?: false,
            discreetAdultMode = prefs[Keys.DISCREET_ADULT_MODE] ?: false,
            rankingEnabled = prefs[Keys.RANKING_ENABLED] ?: true,
            rankingOtaEnabled = prefs[Keys.RANKING_OTA_ENABLED] ?: true,
            rankingApiBaseUrl = prefs[Keys.RANKING_API_BASE_URL]
                ?.trim()
                ?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                ?.trimEnd('/')
                ?: AppConstants.DEFAULT_RANKING_API_URL,
            rankingReaderId = prefs[Keys.RANKING_READER_ID].orEmpty(),
            rankingReaderSecret = prefs[Keys.RANKING_READER_SECRET].orEmpty(),
            rankingNickname = prefs[Keys.RANKING_NICKNAME].orEmpty()
        )
    }

    suspend fun setThemeMode(mode: AppThemeMode) = edit { it[Keys.THEME_MODE] = mode.name }
    suspend fun setLibraryColumns(cols: Int) = edit { it[Keys.LIBRARY_COLUMNS] = cols.coerceIn(2, 4) }
    suspend fun setLibraryViewMode(mode: LibraryViewMode) = edit { it[Keys.LIBRARY_VIEW_MODE] = mode.name }
    suspend fun setPreferredLanguage(lang: String) = edit { it[Keys.PREFERRED_LANGUAGE] = lang }
    suspend fun setUpdateIntervalHours(hours: Int) = edit { it[Keys.UPDATE_INTERVAL_HOURS] = hours }
    suspend fun setUpdateWifiOnly(enabled: Boolean) = edit { it[Keys.UPDATE_WIFI_ONLY] = enabled }
    suspend fun setNotificationsEnabled(enabled: Boolean) = edit { it[Keys.NOTIFICATIONS_ENABLED] = enabled }
    suspend fun setNotificationPermissionRequested(requested: Boolean) = edit {
        it[Keys.NOTIFICATION_PERMISSION_REQUESTED] = requested
    }
    suspend fun setMaxConcurrentDownloads(count: Int) = edit { it[Keys.MAX_CONCURRENT_DOWNLOADS] = count.coerceIn(1, 5) }
    suspend fun setDownloadWifiOnly(enabled: Boolean) = edit { it[Keys.DOWNLOAD_WIFI_ONLY] = enabled }
    suspend fun setPreloadPageCount(count: Int) = edit { it[Keys.PRELOAD_PAGE_COUNT] = count.coerceIn(0, 5) }
    suspend fun setReaderMode(mode: ReaderMode) = edit { it[Keys.READER_MODE] = mode.name }
    suspend fun setReadingDirection(dir: ReadingDirection) = edit { it[Keys.READING_DIRECTION] = dir.name }
    suspend fun setAutoSplitDoublePages(enabled: Boolean) = edit { it[Keys.AUTO_SPLIT] = enabled }
    suspend fun setAutoCropBorders(enabled: Boolean) = edit { it[Keys.AUTO_CROP] = enabled }
    suspend fun setReaderColorFilter(filter: ReaderColorFilter) = edit { it[Keys.READER_COLOR_FILTER] = filter.name }
    suspend fun setOrientationLock(lock: OrientationLock) = edit { it[Keys.ORIENTATION_LOCK] = lock.name }
    suspend fun setKeepScreenOn(enabled: Boolean) = edit { it[Keys.KEEP_SCREEN_ON] = enabled }
    suspend fun setVolumeKeysNavigate(enabled: Boolean) = edit { it[Keys.VOLUME_KEYS_NAV] = enabled }
    suspend fun setRemoteSourcesRepoUrl(url: String) = edit { it[Keys.REMOTE_REPO_URL] = url.trim() }
    suspend fun setGlobalUserAgent(ua: String) = edit {
        it[Keys.GLOBAL_USER_AGENT] = ua.trim().ifBlank { UserSettings.DEFAULT_USER_AGENT }
    }
    suspend fun setLegalConsentAccepted(accepted: Boolean) = edit { it[Keys.LEGAL_CONSENT_ACCEPTED] = accepted }
    suspend fun setReaderBrightness(brightness: Float) = edit { it[Keys.READER_BRIGHTNESS] = brightness }
    suspend fun setTapZonesEnabled(enabled: Boolean) = edit { it[Keys.TAP_ZONES_ENABLED] = enabled }
    suspend fun setAdBlockEnabled(enabled: Boolean) = edit { it[Keys.ADBLOCK_ENABLED] = enabled }
    suspend fun setDnsProvider(provider: DnsProvider) = edit { it[Keys.DNS_PROVIDER] = provider.name }
    suspend fun setCustomDohUrl(url: String) = edit { it[Keys.CUSTOM_DOH_URL] = url.trim() }
    suspend fun setWebViewBlockPopups(enabled: Boolean) = edit { it[Keys.WEBVIEW_BLOCK_POPUPS] = enabled }
    suspend fun setAdBlockBlockedCount(count: Long) = edit { it[Keys.ADBLOCK_BLOCKED_COUNT] = count.coerceAtLeast(0L) }
    suspend fun setUpdateManifestUrl(url: String) = edit {
        it[Keys.UPDATE_MANIFEST_URL] = url.trim().ifBlank { AppConstants.DEFAULT_UPDATE_MANIFEST_URL }
    }
    suspend fun setInstalledSourcesVersion(version: Int) = edit {
        it[Keys.INSTALLED_SOURCES_VERSION] = version.coerceAtLeast(0)
    }
    suspend fun setInstalledAdblockVersion(version: Int) = edit {
        it[Keys.INSTALLED_ADBLOCK_VERSION] = version.coerceAtLeast(0)
    }
    suspend fun setAutoCheckUpdatesOnStart(enabled: Boolean) = edit {
        it[Keys.AUTO_CHECK_UPDATES_ON_START] = enabled
    }
    suspend fun setIgnoredAppVersionCode(versionCode: Int) = edit {
        it[Keys.IGNORED_APP_VERSION_CODE] = versionCode.coerceAtLeast(0)
    }
    suspend fun setAllowAdultContent(enabled: Boolean) = edit {
        it[Keys.ALLOW_ADULT_CONTENT] = enabled
        if (!enabled) {
            it[Keys.DISCREET_ADULT_MODE] = false
        }
    }
    suspend fun setDiscreetAdultMode(enabled: Boolean) = edit {
        it[Keys.DISCREET_ADULT_MODE] = enabled
    }
    suspend fun setRankingEnabled(enabled: Boolean) = edit {
        it[Keys.RANKING_ENABLED] = enabled
    }
    suspend fun setRankingNickname(nickname: String) = edit {
        val clean = sanitizeNickname(nickname)
        if (clean.length in 2..20) {
            it[Keys.RANKING_NICKNAME] = clean
        }
    }

    /**
     * Persists optional remote OTA ranking configuration if valid.
     */
    suspend fun saveRankingOtaConfig(config: RankingOtaConfig?): Boolean {
        val valid = config?.validatedOrNull() ?: return false
        edit { prefs ->
            prefs[Keys.RANKING_OTA_ENABLED] = valid.enabled
            prefs[Keys.RANKING_API_BASE_URL] = valid.apiBaseUrl
        }
        return true
    }

    /**
     * Ensures a persistent anonymous Zero-PII reader identity exists locally
     * (UUIDv4 readerId, 32-byte SecureRandom 64-char hex secret, and default nickname "Leitor #XXXX").
     */
    suspend fun ensureRankingIdentity(): RankingIdentity {
        val current = settingsFlow.first()
        if (current.rankingReaderId.isNotBlank() &&
            current.rankingReaderSecret.length == 64 &&
            current.rankingNickname.isNotBlank()
        ) {
            return RankingIdentity(
                readerId = current.rankingReaderId,
                readerSecret = current.rankingReaderSecret,
                nickname = current.rankingNickname
            )
        }
        var resolvedId = ""
        var resolvedSecret = ""
        var resolvedNick = ""
        edit { prefs ->
            val id = prefs[Keys.RANKING_READER_ID]?.takeIf { it.isNotBlank() }
                ?: UUID.randomUUID().toString()
            val secret = prefs[Keys.RANKING_READER_SECRET]?.takeIf { it.length == 64 }
                ?: generateSecureHexSecret()
            val nick = prefs[Keys.RANKING_NICKNAME]?.takeIf { it.length in 2..20 }
                ?: defaultNicknameForId(id)
            prefs[Keys.RANKING_READER_ID] = id
            prefs[Keys.RANKING_READER_SECRET] = secret
            prefs[Keys.RANKING_NICKNAME] = nick
            resolvedId = id
            resolvedSecret = secret
            resolvedNick = nick
        }
        return RankingIdentity(
            readerId = resolvedId,
            readerSecret = resolvedSecret,
            nickname = resolvedNick
        )
    }

    /**
     * Persists remote Pix donation metadata only if every field passes strict EMV validation.
     * Invalid or null configs are ignored without overwriting previously saved valid values.
     */
    suspend fun saveDonationConfig(config: DonationConfig?): Boolean {
        val valid = config?.validatedOrNull() ?: return false
        edit { prefs ->
            prefs[Keys.DONATION_PIX_KEY] = valid.pixKey
            prefs[Keys.DONATION_PIX_KEY_TYPE] = valid.pixKeyType
            prefs[Keys.DONATION_RECIPIENT_NAME] = valid.recipientName
            prefs[Keys.DONATION_CITY] = valid.city
        }
        return true
    }

    suspend fun addAdBlockWhitelistDomain(rawDomain: String): Boolean {
        val normalized = AdBlockEngine.normalizeDomain(rawDomain) ?: return false
        edit { prefs ->
            val current = prefs[Keys.ADBLOCK_WHITELIST].orEmpty().toMutableSet()
            current.add(normalized)
            prefs[Keys.ADBLOCK_WHITELIST] = current
            // Remove from blacklist if present to avoid ambiguity
            val currentBlack = prefs[Keys.ADBLOCK_BLACKLIST].orEmpty().toMutableSet()
            if (currentBlack.remove(normalized)) {
                prefs[Keys.ADBLOCK_BLACKLIST] = currentBlack
            }
        }
        return true
    }

    suspend fun removeAdBlockWhitelistDomain(domain: String) = edit { prefs ->
        val current = prefs[Keys.ADBLOCK_WHITELIST].orEmpty().toMutableSet()
        current.remove(domain)
        prefs[Keys.ADBLOCK_WHITELIST] = current
    }

    suspend fun addAdBlockBlacklistDomain(rawDomain: String): Boolean {
        val normalized = AdBlockEngine.normalizeDomain(rawDomain) ?: return false
        edit { prefs ->
            val current = prefs[Keys.ADBLOCK_BLACKLIST].orEmpty().toMutableSet()
            current.add(normalized)
            prefs[Keys.ADBLOCK_BLACKLIST] = current
            // Remove from whitelist if present to avoid ambiguity
            val currentWhite = prefs[Keys.ADBLOCK_WHITELIST].orEmpty().toMutableSet()
            if (currentWhite.remove(normalized)) {
                prefs[Keys.ADBLOCK_WHITELIST] = currentWhite
            }
        }
        return true
    }

    suspend fun removeAdBlockBlacklistDomain(domain: String) = edit { prefs ->
        val current = prefs[Keys.ADBLOCK_BLACKLIST].orEmpty().toMutableSet()
        current.remove(domain)
        prefs[Keys.ADBLOCK_BLACKLIST] = current
    }

    suspend fun restoreFromBackup(settings: UserSettings) = edit { prefs ->
        prefs[Keys.THEME_MODE] = settings.themeMode.name
        prefs[Keys.LIBRARY_COLUMNS] = settings.libraryColumns.coerceIn(2, 4)
        prefs[Keys.LIBRARY_VIEW_MODE] = settings.libraryViewMode.name
        prefs[Keys.PREFERRED_LANGUAGE] = settings.preferredLanguage
        prefs[Keys.UPDATE_INTERVAL_HOURS] = settings.updateIntervalHours
        prefs[Keys.UPDATE_WIFI_ONLY] = settings.updateWifiOnly
        prefs[Keys.NOTIFICATIONS_ENABLED] = settings.notificationsEnabled
        prefs[Keys.MAX_CONCURRENT_DOWNLOADS] = settings.maxConcurrentDownloads.coerceIn(1, 5)
        prefs[Keys.DOWNLOAD_WIFI_ONLY] = settings.downloadWifiOnly
        prefs[Keys.PRELOAD_PAGE_COUNT] = settings.preloadPageCount.coerceIn(0, 5)
        prefs[Keys.READER_MODE] = settings.readerMode.name
        prefs[Keys.READING_DIRECTION] = settings.readingDirection.name
        prefs[Keys.AUTO_SPLIT] = settings.autoSplitDoublePages
        prefs[Keys.AUTO_CROP] = settings.autoCropBorders
        prefs[Keys.READER_COLOR_FILTER] = settings.readerColorFilter.name
        prefs[Keys.ORIENTATION_LOCK] = settings.orientationLock.name
        prefs[Keys.KEEP_SCREEN_ON] = settings.keepScreenOn
        prefs[Keys.VOLUME_KEYS_NAV] = settings.volumeKeysNavigate
        prefs[Keys.REMOTE_REPO_URL] = ""
        prefs[Keys.GLOBAL_USER_AGENT] = settings.globalUserAgent.ifBlank { UserSettings.DEFAULT_USER_AGENT }
        prefs[Keys.READER_BRIGHTNESS] = settings.readerBrightness
        prefs[Keys.TAP_ZONES_ENABLED] = settings.tapZonesEnabled
        prefs[Keys.ADBLOCK_ENABLED] = settings.adBlockEnabled
        prefs[Keys.DNS_PROVIDER] = settings.dnsProvider.name
        prefs[Keys.CUSTOM_DOH_URL] = settings.customDohUrl
        prefs[Keys.WEBVIEW_BLOCK_POPUPS] = settings.webViewBlockPopups
        prefs[Keys.ADBLOCK_WHITELIST] = settings.adBlockWhitelist
        prefs[Keys.ADBLOCK_BLACKLIST] = settings.adBlockBlacklist
        prefs[Keys.UPDATE_MANIFEST_URL] = AppConstants.DEFAULT_UPDATE_MANIFEST_URL
        prefs[Keys.AUTO_CHECK_UPDATES_ON_START] = settings.autoCheckUpdatesOnStart
        prefs[Keys.ALLOW_ADULT_CONTENT] = settings.allowAdultContent
        prefs[Keys.DISCREET_ADULT_MODE] = if (settings.allowAdultContent) settings.discreetAdultMode else false
    }

    private fun resolveDonationPix(
        pixKey: String?,
        pixKeyType: String?,
        recipientName: String?,
        city: String?
    ): PixDonationData {
        if (pixKey == null || pixKeyType == null || recipientName == null || city == null) {
            return PixDonationData()
        }
        val valid = DonationConfig(
            pixKey = pixKey,
            pixKeyType = pixKeyType,
            recipientName = recipientName,
            city = city
        ).validatedOrNull() ?: return PixDonationData()
        return PixDonationData(
            pixKey = valid.pixKey,
            pixKeyType = valid.pixKeyType,
            recipientName = valid.recipientName,
            city = valid.city
        )
    }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit { block(it) }
    }

    companion object {
        private val secureRandom = SecureRandom()

        fun generateSecureHexSecret(): String {
            val bytes = ByteArray(32)
            secureRandom.nextBytes(bytes)
            val chars = CharArray(64)
            val hexDigits = "0123456789abcdef"
            for (i in bytes.indices) {
                val v = bytes[i].toInt() and 0xFF
                chars[i * 2] = hexDigits[v ushr 4]
                chars[i * 2 + 1] = hexDigits[v and 0x0F]
            }
            return String(chars)
        }

        fun defaultNicknameForId(readerId: String): String {
            val suffix = readerId.replace("-", "").take(4).uppercase(Locale.ROOT).padEnd(4, '0')
            return "Leitor #$suffix"
        }

        fun sanitizeNickname(raw: String): String =
            raw.trim().replace(Regex("\\s+"), " ").take(20)
    }
}
