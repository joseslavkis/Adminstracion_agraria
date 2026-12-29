package com.joseslavkis.agro.mobile.core.domain.updates

data class UpdateAlertState(
    val notifiedVersionCode: Long? = null,
    val dismissedNoticeVersionCode: Long? = null,
)

interface UpdateAlertStore {
    fun readAlertState(): UpdateAlertState

    /** Reports a failed durable write by throwing [java.io.IOException]. */
    fun writeAlertState(state: UpdateAlertState)
}
