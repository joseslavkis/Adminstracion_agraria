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
    fun automaticCheckAllowedHonorsTransientRetryAt() {
        val retryAt = now.plusSeconds(300)
        val record = UpdateCheckRecord(lastAutomaticCheckAt = now.minus(Duration.ofDays(2)), automaticRetryAt = retryAt)
        assertFalse(UpdateCheckPolicy.automaticCheckAllowed(record, retryAt.minusSeconds(1)))
        assertTrue(UpdateCheckPolicy.automaticCheckAllowed(record, retryAt))
    }

    @Test
    fun manualCheckRemainsAllowedDespiteARecentAutomaticCheckOrTransientRetry() {
        val record =
            UpdateCheckRecord(
                lastAutomaticCheckAt = now.minusSeconds(60),
                automaticRetryAt = now.plusSeconds(300),
            )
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
    fun successfulAutomaticCheckStartsCooldownAndClearsTransientFailures() {
        val previous =
            UpdateCheckRecord(
                lastAutomaticCheckAt = now.minus(Duration.ofDays(2)),
                automaticRetryAt = now.minusSeconds(30),
                automaticFailureCount = 3,
            )
        val successful =
            listOf(
                UpdateCheck.UpToDate,
                UpdateCheck.Available(metadata()),
                UpdateCheck.Incompatible(35),
                UpdateCheck.InvalidRelease,
            )

        successful.forEach { result ->
            val updated = UpdateCheckPolicy.recordResult(previous, result, now, automatic = true)
            assertEquals(now, updated.lastAutomaticCheckAt)
            assertNull(updated.automaticRetryAt)
            assertEquals(0, updated.automaticFailureCount)
        }
    }

    @Test
    fun transientAutomaticFailureSchedulesBackoffWithoutConsumingDailyCooldown() {
        val previousSuccess = now.minus(Duration.ofDays(3))
        val transientFailures =
            listOf(
                ReleaseFailure.OFFLINE,
                ReleaseFailure.TIMEOUT,
                ReleaseFailure.UNAVAILABLE,
                ReleaseFailure.INVALID_RESPONSE,
            )

        transientFailures.forEach { failure ->
            val record = UpdateCheckRecord(lastAutomaticCheckAt = previousSuccess)
            val updated =
                UpdateCheckPolicy.recordResult(
                    record,
                    UpdateCheck.Unavailable(failure),
                    now,
                    automatic = true,
                )

            assertEquals(previousSuccess, updated.lastAutomaticCheckAt)
            assertEquals(1, updated.automaticFailureCount)
            val retryAt = requireNotNull(updated.automaticRetryAt)
            assertEquals(now.plus(UpdateCheckPolicy.initialTransientBackoff), retryAt)
            assertFalse(UpdateCheckPolicy.automaticCheckAllowed(updated, retryAt.minusSeconds(1)))
            assertTrue(UpdateCheckPolicy.automaticCheckAllowed(updated, retryAt))
            assertTrue(UpdateCheckPolicy.manualCheckAllowed(updated, now))
        }
    }

    @Test
    fun repeatedTransientFailuresBackOffExponentiallyAndCapAtMaximum() {
        assertEquals(Duration.ofMinutes(5), UpdateCheckPolicy.transientBackoff(1))
        assertEquals(Duration.ofMinutes(10), UpdateCheckPolicy.transientBackoff(2))
        assertEquals(Duration.ofMinutes(20), UpdateCheckPolicy.transientBackoff(3))
        assertEquals(UpdateCheckPolicy.maxTransientBackoff, UpdateCheckPolicy.transientBackoff(20))

        val first =
            UpdateCheckPolicy.recordResult(
                UpdateCheckRecord(),
                UpdateCheck.Unavailable(ReleaseFailure.OFFLINE),
                now,
                automatic = true,
            )
        val firstRetryAt = requireNotNull(first.automaticRetryAt)
        val second =
            UpdateCheckPolicy.recordResult(
                first,
                UpdateCheck.Unavailable(ReleaseFailure.OFFLINE),
                firstRetryAt,
                automatic = true,
            )
        assertEquals(2, second.automaticFailureCount)
        assertEquals(firstRetryAt.plus(Duration.ofMinutes(10)), second.automaticRetryAt)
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
    fun rateLimitedAutomaticFailureDoesNotConsumeDailySlotOrScheduleTransientRetry() {
        val previousSuccess = now.minus(Duration.ofHours(30))
        val retryAt = now.plusSeconds(120)
        val updated =
            UpdateCheckPolicy.recordResult(
                UpdateCheckRecord(lastAutomaticCheckAt = previousSuccess, automaticFailureCount = 2),
                UpdateCheck.Unavailable(ReleaseFailure.RATE_LIMITED, retryAt),
                now,
                automatic = true,
            )
        assertEquals(previousSuccess, updated.lastAutomaticCheckAt)
        assertEquals(retryAt, updated.rateLimitedUntil)
        assertNull(updated.automaticRetryAt)
        assertEquals(0, updated.automaticFailureCount)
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
            available.copy(automaticFailureCount = 1, automaticRetryAt = now.plus(Duration.ofMinutes(5))),
            UpdateCheckPolicy.recordResult(
                available,
                UpdateCheck.Unavailable(ReleaseFailure.OFFLINE),
                now,
                automatic = true,
            ),
        )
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

    @Test
    fun manualResultsDoNotConsumeAutomaticDailySlotOrScheduleAutomaticRetry() {
        val previousSuccess = now.minus(Duration.ofDays(2))
        val record =
            UpdateCheckRecord(
                lastAutomaticCheckAt = previousSuccess,
                automaticRetryAt = now.minusSeconds(10),
                automaticFailureCount = 2,
            )
        val updated =
            UpdateCheckPolicy.recordResult(
                record,
                UpdateCheck.Unavailable(ReleaseFailure.OFFLINE),
                now,
                automatic = false,
            )
        assertEquals(record, updated)

        val manualSuccess =
            UpdateCheckPolicy.recordResult(record, UpdateCheck.UpToDate, now, automatic = false)
        assertEquals(previousSuccess, manualSuccess.lastAutomaticCheckAt)
        assertEquals(2, manualSuccess.automaticFailureCount)
        assertEquals(record.automaticRetryAt, manualSuccess.automaticRetryAt)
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
