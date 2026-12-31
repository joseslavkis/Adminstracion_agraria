@file:Suppress("MaxLineLength")

package com.joseslavkis.agro.mobile.livestock.history

import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockEntry
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockMovementType
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockOperation
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LivestockHistoryFormattersTest {
    private val names =
        HistoryNames(
            fieldNames = mapOf(fieldIdOf("f1") to "Campo Norte", fieldIdOf("f2") to "Campo Sur"),
            sectorNames =
                mapOf(
                    sectorIdOf("a1") to "Lote 1",
                    sectorIdOf("a2") to "Lote 2",
                    sectorIdOf("b1") to "Lote 3",
                ),
        )

    private fun describe(
        operation: LivestockOperation,
        scope: LivestockHistoryScope = LivestockHistoryScope.Global,
        labels: HistoryNames = names,
    ): HistoryOperationCard = describeOperation(operation, scope, labels)

    @Test
    fun `date label is day month year`() {
        assertEquals("30/12/2026", historyDateLabel(LocalDate.of(2026, 12, 30)))
    }

    @Test
    fun `initial load omits zero categories and summarizes total`() {
        val entries =
            listOf(
                entry("f1", "a1", CattleCategory.COW, 3),
                entry("f1", "a1", CattleCategory.HEIFER, 2),
                entry("f1", "a1", CattleCategory.STEER, 0),
                entry("f1", "a1", CattleCategory.YOUNG_STEER, 0),
                entry("f1", "a1", CattleCategory.MALE_CALF, 0),
                entry("f1", "a1", CattleCategory.FEMALE_CALF, 0),
                entry("f1", "a1", CattleCategory.BULL, 0),
            )
        val card = describe(operation("op1", LivestockMovementType.INITIAL_LOAD, entries))

        assertEquals("Carga inicial", card.title)
        assertEquals("Campo Norte · Lote 1", card.location)
        assertEquals("Total: 5 cabezas", card.summary)
        assertEquals(listOf("3 vacas", "2 vaquillonas"), card.quantities)
        assertNull(card.direction)
        assertNull(card.correctsOperationId)
        assertTrue(card.canCorrect)
        assertEquals("30/12/2026", card.date)
    }

    @Test
    fun `initial load all zero shows a note instead of rows of zeros`() {
        val entries = CattleCategory.entries.map { entry("f1", "a1", it, 0) }
        val card = describe(operation("op1", LivestockMovementType.INITIAL_LOAD, entries))

        assertEquals("Sin existencias cargadas.", card.summary)
        assertTrue(card.quantities.isEmpty())
    }

    @Test
    fun `addition and mortality label and summarize amounts`() {
        val addition =
            describe(
                operation(
                    "op1",
                    LivestockMovementType.ADDITION,
                    listOf(entry("f1", "a1", CattleCategory.COW, 1), entry("f1", "a1", CattleCategory.BULL, 2)),
                ),
            )
        assertEquals("Incorporación", addition.title)
        assertEquals("Total: 3 cabezas", addition.summary)
        assertEquals(listOf("1 vaca", "2 toros"), addition.quantities)

        val mortality =
            describe(
                operation("op2", LivestockMovementType.MORTALITY, listOf(entry("f1", "a1", CattleCategory.COW, -2))),
            )
        assertEquals("Mortandad", mortality.title)
        assertEquals("Total: 2 cabezas", mortality.summary)
        assertEquals(listOf("2 vacas"), mortality.quantities)
        assertNull(mortality.correctsOperationId)
    }

    @Test
    fun `reclassification shows from category to category with head`() {
        val entries =
            listOf(
                entry("f1", "a1", CattleCategory.YOUNG_STEER, -5),
                entry("f1", "a1", CattleCategory.STEER, 5),
            )
        val card =
            describe(operation("op1", LivestockMovementType.RECLASSIFICATION, entries), LivestockHistoryScope.FieldScope(fieldIdOf("f1")))
        assertEquals("Reclasificación", card.title)
        assertEquals("Campo Norte · Lote 1", card.location)
        assertEquals(listOf("5 novillitos → novillos"), card.quantities)

        val singular =
            describe(
                operation(
                    "op2",
                    LivestockMovementType.RECLASSIFICATION,
                    listOf(
                        entry("f1", "a1", CattleCategory.MALE_CALF, -1),
                        entry("f1", "a1", CattleCategory.YOUNG_STEER, 1),
                    ),
                ),
            )
        assertEquals(listOf("1 ternero → novillito"), singular.quantities)
    }

    @Test
    fun `recount adjustment shows signed differences without correction link`() {
        val entries =
            listOf(
                entry("f1", "a1", CattleCategory.COW, 2),
                entry("f1", "a1", CattleCategory.HEIFER, -1),
            )
        val card = describe(operation("op1", LivestockMovementType.ADJUSTMENT, entries))
        assertEquals("Ajuste de recuento", card.title)
        assertEquals("Total: 3 cabezas", card.summary)
        assertEquals(listOf("+2 vacas", "-1 vaquillona"), card.quantities)
        assertNull(card.correctsOperationId)
    }

    @Test
    fun `linked adjustment shows correction label and operation link`() {
        val linkedId = opIdOf("original-1")
        val entries = listOf(entry("f1", "a1", CattleCategory.COW, -2))
        val card =
            describe(
                operation("op2", LivestockMovementType.ADJUSTMENT, entries, correctsOperationId = linkedId),
            )
        assertEquals("Corrección", card.title)
        assertEquals(linkedId, card.correctsOperationId)
        assertEquals(listOf("-2 vacas"), card.quantities)
        assertTrue(card.canCorrect)
    }

    @Test
    fun `operation without entries cannot be corrected`() {
        val card = describe(operation("op1", LivestockMovementType.ADDITION, emptyList()))
        assertNull(card.location)
        assertFalse(card.canCorrect)
    }

    @Test
    fun `transfer pairs categories and shows both endpoints once`() {
        val entries =
            listOf(
                entry("f1", "a1", CattleCategory.HEIFER, -1),
                entry("f1", "a1", CattleCategory.COW, -3),
                entry("f2", "b1", CattleCategory.COW, 3),
                entry("f2", "b1", CattleCategory.HEIFER, 1),
            )
        val card = describe(operation("op1", LivestockMovementType.TRANSFER, entries))
        assertEquals("Traslado", card.title)
        assertEquals("Campo Norte · Lote 1 → Campo Sur · Lote 3", card.location)
        assertEquals(listOf("3 vacas", "1 vaquillona"), card.quantities)
        assertNull(card.direction)
        assertTrue(card.canCorrect)
    }

    @Test
    fun `transfer direction changes with sector scope`() {
        val entries =
            listOf(
                entry("f1", "a1", CattleCategory.COW, -3),
                entry("f1", "a1", CattleCategory.HEIFER, -1),
                entry("f2", "b1", CattleCategory.COW, 3),
                entry("f2", "b1", CattleCategory.HEIFER, 1),
            )
        val transfer = operation("op1", LivestockMovementType.TRANSFER, entries)

        val origin = describe(transfer, LivestockHistoryScope.SectorScope(sectorIdOf("a1")))
        assertEquals("Salen 4 cabezas", origin.direction)
        assertEquals("Campo Norte · Lote 1 → Campo Sur · Lote 3", origin.location)

        val destination = describe(transfer, LivestockHistoryScope.SectorScope(sectorIdOf("b1")))
        assertEquals("Entran 4 cabezas", destination.direction)
        assertEquals(listOf("3 vacas", "1 vaquillona"), destination.quantities)

        val unrelated = describe(transfer, LivestockHistoryScope.SectorScope(sectorIdOf("z9")))
        assertNull(unrelated.direction)
    }

    @Test
    fun `same field transfer shows sectors and net zero for field scope`() {
        val entries =
            listOf(
                entry("f1", "a1", CattleCategory.COW, -2),
                entry("f1", "a2", CattleCategory.COW, 2),
            )
        val card =
            describe(
                operation("op1", LivestockMovementType.TRANSFER, entries),
                LivestockHistoryScope.FieldScope(fieldIdOf("f1")),
            )
        assertEquals("Campo Norte · Lote 1 → Campo Norte · Lote 2", card.location)
        assertEquals("Sin cambios en el campo", card.direction)
        assertEquals(listOf("2 vacas"), card.quantities)
    }

    @Test
    fun `cross field transfer shows field direction in field scope`() {
        val entries =
            listOf(
                entry("f1", "a1", CattleCategory.COW, -2),
                entry("f2", "b1", CattleCategory.COW, 2),
            )
        val transfer = operation("op1", LivestockMovementType.TRANSFER, entries)
        val origin = describe(transfer, LivestockHistoryScope.FieldScope(fieldIdOf("f1")))
        val destination = describe(transfer, LivestockHistoryScope.FieldScope(fieldIdOf("f2")))

        assertEquals("Salen 2 cabezas del campo", origin.direction)
        assertEquals("Entran 2 cabezas al campo", destination.direction)
    }

    @Test
    fun `transfer compensation adjustment across sectors shows both locations and moved quantities`() {
        val linkedId = opIdOf("transfer-1")
        val entries =
            listOf(
                entry("f1", "a1", CattleCategory.COW, 3),
                entry("f1", "a1", CattleCategory.HEIFER, 1),
                entry("f2", "b1", CattleCategory.COW, -3),
                entry("f2", "b1", CattleCategory.HEIFER, -1),
            )
        val card =
            describe(
                operation("op2", LivestockMovementType.ADJUSTMENT, entries, correctsOperationId = linkedId),
            )
        assertEquals("Corrección", card.title)
        assertEquals("Campo Norte · Lote 1 y Campo Sur · Lote 3", card.location)
        assertEquals("Total: 4 cabezas", card.summary)
        assertEquals(listOf("3 vacas", "1 vaquillona"), card.quantities)
        assertEquals(linkedId, card.correctsOperationId)
    }

    @Test
    fun `missing field and sector names fall back without failing`() {
        val single =
            describe(
                operation("op1", LivestockMovementType.ADDITION, listOf(entry("gone-field", "gone-sector", CattleCategory.COW, 1))),
                labels = HistoryNames(),
            )
        assertEquals("Campo sin nombre · Sector sin nombre", single.location)

        val transfer =
            describe(
                operation(
                    "op2",
                    LivestockMovementType.TRANSFER,
                    listOf(
                        entry("f1", "gone-a", CattleCategory.COW, -1),
                        entry("f2", "b1", CattleCategory.COW, 1),
                    ),
                ),
                LivestockHistoryScope.SectorScope(sectorIdOf("gone-a")),
            )
        assertEquals("Campo Norte · Sector sin nombre → Campo Sur · Lote 3", transfer.location)
        assertEquals("Salen 1 cabeza", transfer.direction)
    }

    @Test
    fun `transfer with only one leg still renders gracefully`() {
        val partial = listOf(entry("f1", "a1", CattleCategory.COW, -2))
        val card = describe(operation("op1", LivestockMovementType.TRANSFER, partial), LivestockHistoryScope.SectorScope(sectorIdOf("a1")))
        assertEquals("Campo Norte · Lote 1", card.location)
        assertEquals("Salen 2 cabezas", card.direction)
        assertEquals(listOf("2 vacas"), card.quantities)
    }

    @Test
    fun `sector scope transfer direction uses singular head label`() {
        val entries: List<LivestockEntry> =
            listOf(entry("f1", "a1", CattleCategory.COW, -1), entry("f1", "a2", CattleCategory.COW, 1))
        val card = describe(operation("op1", LivestockMovementType.TRANSFER, entries), LivestockHistoryScope.SectorScope(sectorIdOf("a1")))
        assertEquals("Salen 1 cabeza", card.direction)
    }
}
