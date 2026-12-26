package com.joseslavkis.agro.mobile.core.domain.updates

import kotlin.test.Test
import kotlin.test.assertEquals

class UpdateArtifactVerifierTest {
    private val fingerprint = "a".repeat(64)
    private val installed = InstalledApp("com.joseslavkis.agro.mobile", 2, 34, fingerprint)
    private val metadata =
        UpdateMetadata(
            schemaVersion = 1,
            versionName = "1.1.0",
            versionCode = 3,
            applicationId = installed.applicationId,
            minSdk = 34,
            downloadUrl = "https://github.com/example/agro/releases/download/v1.1.0/agro-v1.1.0.apk",
            sizeBytes = 100,
            sha256 = "b".repeat(64),
            publishedAt = "2026-12-26T12:00:00Z",
            releaseNotes = "Mejoras de estabilidad",
            signingCertificateSha256 = fingerprint,
            sourceCommit = "a".repeat(40),
        )
    private val inspected =
        ApkInspection(
            applicationId = installed.applicationId,
            versionCode = 3,
            minSdk = 34,
            debuggable = false,
            sizeBytes = 100,
            sha256 = metadata.sha256,
            signersSha256 = listOf(fingerprint),
            certificateVerified = true,
        )

    @Test
    fun acceptsAPackageWithMatchingIntegrityIdentityAndNewerVersion() {
        assertEquals(UpdateVerificationResult.Verified, verifier(inspected).verify(metadata, installed, "update.apk"))
    }

    @Test
    fun rejectsIncompleteOrAlteredFiles() {
        assertReject(
            UpdateArtifactRejection.SIZE_MISMATCH,
            inspected.copy(sizeBytes = 99),
        )
        assertReject(
            UpdateArtifactRejection.CHECKSUM_MISMATCH,
            inspected.copy(sha256 = "c".repeat(64)),
        )
        assertReject(UpdateArtifactRejection.UNREADABLE, inspection = null)
    }

    @Test
    fun rejectsWrongApplicationOrMismatchedVersionMetadata() {
        assertReject(
            UpdateArtifactRejection.APPLICATION_ID_MISMATCH,
            inspected.copy(applicationId = "${installed.applicationId}.debug"),
        )
        assertReject(UpdateArtifactRejection.VERSION_MISMATCH, inspected.copy(versionCode = 4))
        assertReject(
            UpdateArtifactRejection.VERSION_NOT_NEWER,
            inspected.copy(versionCode = installed.versionCode),
            metadata.copy(versionCode = installed.versionCode),
        )
        assertReject(
            UpdateArtifactRejection.APPLICATION_ID_MISMATCH,
            inspected,
            metadata.copy(applicationId = "${installed.applicationId}.debug"),
        )
    }

    @Test
    fun rejectsAndroidIncompatibilityAndDebugBuilds() {
        assertReject(UpdateArtifactRejection.INCOMPATIBLE_ANDROID, inspected.copy(minSdk = 35))
        assertReject(UpdateArtifactRejection.INCOMPATIBLE_ANDROID, inspected, metadata.copy(minSdk = 35))
        assertReject(UpdateArtifactRejection.DEBUGGABLE, inspected.copy(debuggable = true))
    }

    @Test
    fun rejectsInvalidMissingMultipleOrChangedSignerIdentity() {
        assertReject(UpdateArtifactRejection.SIGNATURE_UNVERIFIED, inspected.copy(certificateVerified = false))
        assertReject(UpdateArtifactRejection.SIGNATURE_UNVERIFIED, inspected.copy(signersSha256 = emptyList()))
        assertReject(
            UpdateArtifactRejection.MULTIPLE_SIGNERS,
            inspected.copy(signersSha256 = listOf(fingerprint, "d".repeat(64))),
        )
        assertReject(UpdateArtifactRejection.SIGNATURE_MISMATCH, inspected.copy(signersSha256 = listOf("d".repeat(64))))
        assertReject(
            UpdateArtifactRejection.SIGNATURE_MISMATCH,
            inspected,
            metadata.copy(signingCertificateSha256 = "d".repeat(64)),
        )
        assertReject(
            UpdateArtifactRejection.SIGNATURE_MISMATCH,
            inspected.copy(signersSha256 = listOf(fingerprint.uppercase())),
            app = installed.copy(signingCertificateSha256 = "d".repeat(64)),
        )
    }

    private fun verifier(inspection: ApkInspection?): UpdateArtifactVerifier =
        UpdateArtifactVerifier { if (inspection == null) null else inspection }

    private fun assertReject(
        rejection: UpdateArtifactRejection,
        inspection: ApkInspection? = inspected,
        release: UpdateMetadata = metadata,
        app: InstalledApp = installed,
    ) {
        assertEquals(
            UpdateVerificationResult.Rejected(rejection),
            verifier(inspection).verify(release, app, "update.apk"),
        )
    }
}
