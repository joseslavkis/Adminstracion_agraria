package com.joseslavkis.agro.mobile.core.domain.livestock

import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertTrue

abstract class LivestockDomainFixture {
    protected val today = LocalDate.of(2026, 12, 31)
    protected val recorded = Instant.parse("2026-12-31T15:00:00Z")
    protected val pastureA = sector("pasture-a", "field-1", SectorClassification.LIVESTOCK)
    protected val pastureB = sector("pasture-b", "field-1", SectorClassification.LIVESTOCK)
    protected val cropSector = sector("crop", "field-1", SectorClassification.AGRICULTURAL)
    protected val lagoon = sector("lagoon", "field-1", SectorClassification.NON_PRODUCTIVE)
    protected val pastureC = sector("pasture-c", "field-2", SectorClassification.LIVESTOCK)
    protected val pastureAg = sector("pasture-ag", "field-ag", SectorClassification.LIVESTOCK)
    protected val field1 = field("field-1", FieldActivities(agriculture = true, livestock = true))
    protected val field2 = field("field-2", FieldActivities(agriculture = false, livestock = true))
    protected val agField = field("field-ag", FieldActivities(agriculture = true, livestock = false))

    protected val contextSectors =
        listOf(pastureA, pastureB, cropSector, lagoon, pastureC, pastureAg).associateBy { it.id }
    protected val contextFields = listOf(field1, field2, agField).associateBy { it.id }

    protected fun pastureAHistory(head: Long): List<LivestockLedgerRow> =
        ledgerRows(
            planned(
                plan(
                    LivestockCommand.InitialLoad(
                        opId(1),
                        day(1),
                        pastureA.id,
                        allQuantities(vacas = head),
                    ),
                ),
            ),
            1L,
        )

    protected fun plannedTransfer(
        id: CattleOperationId,
        from: SectorId,
        to: SectorId,
        head: Long,
        history: List<LivestockLedgerRow>,
    ): LivestockPlan =
        planned(
            plan(
                LivestockCommand.Transfer(id, day(2), from, to, mapOf(CattleCategory.COW to head)),
                history,
            ),
        )

    protected fun plan(
        command: LivestockCommand,
        history: List<LivestockLedgerRow> = emptyList(),
        targetEntries: List<LivestockEntry>? = null,
        linkedOperationExists: Boolean = true,
    ): LivestockPlanResult =
        planLivestockOperation(
            command,
            LivestockPlanningContext(
                sectors = contextSectors,
                fields = contextFields,
                sectorHistory = history,
                targetEntries = targetEntries,
                linkedOperationExists = linkedOperationExists,
                today = today,
            ),
        )

    protected fun planned(result: LivestockPlanResult): LivestockPlan {
        assertTrue(result is LivestockPlanResult.Planned, "Expected Planned, got $result")
        return result.plan
    }

    protected fun rejected(result: LivestockPlanResult): LivestockPlanResult.Rejected {
        assertTrue(result is LivestockPlanResult.Rejected, "Expected Rejected, got $result")
        return result
    }

    protected fun ledgerRows(
        plan: LivestockPlan,
        sequence: Long,
    ): List<LivestockLedgerRow> =
        plan.entries.map {
            LivestockLedgerRow(plan.operationId, it.sectorId, it.category, it.deltaHead, plan.effectiveOn, sequence)
        }

    protected fun allQuantities(
        vacas: Long = 0L,
        novillos: Long = 0L,
        terneros: Long = 0L,
    ): Map<CattleCategory, Long> =
        mapOf(
            CattleCategory.COW to vacas,
            CattleCategory.HEIFER to 0L,
            CattleCategory.STEER to novillos,
            CattleCategory.YOUNG_STEER to 0L,
            CattleCategory.MALE_CALF to terneros,
            CattleCategory.FEMALE_CALF to 0L,
            CattleCategory.BULL to 0L,
        )

    protected fun opId(n: Long): CattleOperationId = requireNotNull(CattleOperationId.parse("op-$n"))

    protected fun day(n: Long): LocalDate = today.minusDays(30 - n)

    protected fun field(
        id: String,
        activities: FieldActivities,
    ): Field {
        val fieldId = requireNotNull(FieldId.parse(id))
        return Field.create(
            fieldId,
            FieldValues(
                requireNotNull(FieldName.parse("Campo $id")),
                requireNotNull(Hectares.parse("100")),
                activities,
            ),
            recorded,
            FieldBoundary.create(
                listOf(
                    GeoPoint(-34.01, -58.01),
                    GeoPoint(-34.01, -57.99),
                    GeoPoint(-33.99, -57.99),
                    GeoPoint(-33.99, -58.01),
                ),
            ),
        )
    }

    protected fun sector(
        id: String,
        fieldId: String,
        classification: SectorClassification,
    ): FieldSector {
        val lonOffset = (id.hashCode() % 50) * 0.0001
        val shell =
            listOf(
                GeoPoint(-34.0, -58.0 + lonOffset),
                GeoPoint(-34.0, -57.999 + lonOffset),
                GeoPoint(-33.999, -57.999 + lonOffset),
            )
        return FieldSector(
            requireNotNull(SectorId.parse(id)),
            requireNotNull(FieldId.parse(fieldId)),
            classification,
            null,
            requireNotNull(SectorGeometry.create(listOf(SectorPolygon(shell)))),
            recorded,
            recorded,
        )
    }
}
