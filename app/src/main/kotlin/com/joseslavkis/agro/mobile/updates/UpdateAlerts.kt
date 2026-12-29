package com.joseslavkis.agro.mobile.updates

import com.joseslavkis.agro.mobile.core.domain.updates.UpdateAlertState
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateAlertStore
import com.joseslavkis.agro.mobile.notifications.NotificationPublisher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException

internal class UpdateAlerts(
    private val storeProvider: () -> UpdateAlertStore,
    private val notifications: NotificationPublisher,
    private val foreground: StateFlow<Boolean>,
    private val notificationFactory: UpdateNotificationFactory,
    private val scope: CoroutineScope,
) {
    private val lock = Any()
    private var dismissedVersionCode = 0L
    private var offer: UpdateNotice? = null
    private var offerKnown = false
    private var pendingWrite: UpdateAlertState? = null
    private val _notice = MutableStateFlow<UpdateNotice?>(null)
    val notice: StateFlow<UpdateNotice?> = _notice.asStateFlow()

    init {
        scope.launch { foreground.collect { reconcile() } }
    }

    fun onOfferChanged(value: UpdateNotice?) {
        synchronized(lock) {
            offer = value
            offerKnown = true
            reconcileLocked()
        }
    }

    fun reconcile() {
        synchronized(lock) {
            if (offerKnown) reconcileLocked()
        }
    }

    fun dismiss() {
        synchronized(lock) {
            val current = _notice.value ?: return
            val versionCode = current.available.versionCode
            dismissedVersionCode = maxOf(dismissedVersionCode, versionCode)
            val state = pendingWrite ?: storeProvider().readAlertState()
            val dismissed = maxOf(state.dismissedNoticeVersionCode ?: 0L, versionCode)
            persist(state.copy(dismissedNoticeVersionCode = dismissed))
            _notice.value = null
            cancelNotificationLocked()
        }
    }

    private fun reconcileLocked() {
        val state = pendingWrite?.also(::persist) ?: storeProvider().readAlertState()
        dismissedVersionCode = maxOf(dismissedVersionCode, state.dismissedNoticeVersionCode ?: 0L)
        val visible = offer?.takeIf { it.available.versionCode > dismissedVersionCode }
        _notice.value = visible
        val latestNotified = state.notifiedVersionCode ?: 0L
        if (visible == null || !notifications.canPost(UPDATE_NOTIFICATION_CHANNEL_ID) ||
            visible.available.versionCode < latestNotified
        ) {
            cancelNotificationLocked()
            return
        }
        val version = visible.available
        val delivered =
            if (version.versionCode == latestNotified) {
                true
            } else {
                val notification = notificationFactory.create(version.versionName, version.versionCode)
                val posted =
                    notifications.isActive(notification) || (!foreground.value && notifications.publish(notification))
                if (posted) persist(state.copy(notifiedVersionCode = version.versionCode))
                posted
            }
        if (!delivered || foreground.value) {
            cancelNotificationLocked()
        }
    }

    private fun persist(state: UpdateAlertState) {
        try {
            storeProvider().writeAlertState(state)
            pendingWrite = null
        } catch (_: IOException) {
            pendingWrite = state
        }
    }

    private fun cancelNotificationLocked() {
        notifications.cancel(notificationFactory.notificationId)
    }
}
