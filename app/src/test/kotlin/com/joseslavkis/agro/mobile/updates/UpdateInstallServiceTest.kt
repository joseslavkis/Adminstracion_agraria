package com.joseslavkis.agro.mobile.updates

import android.content.pm.PackageInstaller
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdateInstallServiceTest {
    @Test
    fun verificationAndPreparationAreOngoingInstallStates() {
        assertFalse(InstallState.Idle.isOngoing())
        assertFalse(InstallState.PermissionRequired.isOngoing())
        assertTrue(InstallState.Verifying.isOngoing())
        assertTrue(InstallState.Preparing.isOngoing())
        assertTrue(InstallState.Installing.isOngoing())
        assertFalse(InstallState.Installed.isOngoing())
        assertFalse(InstallState.Failed(InstallFailure.UNKNOWN).isOngoing())
    }

    @Test
    fun blocksInstallationWithoutPermissionOrAValidDownloadedFile() {
        assertEquals(InstallState.PermissionRequired, installGate(canRequestInstalls = false, fileValid = true))
        assertEquals(
            InstallState.Failed(InstallFailure.INVALID_PACKAGE),
            installGate(canRequestInstalls = true, fileValid = false),
        )
        assertNull(installGate(canRequestInstalls = true, fileValid = true))
    }

    @Test
    fun mapsSystemOutcomesAndUserRejectionWithoutClaimingSuccess() {
        assertEquals(InstallState.Installed, installStateForStatus(PackageInstaller.STATUS_SUCCESS, null))
        assertEquals(
            InstallState.Failed(InstallFailure.USER_REJECTED),
            installStateForStatus(PackageInstaller.STATUS_FAILURE_ABORTED, null),
        )
        assertEquals(
            InstallState.Failed(InstallFailure.CONFLICT),
            installStateForStatus(PackageInstaller.STATUS_FAILURE_CONFLICT, null),
        )
        assertEquals(
            InstallState.Failed(InstallFailure.INCOMPATIBLE_ANDROID),
            installStateForStatus(PackageInstaller.STATUS_FAILURE_INCOMPATIBLE, null),
        )
        assertEquals(
            InstallState.Failed(InstallFailure.INVALID_PACKAGE),
            installStateForStatus(PackageInstaller.STATUS_FAILURE_INVALID, null),
        )
        assertEquals(
            InstallState.Failed(InstallFailure.STORAGE),
            installStateForStatus(PackageInstaller.STATUS_FAILURE_STORAGE, null),
        )
        assertEquals(
            InstallState.Failed(InstallFailure.TIMED_OUT),
            installStateForStatus(PackageInstaller.STATUS_FAILURE_TIMEOUT, null),
        )
        assertEquals(
            InstallState.Failed(InstallFailure.BLOCKED),
            installStateForStatus(PackageInstaller.STATUS_FAILURE_BLOCKED, null),
        )
        assertEquals(
            InstallState.Failed(InstallFailure.UNKNOWN),
            installStateForStatus(PackageInstaller.STATUS_FAILURE, null),
        )
    }

    @Test
    fun missingConfirmationIntentIsReportedAsFailure() {
        assertEquals(
            InstallState.Failed(InstallFailure.UNKNOWN),
            installStateForStatus(PackageInstaller.STATUS_PENDING_USER_ACTION, null),
        )
    }
}
