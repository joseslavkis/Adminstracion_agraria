package com.joseslavkis.agro.mobile.core.domain.livestock

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LivestockPeriodsTest {
    @Test
    fun `granularity contains only week and month with monthly default`() {
        assertEquals(
            listOf(LivestockGranularity.WEEK, LivestockGranularity.MONTH),
            LivestockGranularity.entries,
        )
        assertEquals(LivestockGranularity.MONTH, LivestockGranularity.DEFAULT)
    }

    @Test
    fun `suggested granularity is weekly up to 62 inclusive days and monthly beyond`() {
        val start = LocalDate.of(2024, 1, 1)
        val lastWeeklyDay = start.plusDays(61)
        val firstMonthlyDay = start.plusDays(62)

        assertEquals(LocalDate.of(2024, 3, 2), lastWeeklyDay)
        assertEquals(LocalDate.of(2024, 3, 3), firstMonthlyDay)
        assertEquals(LivestockGranularity.WEEK, suggestedLivestockGranularity(start, start))
        assertEquals(LivestockGranularity.WEEK, suggestedLivestockGranularity(start, lastWeeklyDay))
        assertEquals(LivestockGranularity.MONTH, suggestedLivestockGranularity(start, firstMonthlyDay))
        assertEquals(
            LivestockGranularity.MONTH,
            suggestedLivestockGranularity(start, start.plusYears(1).minusDays(1)),
        )
    }

    @Test
    fun `date range is inclusive and rejects reversed bounds`() {
        val range = LivestockDateRange(LocalDate.of(2024, 1, 15), LocalDate.of(2024, 2, 10))

        assertTrue(range.start in range)
        assertTrue(range.endInclusive in range)
        assertFalse(range.start.minusDays(1) in range)
        assertFalse(range.endInclusive.plusDays(1) in range)
        assertFailsWith<IllegalArgumentException> {
            LivestockDateRange(LocalDate.of(2024, 2, 10), LocalDate.of(2024, 1, 15))
        }
        assertFailsWith<IllegalArgumentException> {
            suggestedLivestockGranularity(LocalDate.of(2024, 2, 10), LocalDate.of(2024, 1, 15))
        }
    }

    @Test
    fun `week buckets start monday and calendar months start on day one`() {
        val sunday = LocalDate.of(2023, 12, 31)
        assertEquals(LocalDate.of(2023, 12, 25), LivestockGranularity.WEEK.startOf(sunday))
        assertEquals(LocalDate.of(2024, 1, 1), LivestockGranularity.WEEK.startOf(LocalDate.of(2024, 1, 1)))
        assertEquals(LocalDate.of(2024, 1, 1), LivestockGranularity.MONTH.startOf(LocalDate.of(2024, 1, 31)))
        assertEquals(LocalDate.of(2024, 2, 1), LivestockGranularity.MONTH.startOf(LocalDate.of(2024, 2, 29)))
    }
}
