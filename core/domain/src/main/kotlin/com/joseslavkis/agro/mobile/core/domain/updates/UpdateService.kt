package com.joseslavkis.agro.mobile.core.domain.updates

import java.time.Instant
import java.time.format.DateTimeParseException

data class InstalledApp(
    val applicationId: String,
    val versionCode: Long,
    val sdk: Int,
    val signingCertificateSha256: String,
)

data class UpdateMetadata(
    val schemaVersion: Int,
    val versionName: String,
    val versionCode: Long,
    val applicationId: String,
    val minSdk: Int,
    val downloadUrl: String,
    val sizeBytes: Long,
    val sha256: String,
    val publishedAt: String,
    val releaseNotes: String,
    val signingCertificateSha256: String,
    val sourceCommit: String,
)

data class PublishedRelease(
    val tag: String,
    val prerelease: Boolean,
    val metadata: UpdateMetadata?,
    val draft: Boolean = false,
)

enum class UpdateChannel {
    STABLE,
    PRERELEASE,
    ;

    fun accepts(
        draft: Boolean,
        prerelease: Boolean,
    ): Boolean = !draft && (this == PRERELEASE || !prerelease)
}

enum class ReleaseFailure {
    OFFLINE,
    TIMEOUT,
    RATE_LIMITED,
    UNAVAILABLE,
    INVALID_RESPONSE,
}

sealed interface ReleaseFeed {
    data class Published(
        val releases: List<PublishedRelease>,
    ) : ReleaseFeed

    data class Failed(
        val reason: ReleaseFailure,
        val retryAt: Instant? = null,
    ) : ReleaseFeed
}

fun interface ReleaseSource {
    suspend fun published(channel: UpdateChannel): ReleaseFeed
}

sealed interface UpdateCheck {
    data object UpToDate : UpdateCheck

    data object InvalidRelease : UpdateCheck

    data class Available(
        val metadata: UpdateMetadata,
    ) : UpdateCheck

    data class Incompatible(
        val minSdk: Int,
    ) : UpdateCheck

    data class Unavailable(
        val reason: ReleaseFailure,
        val retryAt: Instant? = null,
    ) : UpdateCheck
}

class UpdateService(
    private val source: ReleaseSource,
) {
    suspend fun check(
        installed: InstalledApp,
        channel: UpdateChannel,
    ): UpdateCheck =
        when (val feed = source.published(channel)) {
            is ReleaseFeed.Failed -> UpdateCheck.Unavailable(feed.reason, feed.retryAt)
            is ReleaseFeed.Published -> select(feed.releases, installed, channel)
        }

    private fun select(
        releases: List<PublishedRelease>,
        installed: InstalledApp,
        channel: UpdateChannel,
    ): UpdateCheck {
        val visible = releases.filter { channel.accepts(it.draft, it.prerelease) }
        val valid = visible.mapNotNull { it.validatedFor(installed) }
        val newer = valid.filter { it.versionCode > installed.versionCode }
        val best = newer.filter { it.minSdk <= installed.sdk }.maxByOrNull { it.versionCode }
        val incompatible = newer.minOfOrNull { it.minSdk }
        return when {
            best != null -> UpdateCheck.Available(best)
            incompatible != null -> UpdateCheck.Incompatible(incompatible)
            valid.size != visible.size -> UpdateCheck.InvalidRelease
            else -> UpdateCheck.UpToDate
        }
    }
}

fun UpdateMetadata.validFor(installed: InstalledApp): UpdateMetadata? =
    PublishedRelease("v$versionName", prerelease = false, metadata = this)
        .validatedFor(installed)
        ?.takeIf { it.versionCode > installed.versionCode && it.minSdk <= installed.sdk }

private const val VERSION_NUMBER = "(?:0|[1-9][0-9]*)"
private const val MAX_VERSION_CODE = 2_100_000_000L
private val prereleaseId = "(?:$VERSION_NUMBER|[0-9]*[A-Za-z-][A-Za-z0-9-]*)"
private val semver =
    Regex(
        """($VERSION_NUMBER\.$VERSION_NUMBER\.$VERSION_NUMBER)""" +
            """(-($prereleaseId(?:\.$prereleaseId)*))?(?:\+[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*)?""",
    )
private val sha256Digest = Regex("[a-fA-F0-9]{64}")
private val commitId = Regex("[a-f0-9]{40}")

private fun PublishedRelease.validatedFor(installed: InstalledApp): UpdateMetadata? {
    val candidate = metadata ?: return null
    return semver.matchEntire(candidate.versionName)?.let { version ->
        candidate.takeIf { matchesTag(version, it.downloadUrl) && it.matchesInstalledApp(installed) }
    }
}

private fun PublishedRelease.matchesTag(
    version: MatchResult,
    url: String,
): Boolean {
    val validTag = "v${version.groupValues[1]}"
    val safeTag = Regex.escape(validTag)
    val download = Regex("""https://github\.com/[\w.-]+/[\w.-]+/releases/download/$safeTag/agro-$safeTag\.apk""")
    return tag == validTag && prerelease == version.groupValues[2].isNotEmpty() && download.matches(url)
}

private fun UpdateMetadata.matchesInstalledApp(installed: InstalledApp): Boolean =
    schemaVersion == 1 &&
        versionCode in 1..MAX_VERSION_CODE &&
        applicationId == installed.applicationId &&
        minSdk > 0 &&
        sizeBytes > 0 &&
        sha256Digest.matches(sha256) &&
        sha256Digest.matches(signingCertificateSha256) &&
        signingCertificateSha256.equals(installed.signingCertificateSha256, ignoreCase = true) &&
        commitId.matches(sourceCommit) &&
        releaseNotes.isNotBlank() &&
        isInstant(publishedAt)

private fun isInstant(value: String): Boolean =
    try {
        Instant.parse(value)
        true
    } catch (_: DateTimeParseException) {
        false
    }
