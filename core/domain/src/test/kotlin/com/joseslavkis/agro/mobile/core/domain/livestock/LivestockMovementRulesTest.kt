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

    @Test
    fun `recount correction emits exact difference and links compensated operation`() {
        val initialRows = pastureAHistory(100L)
        val recount =
            planned(
                plan(
                    LivestockCommand.RecountCorrection(
                        opId(3),
                        day(3),
                        pastureA.id,
                        mapOf(CattleCategory.COW to 98L),
                        correctsOperationId = opId(1),
                    ),
                    history = initialRows,
                ),
            )
        assertEquals(LivestockMovementType.ADJUSTMENT, recount.type)
        assertEquals(-2L, recount.entries.single().deltaHead)
        assertEquals(opId(1), recount.correctsOperationId)
    }

    @Test
    fun `recount correction rejects no changes or missing linked operation`() {
        val initialRows = pastureAHistory(100L)
        assertEquals(
            LivestockError.NO_CHANGES,
            rejected(
                plan(
                    LivestockCommand.RecountCorrection(
                        opId(4),
                        day(3),
                        pastureA.id,
                        mapOf(CattleCategory.COW to 100L),
                    ),
                    initialRows,
                ),
            ).error,
        )
        assertEquals(
            LivestockError.CORRECTION_TARGET_NOT_FOUND,
            rejected(
                plan(
                    LivestockCommand.RecountCorrection(
                        opId(5),
                        day(3),
                        pastureA.id,
                        mapOf(CattleCategory.COW to 99L),
                        correctsOperationId = opId(99),
                    ),
                    initialRows,
                    linkedOperationExists = false,
                ),
            ).error,
        )
    }

    @Test
    fun `operation correction links negated entries atomically`() {
        val initialRows = pastureAHistory(50L)
        val transferPlan = plannedTransfer(opId(2), pastureA.id, pastureB.id, 20L, initialRows)
        val reverse =
            planned(
                plan(
                    LivestockCommand.OperationCorrection(opId(3), day(3), opId(2)),
                    history = initialRows + ledgerRows(transferPlan, 2L),
                    targetEntries = transferPlan.entries,
                ),
            )
        assertEquals(LivestockMovementType.ADJUSTMENT, reverse.type)
        assertEquals(opId(2), reverse.correctsOperationId)
        assertEquals(0L, reverse.entries.sumOf { it.deltaHead })
    }

    @Test
    fun `operation correction is blocked when destination stock already left`() {
        val initialRows = pastureAHistory(50L)
        val transferPlan = plannedTransfer(opId(2), pastureA.id, pastureB.id, 20L, initialRows)
        val history = initialRows + ledgerRows(transferPlan, 2L)
        val movedOn =
            ledgerRows(
                planned(
                    plan(
                        LivestockCommand.Transfer(
                            opId(4),
                            day(3),
                            pastureB.id,
                            pastureC.id,
                            mapOf(CattleCategory.COW to 20L),
                        ),
                        history,
                    ),
                ),
                3L,
            )
        val result =
            plan(
                LivestockCommand.OperationCorrection(opId(5), day(4), opId(2)),
                history = history + movedOn,
                targetEntries = transferPlan.entries,
            )
        assertEquals(LivestockError.NEGATIVE_STOCK, rejected(result).error)
        assertEquals(pastureB.id, rejected(result).sectorId)
    }

    @Test
    fun `operation correction requires an existing target`() {
        val result =
            plan(
                LivestockCommand.OperationCorrection(opId(6), day(3), opId(99)),
                pastureAHistory(10L),
                targetEntries = null,
            )
        assertEquals(LivestockError.CORRECTION_TARGET_NOT_FOUND, rejected(result).error)
    }
}
