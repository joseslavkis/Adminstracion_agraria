package com.joseslavkis.agro.mobile.core.domain.updates

import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class UpdateServiceTest {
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
            sizeBytes = 1024,
            sha256 = "b".repeat(64),
            publishedAt = "2026-12-26T12:00:00Z",
            releaseNotes = "Mejoras de estabilidad",
            signingCertificateSha256 = fingerprint,
            sourceCommit = "a".repeat(40),
        )
    private val stable = PublishedRelease("v1.1.0", prerelease = false, metadata)

    @Test
    fun noPublishedReleaseMeansNoUpdate() {
        assertEquals(UpdateCheck.UpToDate, check())
    }

    @Test
    fun selectsNewestCompatibleVersionCode() {
        val update =
            check(
                stable.copy(metadata = metadata.copy(versionCode = 5, minSdk = 35)),
                stable,
                stable.copy(metadata = metadata.copy(versionCode = 4)),
            )

        assertEquals(4L, assertIs<UpdateCheck.Available>(update).metadata.versionCode)
    }

    @Test
    fun doesNotOfferEqualOrOlderVersions() {
        for (code in listOf(1L, installed.versionCode)) {
            assertEquals(UpdateCheck.UpToDate, check(stable.copy(metadata = metadata.copy(versionCode = code))))
        }
    }

    @Test
    fun stableChannelIgnoresDraftsAndPrereleases() {
        val previewMetadata = metadata.copy(versionName = "1.1.0-rc.1")
        val preview = stable.copy(prerelease = true, metadata = previewMetadata)

        assertEquals(UpdateCheck.UpToDate, check(preview, stable.copy(draft = true)))
        assertEquals(
            UpdateCheck.Available(previewMetadata),
            check(preview, channel = UpdateChannel.PRERELEASE),
        )
    }

    @Test
    fun rejectsInvalidMetadataAndUntrustedArtifactIdentity() {
        val invalid =
            listOf(
                stable.copy(metadata = metadata.copy(schemaVersion = 2)),
                stable.copy(metadata = metadata.copy(versionName = "1.1.0-01")),
                stable.copy(metadata = metadata.copy(versionName = "1.1.0-rc.1")),
                stable.copy(tag = "v7.8.9"),
                stable.copy(metadata = metadata.copy(versionCode = 0)),
                stable.copy(metadata = metadata.copy(applicationId = "${installed.applicationId}.debug")),
                stable.copy(metadata = metadata.copy(minSdk = 0)),
                stable.copy(metadata = metadata.copy(downloadUrl = "http://github.com/app/release.apk")),
                stable.copy(metadata = metadata.copy(downloadUrl = "https://github.com@mirror.example/app.apk")),
                stable.copy(metadata = metadata.copy(downloadUrl = metadata.downloadUrl.replace("v1.1.0", "v1x1x0"))),
                stable.copy(metadata = null),
                stable.copy(metadata = metadata.copy(sizeBytes = 0)),
                stable.copy(metadata = metadata.copy(sha256 = "not-a-hash")),
                stable.copy(metadata = metadata.copy(publishedAt = "yesterday")),
                stable.copy(metadata = metadata.copy(releaseNotes = " ")),
                stable.copy(metadata = metadata.copy(signingCertificateSha256 = "f".repeat(64))),
                stable.copy(metadata = metadata.copy(sourceCommit = "unbound")),
            )

        for (release in invalid) {
            assertEquals(UpdateCheck.InvalidRelease, check(release), release.toString())
        }
    }

    @Test
    fun reportsUnsupportedAndroidForANewerValidRelease() {
        assertEquals(UpdateCheck.Incompatible(35), check(stable.copy(metadata = metadata.copy(minSdk = 35))))
    }

    @Test
    fun reportsOfflineWithoutOfferingAnArtifact() {
        val service = UpdateService { ReleaseFeed.Failed(ReleaseFailure.OFFLINE) }

        assertEquals(
            UpdateCheck.Unavailable(ReleaseFailure.OFFLINE),
            execute { service.check(installed, UpdateChannel.STABLE) },
        )
    }

    @Test
    fun persistedMetadataIsValidatedThroughTheExistingReleasePolicy() {
        assertEquals(metadata, metadata.validFor(installed))
        assertEquals(metadata, metadata.validFor(installed.copy(versionCode = 2)))
        assertEquals(null, metadata.validFor(installed.copy(versionCode = 3)))
        assertEquals(null, metadata.copy(versionCode = 2).validFor(installed))
        assertEquals(null, metadata.copy(applicationId = "${installed.applicationId}.debug").validFor(installed))
        assertEquals(null, metadata.copy(minSdk = 35).validFor(installed))
        assertEquals(
            null,
            metadata.copy(downloadUrl = metadata.downloadUrl.replace("v1.1.0", "v1.2.0")).validFor(installed),
        )
        assertEquals(null, metadata.copy(releaseNotes = " ").validFor(installed))
        assertEquals(null, metadata.copy(signingCertificateSha256 = "f".repeat(64)).validFor(installed))
        assertEquals(null, metadata.copy(versionName = "1.1.0-rc.1").validFor(installed))
    }

    private fun check(
        vararg releases: PublishedRelease,
        channel: UpdateChannel = UpdateChannel.STABLE,
    ): UpdateCheck {
        val provider =
            ReleaseSource { requestedChannel ->
                assertEquals(channel, requestedChannel)
                ReleaseFeed.Published(releases.toList())
            }
        return execute { UpdateService(provider).check(installed, channel) }
    }

    private fun <T> execute(block: suspend () -> T): T {
        var outcome: Result<T>? = null
        block.startCoroutine(
            object : Continuation<T> {
                override val context = EmptyCoroutineContext

                override fun resumeWith(result: Result<T>) {
                    outcome = result
                }
            },
        )
        return checkNotNull(outcome).getOrThrow()
    }
}
