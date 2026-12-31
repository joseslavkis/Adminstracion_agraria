package com.joseslavkis.agro.mobile.livestock.history

import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockHistoryFilter
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LivestockHistoryFilterMappingTest {
    @Test
    fun `sector scope maps to sector filter without field`() {
        val filter =
            historyFilterOf(
                LivestockHistoryScope.SectorScope(sectorIdOf("a1")),
                HistoryFilters(),
                TEST_TODAY,
            )

        assertEquals(LivestockHistoryFilter(sectorId = sectorIdOf("a1")), filter)
        assertNull(filter.fieldId)
    }

    @Test
    fun `field scope maps to field filter without sector`() {
        val filter =
            historyFilterOf(
                LivestockHistoryScope.FieldScope(fieldIdOf("f1")),
                HistoryFilters(),
                TEST_TODAY,
            )

        assertEquals(LivestockHistoryFilter(fieldId = fieldIdOf("f1")), filter)
        assertNull(filter.sectorId)
    }

    @Test
    fun `global scope has no location filter by default`() {
        assertEquals(
            LivestockHistoryFilter(),
            historyFilterOf(LivestockHistoryScope.Global, HistoryFilters(), TEST_TODAY),
        )
    }

    @Test
    fun `field scope sector narrowing uses sector only`() {
        val filters = HistoryFilters(sectorId = sectorIdOf("a2"))
        val filter =
            historyFilterOf(
                LivestockHistoryScope.FieldScope(fieldIdOf("f1")),
                filters,
                TEST_TODAY,
            )

        assertEquals(LivestockHistoryFilter(sectorId = sectorIdOf("a2")), filter)
        assertNull(filter.fieldId)
    }

    @Test
    fun `global field narrowing uses field only`() {
        val filters = HistoryFilters(fieldId = fieldIdOf("f2"))
        val filter = historyFilterOf(LivestockHistoryScope.Global, filters, TEST_TODAY)

        assertEquals(LivestockHistoryFilter(fieldId = fieldIdOf("f2")), filter)
        assertNull(filter.sectorId)
    }

    @Test
    fun `sector and field are never combined even from conflicting filters`() {
        val filters =
            HistoryFilters(
                fieldId = fieldIdOf("f1"),
                sectorId = sectorIdOf("a2"),
                category = CattleCategory.COW,
            )
        val filter = historyFilterOf(LivestockHistoryScope.Global, filters, TEST_TODAY)

        assertEquals(sectorIdOf("a2"), filter.sectorId)
        assertNull(filter.fieldId)
        assertEquals(CattleCategory.COW, filter.category)
    }

    @Test
    fun `period presets produce valid ranges ending today`() {
        val today = LocalDate.of(2026, 12, 30)
        val all = historyFilterOf(LivestockHistoryScope.Global, HistoryFilters(), today)
        assertNull(all.fromInclusive)
        assertNull(all.toInclusive)

        val last30 =
            historyFilterOf(
                LivestockHistoryScope.Global,
                HistoryFilters(period = HistoryPeriod.LAST_30_DAYS),
                today,
            )
        assertEquals(LocalDate.of(2026, 12, 1), last30.fromInclusive)
        assertEquals(today, last30.toInclusive)
        assertTrue(assertNotNull(last30.fromInclusive) <= today)

        val last90 =
            historyFilterOf(
                LivestockHistoryScope.Global,
                HistoryFilters(period = HistoryPeriod.LAST_90_DAYS),
                today,
            )
        assertEquals(LocalDate.of(2026, 10, 2), last90.fromInclusive)
        assertEquals(today, last90.toInclusive)
        val from = assertNotNull(last90.fromInclusive)
        val to = assertNotNull(last90.toInclusive)
        assertFalse(from.isAfter(to))
    }

    @Test
    fun `every period stays valid for any valid date`() {
        val days = listOf(LocalDate.of(2024, 2, 29), LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))
        for (today in days) {
            for (period in HistoryPeriod.entries) {
                val filter =
                    historyFilterOf(
                        LivestockHistoryScope.SectorScope(sectorIdOf("a1")),
                        HistoryFilters(period = period),
                        today,
                    )
                val from = filter.fromInclusive
                val to = filter.toInclusive
                assertTrue(from == null || to == null || !from.isAfter(to))
            }
        }
    }

    @Test
    fun `active filter count and activity reflect each filter once`() {
        val empty = HistoryFilters()
        assertEquals(0, empty.activeCount)
        assertFalse(empty.activeCount > 0)

        val category = HistoryFilters(category = CattleCategory.COW)
        assertEquals(1, category.activeCount)
        assertTrue(category.activeCount > 0)

        val period = category.copy(period = HistoryPeriod.LAST_90_DAYS)
        assertEquals(2, period.activeCount)

        val located = period.copy(fieldId = fieldIdOf("f1"))
        assertEquals(3, located.activeCount)
        assertTrue(located.activeCount > 0)

        val bothLocations = located.copy(sectorId = sectorIdOf("a1"))
        assertEquals(3, bothLocations.activeCount)
    }

    @Test
    fun `period labels are plain Spanish`() {
        assertEquals("Todo", HistoryPeriod.ALL.label)
        assertEquals("Últimos 30 días", HistoryPeriod.LAST_30_DAYS.label)
        assertEquals("Últimos 90 días", HistoryPeriod.LAST_90_DAYS.label)
    }
}
