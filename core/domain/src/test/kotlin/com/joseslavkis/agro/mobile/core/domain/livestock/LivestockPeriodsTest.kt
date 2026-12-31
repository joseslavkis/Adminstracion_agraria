package com.joseslavkis.agro.mobile.core.domain.livestock

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LivestockPeriodsTest {
    @Test
    fun `granularity contains week month and year with monthly default`() {
        assertEquals(
            listOf(LivestockGranularity.WEEK, LivestockGranularity.MONTH, LivestockGranularity.YEAR),
            LivestockGranularity.entries,
        )
        assertEquals(LivestockGranularity.MONTH, LivestockGranularity.DEFAULT)
    }

    @Test
    fun `suggested granularity uses week up to 62 days month up to 730 and year beyond`() {
        val start = LocalDate.of(2025, 1, 1)
        val lastWeekly = start.plusDays(61)
        val firstMonthly = start.plusDays(62)
        val lastMonthly = start.plusDays(729)
        val firstYearly = start.plusDays(730)

        assertEquals(LocalDate.of(2025, 3, 3), lastWeekly)
        assertEquals(LocalDate.of(2025, 3, 4), firstMonthly)
        assertEquals(LocalDate.of(2026, 12, 31), lastMonthly)
        assertEquals(LocalDate.of(2027, 1, 1), firstYearly)
        assertEquals(LivestockGranularity.WEEK, suggestedLivestockGranularity(start, start))
        assertEquals(LivestockGranularity.WEEK, suggestedLivestockGranularity(start, lastWeekly))
        assertEquals(LivestockGranularity.MONTH, suggestedLivestockGranularity(start, firstMonthly))
        assertEquals(LivestockGranularity.MONTH, suggestedLivestockGranularity(start, lastMonthly))
        assertEquals(LivestockGranularity.YEAR, suggestedLivestockGranularity(start, firstYearly))
        assertEquals(LivestockGranularity.YEAR, suggestedLivestockGranularity(start, start.plusDays(731)))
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

    @Test
    fun `year buckets start on january first and close december 31 in leap years`() {
        val leapYear = LocalDate.of(2028, 7, 4)
        assertEquals(LocalDate.of(2028, 1, 1), LivestockGranularity.YEAR.startOf(leapYear))
        assertEquals(LocalDate.of(2028, 12, 31), LivestockGranularity.YEAR.bucketEnd(LocalDate.of(2028, 1, 1)))
        assertEquals(LocalDate.of(2029, 1, 1), LivestockGranularity.YEAR.nextBucketStart(LocalDate.of(2028, 1, 1)))
        assertEquals(LocalDate.of(2025, 1, 1), LivestockGranularity.YEAR.startOf(LocalDate.of(2025, 12, 31)))
        assertEquals(LocalDate.of(2025, 12, 31), LivestockGranularity.YEAR.bucketEnd(LocalDate.of(2025, 1, 1)))
        assertEquals(LocalDate.of(2026, 1, 1), LivestockGranularity.YEAR.nextBucketStart(LocalDate.of(2025, 1, 1)))
    }
}
