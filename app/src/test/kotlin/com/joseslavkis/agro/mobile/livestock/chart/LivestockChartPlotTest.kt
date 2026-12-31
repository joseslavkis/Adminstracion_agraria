package com.joseslavkis.agro.mobile.livestock.chart

import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockChartPoint
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LivestockChartPlotTest {
    @Test
    fun `plot heights distinguish unknown null from known zero`() {
        val heights = plotHeights(listOf(point(null), point(0L), point(50L), point(100L)))

        assertEquals(listOf(null, 0f, 0.5f, 1f), heights)
        assertNull(heights[0])
        assertEquals(0f, heights[1])
    }

    @Test
    fun `all zero all unknown and huge values stay finite`() {
        val zeros = plotHeights(listOf(point(0L), point(0L)))
        assertEquals(listOf(0f, 0f), zeros)
        assertTrue(zeros.all { it != null && it.isFinite() })

        assertEquals(listOf(null, null), plotHeights(listOf(point(null), point(null))))

        val huge = plotHeights(listOf(point(Long.MAX_VALUE)))
        assertEquals(listOf(1f), huge)
        assertTrue(huge.single()?.isFinite() == true)
    }

    @Test
    fun `axis ticks are finite non negative increasing and at most three`() {
        listOf(null, 0L, 1L, 2L, 4L, 5L, 80L, 110L, 400L, Long.MAX_VALUE).forEach { peak ->
            val ticks = livestockAxisTicks(peak)
            assertTrue(ticks.size in 1..3, "peak=$peak ticks=$ticks")
            assertTrue(ticks.all { it >= 0L })
            assertEquals(0L, ticks.first())
            assertTrue(ticks.zipWithNext().all { (first, second) -> second > first })
        }
        assertEquals(listOf(0L), livestockAxisTicks(null))
        assertEquals(listOf(0L), livestockAxisTicks(0L))
        assertEquals(listOf(0L, 100L), livestockAxisTicks(110L))
        assertEquals(listOf(0L, 200L, 400L), livestockAxisTicks(400L))
    }

    @Test
    fun `x label indices are bounded and cover both range ends when wide enough`() {
        assertEquals(listOf(0, 11), xLabelIndices(12, 2))
        assertEquals(listOf(0, 3, 7, 11), xLabelIndices(12, 4))
        assertEquals(listOf(0), xLabelIndices(1, 6))
        assertEquals(listOf(0, 1, 2), xLabelIndices(3, 6))
        assertEquals(emptyList(), xLabelIndices(0, 4))
    }

    private fun point(closingHead: Long?): LivestockChartPoint =
        LivestockChartPoint(
            periodStart = LocalDate.of(2025, 1, 1),
            periodEnd = LocalDate.of(2025, 12, 31),
            closingDay = LocalDate.of(2025, 12, 31),
            closingHead = closingHead,
            isOngoing = false,
        )
}
