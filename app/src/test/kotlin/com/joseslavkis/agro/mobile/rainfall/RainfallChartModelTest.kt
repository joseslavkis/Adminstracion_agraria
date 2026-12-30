package com.joseslavkis.agro.mobile.rainfall

import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.rainfall.FieldRainfallSummary
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallBucket
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallGranularity
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRange
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RainfallChartModelTest {
    private val first = LocalDate.of(2024, 2, 27)
    private val a = requireNotNull(FieldId.parse("a"))
    private val b = requireNotNull(FieldId.parse("b"))

    @Test
    fun keepsCalendarSlotsForUnmeasuredDaysAndASeparateExplicitZero() {
        val buckets = listOf(bucket(first, 105, 105), bucket(first.plusDays(2), 0, 105))
        val chart =
            prepareRainfallChart(
                RainfallRange(first, first.plusDays(3)),
                RainfallGranularity.DAY,
                listOf(summary(a, buckets), summary(b, emptyList())),
                accumulated = false,
            )
        assertEquals(4L, chart.periodCount)
        assertEquals(
            listOf(0L, 2L),
            chart.series[0]
                .entries.keys
                .toList(),
        )
        assertNull(chart.series[0].entries[1])
        assertEquals(0.toBigInteger(), chart.series[0].entries[2]?.tenths)
        assertTrue(chart.series[1].entries.isEmpty())
        assertEquals(105.toBigInteger(), chart.maxTenths)
        assertEquals(first.plusDays(1), chart.startOfPeriod(1))
    }

    @Test
    fun cumulativeModeUsesTheObservedRunningTotalWithoutFillingAbsentMonths() {
        val start = first.withDayOfMonth(1)
        val last = start.plusMonths(2)
        val chart =
            prepareRainfallChart(
                RainfallRange(first, last.plusDays(3)),
                RainfallGranularity.MONTH,
                listOf(summary(a, listOf(bucket(start, 105, 105), bucket(last, 125, 230)))),
                accumulated = true,
            )
        assertEquals(3L, chart.periodCount)
        assertEquals(
            105.toBigInteger(),
            chart.series
                .single()
                .entries[0]
                ?.tenths,
        )
        assertNull(chart.series.single().entries[1])
        assertEquals(
            230.toBigInteger(),
            chart.series
                .single()
                .entries[2]
                ?.tenths,
        )
        assertEquals(230.toBigInteger(), chart.maxTenths)
        assertEquals(last, chart.startOfPeriod(2))
    }

    private fun summary(
        field: FieldId,
        readings: List<RainfallBucket>,
    ) = FieldRainfallSummary(field, readings.lastOrNull()?.cumulativeTenths, null, 0, null, readings)

    private fun bucket(
        on: LocalDate,
        amount: Int,
        cumulative: Int,
    ) = RainfallBucket(on, amount.toBigInteger(), cumulative.toBigInteger())
}
