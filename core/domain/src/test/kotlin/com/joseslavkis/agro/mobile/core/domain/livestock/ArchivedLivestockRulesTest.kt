package com.joseslavkis.agro.mobile.core.domain.livestock

import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ArchivedLivestockRulesTest : LivestockDomainFixture() {
    private val archivedPastureA =
        sector("archived-pasture-a", "field-1", SectorClassification.LIVESTOCK).copy(archived = true)
    private val archivedPastureC =
        sector("archived-pasture-c", "field-2", SectorClassification.LIVESTOCK).copy(archived = true)

    @Test
    @Suppress("LongMethod")
    fun `every livestock command rejects an archived sector as ineligible`() {
        val sectors =
            contextSectors +
                mapOf(archivedPastureA.id to archivedPastureA, archivedPastureC.id to archivedPastureC)
        val cases: List<Pair<LivestockCommand, SectorId>> =
            listOf(
                LivestockCommand.InitialLoad(
                    opId(1),
                    day(1),
                    archivedPastureA.id,
                    allQuantities(vacas = 5),
                ) to archivedPastureA.id,
                LivestockCommand.Addition(
                    opId(2),
                    day(2),
                    archivedPastureA.id,
                    mapOf(CattleCategory.COW to 5L),
                ) to archivedPastureA.id,
                LivestockCommand.Transfer(
                    opId(3),
                    day(2),
                    archivedPastureA.id,
                    pastureB.id,
                    mapOf(CattleCategory.COW to 5L),
                ) to archivedPastureA.id,
                LivestockCommand.Transfer(
                    opId(4),
                    day(2),
                    pastureA.id,
                    archivedPastureA.id,
                    mapOf(CattleCategory.COW to 5L),
                ) to archivedPastureA.id,
                LivestockCommand.Transfer(
                    opId(5),
                    day(2),
                    pastureA.id,
                    archivedPastureC.id,
                    mapOf(CattleCategory.COW to 5L),
                ) to archivedPastureC.id,
                LivestockCommand.Reclassification(
                    opId(6),
                    day(2),
                    archivedPastureA.id,
                    CattleCategory.COW,
                    CattleCategory.STEER,
                    1L,
                ) to archivedPastureA.id,
                LivestockCommand.Mortality(
                    opId(7),
                    day(2),
                    archivedPastureA.id,
                    mapOf(CattleCategory.COW to 5L),
                ) to archivedPastureA.id,
                LivestockCommand.RecountCorrection(
                    opId(8),
                    day(2),
                    archivedPastureA.id,
                    mapOf(CattleCategory.COW to 5L),
                    correctsOperationId = opId(1),
                ) to archivedPastureA.id,
                LivestockCommand.OperationCorrection(
                    opId(9),
                    day(2),
                    targetOperationId = opId(1),
                ) to archivedPastureA.id,
            )
        for ((command, expectedSector) in cases) {
            val targetEntries =
                if (command is LivestockCommand.OperationCorrection) {
                    listOf(LivestockEntry(archivedPastureA.id, archivedPastureA.fieldId, CattleCategory.COW, 5L))
                } else {
                    null
                }
            val rejection = rejected(planWith(command, sectors = sectors, targetEntries = targetEntries))
            assertEquals(LivestockError.INELIGIBLE_SECTOR, rejection.error, command.toString())
            assertEquals(expectedSector, rejection.sectorId, command.toString())
        }
    }

    @Test
    fun `active livestock sectors remain eligible for additions mortality and corrections`() {
        val history = pastureAHistory(10L)
        val addition =
            planned(
                planWith(
                    LivestockCommand.Addition(opId(20), day(2), pastureA.id, mapOf(CattleCategory.COW to 2L)),
                    history = history,
                ),
            )
        assertEquals(LivestockMovementType.ADDITION, addition.type)
        val mortality =
            planned(
                planWith(
                    LivestockCommand.Mortality(opId(21), day(2), pastureA.id, mapOf(CattleCategory.COW to 2L)),
                    history = history,
                ),
            )
        assertEquals(LivestockMovementType.MORTALITY, mortality.type)
        val recount =
            planned(
                planWith(
                    LivestockCommand.RecountCorrection(opId(22), day(2), pastureA.id, mapOf(CattleCategory.COW to 12L)),
                    history = history,
                ),
            )
        assertEquals(LivestockMovementType.ADJUSTMENT, recount.type)
    }

    @Test
    fun `archived sectors are never transfer destinations and cannot originate transfers`() {
        val all = listOf(pastureA, archivedPastureA, pastureB, cropSector, pastureC, archivedPastureC)
        assertEquals(listOf(pastureA, pastureB), eligibleLivestockSectors(field1, all))
        val options = transferDestinationOptions(pastureA, listOf(field1, field2), all)
        assertEquals(listOf(pastureB), options.sameFieldSectors)
        assertEquals(listOf(TransferFieldOption(field2, listOf(pastureC))), options.otherFieldOptions)
        assertTrue(options.hasAnyDestination)

        val fromArchived = transferDestinationOptions(archivedPastureA, listOf(field1, field2), all)
        assertTrue(fromArchived.sameFieldSectors.isEmpty())
        assertTrue(fromArchived.otherFieldOptions.isEmpty())
        assertFalse(fromArchived.hasAnyDestination)
        assertFailsWith<IllegalArgumentException> { TransferFieldOption(field1, listOf(archivedPastureA)) }
    }

    @Test
    fun `summarizeLivestockScope excludes archived sectors from area head density and partial flags`() {
        val active = pastureA
        val archived = largeArchivedSector("archived-big")
        assertTrue(archived.areaSquareMeters > active.areaSquareMeters * 100)
        val stock =
            mapOf(
                active.id to
                    SectorLivestockStock(
                        active.id,
                        active.fieldId,
                        mapOf(CattleCategory.COW to 200L),
                        setOf(CattleCategory.COW),
                        hasBaseline = true,
                    ),
                archived.id to
                    SectorLivestockStock(
                        archived.id,
                        archived.fieldId,
                        mapOf(CattleCategory.COW to 900L),
                        setOf(CattleCategory.COW),
                        hasBaseline = false,
                    ),
            )
        val summary = summarizeLivestockScope(listOf(active, archived), stock)
        assertEquals(200L, summary.head)
        assertEquals(mapOf(CattleCategory.COW to 200L), summary.byCategory)
        assertEquals(active.areaSquareMeters, summary.areaSquareMeters, 0.001)
        val density = assertIs<LivestockDensity.Available>(summary.density)
        assertEquals(200L * 10_000.0 / active.areaSquareMeters, density.headsPerHectare, 1e-9)
        assertFalse(summary.hasUnrecordedSectors)
        assertFalse(summary.isPartial)
    }

    @Test
    fun `scope with only archived sectors has no area no density and no pending records`() {
        val archived = largeArchivedSector("archived-only")
        val summary = summarizeLivestockScope(listOf(archived), emptyMap())
        assertEquals(0L, summary.head)
        assertEquals(0.0, summary.areaSquareMeters, 0.0)
        assertTrue(summary.byCategory.isEmpty())
        assertIs<LivestockDensity.Unavailable>(summary.density)
        assertFalse(summary.hasUnrecordedSectors)
        assertFalse(summary.isPartial)
    }

    @Test
    fun `archived sector history stays addressable and does not interfere with active planning`() {
        val filter =
            LivestockHistoryFilter(
                sectorId = archivedPastureA.id,
                fromInclusive = day(1),
                toInclusive = day(2),
            )
        assertEquals(archivedPastureA.id, filter.sectorId)
        val history =
            pastureAHistory(10L) +
                LivestockLedgerRow(opId(30), archivedPastureA.id, CattleCategory.COW, 0L, day(1), 2L)
        val addition =
            planned(
                planWith(
                    LivestockCommand.Addition(opId(31), day(2), pastureA.id, mapOf(CattleCategory.COW to 5L)),
                    history = history,
                ),
            )
        assertEquals(LivestockMovementType.ADDITION, addition.type)
        assertEquals(5L, addition.entries.single().deltaHead)
    }

    private fun planWith(
        command: LivestockCommand,
        sectors: Map<SectorId, FieldSector> = contextSectors,
        history: List<LivestockLedgerRow> = emptyList(),
        targetEntries: List<LivestockEntry>? = null,
    ): LivestockPlanResult =
        planLivestockOperation(
            command,
            LivestockPlanningContext(
                sectors = sectors,
                fields = contextFields,
                sectorHistory = history,
                targetEntries = targetEntries,
                linkedOperationExists = true,
                today = today,
            ),
        )

    private fun largeArchivedSector(id: String): FieldSector {
        val shell =
            listOf(
                GeoPoint(-34.0, -58.0),
                GeoPoint(-34.0, -57.9),
                GeoPoint(-33.9, -57.9),
                GeoPoint(-33.9, -58.0),
            )
        return FieldSector(
            requireNotNull(SectorId.parse(id)),
            field1.id,
            SectorClassification.LIVESTOCK,
            null,
            requireNotNull(SectorGeometry.create(listOf(SectorPolygon(shell)))),
            recorded,
            recorded,
            archived = true,
        )
    }
}
