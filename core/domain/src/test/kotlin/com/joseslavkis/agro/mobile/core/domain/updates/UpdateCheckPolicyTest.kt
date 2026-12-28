package com.joseslavkis.agro.mobile.core.domain.updates

import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdateCheckPolicyTest {
    private val now = Instant.parse("2026-12-28T12:00:00Z")

    @Test
    fun automaticCheckIsAllowedOnlyOncePerTwentyFourHours() {
        assertTrue(UpdateCheckPolicy.automaticCheckAllowed(UpdateCheckRecord(), now))

        val recent = UpdateCheckRecord(lastAutomaticCheckAt = now.minus(Duration.ofHours(23)))
        assertFalse(UpdateCheckPolicy.automaticCheckAllowed(recent, now))

        val justBefore = UpdateCheckRecord(lastAutomaticCheckAt = now.minus(Duration.ofHours(24)).plusSeconds(1))
        assertFalse(UpdateCheckPolicy.automaticCheckAllowed(justBefore, now))

        val due = UpdateCheckRecord(lastAutomaticCheckAt = now.minus(Duration.ofHours(24)))
        assertTrue(UpdateCheckPolicy.automaticCheckAllowed(due, now))
    }

    @Test
    fun manualCheckRemainsAllowedDespiteARecentAutomaticCheck() {
        val record = UpdateCheckRecord(lastAutomaticCheckAt = now.minusSeconds(60))
        assertFalse(UpdateCheckPolicy.automaticCheckAllowed(record, now))
        assertTrue(UpdateCheckPolicy.manualCheckAllowed(record, now))
    }

    @Test
    fun activeRateLimitBlocksAutomaticAndManualChecksUntilRetryTime() {
        val retryAt = now.plusSeconds(120)
        val record =
            UpdateCheckRecord(lastAutomaticCheckAt = now.minus(Duration.ofDays(3)), rateLimitedUntil = retryAt)

        assertEquals(retryAt, UpdateCheckPolicy.rateLimitedUntil(record, now))
        assertFalse(UpdateCheckPolicy.automaticCheckAllowed(record, now))
        assertFalse(UpdateCheckPolicy.manualCheckAllowed(record, now))
        assertFalse(UpdateCheckPolicy.manualCheckAllowed(record, retryAt.minusSeconds(1)))

        assertTrue(UpdateCheckPolicy.manualCheckAllowed(record, retryAt))
        assertTrue(UpdateCheckPolicy.automaticCheckAllowed(record, retryAt))
        assertNull(UpdateCheckPolicy.rateLimitedUntil(record, retryAt))
    }

    @Test
    fun automaticAttemptRecordsItsTimeWithoutChangingAnExistingLimit() {
        val limit = now.plusSeconds(30)
        val record = UpdateCheckRecord(lastAutomaticCheckAt = now.minus(Duration.ofDays(2)), rateLimitedUntil = limit)
        assertEquals(
            UpdateCheckRecord(lastAutomaticCheckAt = now, rateLimitedUntil = limit),
            UpdateCheckPolicy.recordAutomaticAttempt(record, now),
        )
    }

    @Test
    fun rateLimitedResultPersistsRetryTimeAndUsesDefaultBackoffWithoutOne() {
        val record = UpdateCheckRecord(lastAutomaticCheckAt = now.minus(Duration.ofDays(2)))
        val retryAt = now.plusSeconds(90)
        assertEquals(
            UpdateCheckRecord(lastAutomaticCheckAt = record.lastAutomaticCheckAt, rateLimitedUntil = retryAt),
            UpdateCheckPolicy.recordResult(
                record,
                UpdateCheck.Unavailable(ReleaseFailure.RATE_LIMITED, retryAt),
                now,
            ),
        )
        assertEquals(
            UpdateCheckRecord(
                lastAutomaticCheckAt = record.lastAutomaticCheckAt,
                rateLimitedUntil = now.plus(UpdateCheckPolicy.defaultRateLimitBackoff),
            ),
            UpdateCheckPolicy.recordResult(
                record,
                UpdateCheck.Unavailable(ReleaseFailure.RATE_LIMITED, null),
                now,
            ),
        )
        assertEquals(
            UpdateCheckRecord(
                lastAutomaticCheckAt = record.lastAutomaticCheckAt,
                rateLimitedUntil = now.plus(UpdateCheckPolicy.defaultRateLimitBackoff),
            ),
            UpdateCheckPolicy.recordResult(
                record,
                UpdateCheck.Unavailable(ReleaseFailure.RATE_LIMITED, now.minusSeconds(1)),
                now,
            ),
        )
    }

    @Test
    fun otherResultsClearAnExpiredLimitAndKeepAnActiveOne() {
        val expired = UpdateCheckRecord(rateLimitedUntil = now.minusSeconds(1))
        val active = UpdateCheckRecord(rateLimitedUntil = now.plusSeconds(30))
        val offline = UpdateCheck.Unavailable(ReleaseFailure.OFFLINE)

        assertEquals(
            UpdateCheckRecord(rateLimitedUntil = null),
            UpdateCheckPolicy.recordResult(expired, UpdateCheck.UpToDate, now),
        )
        assertEquals(
            UpdateCheckRecord(rateLimitedUntil = active.rateLimitedUntil),
            UpdateCheckPolicy.recordResult(active, offline, now),
        )
    }

    @Test
    fun availableResultPersistsOfferWhileTemporaryFailuresKeepItAndOtherResultsClearIt() {
        val metadata = metadata()
        val empty = UpdateCheckRecord()
        val available =
            UpdateCheckPolicy.recordResult(empty, UpdateCheck.Available(metadata), now)
        assertEquals(UpdateCheckRecord(availableUpdate = metadata), available)

        assertEquals(
            available,
            UpdateCheckPolicy.recordResult(available, UpdateCheck.Unavailable(ReleaseFailure.OFFLINE), now),
        )
        for (result in listOf(UpdateCheck.UpToDate, UpdateCheck.InvalidRelease, UpdateCheck.Incompatible(35))) {
            assertEquals(
                UpdateCheckRecord(),
                UpdateCheckPolicy.recordResult(available, result, now),
            )
        }
    }

    private fun metadata(): UpdateMetadata =
        UpdateMetadata(
            schemaVersion = 1,
            versionName = "1.1.0",
            versionCode = 3,
            applicationId = "com.joseslavkis.agro.mobile",
            minSdk = 34,
            downloadUrl = "https://github.com/example/agro/releases/download/v1.1.0/agro-v1.1.0.apk",
            sizeBytes = 1024,
            sha256 = "b".repeat(64),
            publishedAt = "2026-12-28T12:00:00Z",
            releaseNotes = "Mejoras de estabilidad",
            signingCertificateSha256 = "a".repeat(64),
            sourceCommit = "c".repeat(40),
        )
}
