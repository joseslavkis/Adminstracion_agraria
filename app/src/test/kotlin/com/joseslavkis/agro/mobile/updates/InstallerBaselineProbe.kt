package com.joseslavkis.agro.mobile.updates

import android.content.pm.PackageInstaller
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class InstallerBaselineProbe {
    @Test
    fun installPermissionAndInvalidFilePreventSubmission() {
        assertEquals(InstallState.PermissionRequired, installGate(false, true))
        assertEquals(InstallState.Failed(InstallFailure.INVALID_PACKAGE), installGate(true, false))
        assertNull(installGate(true, true))
    }

    @Test
    fun systemRejectionAndMissingConfirmationNeverBecomeSuccess() {
        assertEquals(
            InstallState.Failed(InstallFailure.USER_REJECTED),
            installStateForStatus(PackageInstaller.STATUS_FAILURE_ABORTED, null),
        )
        assertEquals(
            InstallState.Failed(InstallFailure.UNKNOWN),
            installStateForStatus(PackageInstaller.STATUS_PENDING_USER_ACTION, null),
        )
    }
}
