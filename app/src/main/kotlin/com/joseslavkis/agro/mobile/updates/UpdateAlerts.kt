package com.joseslavkis.agro.mobile.updates

import com.joseslavkis.agro.mobile.core.domain.updates.UpdateAlertState
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateAlertStore
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheck
import com.joseslavkis.agro.mobile.notifications.NotificationPublisher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal class UpdateAlerts(
    private val monitor: UpdateMonitor,
    private val storeProvider: () -> UpdateAlertStore,
    private val notifications: NotificationPublisher,
    private val foreground: StateFlow<Boolean>,
    private val notificationFactory: UpdateNotificationFactory,
    private val scope: CoroutineScope,
) {
    private val lock = Any()
    private var dismissedVersionCode = 0L
    private val _notice = MutableStateFlow<UpdateNotice?>(null)
    val notice: StateFlow<UpdateNotice?> = _notice.asStateFlow()

    init {
        scope.launch {
            monitor.notice.collect { offer -> synchronized(lock) { refreshNoticeLocked(offer) } }
        }
        scope.launch {
            monitor.outcomes.collect { outcome -> synchronized(lock) { handleOutcomeLocked(outcome) } }
        }
        scope.launch {
            foreground.collect { active -> if (active) synchronized(lock) { cancelNotificationLocked() } }
        }
    }

    fun dismiss() {
        synchronized(lock) {
            val current = _notice.value ?: return
            val versionCode = current.available.versionCode
            dismissedVersionCode = maxOf(dismissedVersionCode, versionCode)
            val store = storeProvider()
            val state = store.readAlertState()
            val dismissed = maxOf(state.dismissedNoticeVersionCode ?: 0L, versionCode)
            store.writeAlertState(state.copy(dismissedNoticeVersionCode = dismissed))
            _notice.value = null
        }
    }

    private fun refreshNoticeLocked(offer: UpdateNotice?) {
        val state = storeProvider().readAlertState()
        dismissedVersionCode = maxOf(dismissedVersionCode, state.dismissedNoticeVersionCode ?: 0L)
        val visible = offer?.takeIf { it.available.versionCode > dismissedVersionCode }
        _notice.value = visible
        if (offer != null && visible == null) cancelNotificationLocked()
    }

    private fun handleOutcomeLocked(outcome: UpdateOutcome) {
        val store = storeProvider()
        val state = store.readAlertState()
        dismissedVersionCode = maxOf(dismissedVersionCode, state.dismissedNoticeVersionCode ?: 0L)
        when (outcome.result) {
            is UpdateCheck.Available -> {
                handleAvailableLocked(store, state, outcome.notice)
            }

            UpdateCheck.UpToDate, UpdateCheck.InvalidRelease, is UpdateCheck.Incompatible -> {
                cancelNotificationLocked()
            }

            is UpdateCheck.Unavailable -> {
                if (foreground.value || outcome.notice == null) cancelNotificationLocked()
            }
        }
    }

    private fun handleAvailableLocked(
        store: UpdateAlertStore,
        state: UpdateAlertState,
        offer: UpdateNotice?,
    ) {
        val latestNotified = state.notifiedVersionCode ?: 0L
        when {
            foreground.value -> {
                cancelNotificationLocked()
            }

            offer == null -> {}

            offer.available.versionCode <= latestNotified -> {}

            offer.available.versionCode <= dismissedVersionCode -> {
                cancelNotificationLocked()
            }

            else -> {
                val notification = notificationFactory.create(offer.available.versionName)
                if (notifications.canPost(notification.channelId) && notifications.publish(notification)) {
                    store.writeAlertState(state.copy(notifiedVersionCode = offer.available.versionCode))
                } else {
                    cancelNotificationLocked()
                }
            }
        }
    }

    private fun cancelNotificationLocked() {
        notifications.cancel(notificationFactory.notificationId)
    }
}
