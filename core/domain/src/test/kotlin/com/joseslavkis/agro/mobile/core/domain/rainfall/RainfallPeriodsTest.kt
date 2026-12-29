package com.joseslavkis.agro.mobile.core.domain.rainfall

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RainfallPeriodsTest {
    @Test
    fun `relative presets end today and include exactly the advertised number of days`() {
        val today = LocalDate.of(2024, 3, 1)
        assertEquals(RainfallRange(LocalDate.of(2024, 2, 24), today), RainfallPeriod.LAST_7_DAYS.rangeEnding(today))
        assertEquals(RainfallRange(LocalDate.of(2024, 2, 1), today), RainfallPeriod.LAST_30_DAYS.rangeEnding(today))
    }

    @Test
    fun `calendar presets include leap days and start on calendar boundaries`() {
        val today = LocalDate.of(2024, 2, 29)
        assertEquals(RainfallRange(LocalDate.of(2024, 2, 1), today), RainfallPeriod.THIS_MONTH.rangeEnding(today))
        assertEquals(RainfallRange(LocalDate.of(2023, 3, 1), today), RainfallPeriod.LAST_12_MONTHS.rangeEnding(today))
        assertEquals(RainfallRange(LocalDate.of(2024, 1, 1), today), RainfallPeriod.THIS_YEAR.rangeEnding(today))
    }

    @Test
    fun `suggested granularity is separate from a custom range and changes only with its span`() {
        val start = LocalDate.of(2020, 1, 1)
        val sevenDays = RainfallRange(start, start.plusDays(6))
        val twelveWeeks = RainfallRange(start, start.plusWeeks(12).minusDays(1))
        val twelveMonths = RainfallRange(start, start.plusYears(1).minusDays(1))
        val manyYears = RainfallRange(start, start.plusYears(5))

        assertEquals(RainfallGranularity.DAY, sevenDays.suggestedGranularity())
        assertEquals(RainfallGranularity.WEEK, twelveWeeks.suggestedGranularity())
        assertEquals(RainfallGranularity.MONTH, twelveMonths.suggestedGranularity())
        assertEquals(RainfallGranularity.YEAR, manyYears.suggestedGranularity())
        assertTrue(twelveWeeks.start in twelveWeeks)
        assertTrue(twelveWeeks.endInclusive in twelveWeeks)
        assertFalse(twelveWeeks.start.minusDays(1) in twelveWeeks)
        assertFalse(twelveWeeks.endInclusive.plusDays(1) in twelveWeeks)
    }
}
