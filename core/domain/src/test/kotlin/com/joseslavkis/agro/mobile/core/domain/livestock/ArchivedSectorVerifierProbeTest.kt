@file:Suppress("LargeClass", "LongMethod", "TooManyFunctions")

package com.joseslavkis.agro.mobile.core.domain.livestock

import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Independent verifier probes for S6, S5 and S9 archived-sector planner and summary rules. */
class ArchivedSectorVerifierProbeTest : LivestockDomainFixture() {
    private val archivedA = pastureA.copy(archived = true)
    private val archivedC = pastureC.copy(archived = true)
    private val sectorsWithArchived =
        contextSectors + mapOf(archivedA.id to archivedA, archivedC.id to archivedC)

    @Test
    fun `all seven command families reject archived sector with INELIGIBLE_SECTOR before stock and baseline checks`() {
        val history =
            pastureAHistory(50L) +
                listOf(
                    LivestockLedgerRow(
                        operationId = opId(99),
                        sectorId = archivedA.id,
                        category = CattleCategory.COW,
                        deltaHead = 20L,
                        effectiveOn = day(2),
                        sequenceOrder = 2L,
                    ),
                )
        val targetMixed =
            listOf(
                LivestockEntry(pastureB.id, pastureB.fieldId, CattleCategory.COW, -5L),
                LivestockEntry(archivedA.id, archivedA.fieldId, CattleCategory.COW, 5L),
            )
        val commands: List<Pair<LivestockCommand, SectorId>> =
            listOf(
                LivestockCommand.InitialLoad(opId(201), day(3), archivedA.id, allQuantities(vacas = 5)) to
                    archivedA.id,
                LivestockCommand.Addition(opId(202), day(3), archivedA.id, mapOf(CattleCategory.COW to 1L)) to
                    archivedA.id,
                LivestockCommand.Transfer(
                    opId(203),
                    day(3),
                    archivedA.id,
                    pastureB.id,
                    mapOf(CattleCategory.COW to 1L),
                ) to
                    archivedA.id,
                LivestockCommand.Transfer(
                    opId(204),
                    day(3),
                    pastureB.id,
                    archivedA.id,
                    mapOf(CattleCategory.COW to 1L),
                ) to
                    archivedA.id,
                LivestockCommand.Transfer(
                    opId(205),
                    day(3),
                    pastureB.id,
                    archivedC.id,
                    mapOf(CattleCategory.COW to 1L),
                ) to
                    archivedC.id,
                LivestockCommand.Reclassification(
                    opId(206),
                    day(3),
                    archivedA.id,
                    CattleCategory.COW,
                    CattleCategory.HEIFER,
                    2L,
                ) to archivedA.id,
                LivestockCommand.Mortality(opId(207), day(3), archivedA.id, mapOf(CattleCategory.COW to 1L)) to
                    archivedA.id,
                LivestockCommand.RecountCorrection(
                    opId(208),
                    day(3),
                    archivedA.id,
                    mapOf(CattleCategory.COW to 99L),
                ) to
                    archivedA.id,
            )
        for ((command, expectedSector) in commands) {
            val result =
                planLivestockOperation(
                    command,
                    LivestockPlanningContext(
                        sectors = sectorsWithArchived,
                        fields = contextFields,
                        sectorHistory = history,
                        targetEntries = null,
                        linkedOperationExists = true,
                        today = today,
                    ),
                )
            val rejection = assertIs<LivestockPlanResult.Rejected>(result, "command=$command")
            assertEquals(LivestockError.INELIGIBLE_SECTOR, rejection.error, "command=$command")
            assertEquals(expectedSector, rejection.sectorId, "command=$command")
        }
        val correction =
            planLivestockOperation(
                LivestockCommand.OperationCorrection(opId(209), day(3), opId(1)),
                LivestockPlanningContext(
                    sectors = sectorsWithArchived,
                    fields = contextFields,
                    sectorHistory = history,
                    targetEntries = targetMixed,
                    linkedOperationExists = true,
                    today = today,
                ),
            )
        assertEquals(LivestockError.INELIGIBLE_SECTOR, rejected(correction).error)
    }

