package com.joseslavkis.agro.mobile.core.domain.livestock

import java.time.LocalDate
import java.util.NavigableMap
import java.util.TreeMap

/**
 * Stock at the effective close of one calendar bucket. [closingHead] is `null` when no movement
 * had been recorded by [closingDay]; an explicit `0` means stock was known to be zero.
 */
data class LivestockChartPoint(
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    val closingDay: LocalDate,
    val closingHead: Long?,
    val isOngoing: Boolean,
)

data class LivestockChartModel(
    val granularity: LivestockGranularity,
    val range: LivestockDateRange,
    val points: List<LivestockChartPoint>,
    val maxHead: Long?,
) {
    /** False when every point predates the first recorded movement, so no chart line is meaningful. */
    val hasKnownStock: Boolean
        get() = points.any { it.closingHead != null }
}

/**
 * Builds period-close stock points from daily net deltas. Stock is a state: each point sums all
 * deltas through its closing day, never period deltas or earlier stock snapshots.
 *
 * The earliest day present in [dailyDeltas] is the first known movement date even when that day's
 * net delta is zero, because the repository emits a row for every day with recorded movements.
 * Periods closing before that date keep `closingHead = null`, distinct from a known zero.
 * Deltas after [today] are ignored, and each closing day is
 * `minOf(periodEnd, range.endInclusive, today)`. Overflow throws [ArithmeticException].
 */
fun prepareLivestockChart(
    dailyDeltas: List<DailyLivestockDelta>,
    range: LivestockDateRange,
    granularity: LivestockGranularity,
    today: LocalDate,
): LivestockChartModel {
    val lastObservableDay = minOf(range.endInclusive, today)
    val observableDeltas = dailyDeltas.filter { !it.day.isAfter(lastObservableDay) }.sortedBy { it.day }
    val context =
        ChartContext(
            range = range,
            granularity = granularity,
            today = today,
            firstMovementDay = observableDeltas.firstOrNull()?.day,
            cumulativeByDay = cumulativeBalances(observableDeltas),
        )
    val points = chartPoints(context)
    return LivestockChartModel(
        granularity = granularity,
        range = range,
        points = points,
        maxHead = points.mapNotNull { it.closingHead }.maxOrNull(),
    )
}

private data class ChartContext(
    val range: LivestockDateRange,
    val granularity: LivestockGranularity,
    val today: LocalDate,
    val firstMovementDay: LocalDate?,
    val cumulativeByDay: NavigableMap<LocalDate, Long>,
)

private fun cumulativeBalances(deltas: List<DailyLivestockDelta>): NavigableMap<LocalDate, Long> {
    val balances = TreeMap<LocalDate, Long>()
    var running = 0L
    for (delta in deltas) {
        running = Math.addExact(running, delta.deltaHead)
        balances[delta.day] = running
    }
    return balances
}

private fun chartPoints(context: ChartContext): List<LivestockChartPoint> {
    val points = mutableListOf<LivestockChartPoint>()
    val lastPeriodStart = context.granularity.startOf(context.range.endInclusive)
    var periodStart = context.granularity.startOf(context.range.start)
    while (!periodStart.isAfter(lastPeriodStart)) {
        points.add(chartPoint(periodStart, context))
        periodStart = context.granularity.nextBucketStart(periodStart)
    }
    return points
}

private fun chartPoint(
    periodStart: LocalDate,
    context: ChartContext,
): LivestockChartPoint {
    val periodEnd = context.granularity.bucketEnd(periodStart)
    val closingDay = minOf(periodEnd, context.range.endInclusive, context.today)
    val firstMovementDay = context.firstMovementDay
    val closingHead =
        if (firstMovementDay != null && !closingDay.isBefore(firstMovementDay)) {
            context.cumulativeByDay.floorEntry(closingDay)?.value
        } else {
            null
        }
    val isOngoing = closingDay == context.today && !context.today.isBefore(periodStart)
    return LivestockChartPoint(
        periodStart = periodStart,
        periodEnd = periodEnd,
        closingDay = closingDay,
        closingHead = closingHead,
        isOngoing = isOngoing,
    )
}
