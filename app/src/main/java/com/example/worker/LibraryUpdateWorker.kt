package com.example.worker

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.TomoBirdApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class LibraryUpdateWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val container = (applicationContext as? TomoBirdApplication)?.container
            ?: return@withContext Result.failure()

        try {
            val settings = container.preferences.settingsFlow.first()
            container.sourceRegistry.initialize()

            val summary = container.repository.checkAllLibraryUpdates(
                allowAdultContent = settings.allowAdultContent
            )
            if (settings.notificationsEnabled && summary.newChaptersCount > 0) {
                val maskTitles = settings.allowAdultContent &&
                    settings.discreetAdultMode &&
                    summary.containsAdultUpdates
                NotificationHelper.showNewChaptersNotification(
                    context = applicationContext,
                    newCount = summary.newChaptersCount,
                    sampleTitles = summary.updatedMangaTitles,
                    updatedMangaCounts = summary.updatedMangaCounts,
                    maskTitles = maskTitles
                )
            }
            if (settings.rankingEnabled && settings.rankingOtaEnabled) {
                runCatching { container.rankingSyncManager.syncPendingEvents() }
                    .onFailure { if (it is CancellationException) throw it }
            }
            Result.success()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        const val PERIODIC_WORK_NAME = "tomobird_library_updates"
        val SUPPORTED_INTERVAL_HOURS = setOf(0, 3, 6, 12, 24)

        fun buildPeriodicWorkRequest(intervalHours: Int, wifiOnly: Boolean): PeriodicWorkRequest {
            val safeHours = intervalHours.coerceAtLeast(1)
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .build()
            return PeriodicWorkRequestBuilder<LibraryUpdateWorker>(
                safeHours.toLong(),
                TimeUnit.HOURS
            )
                .setConstraints(constraints)
                .build()
        }

        fun schedule(context: Context, intervalHours: Int, wifiOnly: Boolean) {
            val workManager = WorkManager.getInstance(context)
            if (intervalHours <= 0) {
                workManager.cancelUniqueWork(PERIODIC_WORK_NAME)
                return
            }
            val request = buildPeriodicWorkRequest(intervalHours, wifiOnly)
            workManager.enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }
}
