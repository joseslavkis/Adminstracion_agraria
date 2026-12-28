package com.joseslavkis.agro.mobile.core.domain.updates

data class UpdateAlertState(
    val notifiedVersionCode: Long? = null,
    val dismissedNoticeVersionCode: Long? = null,
)

interface UpdateAlertStore {
    fun readAlertState(): UpdateAlertState

    fun writeAlertState(state: UpdateAlertState)
}
