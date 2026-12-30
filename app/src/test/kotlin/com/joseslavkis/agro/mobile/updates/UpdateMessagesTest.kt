package com.joseslavkis.agro.mobile.updates

import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.domain.updates.DownloadedUpdate
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFailure
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateDownloadFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UpdateMessagesTest {
    @Test
    fun connectivityAndServerFailuresHaveSpecificSpanishMessages() {
        assertEquals(R.string.updates_check_connection, checkFailureMessage(ReleaseFailure.OFFLINE))
        assertEquals(R.string.updates_check_connection, checkFailureMessage(ReleaseFailure.TIMEOUT))
        assertEquals(R.string.updates_check_rate_limited, checkFailureMessage(ReleaseFailure.RATE_LIMITED))
        assertEquals(R.string.updates_check_unavailable, checkFailureMessage(ReleaseFailure.UNAVAILABLE))
        assertEquals(R.string.updates_check_unavailable, checkFailureMessage(ReleaseFailure.INVALID_RESPONSE))

        assertEquals(R.string.updates_download_connection, downloadFailureMessage(UpdateDownloadFailure.OFFLINE))
        assertEquals(R.string.updates_download_connection, downloadFailureMessage(UpdateDownloadFailure.NETWORK))
        assertEquals(R.string.updates_download_storage, downloadFailureMessage(UpdateDownloadFailure.STORAGE))
        assertEquals(R.string.updates_download_invalid, downloadFailureMessage(UpdateDownloadFailure.CHECKSUM_MISMATCH))
        assertEquals(R.string.updates_download_failed, downloadFailureMessage(null))
    }

    @Test
    fun installationFailuresMapRejectionInvalidAndPermissionStates() {
        assertEquals(R.string.updates_install_permission, installFailureMessage(InstallFailure.PERMISSION_DENIED))
        assertEquals(R.string.updates_install_rejected, installFailureMessage(InstallFailure.USER_REJECTED))
        assertEquals(R.string.updates_install_invalid, installFailureMessage(InstallFailure.INVALID_PACKAGE))
        assertEquals(R.string.updates_install_storage, installFailureMessage(InstallFailure.STORAGE))
        assertEquals(R.string.updates_install_failed, installFailureMessage(InstallFailure.UNKNOWN))
    }

    @Test
    fun metadataIsExposedForEveryPhaseThatDisplaysReleaseInformation() {
        val metadata = testMetadata()
        val downloaded = DownloadedUpdate(metadata, "/cache/update.apk")
        assertEquals(metadata, UpdatePhase.Available(metadata).metadata)
        assertEquals(metadata, UpdatePhase.Downloading(metadata, 10).metadata)
        assertEquals(metadata, UpdatePhase.Verifying(metadata).metadata)
        assertEquals(metadata, UpdatePhase.DownloadFailed(metadata, null).metadata)
        assertEquals(metadata, UpdatePhase.DownloadCancelled(metadata).metadata)
        assertEquals(metadata, UpdatePhase.Downloaded(downloaded).metadata)
        assertNull(UpdatePhase.Idle.metadata)
        assertNull(UpdatePhase.UpToDate.metadata)
    }
}
