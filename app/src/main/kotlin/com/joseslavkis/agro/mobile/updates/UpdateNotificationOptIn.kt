@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.updates

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton

data class NotificationOptInState(
    val notificationsAvailable: Boolean = false,
    val permissionRequested: Boolean = false,
    val onRequestPermission: (() -> Unit)? = null,
    val onOpenSettings: (() -> Unit)? = null,
)

internal enum class NotificationOptInAction { RequestPermission, OpenSettings }

internal fun notificationOptInAction(
    notificationsAvailable: Boolean,
    permissionRequested: Boolean,
    canRequestPermission: Boolean,
    canOpenSettings: Boolean,
): NotificationOptInAction? =
    when {
        notificationsAvailable -> null
        !permissionRequested && canRequestPermission -> NotificationOptInAction.RequestPermission
        canOpenSettings -> NotificationOptInAction.OpenSettings
        else -> null
    }

@Composable
internal fun NotificationOptInActionButton(
    state: NotificationOptInState,
    modifier: Modifier = Modifier,
) {
    val action =
        notificationOptInAction(
            notificationsAvailable = state.notificationsAvailable,
            permissionRequested = state.permissionRequested,
            canRequestPermission = state.onRequestPermission != null,
            canOpenSettings = state.onOpenSettings != null,
        ) ?: return
    val label =
        when (action) {
            NotificationOptInAction.RequestPermission -> R.string.update_notice_enable_notifications
            NotificationOptInAction.OpenSettings -> R.string.updates_notification_settings
        }
    val onClick =
        when (action) {
            NotificationOptInAction.RequestPermission -> state.onRequestPermission
            NotificationOptInAction.OpenSettings -> state.onOpenSettings
        } ?: return
    AgroTextButton(
        text = stringResource(label),
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
    )
}
