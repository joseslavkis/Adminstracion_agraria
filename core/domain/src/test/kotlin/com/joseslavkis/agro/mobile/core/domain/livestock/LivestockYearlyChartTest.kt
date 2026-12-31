package com.joseslavkis.agro.mobile.core.domain.livestock

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LivestockYearlyChartTest {
    @Test
    fun `yearly close is the year end balance not the sum or average of monthly closes`() {
        val deltas =
            listOf(
                delta(LocalDate.of(2025, 3, 10), 100L),
                delta(LocalDate.of(2025, 6, 10), -20L),
                delta(LocalDate.of(2026, 2, 5), 30L),
            )
        val range = LivestockDateRange(LocalDate.of(2025, 1, 1), LocalDate.of(2026, 12, 31))
        val today = LocalDate.of(2027, 1, 15)

        val yearly = prepareLivestockChart(deltas, range, LivestockGranularity.YEAR, today)

        assertEquals(LivestockGranularity.YEAR, yearly.granularity)
        assertEquals(
            listOf(
                LivestockChartPoint(
                    periodStart = LocalDate.of(2025, 1, 1),
                    periodEnd = LocalDate.of(2025, 12, 31),
                    closingDay = LocalDate.of(2025, 12, 31),
                    closingHead = 80L,
                    isOngoing = false,
                ),
                LivestockChartPoint(
                    periodStart = LocalDate.of(2026, 1, 1),
                    periodEnd = LocalDate.of(2026, 12, 31),
                    closingDay = LocalDate.of(2026, 12, 31),
                    closingHead = 110L,
                    isOngoing = false,
                ),
            ),
            yearly.points,
        )
        assertTrue(yearly.hasKnownStock)
        assertEquals(110L, yearly.maxHead)

        val monthly = prepareLivestockChart(deltas, range, LivestockGranularity.MONTH, today)
        val monthlyHeads = monthly.points.mapNotNull { it.closingHead }
        assertEquals(24, monthly.points.size)
        assertEquals(22, monthlyHeads.size)
        assertEquals(80L, monthly.points.single { it.periodStart == LocalDate.of(2025, 12, 1) }.closingHead)
        assertEquals(2150L, monthlyHeads.sum())
        val firstYearlyHead = requireNotNull(yearly.points.first().closingHead)
        assertTrue(monthlyHeads.sum() != firstYearlyHead)
        assertTrue(monthlyHeads.average() != firstYearlyHead.toDouble())
    }

    @Test
    fun `current year closes at today and ignores future movements`() {
        val deltas =
            listOf(
                delta(LocalDate.of(2025, 3, 10), 100L),
                delta(LocalDate.of(2025, 6, 10), -20L),
                delta(LocalDate.of(2026, 2, 5), 30L),
                delta(LocalDate.of(2026, 9, 1), 99L),
                delta(LocalDate.of(2027, 1, 5), 5L),
            )
        val range = LivestockDateRange(LocalDate.of(2025, 1, 1), LocalDate.of(2026, 12, 31))
        val today = LocalDate.of(2026, 8, 20)

        val chart = prepareLivestockChart(deltas, range, LivestockGranularity.YEAR, today)

        assertEquals(
            listOf(
                LivestockChartPoint(
                    periodStart = LocalDate.of(2025, 1, 1),
                    periodEnd = LocalDate.of(2025, 12, 31),
                    closingDay = LocalDate.of(2025, 12, 31),
                    closingHead = 80L,
                    isOngoing = false,
                ),
                LivestockChartPoint(
                    periodStart = LocalDate.of(2026, 1, 1),
                    periodEnd = LocalDate.of(2026, 12, 31),
                    closingDay = today,
                    closingHead = 110L,
                    isOngoing = true,
                ),
            ),
            chart.points,
        )
        assertEquals(110L, chart.maxHead)
    }

    @Test
    fun `past range end closes the yearly bucket without marking it ongoing`() {
        val deltas = listOf(delta(LocalDate.of(2025, 3, 10), 100L), delta(LocalDate.of(2026, 2, 5), 30L))
        val range = LivestockDateRange(LocalDate.of(2025, 1, 1), LocalDate.of(2026, 3, 31))
        val today = LocalDate.of(2026, 8, 20)

        val chart = prepareLivestockChart(deltas, range, LivestockGranularity.YEAR, today)

        val currentYear = chart.points.last()
        assertEquals(LocalDate.of(2026, 1, 1), currentYear.periodStart)
        assertEquals(LocalDate.of(2026, 12, 31), currentYear.periodEnd)
        assertEquals(LocalDate.of(2026, 3, 31), currentYear.closingDay)
        assertEquals(130L, currentYear.closingHead)
        assertFalse(currentYear.isOngoing)
    }

    @Test
    fun `movementless years carry forward the last known balance`() {
        val deltas = listOf(delta(LocalDate.of(2024, 5, 1), 50L))
        val range = LivestockDateRange(LocalDate.of(2024, 1, 1), LocalDate.of(2026, 12, 31))
        val today = LocalDate.of(2027, 2, 1)

        val chart = prepareLivestockChart(deltas, range, LivestockGranularity.YEAR, today)

        assertEquals(
            listOf(
                Triple(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31), 50L),
                Triple(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31), 50L),
                Triple(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), 50L),
            ),
            chart.points.map { Triple(it.periodStart, it.periodEnd, it.closingHead) },
        )
        assertTrue(chart.points.all { it.closingHead != null && it.closingHead != 0L })
    }

    @Test
    fun `years before the first movement keep unknown stock distinct from known zero`() {
        val range = LivestockDateRange(LocalDate.of(2024, 1, 1), LocalDate.of(2025, 12, 31))
        val chart =
            prepareLivestockChart(
                listOf(delta(LocalDate.of(2025, 6, 15), 40L)),
                range,
                LivestockGranularity.YEAR,
                LocalDate.of(2026, 1, 15),
            )

        assertEquals(listOf(null, 40L), chart.points.map { it.closingHead })
        assertEquals(LocalDate.of(2024, 12, 31), chart.points.first().closingDay)
        assertEquals(LocalDate.of(2025, 12, 31), chart.points.last().closingDay)
        assertTrue(chart.hasKnownStock)
        assertEquals(40L, chart.maxHead)
    }

    @Test
    fun `net zero first movement day is a known yearly zero and all unknown range has no stock`() {
        val zeroKnown =
            prepareLivestockChart(
                listOf(
                    delta(LocalDate.of(2024, 3, 10), 5L),
                    delta(LocalDate.of(2024, 3, 10), -5L),
                ),
                LivestockDateRange(LocalDate.of(2023, 1, 1), LocalDate.of(2024, 12, 31)),
                LivestockGranularity.YEAR,
                LocalDate.of(2025, 1, 10),
            )

        assertEquals(listOf(null, 0L), zeroKnown.points.map { it.closingHead })
        assertTrue(zeroKnown.hasKnownStock)
        assertEquals(0L, zeroKnown.maxHead)

        val allUnknown =
            prepareLivestockChart(
                listOf(delta(LocalDate.of(2025, 6, 15), 40L)),
                LivestockDateRange(LocalDate.of(2023, 1, 1), LocalDate.of(2023, 12, 31)),
                LivestockGranularity.YEAR,
                LocalDate.of(2026, 1, 15),
            )

        assertTrue(allUnknown.points.all { it.closingHead == null })
        assertFalse(allUnknown.hasKnownStock)
        assertNull(allUnknown.maxHead)
    }

    private fun delta(
        day: LocalDate,
        deltaHead: Long,
    ): DailyLivestockDelta = DailyLivestockDelta(day, deltaHead)
}
