package com.joseslavkis.agro.mobile.core.domain.fields

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SectorArchivedValidationTest {
    private val time = Instant.parse("2026-12-31T12:00:00Z")
    private val fieldId = assertNotNull(FieldId.parse("field"))
    private val otherFieldId = assertNotNull(FieldId.parse("other"))

    @Test
    fun `new sectors are active by default and edits preserve archived state`() {
        val active = sector("active", SectorClassification.LIVESTOCK)
        val archived = active.copy(archived = true)
        assertFalse(active.archived)
        assertTrue(archived.archived)
        val name = assertNotNull(SectorName.parse("Potrero histórico"))
        val edited = archived.edited(SectorClassification.LIVESTOCK, name, shape(box(1, 1, 3, 3)), time.plusSeconds(1))
        assertTrue(edited.archived)
        assertEquals(archived.id, edited.id)
        assertEquals(archived.createdAt, edited.createdAt)
        assertEquals(time.plusSeconds(1), edited.modifiedAt)
        assertEquals(edited, edited.edited(edited.classification, edited.name, edited.geometry, time.plusSeconds(5)))
    }

    @Test
    fun `archived sector geometry never blocks active sectors on the same footprint`() {
        val field = field(FieldActivities(agriculture = true, livestock = true))
        val archived = sector("old", SectorClassification.LIVESTOCK, shape(box(0, 0, 4, 4)), archived = true)
        val replacement = sector("new", SectorClassification.AGRICULTURAL, shape(box(0, 0, 4, 4)))
        assertTrue(validateFieldSectors(field, listOf(archived, replacement)).isEmpty())
        val secondActive = sector("second", SectorClassification.AGRICULTURAL, shape(box(0, 0, 4, 4)))
        assertEquals(
            listOf(SectorPartitionIssue.Overlap(replacement.id, secondActive.id)),
            validateFieldSectors(field, listOf(archived, replacement, secondActive)),
        )
    }

    @Test
    @Suppress("LongMethod")
    fun `archived sectors are ignored for classification perimeter ownership and duplicates`() {
        val mixed = field(FieldActivities(agriculture = true, livestock = true))
        val agriculturalOnly = field(FieldActivities(agriculture = true, livestock = false))
        val archivedOutside =
            sector("outside", SectorClassification.LIVESTOCK, shape(box(20, 20, 22, 22)), archived = true)
        val archivedForeign =
            sector(
                "foreign",
                SectorClassification.LIVESTOCK,
                shape(box(0, 0, 2, 2)),
                archived = true,
                owner = otherFieldId,
            )
        val archived = sector("archived", SectorClassification.LIVESTOCK, shape(box(0, 0, 2, 2)), archived = true)
        assertTrue(validateFieldSectors(agriculturalOnly, listOf(archived)).isEmpty())
        assertTrue(validateFieldSectors(mixed.copy(boundary = null), listOf(archived)).isEmpty())
        assertTrue(validateFieldSectors(mixed, listOf(archivedOutside, archivedForeign, archived)).isEmpty())

        val activeOutside = sector("active-outside", SectorClassification.AGRICULTURAL, shape(box(20, 20, 22, 22)))
        assertEquals(
            listOf(SectorPartitionIssue.Invalid(activeOutside.id, SectorProblem.OUTSIDE_PERIMETER)),
            validateFieldSectors(mixed, listOf(archivedOutside, activeOutside)),
        )
        val activeLivestock = sector("active-livestock", SectorClassification.LIVESTOCK, shape(box(4, 0, 6, 2)))
        assertEquals(
            listOf(SectorPartitionIssue.Invalid(activeLivestock.id, SectorProblem.INCOMPATIBLE_CLASSIFICATION)),
            validateFieldSectors(agriculturalOnly, listOf(archived, activeLivestock)),
        )
    }

    private fun sector(
        id: String,
        classification: SectorClassification,
        geometry: SectorGeometry = shape(box(0, 0, 2, 2)),
        archived: Boolean = false,
        owner: FieldId = fieldId,
    ): FieldSector =
        FieldSector(
            id = assertNotNull(SectorId.parse(id)),
            fieldId = owner,
            classification = classification,
            name = null,
            geometry = geometry,
            createdAt = time,
            modifiedAt = time,
            archived = archived,
        )

    private fun field(activities: FieldActivities): Field =
        Field.create(
            fieldId,
            FieldValues(assertNotNull(FieldName.parse("Campo")), assertNotNull(Hectares.parse("12")), activities),
            time,
            assertNotNull(FieldBoundary.create(box(0, 0, 10, 10))),
        )

    private fun shape(ring: List<GeoPoint>): SectorGeometry {
        val polygons = listOf(SectorPolygon(ring))
        return assertNotNull(SectorGeometry.create(polygons))
    }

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
