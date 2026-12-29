package com.joseslavkis.agro.mobile.core.domain.updates

import java.time.Duration
import java.time.Instant

data class UpdateCheckRecord(
    val lastAutomaticCheckAt: Instant? = null,
    val rateLimitedUntil: Instant? = null,
    val availableUpdate: UpdateMetadata? = null,
    val automaticRetryAt: Instant? = null,
    val automaticFailureCount: Int = 0,
)

interface UpdateCheckStore {
    fun read(): UpdateCheckRecord

    /** Reports a failed durable write by throwing [java.io.IOException]. */
    fun write(record: UpdateCheckRecord)
}

object UpdateCheckPolicy {
    val automaticInterval: Duration = Duration.ofHours(AUTOMATIC_CHECK_HOURS)
    val defaultRateLimitBackoff: Duration = Duration.ofSeconds(DEFAULT_RATE_LIMIT_SECONDS)
    val initialTransientBackoff: Duration = Duration.ofMinutes(INITIAL_TRANSIENT_BACKOFF_MINUTES)
    val maxTransientBackoff: Duration = Duration.ofHours(MAX_TRANSIENT_BACKOFF_HOURS)

    fun automaticCheckAllowed(
        record: UpdateCheckRecord,
        now: Instant,
    ): Boolean {
        val previous = record.lastAutomaticCheckAt
        val retryAt = record.automaticRetryAt
        return rateLimitedUntil(record, now) == null &&
            (retryAt == null || !now.isBefore(retryAt)) &&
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

    fun transientBackoff(failureCount: Int): Duration {
        val exponent = (failureCount.coerceAtLeast(1) - 1).coerceAtMost(MAX_BACKOFF_DOUBLINGS)
        val candidate = initialTransientBackoff.multipliedBy(1L shl exponent)
        return if (candidate > maxTransientBackoff) maxTransientBackoff else candidate
    }

    fun recordResult(
        record: UpdateCheckRecord,
        result: UpdateCheck,
        now: Instant,
        automatic: Boolean = false,
    ): UpdateCheckRecord {
        val activeLimit = rateLimitedUntil(record, now)
        val rateLimited = result is UpdateCheck.Unavailable && result.reason == ReleaseFailure.RATE_LIMITED
        val nextLimit =
            if (rateLimited) {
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
        val base = record.copy(rateLimitedUntil = nextLimit, availableUpdate = available)
        if (!automatic) return base
        return when {
            rateLimited -> {
                base.copy(automaticRetryAt = null, automaticFailureCount = 0)
            }

            result is UpdateCheck.Unavailable -> {
                val failures = record.automaticFailureCount + 1
                base.copy(
                    automaticFailureCount = failures,
                    automaticRetryAt = now.plus(transientBackoff(failures)),
                )
            }

            else -> {
                base.copy(
                    lastAutomaticCheckAt = now,
                    automaticRetryAt = null,
                    automaticFailureCount = 0,
                )
            }
        }
    }
}

private const val AUTOMATIC_CHECK_HOURS = 2L
private const val DEFAULT_RATE_LIMIT_SECONDS = 60L
private const val INITIAL_TRANSIENT_BACKOFF_MINUTES = 5L
private const val MAX_TRANSIENT_BACKOFF_HOURS = 6L
private const val MAX_BACKOFF_DOUBLINGS = 10
