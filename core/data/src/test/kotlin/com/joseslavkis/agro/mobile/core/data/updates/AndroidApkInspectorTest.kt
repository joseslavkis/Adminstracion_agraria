package com.joseslavkis.agro.mobile.core.data.updates

import com.joseslavkis.agro.mobile.core.domain.updates.ApkInspection
import com.joseslavkis.agro.mobile.core.domain.updates.InstalledApp
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateArtifactRejection
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateArtifactVerifier
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateMetadata
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateVerificationResult
import kotlin.test.Test
import kotlin.test.assertEquals

class AndroidApkInspectorTest {
    @Test
    fun signerDigestMustMatchBothInstalledAndReleaseIdentities() {
        val fingerprint = "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824"
        val installed = InstalledApp("com.joseslavkis.agro.mobile", 1, 34, fingerprint)
        val release =
            UpdateMetadata(
                schemaVersion = 1,
                versionName = "0.1.1",
                versionCode = 2,
                applicationId = installed.applicationId,
                minSdk = 34,
                downloadUrl = "https://github.com/example/agro/releases/download/v0.1.1/agro-v0.1.1.apk",
                sizeBytes = 100,
                sha256 = "a".repeat(64),
                publishedAt = "2026-12-28T12:00:00Z",
                releaseNotes = "Mejoras",
                signingCertificateSha256 = fingerprint.uppercase(),
                sourceCommit = "b".repeat(40),
            )
        val inspection =
            ApkInspection(
                applicationId = installed.applicationId,
                versionCode = release.versionCode,
                minSdk = release.minSdk,
                debuggable = false,
                sizeBytes = release.sizeBytes,
                sha256 = release.sha256,
                signersSha256 = listOf(signerSha256("hello".encodeToByteArray())),
                certificateVerified = true,
            )
        val verifier = UpdateArtifactVerifier { inspection }
        val rejected = UpdateVerificationResult.Rejected(UpdateArtifactRejection.SIGNATURE_MISMATCH)
        val unrelated = "c".repeat(64)
        val wrongRelease = release.copy(signingCertificateSha256 = unrelated)
        val wrongInstallation = installed.copy(signingCertificateSha256 = unrelated)

        assertEquals(UpdateVerificationResult.Verified, verifier.verify(release, installed, "update.apk"))
        assertEquals(rejected, verifier.verify(wrongRelease, installed, "update.apk"))
        assertEquals(rejected, verifier.verify(release, wrongInstallation, "update.apk"))
    }

    @Test
    fun signerFingerprintIsTheDigestOfTheEncodedCertificate() {
        assertEquals(
            "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD",
            signerSha256("abc".encodeToByteArray()),
        )
    }
}
