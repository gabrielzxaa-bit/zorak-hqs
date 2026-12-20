package com.example.worker

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.TomoBirdApplication
import com.example.data.local.DownloadDao
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.util.AppConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class ChapterDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val container = (applicationContext as? TomoBirdApplication)?.container
            ?: return@withContext Result.failure()

        val settings = container.preferences.settingsFlow.first()
        val downloadWifiOnly = settings.downloadWifiOnly
        if (downloadWifiOnly && !isOnWifi(applicationContext)) {
            return@withContext Result.retry()
        }

        container.sourceRegistry.initialize()
        val downloadDao = container.database.downloadDao()

        runCatching {
            setForeground(
                createForegroundInfo(
                    title = "${AppConstants.APP_NAME} • Downloads",
                    subtitle = "Preparando fila offline...",
                    progress = 0,
                    max = 100,
                    indeterminate = true
                )
            )
        }

        // Recover any tasks stuck in DOWNLOADING from a previous interrupted run
        downloadDao.requeueInterruptedTasks()

        val maxConcurrent = settings.maxConcurrentDownloads.coerceIn(1, 5)
        val claimMutex = Mutex()
        val shouldRetryForWifi = AtomicBoolean(false)

        coroutineScope {
            (0 until maxConcurrent).map {
                async {
                    while (!isStopped && !shouldRetryForWifi.get()) {
                        if (downloadWifiOnly && !isOnWifi(applicationContext)) {
                            shouldRetryForWifi.set(true)
                            break
                        }
                        val nextTask = claimNextQueuedTask(downloadDao, claimMutex) ?: break
                        val retryNeeded = processTask(nextTask, container, downloadWifiOnly)
                        if (retryNeeded) {
                            shouldRetryForWifi.set(true)
                            break
                        }
                    }
                }
            }.awaitAll()
        }

        if (shouldRetryForWifi.get()) {
            Result.retry()
        } else {
            Result.success()
        }
    }

    private suspend fun claimNextQueuedTask(
        downloadDao: DownloadDao,
        mutex: Mutex
    ): DownloadTaskEntity? = mutex.withLock {
        val task = downloadDao.getNextQueuedTask() ?: return null
        downloadDao.updateStatus(task.chapterId, DownloadStatus.DOWNLOADING.name, null)
        task.copy(status = DownloadStatus.DOWNLOADING.name, errorMessage = null)
    }

    /**
     * Returns true if work should retry later (e.g. Wi-Fi dropped while downloadWifiOnly is enabled).
     */
    private suspend fun processTask(
        task: DownloadTaskEntity,
        container: com.example.AppContainer,
        wifiOnly: Boolean
    ): Boolean {
        val downloadDao = container.database.downloadDao()
        val chapterDao = container.database.chapterDao()

        // Re-check status in case user paused or removed it
        val latest = downloadDao.getTask(task.chapterId) ?: return false
        if (latest.status == DownloadStatus.PAUSED.name || latest.status == DownloadStatus.COMPLETED.name) {
            return false
        }

        var currentTempFile: File? = null
        try {
            val source = container.sourceRegistry.getSourceById(task.sourceId)
                ?: throw IllegalStateException("Fonte ${task.sourceId} indisponível.")
            val pages = source.getPageUrls(task.chapterUrl)
            if (pages.isEmpty()) {
                throw IllegalStateException("Nenhuma página encontrada para este capítulo.")
            }

            downloadDao.updateProgress(task.chapterId, 0, pages.size)
            val targetDir = container.storageManager.getChapterDir(
                sourceId = task.sourceId,
                mangaId = task.mangaId,
                chapterId = task.chapterId
            )

            pages.forEachIndexed { idx, page ->
                if (isStopped) {
                    requeueIfStillDownloading(downloadDao, task.chapterId)
                    return false
                }
                if (wifiOnly && !isOnWifi(applicationContext)) {
                    requeueIfStillDownloading(downloadDao, task.chapterId)
                    return true
                }
                val current = downloadDao.getTask(task.chapterId)
                if (current == null || current.status == DownloadStatus.PAUSED.name) {
                    return false
                }

                val ext = guessImageExtension(page.imageUrl)
                val outFile = File(targetDir, String.format(Locale.US, "%04d.%s", idx + 1, ext))
                if (!outFile.exists() || outFile.length() == 0L) {
                    val tmpFile = File(targetDir, String.format(Locale.US, "%04d.%s.tmp", idx + 1, ext))
                    currentTempFile = tmpFile
                    val mergedHeaders = LinkedHashMap<String, String>().apply {
                        putAll(source.headers)
                        putAll(page.headers)
                    }
                    val refererFallback = task.chapterUrl.takeIf {
                        it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
                    } ?: "${source.baseUrl.trimEnd('/')}/"
                    val candidates = listOf(page.imageUrl) + page.fallbackImageUrls
                    var downloaded = false
                    var lastErr: Exception? = null
                    for (candidate in candidates) {
                        try {
                            container.networkClient.executeImageRaw(
                                url = candidate,
                                headers = mergedHeaders,
                                refererFallback = refererFallback
                            ).use { resp ->
                                val body = resp.body ?: throw IllegalStateException("Imagem vazia.")
                                val copiedBytes = FileOutputStream(tmpFile).use { fos ->
                                    body.byteStream().copyTo(fos)
                                }
                                if (copiedBytes <= 0L) {
                                    tmpFile.delete()
                                    throw IllegalStateException("Imagem corrompida (0 bytes).")
                                }
                            }
                            downloaded = true
                            break
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            tmpFile.delete()
                            lastErr = e
                        }
                    }
                    if (!downloaded) {
                        throw (lastErr ?: IllegalStateException("Falha ao baixar imagem da página ${idx + 1}."))
                    }
                    if (outFile.exists()) outFile.delete()
                    if (!tmpFile.renameTo(outFile)) {
                        tmpFile.copyTo(outFile, overwrite = true)
                        tmpFile.delete()
                    }
                    currentTempFile = null
                }

                val doneCount = idx + 1
                downloadDao.updateProgress(task.chapterId, doneCount, pages.size)
                runCatching {
                    setForeground(
                        createForegroundInfo(
                            title = task.mangaTitle,
                            subtitle = "${task.chapterTitle} ($doneCount/${pages.size})",
                            progress = doneCount,
                            max = pages.size,
                            indeterminate = false
                        )
                    )
                }
            }

            // Re-check before finalizing in case task was removed while last page finished
            val afterLoop = downloadDao.getTask(task.chapterId)
            if (afterLoop == null) {
                container.storageManager.deleteDirectorySafe(targetDir.absolutePath)
                return false
            }

            chapterDao.updateDownloadState(
                chapterId = task.chapterId,
                downloaded = true,
                localPath = targetDir.absolutePath
            )
            downloadDao.updateStatus(task.chapterId, DownloadStatus.COMPLETED.name, null)
            container.repository.recalculateMangaCounters(task.mangaId)
            return false
        } catch (ce: CancellationException) {
            currentTempFile?.delete()
            runCatching { requeueIfStillDownloading(downloadDao, task.chapterId) }
            throw ce
        } catch (e: Exception) {
            currentTempFile?.delete()
            downloadDao.updateStatus(
                chapterId = task.chapterId,
                status = DownloadStatus.FAILED.name,
                errorMessage = e.message ?: "Falha no download."
            )
            return false
        }
    }

    private suspend fun requeueIfStillDownloading(downloadDao: DownloadDao, chapterId: String) {
        val existing = downloadDao.getTask(chapterId)
        if (existing != null && existing.status == DownloadStatus.DOWNLOADING.name) {
            downloadDao.updateStatus(chapterId, DownloadStatus.QUEUED.name, null)
        }
    }

    private fun createForegroundInfo(
        title: String,
        subtitle: String,
        progress: Int,
        max: Int,
        indeterminate: Boolean
    ): ForegroundInfo {
        val notification = NotificationHelper.buildDownloadNotification(
            context = applicationContext,
            title = title,
            subtitle = subtitle,
            progress = progress,
            max = max,
            indeterminate = indeterminate
        )
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NotificationHelper.DOWNLOAD_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NotificationHelper.DOWNLOAD_NOTIFICATION_ID, notification)
        }
    }

    private fun guessImageExtension(url: String): String {
        val clean = url.substringBefore('?').lowercase(Locale.ROOT)
        return when {
            clean.endsWith(".png") -> "png"
            clean.endsWith(".webp") -> "webp"
            clean.endsWith(".gif") -> "gif"
            else -> "jpg"
        }
    }

    private fun isOnWifi(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    companion object {
        const val UNIQUE_WORK_NAME = "tomobird_chapter_downloads"

        fun buildWorkRequest(wifiOnly: Boolean): OneTimeWorkRequest {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .build()
            return OneTimeWorkRequestBuilder<ChapterDownloadWorker>()
                .setConstraints(constraints)
                .build()
        }

        fun enqueue(
            context: Context,
            wifiOnly: Boolean = false,
            replaceExisting: Boolean = false
        ) {
            val request = buildWorkRequest(wifiOnly)
            val policy = if (replaceExisting) {
                ExistingWorkPolicy.REPLACE
            } else {
                ExistingWorkPolicy.APPEND_OR_REPLACE
            }
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                policy,
                request
            )
        }
    }
}
