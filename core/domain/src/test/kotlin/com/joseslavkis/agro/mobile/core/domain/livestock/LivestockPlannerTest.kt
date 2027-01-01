package com.joseslavkis.agro.mobile.core.domain.livestock

import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LivestockPlannerTest : LivestockDomainFixture() {
    @Test
    fun `category ids are stable strings and never ordinals or labels`() {
        assertEquals(7, CattleCategory.entries.size)
        assertEquals(7, CattleCategory.ALL.size)
        for (category in CattleCategory.entries) {
            assertEquals(category, CattleCategory.fromId(category.id))
            assertTrue(category.id.all { it in 'a'..'z' }, category.id)
        }
        assertEquals(
            setOf("vacas", "vaquillonas", "novillos", "novillitos", "terneros", "terneras", "toros"),
            CattleCategory.entries.map { it.id }.toSet(),
        )
        assertNull(CattleCategory.fromId("0"))
        assertNull(CattleCategory.fromId("Vacas"))
        assertNull(CattleCategory.fromId("COW"))
    }

    @Test
    fun `integer head parser rejects signs decimals blanks and overflow`() {
        assertEquals(0L, parseCattleCount("0"))
        assertEquals(125L, parseCattleCount(" 125 "))
        listOf("", "-0", "-3", "+5", "1,5", "2.0", "1 000", "9223372036854775808").forEach {
            assertNull(parseCattleCount(it), it)
        }
    }

    @Test
    fun `initial load records every explicit category including known zeros once`() {
        val quantities = allQuantities(vacas = 100, terneros = 25)
        val result = plan(LivestockCommand.InitialLoad(opId(1), day(1), pastureA.id, quantities))
        val plan = planned(result)
        assertEquals(LivestockMovementType.INITIAL_LOAD, plan.type)
        assertEquals(7, plan.entries.size)
        assertEquals(125L, plan.entries.sumOf { it.deltaHead })
        assertEquals(0L, plan.entries.first { it.category == CattleCategory.BULL }.deltaHead)
        assertTrue(plan.entries.all { it.fieldId == pastureA.fieldId })

        val history = ledgerRows(plan, sequence = 1L)
        val second =
            plan(
                LivestockCommand.InitialLoad(opId(2), day(2), pastureA.id, quantities),
                history = history,
            )
        assertEquals(LivestockError.INITIAL_LOAD_NOT_ALLOWED, rejected(second).error)
    }

    @Test
    fun `transfer before initial load creates partial known stock and cannot be double loaded`() {
        val sourceLoad =
            planned(plan(LivestockCommand.InitialLoad(opId(10), day(1), pastureB.id, allQuantities(vacas = 50))))
        val sourceRows = ledgerRows(sourceLoad, 1L)
        val transferPlan =
            planned(
                plan(
                    LivestockCommand.Transfer(
                        opId(1),
                        day(1),
                        pastureB.id,
                        pastureA.id,
                        mapOf(CattleCategory.COW to 30L),
                    ),
                    history = sourceRows,
                ),
            )
        val transferHistory = sourceRows + ledgerRows(transferPlan, 2L)
        val baselineBlocked =
            plan(
                LivestockCommand.InitialLoad(opId(2), day(2), pastureA.id, allQuantities(vacas = 130)),
                history = transferHistory,
            )
        assertEquals(LivestockError.INITIAL_LOAD_NOT_ALLOWED, rejected(baselineBlocked).error)

        val recount =
            planned(
                plan(
                    LivestockCommand.RecountCorrection(opId(3), day(2), pastureA.id, mapOf(CattleCategory.COW to 130L)),
                    history = transferHistory,
                ),
            )
        assertEquals(LivestockMovementType.ADJUSTMENT, recount.type)
        assertEquals(100L, recount.entries.single().deltaHead)

        val addition =
            planned(
                plan(
                    LivestockCommand.Addition(opId(4), day(3), pastureA.id, mapOf(CattleCategory.COW to 10L)),
                    history = transferHistory,
                ),
            )
        assertEquals(LivestockMovementType.ADDITION, addition.type)
        assertEquals(10L, addition.entries.single().deltaHead)
    }

    @Test
    fun `rejects future dates and invalid quantities on every movement`() {
        val future = today.plusDays(1)
        val commands =
            listOf(
                LivestockCommand.InitialLoad(opId(1), future, pastureA.id, allQuantities(vacas = 1)),
                LivestockCommand.Addition(opId(2), future, pastureA.id, mapOf(CattleCategory.COW to 1L)),
                LivestockCommand.Transfer(opId(3), future, pastureA.id, pastureB.id, mapOf(CattleCategory.COW to 1L)),
                LivestockCommand.Reclassification(
                    opId(4),
                    future,
                    pastureA.id,
                    CattleCategory.COW,
                    CattleCategory.STEER,
                    1L,
                ),
                LivestockCommand.Mortality(opId(5), future, pastureA.id, mapOf(CattleCategory.COW to 1L)),
                LivestockCommand.RecountCorrection(opId(6), future, pastureA.id, mapOf(CattleCategory.COW to 1L)),
            )
        commands.forEach { assertEquals(LivestockError.FUTURE_DATE, rejected(plan(it)).error) }

        assertEquals(
            LivestockError.MISSING_CATEGORIES,
            rejected(
                plan(
                    LivestockCommand.InitialLoad(
                        opId(7),
                        day(1),
                        pastureA.id,
                        mapOf(CattleCategory.COW to 5L),
                    ),
                ),
            ).error,
        )
        assertEquals(
            LivestockError.INVALID_QUANTITIES,
            rejected(
                plan(
                    LivestockCommand.Addition(
                        opId(8),
                        day(1),
                        pastureA.id,
                        mapOf(CattleCategory.COW to 0L),
                    ),
                ),
            ).error,
        )
        assertEquals(
            LivestockError.INVALID_QUANTITIES,
            rejected(plan(LivestockCommand.InitialLoad(opId(9), day(1), pastureA.id, allQuantities(vacas = -1)))).error,
        )
        assertEquals(
            LivestockError.INVALID_QUANTITIES,
            rejected(plan(LivestockCommand.Mortality(opId(10), day(1), pastureA.id, emptyMap()))).error,
        )
    }

    @Test
    fun `internal and cross field transfers conserve category and global stock atomically`() {
        val initial =
            planned(
                plan(
                    LivestockCommand.InitialLoad(
                        opId(1),
                        day(1),
                        pastureA.id,
                        allQuantities(
                            vacas = 100,
                            novillos = 50,
                        ),
                    ),
                ),
            )
        val initialRows = ledgerRows(initial, 1L)
        val internal =
            planned(
                plan(
                    LivestockCommand.Transfer(
                        opId(2),
                        day(2),
                        pastureA.id,
                        pastureB.id,
                        mapOf(CattleCategory.COW to 20L, CattleCategory.STEER to 10L),
                        observation = "  Al potrero B  ",
                    ),
                    history = initialRows,
                ),
            )
        assertEquals(LivestockMovementType.TRANSFER, internal.type)
        assertEquals(0L, internal.entries.sumOf { it.deltaHead })
        assertEquals("Al potrero B", internal.observation)
        assertTrue(internal.entries.all { it.fieldId == field1.id })

        val crossField =
            planned(
                plan(
                    LivestockCommand.Transfer(
                        opId(3),
                        day(2),
                        pastureA.id,
                        pastureC.id,
                        mapOf(CattleCategory.COW to 15L),
                    ),
                    history = initialRows,
                ),
            )
        assertEquals(0L, crossField.entries.sumOf { it.deltaHead })
        assertEquals(
            field1.id to -15L,
            crossField.entries.first { it.deltaHead < 0 }.let { it.fieldId to it.deltaHead },
        )
        assertEquals(field2.id to 15L, crossField.entries.first { it.deltaHead > 0 }.let { it.fieldId to it.deltaHead })
    }

    @Test
    fun `rejects transfer to same sector or non livestock destination`() {
        val history = pastureAHistory(10L)
        assertEquals(
            LivestockError.SAME_TRANSFER_SECTORS,
            rejected(
                plan(
                    LivestockCommand.Transfer(
                        opId(2),
                        day(2),
                        pastureA.id,
                        pastureA.id,
                        mapOf(CattleCategory.COW to 1L),
                    ),
                    history = history,
                ),
            ).error,
        )
        listOf(cropSector.id, lagoon.id).forEach { invalidTarget ->
            val result =
                plan(
                    LivestockCommand.Transfer(
                        opId(3),
                        day(2),
                        pastureA.id,
                        invalidTarget,
                        mapOf(CattleCategory.COW to 1L),
                    ),
                    history = history,
                )
            assertEquals(LivestockError.INELIGIBLE_SECTOR, rejected(result).error)
            assertEquals(invalidTarget, rejected(result).sectorId)
        }
    }

    @Test
    fun `rejects transfer to missing destination and reclassification to same category`() {
        val history = pastureAHistory(10L)
        val unknownTarget = requireNotNull(SectorId.parse("missing"))
        assertEquals(
            LivestockError.SECTOR_NOT_FOUND,
            rejected(
                plan(
                    LivestockCommand.Transfer(
                        opId(4),
                        day(2),
                        pastureA.id,
                        unknownTarget,
                        mapOf(CattleCategory.COW to 1L),
                    ),
                    history = history,
                ),
            ).error,
        )
        val same =
            plan(
                LivestockCommand.Reclassification(
                    opId(5),
                    day(2),
                    pastureA.id,
                    CattleCategory.COW,
                    CattleCategory.COW,
                    1L,
                ),
                history = history,
            )
        assertEquals(LivestockError.SAME_CATEGORY, rejected(same).error)
    }
}
