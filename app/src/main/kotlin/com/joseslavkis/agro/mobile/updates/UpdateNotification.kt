package com.joseslavkis.agro.mobile.updates

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import com.joseslavkis.agro.mobile.MainActivity
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.notifications.AppNotification
import com.joseslavkis.agro.mobile.notifications.NotificationChannelSpec
import java.util.UUID

internal const val ACTION_OPEN_UPDATES = "com.joseslavkis.agro.mobile.action.OPEN_UPDATES"
internal const val EXTRA_OPEN_UPDATES_TOKEN = "com.joseslavkis.agro.mobile.extra.OPEN_UPDATES_TOKEN"
internal const val UPDATE_NOTIFICATION_ID = 1001
internal const val UPDATE_NOTIFICATION_CHANNEL_ID = "updates"

internal fun updateNotificationChannel(context: Context): NotificationChannelSpec =
    NotificationChannelSpec(
        id = UPDATE_NOTIFICATION_CHANNEL_ID,
        name = context.getString(R.string.updates_notification_channel_name),
        description = context.getString(R.string.updates_notification_channel_description),
        importance = NotificationManager.IMPORTANCE_DEFAULT,
    )

internal class UpdateNotificationFactory(
    context: Context,
) {
    private val appContext = context.applicationContext
    val notificationId: Int = UPDATE_NOTIFICATION_ID

    fun create(
        versionName: String,
        versionCode: Long,
    ): AppNotification =
        AppNotification(
            id = notificationId,
            channelId = UPDATE_NOTIFICATION_CHANNEL_ID,
            title = appContext.getString(R.string.updates_notification_title),
            text = appContext.getString(R.string.updates_notification_body, versionName),
            actionLabel = appContext.getString(R.string.updates_action_view),
            contentIntent = openUpdatesIntent(appContext),
            smallIconRes = R.drawable.ic_update_notification,
            revision = versionCode,
        )
}

internal fun openUpdatesIntent(context: Context): Intent =
    Intent(context, MainActivity::class.java)
        .setAction(ACTION_OPEN_UPDATES)
        .putExtra(EXTRA_OPEN_UPDATES_TOKEN, UUID.randomUUID().toString())
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

internal fun Intent.openUpdatesToken(): String? =
    if (action == ACTION_OPEN_UPDATES) {
        getStringExtra(EXTRA_OPEN_UPDATES_TOKEN)?.takeIf { it.isNotBlank() } ?: ACTION_OPEN_UPDATES
    } else {
        null
    }

internal class OpenUpdatesIntentGate {
    private var handledToken: String? = null

    fun restore(token: String?) {
        handledToken = token
    }

    fun savedToken(): String? = handledToken

    fun consume(intent: Intent?): Boolean {
        val token = intent?.openUpdatesToken() ?: return false
        return if (token == handledToken) {
            false
        } else {
            handledToken = token
            true
        }
    }
}
