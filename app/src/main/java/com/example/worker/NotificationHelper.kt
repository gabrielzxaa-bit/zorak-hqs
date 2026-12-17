package com.example.worker

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.util.AppConstants

object NotificationHelper {
    const val CHANNEL_DOWNLOADS = "tomobird_downloads"
    const val CHANNEL_UPDATES = "tomobird_updates"
    const val GROUP_KEY_UPDATES = "com.zorakhqs.GROUP_UPDATES"
    const val DOWNLOAD_NOTIFICATION_ID = 4001
    const val UPDATES_NOTIFICATION_ID = 4002
    const val UPDATES_CHILD_BASE_ID = 4100

    const val EXTRA_NAV_TAB = "extra_nav_tab"
    const val TAB_UPDATES = "updates"
    const val TAB_DOWNLOADS = "downloads"
    const val DISCREET_UPDATES_TEXT = "Novos capítulos disponíveis na sua biblioteca"

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val downloadChannel = NotificationChannel(
                CHANNEL_DOWNLOADS,
                context.getString(R.string.channel_downloads_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.channel_downloads_desc)
            }
            val updatesChannel = NotificationChannel(
                CHANNEL_UPDATES,
                context.getString(R.string.channel_updates_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.channel_updates_desc)
            }
            manager.createNotificationChannel(downloadChannel)
            manager.createNotificationChannel(updatesChannel)
        }
    }

    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun createTabPendingIntent(context: Context, targetTab: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_NAV_TAB, targetTab)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getActivity(context, requestCode, intent, flags)
    }

    fun buildDownloadNotification(
        context: Context,
        title: String,
        subtitle: String,
        progress: Int,
        max: Int,
        indeterminate: Boolean
    ): Notification {
        val contentIntent = createTabPendingIntent(context, TAB_DOWNLOADS, DOWNLOAD_NOTIFICATION_ID)
        return NotificationCompat.Builder(context, CHANNEL_DOWNLOADS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(max, progress, indeterminate)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    fun showNewChaptersNotification(
        context: Context,
        newCount: Int,
        sampleTitles: List<String>,
        updatedMangaCounts: Map<String, Int> = emptyMap(),
        maskTitles: Boolean = false
    ) {
        if (newCount <= 0) return
        if (!canPostNotifications(context)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val manager = NotificationManagerCompat.from(context)
        val contentIntent = createTabPendingIntent(context, TAB_UPDATES, UPDATES_NOTIFICATION_ID)

        if (maskTitles) {
            val discreetNotification = NotificationCompat.Builder(context, CHANNEL_UPDATES)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(AppConstants.APP_NAME)
                .setContentText(DISCREET_UPDATES_TEXT)
                .setNumber(newCount)
                .setGroup(GROUP_KEY_UPDATES)
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            try {
                manager.notify(UPDATES_NOTIFICATION_ID, discreetNotification)
            } catch (_: SecurityException) {
                // Permission revoked concurrently at runtime
            }
            return
        }

        val entries: List<Pair<String, Int>> = if (updatedMangaCounts.isNotEmpty()) {
            updatedMangaCounts.entries.map { it.key to it.value }
        } else {
            sampleTitles.distinct().map { it to 1 }
        }

        // Single-manga notification: concise title + unread new chapter count
        if (entries.size == 1) {
            val (mangaTitle, count) = entries.first()
            val singleText = if (count == 1) {
                "1 novo capítulo disponível"
            } else {
                "$count novos capítulos disponíveis"
            }
            val singleNotification = NotificationCompat.Builder(context, CHANNEL_UPDATES)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(mangaTitle)
                .setContentText(singleText)
                .setNumber(count)
                .setGroup(GROUP_KEY_UPDATES)
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            try {
                manager.notify(UPDATES_NOTIFICATION_ID, singleNotification)
            } catch (_: SecurityException) {
                // Permission revoked concurrently at runtime
            }
            return
        }

        // Multi-manga grouped notifications: child per manga (up to 5) + InboxStyle summary
        if (entries.size > 1) {
            entries.take(5).forEachIndexed { idx, (mangaTitle, count) ->
                val childText = if (count == 1) {
                    "1 novo capítulo disponível"
                } else {
                    "$count novos capítulos disponíveis"
                }
                val childNotification = NotificationCompat.Builder(context, CHANNEL_UPDATES)
                    .setSmallIcon(android.R.drawable.stat_notify_sync)
                    .setContentTitle(mangaTitle)
                    .setContentText(childText)
                    .setGroup(GROUP_KEY_UPDATES)
                    .setContentIntent(contentIntent)
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(true)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .build()
                try {
                    manager.notify(UPDATES_CHILD_BASE_ID + idx, childNotification)
                } catch (_: SecurityException) {
                    return
                }
            }
        }

        val summaryTitle = if (newCount == 1) {
            "1 novo capítulo disponível"
        } else {
            "$newCount novos capítulos disponíveis"
        }
        val summaryBody = if (entries.isNotEmpty()) {
            entries.take(3).joinToString(", ") { it.first }
        } else {
            "Abra a aba Atualizações no ${AppConstants.APP_NAME} para ler."
        }

        val inboxStyle = NotificationCompat.InboxStyle()
            .setBigContentTitle(summaryTitle)
            .setSummaryText(
                if (entries.size > 1) "${entries.size} obras atualizadas"
                else AppConstants.APP_NAME
            )
        entries.take(6).forEach { (mangaTitle, count) ->
            val countSuffix = if (count == 1) "1 novo capítulo" else "$count novos capítulos"
            inboxStyle.addLine("$mangaTitle • $countSuffix")
        }

        val summaryNotification = NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(summaryTitle)
            .setContentText(summaryBody)
            .setStyle(inboxStyle)
            .setNumber(newCount)
            .setGroup(GROUP_KEY_UPDATES)
            .setGroupSummary(true)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        try {
            manager.notify(UPDATES_NOTIFICATION_ID, summaryNotification)
        } catch (_: SecurityException) {
            // Permission revoked concurrently at runtime
        }
    }
}
