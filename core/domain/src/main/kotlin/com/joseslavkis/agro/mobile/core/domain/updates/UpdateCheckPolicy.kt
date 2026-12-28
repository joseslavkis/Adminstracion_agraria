package com.joseslavkis.agro.mobile.core.domain.updates

import java.time.Duration
import java.time.Instant

data class UpdateCheckRecord(
    val lastAutomaticCheckAt: Instant? = null,
    val rateLimitedUntil: Instant? = null,
    val availableUpdate: UpdateMetadata? = null,
)

interface UpdateCheckStore {
    fun read(): UpdateCheckRecord

    fun write(record: UpdateCheckRecord)
}

object UpdateCheckPolicy {
    val automaticInterval: Duration = Duration.ofHours(AUTOMATIC_CHECK_HOURS)
    val defaultRateLimitBackoff: Duration = Duration.ofSeconds(DEFAULT_RATE_LIMIT_SECONDS)

    fun automaticCheckAllowed(
        record: UpdateCheckRecord,
        now: Instant,
    ): Boolean {
        val previous = record.lastAutomaticCheckAt
        return rateLimitedUntil(record, now) == null &&
            (previous == null || !now.isBefore(previous.plus(automaticInterval)))
    }

    fun manualCheckAllowed(
        record: UpdateCheckRecord,
        now: Instant,
    ): Boolean = rateLimitedUntil(record, now) == null

    fun rateLimitedUntil(
        record: UpdateCheckRecord,
        now: Instant,
    ): Instant? = record.rateLimitedUntil?.takeIf { it.isAfter(now) }

    fun recordAutomaticAttempt(
        record: UpdateCheckRecord,
        now: Instant,
    ): UpdateCheckRecord = record.copy(lastAutomaticCheckAt = now)

    fun recordResult(
        record: UpdateCheckRecord,
        result: UpdateCheck,
        now: Instant,
    ): UpdateCheckRecord {
        val activeLimit = rateLimitedUntil(record, now)
        val nextLimit =
            if (result is UpdateCheck.Unavailable && result.reason == ReleaseFailure.RATE_LIMITED) {
                result.retryAt?.takeIf { it.isAfter(now) } ?: now.plus(defaultRateLimitBackoff)
            } else {
                activeLimit
            }
        val available =
            when (result) {
                is UpdateCheck.Available -> result.metadata
                is UpdateCheck.Unavailable -> record.availableUpdate
                UpdateCheck.UpToDate, UpdateCheck.InvalidRelease, is UpdateCheck.Incompatible -> null
            }
        return record.copy(rateLimitedUntil = nextLimit, availableUpdate = available)
    }
}

private const val AUTOMATIC_CHECK_HOURS = 24L
private const val DEFAULT_RATE_LIMIT_SECONDS = 60L
