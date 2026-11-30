package com.example.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.sync.AdminSyncScheduler
import com.example.util.SafeUrlLauncher
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * Receives push notifications sent from the Soren AI Admin Panel via Firebase Cloud Messaging.
 *
 * - Syncs refreshed FCM tokens to `/users/{uid}` through the offline-safe `AdminSyncScheduler`.
 * - Displays high-clarity Android notifications and safely routes any attached `http`/`https`
 *   link (`url`, `link`, `targetUrl`) to open in Chrome Custom Tab / browser when tapped.
 */
class SorenFirebaseMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        if (token.isBlank()) return
        Log.d(TAG, "Received refreshed FCM token")
        AdminSyncScheduler.queueDeviceMetadata(
            context = applicationContext,
            fcmToken = token
        )
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)

        val title = message.notification?.title?.takeIf { it.isNotBlank() }
            ?: message.data["title"]?.takeIf { it.isNotBlank() }
            ?: getString(R.string.app_name)

        val body = message.notification?.body?.takeIf { it.isNotBlank() }
            ?: message.data["body"]?.takeIf { it.isNotBlank() }
            ?: message.data["message"]?.takeIf { it.isNotBlank() }
            ?: return

        val rawLink = message.data["url"]
            ?: message.data["link"]
            ?: message.data["targetUrl"]
            ?: message.notification?.link?.toString()
        val safeUrl = SafeUrlLauncher.parseSafeWebUri(rawLink)?.toString()

        showAdminNotification(
            context = applicationContext,
            title = title,
            body = body,
            safeUrl = safeUrl
        )
    }

    private fun showAdminNotification(
        context: Context,
        title: String,
        body: String,
        safeUrl: String?
    ) {
        ensureNotificationChannel(context)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Log.d(TAG, "POST_NOTIFICATIONS not granted; skipping foreground notification post")
            return
        }

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (!safeUrl.isNullOrBlank()) {
                putExtra(EXTRA_NOTIFICATION_URL, safeUrl)
            }
        }

        val notificationId = (System.currentTimeMillis() and 0x7FFFFFFF).toInt()
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        }.onFailure { e ->
            Log.w(TAG, "Unable to post FCM notification: ${e.message}")
        }
    }

    companion object {
        private const val TAG = "SorenFcmService"
        const val CHANNEL_ID = "soren_admin_broadcasts"
        const val EXTRA_NOTIFICATION_URL = "soren_notification_url"

        fun ensureNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    ?: return
                if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                    val channel = NotificationChannel(
                        CHANNEL_ID,
                        "Soren AI Updates",
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = "Product updates, new RBT releases, and announcements from Rebitto"
                    }
                    manager.createNotificationChannel(channel)
                }
            }
        }
    }
}