    @Test
    fun `sectorCheck precedes quantity and recount guards but not parameter or future-date guards`() {
        val context =
            LivestockPlanningContext(
                sectors = sectorsWithArchived,
                fields = contextFields,
                sectorHistory = pastureAHistory(10L),
                linkedOperationExists = false,
                today = today,
            )
        // positiveQuantities delegates to sectorCheck first: even malformed quantities yield INELIGIBLE_SECTOR.
        val malformedQuantities =
            listOf(
                LivestockCommand.Addition(opId(301), day(3), archivedA.id, emptyMap()),
                LivestockCommand.Addition(opId(302), day(3), archivedA.id, mapOf(CattleCategory.COW to 0L)),
                LivestockCommand.Mortality(opId(303), day(3), archivedA.id, mapOf(CattleCategory.COW to -4L)),
            )
        for (command in malformedQuantities) {
            assertEquals(LivestockError.INELIGIBLE_SECTOR, rejected(planLivestockOperation(command, context)).error)
        }
        // Recount equal to current head and without correction link would otherwise be NO_CHANGES.
        val noChangeRecount =
            LivestockCommand.RecountCorrection(
                opId(304),
                day(3),
                archivedA.id,
                allQuantities(vacas = 10),
            )
        assertEquals(
            LivestockError.INELIGIBLE_SECTOR,
            rejected(planLivestockOperation(noChangeRecount, context)).error,
        )

        // Observed precedence of parameter/future guards in LivestockPlanner: still Rejected (never Planned).
        val precedenceCases =
            listOf(
                LivestockCommand.Addition(
                    opId(305),
                    today.plusDays(1),
                    archivedA.id,
                    mapOf(CattleCategory.COW to 1L),
                ) to
                    LivestockError.FUTURE_DATE,
                LivestockCommand.Transfer(
                    opId(306),
                    day(3),
                    archivedA.id,
                    archivedA.id,
                    mapOf(CattleCategory.COW to 1L),
                ) to LivestockError.SAME_TRANSFER_SECTORS,
                LivestockCommand.Reclassification(
                    opId(307),
                    day(3),
                    archivedA.id,
                    CattleCategory.COW,
                    CattleCategory.COW,
                    1L,
                ) to LivestockError.SAME_CATEGORY,
                LivestockCommand.Reclassification(
                    opId(308),
                    day(3),
                    archivedA.id,
                    CattleCategory.COW,
                    CattleCategory.STEER,
                    0L,
                ) to LivestockError.INVALID_QUANTITIES,
            )
        for ((command, expectedError) in precedenceCases) {
            val result = planLivestockOperation(command, context)
            assertTrue(result is LivestockPlanResult.Rejected, "Must never plan on archived: $command")
            assertEquals(expectedError, result.error, "command=$command")
        }
        // OperationCorrection with net-zero inverse entries still reports INELIGIBLE_SECTOR before NO_CHANGES.
        val zeroTarget =
            listOf(LivestockEntry(archivedA.id, archivedA.fieldId, CattleCategory.COW, 0L))
        val zeroCorrection =
            planLivestockOperation(
                LivestockCommand.OperationCorrection(opId(309), day(3), opId(1)),
                context.copy(targetEntries = zeroTarget),
            )
        assertEquals(LivestockError.INELIGIBLE_SECTOR, rejected(zeroCorrection).error)
    }

