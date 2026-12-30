package com.joseslavkis.agro.mobile.updates

import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFailure
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateDownloadFailure
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateMetadata

internal fun checkFailureMessage(reason: ReleaseFailure): Int =
    when (reason) {
        ReleaseFailure.OFFLINE, ReleaseFailure.TIMEOUT -> R.string.updates_check_connection
        ReleaseFailure.RATE_LIMITED -> R.string.updates_check_rate_limited
        ReleaseFailure.UNAVAILABLE, ReleaseFailure.INVALID_RESPONSE -> R.string.updates_check_unavailable
    }

internal fun downloadFailureMessage(reason: UpdateDownloadFailure?): Int =
    when {
        reason == null -> R.string.updates_download_failed
        reason in CONNECTION_FAILURES -> R.string.updates_download_connection
        reason == UpdateDownloadFailure.STORAGE -> R.string.updates_download_storage
        else -> R.string.updates_download_invalid
    }

internal fun installFailureMessage(reason: InstallFailure): Int =
    when (reason) {
        InstallFailure.PERMISSION_DENIED -> R.string.updates_install_permission
        InstallFailure.USER_REJECTED -> R.string.updates_install_rejected
        InstallFailure.INVALID_PACKAGE -> R.string.updates_install_invalid
        InstallFailure.STORAGE -> R.string.updates_install_storage
        else -> R.string.updates_install_failed
    }

internal val UpdatePhase.metadata: UpdateMetadata?
    get() =
        when (this) {
            is UpdatePhase.Available -> metadata
            is UpdatePhase.Downloading -> metadata
            is UpdatePhase.Verifying -> metadata
            is UpdatePhase.DownloadFailed -> metadata
            is UpdatePhase.DownloadCancelled -> metadata
            is UpdatePhase.Downloaded -> update.metadata
            else -> null
        }

private val CONNECTION_FAILURES =
    setOf(
        UpdateDownloadFailure.OFFLINE,
        UpdateDownloadFailure.TIMEOUT,
        UpdateDownloadFailure.NETWORK,
    )
