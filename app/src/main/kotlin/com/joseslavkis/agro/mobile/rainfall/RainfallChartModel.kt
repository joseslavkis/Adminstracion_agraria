package com.joseslavkis.agro.mobile.rainfall

import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.rainfall.FieldRainfallSummary
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallBucket
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallGranularity
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRange
import java.math.BigInteger
import java.time.LocalDate
import java.time.temporal.ChronoUnit

internal const val MAX_TEMPORAL_SERIES = 4

@Suppress("MagicNumber") // Human-readable decimal tick steps are multiples of 1, 2, 5 or 10.
private val tickStepMultipliers = listOf(1, 2, 5, 10)

internal data class RainfallChartModel(
    val range: RainfallRange,
    val granularity: RainfallGranularity,
    val periodCount: Long,
    val series: List<RainfallChartSeries>,
    val maxTenths: BigInteger,
) {
    fun startOfPeriod(index: Long): LocalDate = granularity.unit().addTo(granularity.startOf(range.start), index)

    fun periodOf(day: LocalDate): Long {
        val first = granularity.startOf(range.start)
        return granularity.unit().between(first, granularity.startOf(day))
    }
}

internal data class RainfallChartSeries(
    val fieldId: FieldId,
    val entries: Map<Long, RainfallChartEntry>,
)

internal data class RainfallChartEntry(
    val tenths: BigInteger,
    val fraction: Float,
)

internal fun prepareRainfallChart(
    range: RainfallRange,
    granularity: RainfallGranularity,
    summaries: List<FieldRainfallSummary>,
    accumulated: Boolean,
    checkCancelled: () -> Unit = {},
): RainfallChartModel {
    val unit = granularity.unit()
    val first = granularity.startOf(range.start)
    val last = granularity.startOf(range.endInclusive)
    val peak =
        summaries
            .asSequence()
            .flatMap { it.buckets.asSequence() }
            .maxOfOrNull {
                checkCancelled()
                it.value(accumulated)
            }
            ?: BigInteger.ZERO
    val divisor = peak.toDouble().coerceAtLeast(1.0)
    val series =
        summaries.map { summary ->
            val entries =
                summary.buckets.associate { bucket ->
                    checkCancelled()
                    val index = unit.between(first, bucket.start)
                    val amount = bucket.value(accumulated)
                    index to RainfallChartEntry(amount, (amount.toDouble() / divisor).toFloat())
                }
            RainfallChartSeries(summary.fieldId, entries)
        }
    return RainfallChartModel(range, granularity, unit.between(first, last) + 1, series, peak)
}

private fun RainfallBucket.value(accumulated: Boolean): BigInteger = if (accumulated) cumulativeTenths else tenths

internal fun rainfallAxisTicks(peak: BigInteger): List<BigInteger> {
    if (peak.signum() <= 0) return listOf(BigInteger.ZERO)
    val estimate = (peak + BigInteger.TWO) / 3.toBigInteger()
    val magnitude = BigInteger.TEN.pow(estimate.toString().length - 1)
    val step = tickStepMultipliers.map { magnitude * it.toBigInteger() }.first { it >= estimate }
    return (0..(peak / step).toInt()).map { step * it.toBigInteger() }
}

private fun RainfallGranularity.unit(): ChronoUnit =
    when (this) {
        RainfallGranularity.DAY -> ChronoUnit.DAYS
        RainfallGranularity.WEEK -> ChronoUnit.WEEKS
        RainfallGranularity.MONTH -> ChronoUnit.MONTHS
        RainfallGranularity.YEAR -> ChronoUnit.YEARS
    }
