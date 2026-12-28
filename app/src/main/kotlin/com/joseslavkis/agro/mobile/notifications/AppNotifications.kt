package com.joseslavkis.agro.mobile.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon

data class NotificationChannelSpec(
    val id: String,
    val name: String,
    val description: String,
    val importance: Int = NotificationManager.IMPORTANCE_DEFAULT,
)

data class AppNotification(
    val id: Int,
    val channelId: String,
    val title: String,
    val text: String,
    val actionLabel: String? = null,
    val contentIntent: Intent,
    val smallIconRes: Int,
)

interface NotificationPublisher {
    fun createChannel(spec: NotificationChannelSpec)

    fun canPost(channelId: String): Boolean

    fun publish(notification: AppNotification): Boolean

    fun cancel(notificationId: Int)
}

class AndroidNotificationPublisher(
    context: Context,
) : NotificationPublisher {
    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(NotificationManager::class.java)

    override fun createChannel(spec: NotificationChannelSpec) {
        val channel =
            NotificationChannel(spec.id, spec.name, spec.importance).apply {
                description = spec.description
            }
        manager.createNotificationChannel(channel)
    }

    override fun canPost(channelId: String): Boolean {
        val channel = manager.getNotificationChannel(channelId)
        val permission = Manifest.permission.POST_NOTIFICATIONS
        return appContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED &&
            manager.areNotificationsEnabled() &&
            channel != null &&
            channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    override fun publish(notification: AppNotification): Boolean {
        if (!canPost(notification.channelId)) return false
        val pendingIntent = pendingIntent(notification)
        val builder =
            Notification
                .Builder(appContext, notification.channelId)
                .setSmallIcon(notification.smallIconRes)
                .setContentTitle(notification.title)
                .setContentText(notification.text)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
        notification.actionLabel?.let { label ->
            builder.addAction(
                Notification.Action
                    .Builder(
                        Icon.createWithResource(appContext, notification.smallIconRes),
                        label,
                        pendingIntent,
                    ).build(),
            )
        }
        val permitted =
            appContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        return permitted &&
            try {
                manager.notify(notification.id, builder.build())
                true
            } catch (_: SecurityException) {
                false
            }
    }

    override fun cancel(notificationId: Int) {
        manager.cancel(notificationId)
    }

    private fun pendingIntent(notification: AppNotification): PendingIntent =
        PendingIntent.getActivity(
            appContext,
            notification.id,
            notification.contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}
