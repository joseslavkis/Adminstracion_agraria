package com.joseslavkis.agro.mobile.core.domain.livestock

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

private const val RANGE_ORDER_ERROR = "Livestock range end cannot be before start"
private const val WEEK_END_OFFSET_DAYS = 6L
private const val WEEKLY_SUGGESTION_MAX_DAYS = 62L

enum class LivestockGranularity {
    WEEK,
    MONTH,
    ;

    /** First calendar day of the bucket that contains [day]. */
    fun startOf(day: LocalDate): LocalDate =
        when (this) {
            WEEK -> day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            MONTH -> day.withDayOfMonth(1)
        }

    companion object {
        /** General chart default; short ranges may switch to [WEEK] via [suggestedLivestockGranularity]. */
        val DEFAULT: LivestockGranularity = MONTH
    }
}

/** Inclusive calendar-day range for livestock chart points. */
data class LivestockDateRange(
    val start: LocalDate,
    val endInclusive: LocalDate,
) {
    init {
        require(!endInclusive.isBefore(start)) { RANGE_ORDER_ERROR }
    }

    operator fun contains(day: LocalDate): Boolean = day >= start && day <= endInclusive
}

/**
 * Weekly buckets stay readable up to 62 inclusive days (~two months); longer ranges use calendar months.
 * Daily granularity is intentionally omitted because livestock stock is a state, not an accumulable magnitude.
 */
fun suggestedLivestockGranularity(
    start: LocalDate,
    endInclusive: LocalDate,
): LivestockGranularity {
    require(!endInclusive.isBefore(start)) { RANGE_ORDER_ERROR }
    val days = ChronoUnit.DAYS.between(start, endInclusive) + 1L
    return if (days <= WEEKLY_SUGGESTION_MAX_DAYS) {
        LivestockGranularity.WEEK
    } else {
        LivestockGranularity.MONTH
    }
}

internal fun LivestockGranularity.bucketEnd(periodStart: LocalDate): LocalDate =
    when (this) {
        LivestockGranularity.WEEK -> periodStart.plusDays(WEEK_END_OFFSET_DAYS)
        LivestockGranularity.MONTH -> periodStart.with(TemporalAdjusters.lastDayOfMonth())
    }

internal fun LivestockGranularity.nextBucketStart(periodStart: LocalDate): LocalDate =
    when (this) {
        LivestockGranularity.WEEK -> periodStart.plusWeeks(1)
        LivestockGranularity.MONTH -> periodStart.plusMonths(1)
    }
