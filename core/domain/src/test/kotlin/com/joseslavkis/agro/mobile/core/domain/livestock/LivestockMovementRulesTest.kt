package com.joseslavkis.agro.mobile.core.domain.livestock

import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LivestockMovementRulesTest : LivestockDomainFixture() {
    @Test
    fun `reclassification conserves totals and rejects quantities above available stock`() {
        val history = pastureAHistory(10L)
        val tooMuch =
            plan(
                LivestockCommand.Reclassification(
                    opId(6),
                    day(2),
                    pastureA.id,
                    CattleCategory.COW,
                    CattleCategory.HEIFER,
                    11L,
                ),
                history = history,
            )
        assertEquals(LivestockError.NEGATIVE_STOCK, rejected(tooMuch).error)
        val reclass =
            planned(
                plan(
                    LivestockCommand.Reclassification(
                        opId(7),
                        day(2),
                        pastureA.id,
                        CattleCategory.COW,
                        CattleCategory.HEIFER,
                        4L,
                    ),
                    history = history,
                ),
            )
        assertEquals(LivestockMovementType.RECLASSIFICATION, reclass.type)
        assertEquals(0L, reclass.entries.sumOf { it.deltaHead })
        assertEquals(-4L, reclass.entries.first { it.category == CattleCategory.COW }.deltaHead)
        assertEquals(4L, reclass.entries.first { it.category == CattleCategory.HEIFER }.deltaHead)
    }

    @Test
    fun `rejects backdated operations that make any historical point negative even when today is positive`() {
        val initial =
            ledgerRows(
                planned(plan(LivestockCommand.InitialLoad(opId(1), day(1), pastureA.id, allQuantities(vacas = 10)))),
                1L,
            )
        val addition =
            ledgerRows(
                planned(
                    plan(
                        LivestockCommand.Addition(opId(2), day(5), pastureA.id, mapOf(CattleCategory.COW to 20L)),
                        initial,
                    ),
                ),
                2L,
            )
        val history = initial + addition

        val backdated =
            plan(
                LivestockCommand.Mortality(opId(3), day(3), pastureA.id, mapOf(CattleCategory.COW to 12L)),
                history = history,
            )
        val rejection = rejected(backdated)
        assertEquals(LivestockError.NEGATIVE_STOCK, rejection.error)
        assertEquals(day(3), rejection.on)
        assertEquals(CattleCategory.COW, rejection.category)

        // Same-day new operations always sort after prior same-day operations by sequenceOrder.
        val sameDayAfterHistory =
            plan(
                LivestockCommand.Mortality(opId(4), day(5), pastureA.id, mapOf(CattleCategory.COW to 20L)),
                history = history,
            )
        assertTrue(sameDayAfterHistory is LivestockPlanResult.Planned)
        assertEquals(
            LivestockError.NEGATIVE_STOCK,
            rejected(
                plan(
                    LivestockCommand.Mortality(
                        opId(5),
                        day(5),
                        pastureA.id,
                        mapOf(CattleCategory.COW to 31L),
                    ),
                    history,
                ),
            ).error,
        )
    }

    @Test
    fun `mortality reduces stock with its own movement type`() {
        val initialRows = pastureAHistory(100L)
        val mortality =
            planned(
                plan(
                    LivestockCommand.Mortality(opId(2), day(2), pastureA.id, mapOf(CattleCategory.COW to 3L)),
                    initialRows,
                ),
            )
        assertEquals(LivestockMovementType.MORTALITY, mortality.type)
        assertEquals(-3L, mortality.entries.single().deltaHead)
    }
}
