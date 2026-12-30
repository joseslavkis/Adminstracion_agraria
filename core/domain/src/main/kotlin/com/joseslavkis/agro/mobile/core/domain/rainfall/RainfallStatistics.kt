package com.joseslavkis.agro.mobile.core.domain.rainfall

import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import java.math.BigInteger
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

data class RainfallRange(
    val start: LocalDate,
    val endInclusive: LocalDate,
) {
    init {
        require(!endInclusive.isBefore(start))
    }

    operator fun contains(day: LocalDate): Boolean = day >= start && day <= endInclusive
}

enum class RainfallGranularity {
    DAY,
    WEEK,
    MONTH,
    YEAR,
    ;

    fun startOf(day: LocalDate): LocalDate =
        when (this) {
            DAY -> day
            WEEK -> day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            MONTH -> day.withDayOfMonth(1)
            YEAR -> day.withDayOfYear(1)
        }
}

data class RainfallDayTotal(
    val start: LocalDate,
    val tenths: BigInteger,
)

data class RainfallBucket(
    val start: LocalDate,
    val tenths: BigInteger,
    val cumulativeTenths: BigInteger,
)

data class FieldRainfallSummary(
    val fieldId: FieldId,
    val totalTenths: BigInteger?,
    val lastRecordedOn: LocalDate?,
    val rainyDays: Int,
    val wettestDay: RainfallDayTotal?,
    val buckets: List<RainfallBucket>,
)

/** No bucket is emitted for a field and interval without measurements. */
fun summarizeRainfall(
    fieldIds: Collection<FieldId>,
    range: RainfallRange,
    readings: Iterable<RainfallReading>,
    granularity: RainfallGranularity,
    checkCancelled: () -> Unit = {},
): List<FieldRainfallSummary> {
    val byField = fieldIds.associateWith { sortedMapOf<LocalDate, BigInteger>() }
    for (reading in readings) {
        checkCancelled()
        if (reading.on !in range) continue
        byField[reading.fieldId]?.merge(reading.on, reading.amount.tenths.toBigInteger(), BigInteger::add)
    }
    return byField.map { (fieldId, daily) -> summarizeField(fieldId, daily, granularity, checkCancelled) }
}

private fun summarizeField(
    fieldId: FieldId,
    daily: Map<LocalDate, BigInteger>,
    granularity: RainfallGranularity,
    checkCancelled: () -> Unit,
): FieldRainfallSummary {
    val totals = sortedMapOf<LocalDate, BigInteger>()
    daily.forEach { (day, amount) ->
        checkCancelled()
        totals.merge(granularity.startOf(day), amount, BigInteger::add)
    }
    var cumulative = BigInteger.ZERO
    val buckets =
        totals.map { (start, amount) ->
            checkCancelled()
            cumulative += amount
            RainfallBucket(start, amount, cumulative)
        }
    return FieldRainfallSummary(
        fieldId = fieldId,
        totalTenths = buckets.lastOrNull()?.cumulativeTenths,
        lastRecordedOn = daily.keys.lastOrNull(),
        rainyDays = daily.values.count { it.signum() > 0 },
        wettestDay = daily.maxByOrNull { it.value }?.let { RainfallDayTotal(it.key, it.value) },
        buckets = buckets,
    )
}
