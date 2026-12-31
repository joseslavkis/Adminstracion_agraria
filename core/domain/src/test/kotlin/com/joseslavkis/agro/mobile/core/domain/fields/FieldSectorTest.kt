package com.joseslavkis.agro.mobile.core.domain.fields

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FieldSectorTest {
    private val time = Instant.parse("2026-12-30T12:00:00Z")
    private val fieldId = assertNotNull(FieldId.parse("field"))
    private val boundary = assertNotNull(FieldBoundary.create(box(0, 0, 10, 10)))

    @Test
    fun editingAllMutableValuesPreservesIdentityOwnershipAndCreation() {
        val before = sector("lagoon", SectorClassification.NON_PRODUCTIVE)
        val name = assertNotNull(SectorName.parse("Lote norte"))
        val geometry = shape(box(2, 2, 4, 4))
        val later = time.plusSeconds(1)
        val edited = before.edited(SectorClassification.AGRICULTURAL, name, geometry, later)
        assertEquals(before.id, edited.id)
        assertEquals(before.fieldId, edited.fieldId)
        assertEquals(time, edited.createdAt)
        assertEquals(later, edited.modifiedAt)
        assertEquals(SectorClassification.AGRICULTURAL, edited.classification)
        assertEquals(name, edited.name)
        assertEquals(geometry, edited.geometry)
        assertEquals(geometry.areaSquareMeters, edited.areaSquareMeters)
        assertEquals(edited, edited.edited(edited.classification, edited.name, edited.geometry, later.plusSeconds(1)))
        assertEquals(later, edited.edited(edited.classification, null, edited.geometry, time).modifiedAt)
        assertFailsWith<IllegalArgumentException> { edited.copy(modifiedAt = time.minusSeconds(1)) }
    }

    @Test
    fun agriculturalLivestockAndMixedFieldsCanContainPartialCompatibleSectors() {
        val agricultural = sector("lot", SectorClassification.AGRICULTURAL)
        val livestock = sector("pasture", SectorClassification.LIVESTOCK, shape(box(2, 0, 4, 2)))
        val lagoon = sector("lagoon", SectorClassification.NON_PRODUCTIVE, shape(box(4, 0, 6, 2)))
        val fieldKinds =
            listOf(
                FieldActivities(agriculture = true, livestock = false) to listOf(agricultural, lagoon),
                FieldActivities(agriculture = false, livestock = true) to listOf(livestock, lagoon),
                FieldActivities(agriculture = true, livestock = true) to listOf(agricultural, livestock, lagoon),
            )
        for ((activities, sectors) in fieldKinds) {
            val field = field(activities)
            assertTrue(validateFieldSectors(field, sectors).isEmpty())
            assertTrue(validateFieldSectors(field.copy(boundary = null), emptyList()).isEmpty())
        }
    }

    @Test
    fun identifiesTheAffectedSectorAfterClassificationAndPerimeterChanges() {
        val livestock = sector("pasture", SectorClassification.LIVESTOCK)
        val lagoon = sector("lagoon", SectorClassification.NON_PRODUCTIVE, shape(box(8, 8, 10, 10)))
        val mixed = field(FieldActivities(agriculture = true, livestock = true))
        val agriculture = mixed.copy(activities = FieldActivities(agriculture = true, livestock = false))
        val reduced = mixed.copy(boundary = FieldBoundary.create(box(0, 0, 6, 6)))
        assertEquals(
            listOf(rejected(livestock, SectorProblem.INCOMPATIBLE_CLASSIFICATION)),
            validateFieldSectors(agriculture, listOf(livestock, lagoon)),
        )
        assertEquals(
            listOf(rejected(lagoon, SectorProblem.OUTSIDE_PERIMETER)),
            validateFieldSectors(reduced, listOf(livestock, lagoon)),
        )
        assertEquals(
            listOf(
                rejected(livestock, SectorProblem.MISSING_PERIMETER),
                rejected(lagoon, SectorProblem.MISSING_PERIMETER),
            ),
            validateFieldSectors(mixed.copy(boundary = null), listOf(livestock, lagoon)),
        )
    }

    @Test
    fun rejectsForeignOwnersAndDuplicateIdsBeforeComparingTheirGeometries() {
        val sector = sector("lot", SectorClassification.AGRICULTURAL)
        val foreign =
            sector.copy(
                fieldId = assertNotNull(FieldId.parse("other")),
                id = assertNotNull(SectorId.parse("other")),
            )
        val mixed = field(FieldActivities(agriculture = true, livestock = true))
        assertEquals(
            listOf(rejected(sector, SectorProblem.DUPLICATE_ID), rejected(foreign, SectorProblem.WRONG_FIELD)),
            validateFieldSectors(mixed, listOf(sector, sector, foreign)),
        )
    }

    @Test
    fun rejectsAreaOverlapEvenWithTheSameClassificationButAllowsSharedEdges() {
        val first = sector("first", SectorClassification.AGRICULTURAL)
        val touching = sector("touching", SectorClassification.AGRICULTURAL, shape(box(2, 0, 4, 2)))
        val overlapping = sector("overlap", SectorClassification.AGRICULTURAL, shape(box(1, 0, 3, 2)))
        val mixed = field(FieldActivities(agriculture = true, livestock = true))
        assertTrue(validateFieldSectors(mixed, listOf(first, touching)).isEmpty())
        assertEquals(
            listOf(
                SectorPartitionIssue.Overlap(first.id, overlapping.id),
                SectorPartitionIssue.Overlap(touching.id, overlapping.id),
            ),
            validateFieldSectors(mixed, listOf(first, touching, overlapping)),
        )
    }

    private fun rejected(
        sector: FieldSector,
        problem: SectorProblem,
    ) = SectorPartitionIssue.Invalid(sector.id, problem)

    private fun sector(
        id: String,
        classification: SectorClassification,
        geometry: SectorGeometry = shape(box(0, 0, 2, 2)),
    ) = FieldSector(assertNotNull(SectorId.parse(id)), fieldId, classification, null, geometry, time, time)

    private fun field(activities: FieldActivities) =
        Field.create(
            fieldId,
            FieldValues(assertNotNull(FieldName.parse("Campo")), assertNotNull(Hectares.parse("12")), activities),
            time,
            boundary,
        )

    private fun shape(ring: List<GeoPoint>): SectorGeometry =
        assertNotNull(
            SectorGeometry.create(listOf(SectorPolygon(ring))),
        )

    private fun box(
        left: Int,
        bottom: Int,
        right: Int,
        top: Int,
    ): List<GeoPoint> =
        listOf(
            GeoPoint(bottom * 0.001, left * 0.001),
            GeoPoint(bottom * 0.001, right * 0.001),
            GeoPoint(top * 0.001, right * 0.001),
            GeoPoint(top * 0.001, left * 0.001),
        )
}
