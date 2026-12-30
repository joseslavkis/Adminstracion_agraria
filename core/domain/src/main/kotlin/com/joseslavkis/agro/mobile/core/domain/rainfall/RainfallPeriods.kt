package com.joseslavkis.agro.mobile.core.domain.rainfall

import java.time.LocalDate
import java.time.temporal.ChronoUnit

private const val LAST_WEEK_OFFSET = 6L
private const val LAST_30_DAYS_OFFSET = 29L
private const val LAST_12_MONTHS_OFFSET = 11L

enum class RainfallPeriod {
    LAST_7_DAYS,
    LAST_30_DAYS,
    THIS_MONTH,
    LAST_12_MONTHS,
    THIS_YEAR,
    ;

    /** Relative to the device's current civil day, provided by the caller. */
    fun rangeEnding(today: LocalDate): RainfallRange {
        val start =
            when (this) {
                LAST_7_DAYS -> today.minusDays(LAST_WEEK_OFFSET)
                LAST_30_DAYS -> today.minusDays(LAST_30_DAYS_OFFSET)
                THIS_MONTH -> today.withDayOfMonth(1)
                LAST_12_MONTHS -> today.withDayOfMonth(1).minusMonths(LAST_12_MONTHS_OFFSET)
                THIS_YEAR -> today.withDayOfYear(1)
            }
        return RainfallRange(start, today)
    }
}

private const val DAILY_CUTOFF_DAYS = 35L
private const val WEEKLY_CUTOFF_DAYS = 112L
private const val MONTHLY_CUTOFF_DAYS = 1096L

fun RainfallRange.suggestedGranularity(): RainfallGranularity {
    val days = ChronoUnit.DAYS.between(start, endInclusive) + 1
    return when {
        days <= DAILY_CUTOFF_DAYS -> RainfallGranularity.DAY
        days <= WEEKLY_CUTOFF_DAYS -> RainfallGranularity.WEEK
        days <= MONTHLY_CUTOFF_DAYS -> RainfallGranularity.MONTH
        else -> RainfallGranularity.YEAR
    }
}
