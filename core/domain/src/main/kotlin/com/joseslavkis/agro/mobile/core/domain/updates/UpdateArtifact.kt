package com.joseslavkis.agro.mobile.core.domain.updates

data class ApkInspection(
    val applicationId: String?,
    val versionCode: Long,
    val minSdk: Int,
    val debuggable: Boolean,
    val sizeBytes: Long,
    val sha256: String,
    val signersSha256: List<String>,
    val certificateVerified: Boolean,
)

enum class UpdateArtifactRejection {
    UNREADABLE,
    SIZE_MISMATCH,
    CHECKSUM_MISMATCH,
    APPLICATION_ID_MISMATCH,
    VERSION_MISMATCH,
    VERSION_NOT_NEWER,
    INCOMPATIBLE_ANDROID,
    DEBUGGABLE,
    SIGNATURE_UNVERIFIED,
    MULTIPLE_SIGNERS,
    SIGNATURE_MISMATCH,
}

sealed interface UpdateVerificationResult {
    data object Verified : UpdateVerificationResult

    data class Rejected(
        val reason: UpdateArtifactRejection,
    ) : UpdateVerificationResult
}

fun interface ApkInspector {
    fun inspect(apkPath: String): ApkInspection?
}

class UpdateArtifactVerifier(
    private val inspector: ApkInspector,
) {
    fun verify(
        metadata: UpdateMetadata,
        installed: InstalledApp,
        apkPath: String,
    ): UpdateVerificationResult {
        val apk =
            inspector.inspect(apkPath)
                ?: return UpdateVerificationResult.Rejected(UpdateArtifactRejection.UNREADABLE)
        val rejection =
            apk.integrityProblem(metadata)
                ?: apk.packageProblem(metadata, installed)
                ?: apk.signatureProblem(metadata, installed)
        return rejection?.let(UpdateVerificationResult::Rejected) ?: UpdateVerificationResult.Verified
    }
}

private fun ApkInspection.integrityProblem(metadata: UpdateMetadata): UpdateArtifactRejection? {
    val sizeProblem = if (sizeBytes != metadata.sizeBytes) UpdateArtifactRejection.SIZE_MISMATCH else null
    val checksumMatches = sha256.equals(metadata.sha256, ignoreCase = true)
    val checksumProblem = if (checksumMatches) null else UpdateArtifactRejection.CHECKSUM_MISMATCH
    return sizeProblem ?: checksumProblem
}

private fun ApkInspection.packageProblem(
    metadata: UpdateMetadata,
    installed: InstalledApp,
): UpdateArtifactRejection? =
    when {
        applicationId != metadata.applicationId || metadata.applicationId != installed.applicationId -> {
            UpdateArtifactRejection.APPLICATION_ID_MISMATCH
        }

        versionCode != metadata.versionCode -> {
            UpdateArtifactRejection.VERSION_MISMATCH
        }

        versionCode <= installed.versionCode -> {
            UpdateArtifactRejection.VERSION_NOT_NEWER
        }

        minSdk != metadata.minSdk || metadata.minSdk > installed.sdk -> {
            UpdateArtifactRejection.INCOMPATIBLE_ANDROID
        }

        debuggable -> {
            UpdateArtifactRejection.DEBUGGABLE
        }

        else -> {
            null
        }
    }

private fun ApkInspection.signatureProblem(
    metadata: UpdateMetadata,
    installed: InstalledApp,
): UpdateArtifactRejection? {
    val signers = signersSha256.map(String::uppercase).distinct()
    val matchesInstalled = signers.singleOrNull() == installed.signingCertificateSha256.uppercase()
    val matchesRelease = signers.singleOrNull() == metadata.signingCertificateSha256.uppercase()
    return when {
        !certificateVerified || signersSha256.isEmpty() -> {
            UpdateArtifactRejection.SIGNATURE_UNVERIFIED
        }

        signers.size != 1 -> {
            UpdateArtifactRejection.MULTIPLE_SIGNERS
        }

        matchesInstalled && matchesRelease -> {
            null
        }

        else -> {
            UpdateArtifactRejection.SIGNATURE_MISMATCH
        }
    }
}
