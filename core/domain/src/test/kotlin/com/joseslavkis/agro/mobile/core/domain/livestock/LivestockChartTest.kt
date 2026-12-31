package com.joseslavkis.agro.mobile.core.domain.livestock

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LivestockChartTest {
    @Test
    fun `month close is cumulative stock not the sum of period deltas`() {
        val range = LivestockDateRange(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 3, 31))
        val today = LocalDate.of(2024, 4, 5)
        val deltas =
            listOf(
                delta(LocalDate.of(2024, 1, 1), 100L),
                delta(LocalDate.of(2024, 1, 15), -10L),
                delta(LocalDate.of(2024, 2, 10), 50L),
            )

        val chart = prepareLivestockChart(deltas, range, LivestockGranularity.MONTH, today)

        assertEquals(LivestockGranularity.MONTH, chart.granularity)
        assertEquals(range, chart.range)
        assertTrue(chart.hasKnownStock)
        assertEquals(
            listOf(
                LivestockChartPoint(
                    periodStart = LocalDate.of(2024, 1, 1),
                    periodEnd = LocalDate.of(2024, 1, 31),
                    closingDay = LocalDate.of(2024, 1, 31),
                    closingHead = 90L,
                    isOngoing = false,
                ),
                LivestockChartPoint(
                    periodStart = LocalDate.of(2024, 2, 1),
                    periodEnd = LocalDate.of(2024, 2, 29),
                    closingDay = LocalDate.of(2024, 2, 29),
                    closingHead = 140L,
                    isOngoing = false,
                ),
                LivestockChartPoint(
                    periodStart = LocalDate.of(2024, 3, 1),
                    periodEnd = LocalDate.of(2024, 3, 31),
                    closingDay = LocalDate.of(2024, 3, 31),
                    closingHead = 140L,
                    isOngoing = false,
                ),
            ),
            chart.points,
        )
        assertEquals(140L, chart.maxHead)
    }

    @Test
    fun `multiple movements in one period are added once to the cumulative balance`() {
        val range = LivestockDateRange(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 31))
        val deltas =
            listOf(
                delta(LocalDate.of(2024, 1, 1), 100L),
                delta(LocalDate.of(2024, 1, 2), 30L),
                delta(LocalDate.of(2024, 1, 3), -5L),
            )

        val chart = prepareLivestockChart(deltas, range, LivestockGranularity.MONTH, LocalDate.of(2024, 2, 1))

        assertEquals(listOf(125L), chart.points.map { it.closingHead })
        assertEquals(125L, chart.maxHead)
    }

    @Test
    fun `week buckets run monday to sunday across the year boundary`() {
        val range = LivestockDateRange(LocalDate.of(2023, 12, 25), LocalDate.of(2024, 1, 14))
        val today = LocalDate.of(2024, 2, 1)
        val deltas =
            listOf(
                delta(LocalDate.of(2023, 12, 20), 10L),
                delta(LocalDate.of(2023, 12, 28), 5L),
                delta(LocalDate.of(2024, 1, 2), -3L),
                delta(LocalDate.of(2024, 1, 10), 7L),
            )

        val chart = prepareLivestockChart(deltas, range, LivestockGranularity.WEEK, today)

        assertEquals(
            listOf(
                Triple(LocalDate.of(2023, 12, 25), LocalDate.of(2023, 12, 31), 15L),
                Triple(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 7), 12L),
                Triple(LocalDate.of(2024, 1, 8), LocalDate.of(2024, 1, 14), 19L),
            ),
            chart.points.map { Triple(it.periodStart, it.periodEnd, it.closingHead) },
        )
        assertTrue(chart.points.all { it.closingDay == it.periodEnd && !it.isOngoing })
        assertEquals(19L, chart.maxHead)
    }

    @Test
    fun `bucket bounds stay calendar based while closing day clamps to range end`() {
        val range = LivestockDateRange(LocalDate.of(2023, 12, 28), LocalDate.of(2024, 1, 3))
        val today = LocalDate.of(2024, 1, 10)
        val deltas =
            listOf(
                delta(LocalDate.of(2023, 12, 27), 8L),
                delta(LocalDate.of(2024, 1, 2), 2L),
            )

        val chart = prepareLivestockChart(deltas, range, LivestockGranularity.WEEK, today)

        assertEquals(
            listOf(
                LivestockChartPoint(
                    periodStart = LocalDate.of(2023, 12, 25),
                    periodEnd = LocalDate.of(2023, 12, 31),
                    closingDay = LocalDate.of(2023, 12, 31),
                    closingHead = 8L,
                    isOngoing = false,
                ),
                LivestockChartPoint(
                    periodStart = LocalDate.of(2024, 1, 1),
                    periodEnd = LocalDate.of(2024, 1, 7),
                    closingDay = LocalDate.of(2024, 1, 3),
                    closingHead = 10L,
                    isOngoing = false,
                ),
            ),
            chart.points,
        )
    }

    @Test
    fun `ongoing month closes at today and ignores future deltas`() {
        val range = LivestockDateRange(LocalDate.of(2024, 2, 1), LocalDate.of(2024, 3, 31))
        val today = LocalDate.of(2024, 3, 15)
        val deltas =
            listOf(
                delta(LocalDate.of(2024, 2, 1), 40L),
                delta(LocalDate.of(2024, 3, 5), 10L),
                delta(LocalDate.of(2024, 3, 10), 2L),
                delta(LocalDate.of(2024, 3, 20), -5L),
            )

        val chart = prepareLivestockChart(deltas, range, LivestockGranularity.MONTH, today)

        val february = chart.points[0]
        val march = chart.points[1]
        assertEquals(LocalDate.of(2024, 2, 29), february.closingDay)
        assertEquals(40L, february.closingHead)
        assertFalse(february.isOngoing)
        assertEquals(LocalDate.of(2024, 3, 1), march.periodStart)
        assertEquals(LocalDate.of(2024, 3, 31), march.periodEnd)
        assertEquals(today, march.closingDay)
        assertEquals(52L, march.closingHead)
        assertTrue(march.isOngoing)
        assertEquals(52L, chart.maxHead)
    }

    @Test
    fun `ongoing week closes at today when range ends today`() {
        val range = LivestockDateRange(LocalDate.of(2024, 3, 1), LocalDate.of(2024, 3, 13))
        val today = LocalDate.of(2024, 3, 13)
        val deltas = listOf(delta(LocalDate.of(2024, 2, 26), 20L))

        val chart = prepareLivestockChart(deltas, range, LivestockGranularity.WEEK, today)

        assertEquals(
            listOf(
                Triple(LocalDate.of(2024, 2, 26), LocalDate.of(2024, 3, 3), LocalDate.of(2024, 3, 3)),
                Triple(LocalDate.of(2024, 3, 4), LocalDate.of(2024, 3, 10), LocalDate.of(2024, 3, 10)),
                Triple(LocalDate.of(2024, 3, 11), LocalDate.of(2024, 3, 17), LocalDate.of(2024, 3, 13)),
            ),
            chart.points.map { Triple(it.periodStart, it.periodEnd, it.closingDay) },
        )
        assertFalse(chart.points[0].isOngoing)
        assertFalse(chart.points[1].isOngoing)
        assertTrue(chart.points[2].isOngoing)
        assertEquals(listOf(20L, 20L, 20L), chart.points.map { it.closingHead })
    }

    @Test
    fun `periods before the first recorded movement have unknown stock`() {
        val range = LivestockDateRange(LocalDate.of(2023, 12, 1), LocalDate.of(2024, 2, 29))
        val today = LocalDate.of(2024, 3, 10)
        val deltas =
            listOf(
                delta(LocalDate.of(2024, 1, 10), 25L),
                delta(LocalDate.of(2024, 2, 5), -5L),
            )

        val chart = prepareLivestockChart(deltas, range, LivestockGranularity.MONTH, today)

        assertEquals(listOf(null, 25L, 20L), chart.points.map { it.closingHead })
        assertEquals(LocalDate.of(2024, 1, 31), chart.points[1].closingDay)
        assertTrue(chart.hasKnownStock)
        assertEquals(25L, chart.maxHead)
    }

    @Test
    fun `a range entirely before the first movement has no known stock`() {
        val range = LivestockDateRange(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 2, 29))
        val today = LocalDate.of(2024, 3, 10)
        val chart =
            prepareLivestockChart(
                listOf(delta(LocalDate.of(2024, 3, 5), 10L)),
                range,
                LivestockGranularity.MONTH,
                today,
            )
        val emptyChart = prepareLivestockChart(emptyList(), range, LivestockGranularity.MONTH, today)

        assertTrue(chart.points.all { it.closingHead == null })
        assertFalse(chart.hasKnownStock)
        assertNull(chart.maxHead)
        assertTrue(emptyChart.points.all { it.closingHead == null })
        assertFalse(emptyChart.hasKnownStock)
        assertNull(emptyChart.maxHead)
    }

    @Test
    fun `known zero differs from unknown before the first movement`() {
        val range = LivestockDateRange(LocalDate.of(2023, 12, 20), LocalDate.of(2024, 1, 20))
        val today = LocalDate.of(2024, 1, 25)
        val deltas =
            listOf(
                delta(LocalDate.of(2024, 1, 5), 50L),
                delta(LocalDate.of(2024, 1, 20), -50L),
            )

        val chart = prepareLivestockChart(deltas, range, LivestockGranularity.MONTH, today)

        val december = chart.points[0]
        val january = chart.points[1]
        assertEquals(LocalDate.of(2023, 12, 31), december.closingDay)
        assertNull(december.closingHead)
        assertEquals(LocalDate.of(2024, 1, 20), january.closingDay)
        assertEquals(0L, january.closingHead)
        assertTrue(chart.hasKnownStock)
        assertEquals(0L, chart.maxHead)
    }

    @Test
    fun `a recorded day with net zero delta still marks the beginning of known stock`() {
        val range = LivestockDateRange(LocalDate.of(2023, 12, 1), LocalDate.of(2024, 1, 31))
        val today = LocalDate.of(2024, 2, 1)
        val deltas =
            listOf(
                delta(LocalDate.of(2024, 1, 3), 5L),
                delta(LocalDate.of(2024, 1, 3), -5L),
            )

        val chart = prepareLivestockChart(deltas, range, LivestockGranularity.MONTH, today)

        assertEquals(listOf(null, 0L), chart.points.map { it.closingHead })
        assertTrue(chart.hasKnownStock)
        assertEquals(0L, chart.maxHead)
    }

    @Test
    fun `unordered deltas are grouped by day and points stay chronological`() {
        val range = LivestockDateRange(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 3, 31))
        val today = LocalDate.of(2024, 4, 1)
        val deltas =
            listOf(
                delta(LocalDate.of(2024, 2, 10), 50L),
                delta(LocalDate.of(2024, 1, 15), -4L),
                delta(LocalDate.of(2024, 1, 1), 100L),
                delta(LocalDate.of(2024, 1, 15), -6L),
            )

        val chart = prepareLivestockChart(deltas, range, LivestockGranularity.MONTH, today)

        assertEquals(
            listOf(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 2, 1), LocalDate.of(2024, 3, 1)),
            chart.points.map { it.periodStart },
        )
        assertEquals(listOf(90L, 140L, 140L), chart.points.map { it.closingHead })
    }

    @Test
    fun `long arithmetic keeps exact values above int range and fails on overflow`() {
        val range = LivestockDateRange(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 31))
        val today = LocalDate.of(2024, 2, 1)
        val large =
            prepareLivestockChart(
                listOf(
                    delta(LocalDate.of(2024, 1, 2), 3_000_000_000L),
                    delta(LocalDate.of(2024, 1, 20), 3_000_000_000L),
                ),
                range,
                LivestockGranularity.MONTH,
                today,
            )
        assertEquals(6_000_000_000L, large.points.single().closingHead)
        assertEquals(6_000_000_000L, large.maxHead)

        assertFailsWith<ArithmeticException> {
            prepareLivestockChart(
                listOf(
                    delta(LocalDate.of(2024, 1, 2), Long.MAX_VALUE),
                    delta(LocalDate.of(2024, 1, 20), 1L),
                ),
                range,
                LivestockGranularity.MONTH,
                today,
            )
        }
    }

    private fun delta(
        day: LocalDate,
        deltaHead: Long,
    ): DailyLivestockDelta = DailyLivestockDelta(day, deltaHead)
}
