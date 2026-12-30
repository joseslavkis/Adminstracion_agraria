package com.joseslavkis.agro.mobile.rainfall

import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.rainfall.FieldRainfallSummary
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallBucket
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallGranularity
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRange
import java.math.BigInteger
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
    fun scaleMarksUseReadableStepsWithoutChangingTheExactRange() {
        assertEquals(listOf(0, 100, 200, 300).map(Int::toBigInteger), rainfallAxisTicks(300.toBigInteger()))
        assertEquals(listOf(0, 200, 400).map(Int::toBigInteger), rainfallAxisTicks(439.toBigInteger()))
        assertEquals(listOf(BigInteger.ZERO, BigInteger.ONE), rainfallAxisTicks(BigInteger.ONE))
        assertEquals(listOf(BigInteger.ZERO), rainfallAxisTicks(BigInteger.ZERO))
        val extreme = BigInteger.TEN.pow(30)
        assertEquals(listOf(BigInteger.ZERO, extreme / BigInteger.TWO, extreme), rainfallAxisTicks(extreme))
    }

    @Test
    fun calendarSelectionMapsTheSameDateAcrossPartialMonthsAndIsoWeeks() {
        val range = RainfallRange(LocalDate.of(2025, 12, 31), LocalDate.of(2026, 3, 3))
        val week = prepareRainfallChart(range, RainfallGranularity.WEEK, emptyList(), accumulated = false)
        val month = prepareRainfallChart(range, RainfallGranularity.MONTH, emptyList(), accumulated = true)
        val sunday = LocalDate.of(2026, 3, 1)
        val monday = sunday.plusDays(1)
        assertEquals(0L, week.periodOf(range.start))
        assertEquals(range.start.minusDays(2), week.startOfPeriod(0))
        assertEquals(sunday.minusDays(6), week.startOfPeriod(week.periodOf(sunday)))
        assertEquals(monday, week.startOfPeriod(week.periodOf(monday)))
        assertEquals(3L, month.periodOf(sunday))
        assertEquals(month.periodOf(sunday), month.periodOf(monday))
        assertEquals(sunday, month.startOfPeriod(month.periodOf(monday)))
    }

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
