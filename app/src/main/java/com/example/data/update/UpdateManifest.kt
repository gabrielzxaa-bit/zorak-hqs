package com.example.data.update

import com.example.util.AppConstants
import com.example.util.PixPayloadGenerator
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class UpdateManifest(
    val app: AppUpdateInfo? = null,
    val sources: SourcesUpdateInfo? = null,
    val adblock: AdBlockUpdateInfo? = null,
    val donation: DonationConfig? = null,
    val ranking: RankingOtaConfig? = null
)

@Serializable
data class RankingOtaConfig(
    val enabled: Boolean = true,
    val apiBaseUrl: String = AppConstants.DEFAULT_RANKING_API_URL
) {
    fun validatedOrNull(): RankingOtaConfig? {
        val trimmed = apiBaseUrl.trim().trimEnd('/')
        val resolvedUrl = trimmed.ifBlank { AppConstants.DEFAULT_RANKING_API_URL }
        if (!resolvedUrl.startsWith("https://") && !resolvedUrl.startsWith("http://")) {
            return null
        }
        return RankingOtaConfig(
            enabled = enabled,
            apiBaseUrl = resolvedUrl
        )
    }
}

@Serializable
data class DonationConfig(
    val pixKey: String = "",
    val pixKeyType: String = "",
    val recipientName: String = "",
    val city: String = ""
) {
    /**
     * Returns a trimmed [DonationConfig] if all fields satisfy BACEN EMV / PixPayloadGenerator
     * constraints, or null if any field is empty or out of bounds.
     */
    fun validatedOrNull(): DonationConfig? {
        val normalized = DonationConfig(
            pixKey = pixKey.trim(),
            pixKeyType = pixKeyType.trim(),
            recipientName = recipientName.trim(),
            city = city.trim()
        )
        return normalized.takeIf {
            PixPayloadGenerator.isValidDonationFields(
                pixKey = it.pixKey,
                pixKeyType = it.pixKeyType,
                recipientName = it.recipientName,
                city = it.city
            )
        }
    }
}

@Serializable
data class AppUpdateInfo(
    val versionCode: Int = 0,
    val versionName: String = "",
    val mandatory: Boolean = false,
    val changelog: String = "",
    val apkUrl: String = "",
    val sha256: String = ""
)

@Serializable
data class SourcesUpdateInfo(
    val version: Int = 0,
    val changelog: String = "",
    val url: String = ""
)

@Serializable
data class AdBlockUpdateInfo(
    val version: Int = 0,
    val url: String = ""
)

data class UpdateAvailability(
    val manifest: UpdateManifest,
    val currentAppVersionCode: Int,
    val currentAppVersionName: String,
    val installedSourcesVersion: Int,
    val installedAdblockVersion: Int,
    val hasAppUpdate: Boolean,
    val hasSourcesUpdate: Boolean,
    val hasAdblockUpdate: Boolean,
    val appUpdateIgnored: Boolean
) {
    val hasHotUpdates: Boolean
        get() = hasSourcesUpdate || hasAdblockUpdate

    val hasAnyUpdate: Boolean
        get() = hasAppUpdate || hasHotUpdates

    val isMandatory: Boolean
        get() = hasAppUpdate && manifest.app?.mandatory == true
}

object UpdateManifestParser {
    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    fun parse(rawJson: String): UpdateManifest {
        val trimmed = rawJson.trim()
        require(trimmed.isNotEmpty()) { "Manifesto de atualização vazio." }
        return json.decodeFromString<UpdateManifest>(trimmed)
    }

    fun evaluate(
        manifest: UpdateManifest,
        currentAppVersionCode: Int,
        currentAppVersionName: String,
        installedSourcesVersion: Int,
        installedAdblockVersion: Int,
        ignoredAppVersionCode: Int,
        manual: Boolean
    ): UpdateAvailability {
        val appInfo = manifest.app
        val rawAppNewer = appInfo != null &&
            appInfo.versionCode > currentAppVersionCode &&
            appInfo.apkUrl.isNotBlank()
        val isIgnored = rawAppNewer &&
            !manual &&
            !appInfo.mandatory &&
            appInfo.versionCode == ignoredAppVersionCode
        val hasAppUpdate = rawAppNewer && !isIgnored

        val sourcesInfo = manifest.sources
        val hasSourcesUpdate = sourcesInfo != null &&
            sourcesInfo.version > installedSourcesVersion &&
            sourcesInfo.url.isNotBlank()

        val adblockInfo = manifest.adblock
        val hasAdblockUpdate = adblockInfo != null &&
            adblockInfo.version > installedAdblockVersion &&
            adblockInfo.url.isNotBlank()

        return UpdateAvailability(
            manifest = manifest,
            currentAppVersionCode = currentAppVersionCode,
            currentAppVersionName = currentAppVersionName,
            installedSourcesVersion = installedSourcesVersion,
            installedAdblockVersion = installedAdblockVersion,
            hasAppUpdate = hasAppUpdate,
            hasSourcesUpdate = hasSourcesUpdate,
            hasAdblockUpdate = hasAdblockUpdate,
            appUpdateIgnored = isIgnored
        )
    }
}
