package com.example.core.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.core.common.FormatUtils

data class NotificationPermissionSnapshot(
    val runtimePermissionRequired: Boolean = false,
    val runtimePermissionGranted: Boolean = true,
    val systemNotificationsEnabled: Boolean = true
) {
    val isReadyToPost: Boolean
        get() = runtimePermissionGranted && systemNotificationsEnabled
}

object OrbitNotificationManager {

    const val CHANNEL_DOWNLOADS = "orbit_downloads"
    const val CHANNEL_GENERAL = "orbit_general"
    private const val TEST_NOTIFICATION_ID = 9001

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        val downloadsChannel = NotificationChannel(
            CHANNEL_DOWNLOADS,
            context.getString(R.string.notifications_channel_downloads),
            NotificationManager.IMPORTANCE_DEFAULT
        )
        val generalChannel = NotificationChannel(
            CHANNEL_GENERAL,
            context.getString(R.string.notifications_channel_general),
            NotificationManager.IMPORTANCE_DEFAULT
        )
        runCatching {
            manager.createNotificationChannels(listOf(downloadsChannel, generalChannel))
        }
    }

    fun getPermissionSnapshot(context: Context): NotificationPermissionSnapshot {
        val runtimeRequired = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        val runtimeGranted = if (!runtimeRequired) {
            true
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }
        val systemEnabled = runCatching {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }.getOrDefault(true)
        return NotificationPermissionSnapshot(
            runtimePermissionRequired = runtimeRequired,
            runtimePermissionGranted = runtimeGranted,
            systemNotificationsEnabled = systemEnabled
        )
    }

    fun canPostNotifications(context: Context): Boolean =
        getPermissionSnapshot(context).isReadyToPost

    fun openSystemNotificationSettings(context: Context): Boolean {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
        }.apply {
            if (context !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        return runCatching {
            context.startActivity(intent)
            true
        }.getOrElse {
            val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            runCatching {
                context.startActivity(fallback)
                true
            }.getOrDefault(false)
        }
    }

    @SuppressLint("MissingPermission")
    fun postDownloadCompletedNotification(
        context: Context,
        downloadId: Long,
        fileName: String,
        totalBytes: Long,
        isPrivateTab: Boolean
    ): Boolean {
        if (!canPostNotifications(context)) return false
        ensureChannels(context)

        val title = context.getString(R.string.notifications_download_done_title)
        val body = if (isPrivateTab) {
            context.getString(R.string.notifications_private_download_done)
        } else if (totalBytes > 0L) {
            "$fileName · ${FormatUtils.formatByteSize(totalBytes)}"
        } else {
            fileName
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_DOWNLOADS)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(createLaunchPendingIntent(context, downloadId.toInt()))
            .build()

        return runCatching {
            NotificationManagerCompat.from(context).notify(
                notificationIdForDownload(downloadId),
                notification
            )
            true
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    fun postDownloadFailedNotification(
        context: Context,
        downloadId: Long,
        fileName: String,
        isPrivateTab: Boolean
    ): Boolean {
        if (!canPostNotifications(context)) return false
        ensureChannels(context)

        val title = context.getString(R.string.notifications_download_failed_title)
        val body = if (isPrivateTab) {
            context.getString(R.string.notifications_private_download_failed)
        } else {
            fileName
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_DOWNLOADS)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(createLaunchPendingIntent(context, downloadId.toInt()))
            .build()

        return runCatching {
            NotificationManagerCompat.from(context).notify(
                notificationIdForDownload(downloadId),
                notification
            )
            true
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    fun postTestNotification(context: Context): Boolean {
        if (!canPostNotifications(context)) return false
        ensureChannels(context)

        val notification = NotificationCompat.Builder(context, CHANNEL_GENERAL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(context.getString(R.string.notifications_test_title))
            .setContentText(context.getString(R.string.notifications_test_body))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(createLaunchPendingIntent(context, TEST_NOTIFICATION_ID))
            .build()

        return runCatching {
            NotificationManagerCompat.from(context).notify(TEST_NOTIFICATION_ID, notification)
            true
        }.getOrDefault(false)
    }

    private fun notificationIdForDownload(downloadId: Long): Int =
        10_000 + (downloadId % 100_000L).toInt().coerceAtLeast(1)

    private fun createLaunchPendingIntent(context: Context, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
