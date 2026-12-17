package com.example.data.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.example.BuildConfig
import com.example.data.local.AppPreferences
import com.example.data.network.AdBlockEngine
import com.example.data.network.HttpStatusException
import com.example.data.network.NetworkClient
import com.example.data.sources.SourceRegistry
import com.example.util.AppConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

data class HotUpdateResult(
    val sourcesUpdatedCount: Int = 0,
    val newSourcesVersion: Int? = null,
    val adblockDomainsCount: Int = 0,
    val newAdblockVersion: Int? = null
) {
    val anyApplied: Boolean
        get() = newSourcesVersion != null || newAdblockVersion != null
}

sealed interface ApkInstallResult {
    data object InstallerLaunched : ApkInstallResult
    data object PermissionRequired : ApkInstallResult
    data class Failed(val message: String) : ApkInstallResult
}

sealed interface UpdateDialogState {
    data object Hidden : UpdateDialogState
    data class Available(val availability: UpdateAvailability) : UpdateDialogState
    data class ApplyingHotUpdates(
        val availability: UpdateAvailability,
        val statusMessage: String
    ) : UpdateDialogState
    data class DownloadingApk(
        val availability: UpdateAvailability,
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : UpdateDialogState
    data class HotUpdatesApplied(
        val availability: UpdateAvailability,
        val result: HotUpdateResult
    ) : UpdateDialogState
    data class ApkReady(
        val availability: UpdateAvailability,
        val apkFile: File,
        val hotResult: HotUpdateResult?,
        val installResult: ApkInstallResult
    ) : UpdateDialogState
    data class Error(
        val availability: UpdateAvailability?,
        val message: String
    ) : UpdateDialogState
}

class AppUpdateManager(
    private val context: Context,
    private val preferences: AppPreferences,
    private val networkClient: NetworkClient,
    private val sourceRegistry: SourceRegistry,
    private val adBlockEngine: AdBlockEngine,
    private val currentVersionCodeProvider: () -> Int = { BuildConfig.VERSION_CODE },
    private val currentVersionNameProvider: () -> String = { BuildConfig.VERSION_NAME },
    private val manifestUrlProvider: () -> String = { AppConstants.DEFAULT_UPDATE_MANIFEST_URL }
) {
    private val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val autoCheckedOnStart = AtomicBoolean(false)

    @Volatile
    private var activeUpdateJob: Job? = null

    private val _isChecking = MutableStateFlow(false)
    val isChecking: StateFlow<Boolean> = _isChecking.asStateFlow()

    private val _dialogState = MutableStateFlow<UpdateDialogState>(UpdateDialogState.Hidden)
    val dialogState: StateFlow<UpdateDialogState> = _dialogState.asStateFlow()

    private val manifestHttpClient: OkHttpClient by lazy {
        networkClient.okHttpClient.newBuilder()
            .connectTimeout(MANIFEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(MANIFEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(MANIFEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(MANIFEST_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    private val apkDownloadClient: OkHttpClient by lazy {
        networkClient.okHttpClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    fun updatesCacheDir(): File = File(context.cacheDir, UPDATES_CACHE_SUBDIR).apply {
        if (!exists()) mkdirs()
    }

    fun targetApkFile(): File = File(updatesCacheDir(), APK_UPDATE_FILENAME)

    /**
     * Silently checks for updates once per app start when enabled in user preferences.
     */
    suspend fun checkOnAppStartIfEnabled() {
        if (!autoCheckedOnStart.compareAndSet(false, true)) return
        val settings = runCatching { preferences.settingsFlow.first() }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull() ?: return
        if (!settings.autoCheckUpdatesOnStart) return
        // Silent check: ignore network/manifest errors on startup
        checkForUpdates(manual = false)
    }

    /**
     * Fetches the remote update-manifest.json with a lightweight 10s timeout on Dispatchers.IO
     * and compares installed app/sources/adblock versions against the manifest.
     */
    suspend fun checkForUpdates(manual: Boolean): Result<UpdateAvailability> = withContext(Dispatchers.IO) {
        if (_isChecking.value) {
            return@withContext Result.failure(IllegalStateException("Verificação de atualizações já está em andamento."))
        }
        _isChecking.value = true
        try {
            val settings = preferences.settingsFlow.first()
            val manifestUrl = manifestUrlProvider()
                .trim()
                .ifBlank { AppConstants.DEFAULT_UPDATE_MANIFEST_URL }

            validateUrl(manifestUrl, requireHttps = false)

            val rawJson = executeLightweightGet(manifestUrl)
            val manifest = UpdateManifestParser.parse(rawJson)
            syncDonationConfig(manifest.donation)
            syncRankingOtaConfig(manifest.ranking)
            val availability = UpdateManifestParser.evaluate(
                manifest = manifest,
                currentAppVersionCode = currentVersionCodeProvider(),
                currentAppVersionName = currentVersionNameProvider(),
                installedSourcesVersion = settings.installedSourcesVersion,
                installedAdblockVersion = settings.installedAdblockVersion,
                ignoredAppVersionCode = settings.ignoredAppVersionCode,
                manual = manual
            )

            if (availability.hasAnyUpdate) {
                val currentState = _dialogState.value
                if (currentState is UpdateDialogState.Hidden || currentState is UpdateDialogState.Error) {
                    _dialogState.value = UpdateDialogState.Available(availability)
                }
            }

            Result.success(availability)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            _isChecking.value = false
        }
    }

    /**
     * Validates and persists optional remote Pix donation config from the manifest.
     * Invalid or absent configs are ignored without overwriting previously persisted valid data.
     */
    suspend fun syncDonationConfig(donation: DonationConfig?): Boolean = withContext(Dispatchers.IO) {
        preferences.saveDonationConfig(donation)
    }

    /**
     * Validates and persists optional remote ranking OTA config from the manifest.
     */
    suspend fun syncRankingOtaConfig(ranking: RankingOtaConfig?): Boolean = withContext(Dispatchers.IO) {
        preferences.saveRankingOtaConfig(ranking)
    }

    /**
     * Applies OTA hot updates (sources.json into Room preserving user state/library and
     * adblock-hosts.txt reloading AdBlockEngine immediately).
     */
    suspend fun applyHotUpdates(manifest: UpdateManifest): Result<HotUpdateResult> = withContext(Dispatchers.IO) {
        try {
            val settings = preferences.settingsFlow.first()
            var sourcesCount = 0
            var appliedSourcesVersion: Int? = null
            var adblockCount = 0
            var appliedAdblockVersion: Int? = null

            val sourcesInfo = manifest.sources
            if (sourcesInfo != null &&
                sourcesInfo.version > settings.installedSourcesVersion &&
                sourcesInfo.url.isNotBlank()
            ) {
                validateUrl(sourcesInfo.url, requireHttps = false)
                val sourcesJson = executeLightweightGet(sourcesInfo.url)
                sourcesCount = sourceRegistry.applyOtaSourcesBundle(sourcesJson).getOrThrow()
                preferences.setInstalledSourcesVersion(sourcesInfo.version)
                appliedSourcesVersion = sourcesInfo.version
            }

            val adblockInfo = manifest.adblock
            if (adblockInfo != null &&
                adblockInfo.version > settings.installedAdblockVersion &&
                adblockInfo.url.isNotBlank()
            ) {
                validateUrl(adblockInfo.url, requireHttps = false)
                val hostsText = executeLightweightGet(adblockInfo.url)
                val parsedPreview = AdBlockEngine.parseHostsText(hostsText)
                require(parsedPreview.isNotEmpty()) {
                    "Lista remota de AdBlock vazia ou em formato inválido."
                }
                adblockCount = adBlockEngine.updateRemoteHosts(hostsText, context)
                preferences.setInstalledAdblockVersion(adblockInfo.version)
                appliedAdblockVersion = adblockInfo.version
            }

            Result.success(
                HotUpdateResult(
                    sourcesUpdatedCount = sourcesCount,
                    newSourcesVersion = appliedSourcesVersion,
                    adblockDomainsCount = adblockCount,
                    newAdblockVersion = appliedAdblockVersion
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Streams the APK into cacheDir/updates/zorak-hqs-update.apk emitting progress in 0f..1f,
     * verifies SHA-256 integrity, and deletes corrupted/partial files on any failure.
     */
    suspend fun downloadApk(
        apkUrl: String,
        expectedSha256: String,
        onProgress: (Float) -> Unit = {},
        onBytesProgress: ((downloadedBytes: Long, totalBytes: Long) -> Unit)? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        val updatesDir = updatesCacheDir()
        val finalFile = File(updatesDir, APK_UPDATE_FILENAME)
        val partFile = File(updatesDir, "$APK_UPDATE_FILENAME.part")

        try {
            validateUrl(apkUrl, requireHttps = true)
            val normalizedExpected = normalizeSha256(expectedSha256)
            if (!isValidSha256Hex(normalizedExpected)) {
                throw SecurityException(
                    "Hash SHA-256 ausente ou inválido no manifesto. Download cancelado por segurança."
                )
            }

            if (partFile.exists()) partFile.delete()
            onProgress(0f)

            val request = Request.Builder()
                .url(apkUrl)
                .get()
                .header("Accept", APK_MIME_TYPE)
                .build()

            apkDownloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw HttpStatusException(
                        response.code,
                        apkUrl,
                        "Falha ao baixar APK (HTTP ${response.code})."
                    )
                }
                val body = response.body ?: throw IllegalStateException("Resposta vazia ao baixar APK.")
                val totalBytes = body.contentLength()
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                var lastEmittedProgress = 0f
                var lastEmitTimeMs = 0L

                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            coroutineContext.ensureActive()
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            downloaded += read

                            val now = System.currentTimeMillis()
                            if (totalBytes > 0L) {
                                val progress = (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 0.99f)
                                if (progress - lastEmittedProgress >= 0.01f || now - lastEmitTimeMs >= 100L) {
                                    lastEmittedProgress = progress
                                    lastEmitTimeMs = now
                                    onProgress(progress)
                                    onBytesProgress?.invoke(downloaded, totalBytes)
                                }
                            } else if (now - lastEmitTimeMs >= 150L) {
                                lastEmitTimeMs = now
                                onBytesProgress?.invoke(downloaded, -1L)
                            }
                        }
                        output.flush()
                    }
                }

                if (downloaded <= 0L) {
                    throw IllegalStateException("Arquivo APK baixado está vazio.")
                }

                val actualSha256 = digest.digest().toHexLower()
                if (!actualSha256.equals(normalizedExpected, ignoreCase = true)) {
                    partFile.delete()
                    finalFile.delete()
                    throw SecurityException(
                        "Verificação SHA-256 falhou! O arquivo APK corrompido foi removido automaticamente."
                    )
                }

                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }

                onBytesProgress?.invoke(downloaded, if (totalBytes > 0L) totalBytes else downloaded)
                onProgress(1f)
            }

            Result.success(finalFile)
        } catch (ce: CancellationException) {
            runCatching { partFile.delete() }
            throw ce
        } catch (e: Exception) {
            runCatching { partFile.delete() }
            runCatching {
                if (finalFile.exists() && !verifySha256(finalFile, expectedSha256)) {
                    finalFile.delete()
                }
            }
            Result.failure(e)
        }
    }

    /**
     * Checks canRequestPackageInstalls() on Android 8+ (opening system permission settings if needed)
     * and launches Android's package installer via FileProvider with APK MIME type.
     */
    fun launchApkInstaller(context: Context, apkFile: File): ApkInstallResult {
        if (!apkFile.exists() || apkFile.length() <= 0L) {
            return ApkInstallResult.Failed("Arquivo de atualização não encontrado no cache.")
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            return runCatching {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    "package:${context.packageName}".toUri()
                ).apply {
                    if (context !is Activity) {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                context.startActivity(permIntent)
                ApkInstallResult.PermissionRequired
            }.getOrElse { err ->
                ApkInstallResult.Failed(
                    err.message ?: "Não foi possível abrir as permissões de instalação do Android."
                )
            }
        }

        return runCatching {
            val authority = "${context.packageName}.fileprovider"
            val apkUri = FileProvider.getUriForFile(context, authority, apkFile)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, APK_MIME_TYPE)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            ApkInstallResult.InstallerLaunched
        }.getOrElse { err ->
            ApkInstallResult.Failed(
                err.message ?: "Não foi possível iniciar o instalador de pacotes do Android."
            )
        }
    }

    /**
     * Orchestrates applying hot updates (if any) and downloading + launching the APK installer (if any),
     * updating [dialogState] in real time for the MainActivity dialog.
     */
    fun startUpdate(availability: UpdateAvailability, launcherContext: Context) {
        activeUpdateJob?.cancel()
        activeUpdateJob = managerScope.launch {
            try {
                var hotResult: HotUpdateResult? = null
                if (availability.hasHotUpdates) {
                    val label = when {
                        availability.hasSourcesUpdate && availability.hasAdblockUpdate ->
                            "Atualizando fontes e lista AdBlock..."
                        availability.hasSourcesUpdate ->
                            "Atualizando fontes OTA..."
                        else ->
                            "Atualizando filtros AdBlock..."
                    }
                    _dialogState.value = UpdateDialogState.ApplyingHotUpdates(availability, label)
                    hotResult = applyHotUpdates(availability.manifest).getOrThrow()
                }

                if (availability.hasAppUpdate) {
                    val appInfo = availability.manifest.app
                        ?: throw IllegalStateException("Dados da atualização do APK ausentes.")
                    _dialogState.value = UpdateDialogState.DownloadingApk(
                        availability = availability,
                        progress = 0f,
                        downloadedBytes = 0L,
                        totalBytes = -1L
                    )
                    var lastDownloaded = 0L
                    var lastTotal = -1L
                    val apkFile = downloadApk(
                        apkUrl = appInfo.apkUrl,
                        expectedSha256 = appInfo.sha256,
                        onProgress = { progress ->
                            _dialogState.value = UpdateDialogState.DownloadingApk(
                                availability = availability,
                                progress = progress,
                                downloadedBytes = lastDownloaded,
                                totalBytes = lastTotal
                            )
                        },
                        onBytesProgress = { downloaded, total ->
                            lastDownloaded = downloaded
                            lastTotal = total
                            val currentProgress = if (total > 0L) {
                                (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 0.99f)
                            } else {
                                (_dialogState.value as? UpdateDialogState.DownloadingApk)?.progress ?: 0f
                            }
                            _dialogState.value = UpdateDialogState.DownloadingApk(
                                availability = availability,
                                progress = currentProgress,
                                downloadedBytes = downloaded,
                                totalBytes = total
                            )
                        }
                    ).getOrThrow()

                    val installResult = withContext(Dispatchers.Main) {
                        launchApkInstaller(launcherContext, apkFile)
                    }
                    _dialogState.value = UpdateDialogState.ApkReady(
                        availability = availability,
                        apkFile = apkFile,
                        hotResult = hotResult,
                        installResult = installResult
                    )
                } else if (hotResult != null) {
                    _dialogState.value = UpdateDialogState.HotUpdatesApplied(
                        availability = availability,
                        result = hotResult
                    )
                } else {
                    _dialogState.value = UpdateDialogState.Hidden
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _dialogState.value = UpdateDialogState.Error(
                    availability = availability,
                    message = e.message ?: "Erro ao aplicar atualização."
                )
            }
        }
    }

    fun retryInstallReadyApk(launcherContext: Context) {
        val current = _dialogState.value as? UpdateDialogState.ApkReady ?: return
        val result = launchApkInstaller(launcherContext, current.apkFile)
        _dialogState.value = current.copy(installResult = result)
    }

    fun ignoreAppVersion(versionCode: Int) {
        managerScope.launch {
            preferences.setIgnoredAppVersionCode(versionCode)
            _dialogState.value = UpdateDialogState.Hidden
        }
    }

    fun cancelActiveDownloadAndDismiss() {
        activeUpdateJob?.cancel()
        activeUpdateJob = null
        _dialogState.value = UpdateDialogState.Hidden
    }

    fun dismissDialog() {
        val current = _dialogState.value
        val isBusy = current is UpdateDialogState.ApplyingHotUpdates ||
            current is UpdateDialogState.DownloadingApk
        if (isBusy) return
        val isMandatory = when (current) {
            is UpdateDialogState.Available -> current.availability.isMandatory
            is UpdateDialogState.Error -> current.availability?.isMandatory == true
            is UpdateDialogState.ApkReady -> current.availability.isMandatory
            else -> false
        }
        if (isMandatory) return
        _dialogState.value = UpdateDialogState.Hidden
    }

    private fun executeLightweightGet(url: String): String {
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Cache-Control", "no-cache")
            .build()
        manifestHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw HttpStatusException(
                    response.code,
                    url,
                    "Servidor de atualizações retornou HTTP ${response.code}."
                )
            }
            return response.body?.string().orEmpty()
        }
    }

    private fun validateUrl(rawUrl: String, requireHttps: Boolean) {
        if (networkClient.allowLocalhostForTesting) {
            val parsed = rawUrl.toHttpUrlOrNull()
                ?: throw IllegalArgumentException("URL de atualização inválida: $rawUrl")
            require(parsed.scheme == "http" || parsed.scheme == "https") {
                "Esquema de URL não permitido: ${parsed.scheme}"
            }
            return
        }
        NetworkClient.validateExternalHttpUrl(rawUrl)
        if (requireHttps) {
            val parsed = rawUrl.toHttpUrlOrNull()
                ?: throw IllegalArgumentException("URL do APK inválida: $rawUrl")
            if (parsed.scheme != "https") {
                throw SecurityException("O download de APK exige conexão segura HTTPS.")
            }
        }
    }

    companion object {
        const val UPDATES_CACHE_SUBDIR = "updates"
        const val APK_UPDATE_FILENAME = "zorak-hqs-update.apk"
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        private const val MANIFEST_TIMEOUT_SECONDS = 10L
        private const val MANIFEST_CALL_TIMEOUT_SECONDS = 15L
        private val SHA256_HEX_REGEX = Regex("^[a-f0-9]{64}$")

        fun normalizeSha256(raw: String): String = raw
            .trim()
            .lowercase(Locale.ROOT)
            .removePrefix("sha256:")
            .trim()

        fun isValidSha256Hex(normalized: String): Boolean =
            SHA256_HEX_REGEX.matches(normalized)

        fun computeSha256(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.toHexLower()
        }

        fun computeSha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buffer = ByteArray(16 * 1024)
                var read: Int
                while (input.read(buffer).also { read = it } != -1) {
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().toHexLower()
        }

        fun verifySha256(file: File, expectedSha256: String): Boolean {
            if (!file.exists() || !file.isFile) return false
            val normalized = normalizeSha256(expectedSha256)
            if (!isValidSha256Hex(normalized)) return false
            return computeSha256(file).equals(normalized, ignoreCase = true)
        }

        private fun ByteArray.toHexLower(): String {
            val chars = CharArray(size * 2)
            val hexDigits = "0123456789abcdef"
            for (i in indices) {
                val v = this[i].toInt() and 0xFF
                chars[i * 2] = hexDigits[v ushr 4]
                chars[i * 2 + 1] = hexDigits[v and 0x0F]
            }
            return String(chars)
        }
    }
}
