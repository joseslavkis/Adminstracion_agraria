package com.joseslavkis.agro.mobile.rainfall

import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallGranularity
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRange
import java.math.BigInteger
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RainfallChartSelectionTest {
    private val range = RainfallRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 10))
    private val dayModel = RainfallChartModel(range, RainfallGranularity.DAY, 10, emptyList(), BigInteger.ZERO)
    private val monthModel = RainfallChartModel(range, RainfallGranularity.MONTH, 1, emptyList(), BigInteger.ZERO)

    @Test
    fun startsOnLatestObservedPeriodAndTracksExplicitSelection() {
        val observed = listOf(0L, 3L, 7L)
        val selection = RainfallChartSelection()
        assertNull(selection.selectedDay)
        assertEquals(7L, selection.activePeriod(dayModel, observed))

        selection.select(dayModel, 3L)

        assertEquals(LocalDate.of(2026, 1, 4).toEpochDay(), selection.selectedDay)
        assertEquals(3L, selection.activePeriod(dayModel, observed))
    }

    @Test
    fun explicitDaySurvivesGranularityChangeAndStaleDayFallsBack() {
        val selection = RainfallChartSelection()
        selection.select(dayModel, 5L)

        assertEquals(LocalDate.of(2026, 1, 6).toEpochDay(), selection.selectedDay)
        assertEquals(0L, selection.activePeriod(monthModel, listOf(0L)))
        assertEquals(LocalDate.of(2026, 1, 6).toEpochDay(), selection.selectedDay)

        val stale = RainfallChartSelection(LocalDate.of(2025, 12, 31).toEpochDay())
        assertEquals(7L, stale.activePeriod(dayModel, listOf(0L, 7L)))
    }
}