    @Test
    fun `destinations omit archived sectors and require confirmation to use the whole cleared field`() {
        val onlyArchivedField =
            field(
                "field-arch",
                com.joseslavkis.agro.mobile.core.domain.fields
                    .FieldActivities(false, true),
            )
        val archivedInOnlyField =
            sector(
                "only-archived",
                "field-arch",
                com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification.LIVESTOCK,
            ).copy(archived = true)
        val all = listOf(pastureA, pastureB, pastureC, archivedA, archivedC, archivedInOnlyField)
        assertEquals(listOf(pastureA, pastureB), eligibleLivestockSectors(field1, all))
        assertTrue(eligibleLivestockSectors(onlyArchivedField, all).isEmpty())

        val options =
            transferDestinationOptions(
                pastureA,
                listOf(field1, field2, onlyArchivedField, agField),
                all,
            )
        assertEquals(listOf(pastureB), options.sameFieldSectors)
        assertEquals(
            listOf(TransferFieldOption(field2, listOf(pastureC)), TransferFieldOption(onlyArchivedField, emptyList())),
            options.otherFieldOptions,
        )
        assertTrue(options.otherFieldOptions.last().requiresWholeFieldConfirmation)

        val archivedOrigin = transferDestinationOptions(archivedA, listOf(field1, field2), all)
        assertTrue(archivedOrigin.sameFieldSectors.isEmpty())
        assertTrue(archivedOrigin.otherFieldOptions.isEmpty())
        assertFalse(archivedOrigin.hasAnyDestination)
        assertFailsWith<IllegalArgumentException> { TransferFieldOption(field1, listOf(archivedA)) }
    }

    @Test
    fun `summary ignores nonzero and baseline-less stock on archived sectors and divides totals`() {
        val activeB =
            pastureB.copy(
                geometry =
                    requireNotNull(
                        com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry.create(
                            listOf(
                                com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon(
                                    listOf(
                                        com.joseslavkis.agro.mobile.core.domain.fields
                                            .GeoPoint(-34.0, -58.0),
                                        com.joseslavkis.agro.mobile.core.domain.fields
                                            .GeoPoint(-34.0, -57.99),
                                        com.joseslavkis.agro.mobile.core.domain.fields
                                            .GeoPoint(-33.99, -57.99),
                                        com.joseslavkis.agro.mobile.core.domain.fields
                                            .GeoPoint(-33.99, -58.0),
                                    ),
                                ),
                            ),
                        ),
                    ),
            )
        val hugeArchived =
            sector("archived-huge-distinct", "field-1", SectorClassification.LIVESTOCK).copy(archived = true)
        val stock =
            mapOf(
                pastureA.id to stockOf(pastureA, head = 100L, baseline = true),
                activeB.id to stockOf(activeB, head = 300L, baseline = true),
                hugeArchived.id to stockOf(hugeArchived, head = 9999L, baseline = false),
            )
        val summary = summarizeLivestockScope(listOf(pastureA, activeB, hugeArchived), stock)
        val expectedArea = pastureA.areaSquareMeters + activeB.areaSquareMeters
        assertEquals(400L, summary.head)
        assertEquals(400L, summary.byCategory.values.sum())
        assertEquals(expectedArea, summary.areaSquareMeters, 1e-6)
        val density = assertIs<LivestockDensity.Available>(summary.density)
        assertEquals(400L * 10_000.0 / expectedArea, density.headsPerHectare, 1e-9)
        assertFalse(summary.hasUnrecordedSectors)
        assertFalse(summary.isPartial)

        val onlyArchivedSummary = summarizeLivestockScope(listOf(hugeArchived), stock)
        assertEquals(0L, onlyArchivedSummary.head)
        assertEquals(0.0, onlyArchivedSummary.areaSquareMeters)
        assertIs<LivestockDensity.Unavailable>(onlyArchivedSummary.density)
        assertFalse(onlyArchivedSummary.hasUnrecordedSectors)
        assertFalse(onlyArchivedSummary.isPartial)
    }

    private fun stockOf(
        sector: FieldSector,
        head: Long,
        baseline: Boolean,
    ): SectorLivestockStock =
        SectorLivestockStock(
            sectorId = sector.id,
            fieldId = sector.fieldId,
            totals = mapOf(CattleCategory.COW to head),
            knownCategories = setOf(CattleCategory.COW),
            hasBaseline = baseline,
        )
}
