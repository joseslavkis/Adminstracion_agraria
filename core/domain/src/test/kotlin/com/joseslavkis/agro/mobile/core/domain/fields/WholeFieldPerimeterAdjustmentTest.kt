package com.joseslavkis.agro.mobile.core.domain.fields

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WholeFieldPerimeterAdjustmentTest {
    private val time = Instant.parse("2027-01-02T12:00:00Z")
    private val fieldId = assertNotNull(FieldId.parse("field"))
    private val oldBoundary = boundary(0, 0, 10, 10)
    private val shrunkBoundary = boundary(0, 0, 6, 6)
    private val expandedBoundary = boundary(0, 0, 12, 12)

    @Test
    fun wholeFieldDefaultsFalseAndEditingPreservesTheExplicitFlagAndIdentity() {
        val wholeField = sector("whole", SectorClassification.LIVESTOCK, shape(0, 0, 10, 10), wholeField = true)
        val name = assertNotNull(SectorName.parse("Renombrado"))
        val moved = shape(0, 0, 5, 5)
        val edited = wholeField.edited(SectorClassification.LIVESTOCK, name, moved, time.plusSeconds(60))
        assertTrue(edited.wholeField)
        assertTrue(edited.id == wholeField.id)
        assertTrue(edited.fieldId == wholeField.fieldId)
        assertEquals(wholeField.createdAt, edited.createdAt)
        assertEquals(time.plusSeconds(60), edited.modifiedAt)
        assertEquals(name, edited.name)
        assertEquals(moved, edited.geometry)
        assertFalse(sector("manual", SectorClassification.LIVESTOCK, shape(0, 0, 2, 2)).wholeField)
    }

    @Test
    fun secondActiveWholeFieldSectorIsRejectedWhileAnArchivedOneIsIgnored() {
        val field = field(LIVESTOCK_ONLY)
        val whole = sector("whole", SectorClassification.LIVESTOCK, shape(0, 0, 10, 10), wholeField = true)
        val second = sector("second", SectorClassification.LIVESTOCK, shape(0, 0, 5, 5), wholeField = true)
        assertEquals(
            listOf(
                rejected(whole, SectorProblem.DUPLICATE_WHOLE_FIELD),
                rejected(second, SectorProblem.DUPLICATE_WHOLE_FIELD),
            ),
            validateFieldSectors(field, listOf(whole, second)),
        )
        val archived = second.copy(archived = true)
        assertTrue(validateFieldSectors(field, listOf(whole, archived)).isEmpty())

        val manual = sector("manual", SectorClassification.LIVESTOCK, shape(8, 8, 10, 10))
        val explicit = sector("explicit", SectorClassification.LIVESTOCK, shape(0, 0, 6, 6), wholeField = true)
        assertTrue(validateFieldSectors(field, listOf(manual, explicit)).isEmpty())
    }

    @Test
    fun adjustmentOffersOnlyTheExplicitWholeFieldSectorCoincidingWithTheOldPerimeter() {
        val field = field(LIVESTOCK_ONLY)
        val whole = sector("whole", SectorClassification.LIVESTOCK, shape(0, 0, 10, 10), wholeField = true)
        val proposed = field.copy(boundary = shrunkBoundary)
        val adjustment = assertNotNull(wholeFieldPerimeterAdjustment(field, proposed, listOf(whole)))
        assertEquals(whole.id, adjustment.sectorId)
        assertEquals(oldBoundary, adjustment.expectedBoundary)
        assertEquals(shrunkBoundary, adjustment.boundary)
        assertEquals(shape(0, 0, 6, 6), adjustment.geometry)

        val manual = sector("manual", SectorClassification.LIVESTOCK, shape(0, 0, 10, 10))
        assertNull(wholeFieldPerimeterAdjustment(field, proposed, listOf(manual)))

        val inset = sector("inset", SectorClassification.LIVESTOCK, shape(1, 1, 9, 9), wholeField = true)
        assertNull(wholeFieldPerimeterAdjustment(field, proposed, listOf(inset)))

        assertNull(wholeFieldPerimeterAdjustment(field, field.copy(boundary = expandedBoundary), listOf(whole)))
        assertNull(wholeFieldPerimeterAdjustment(field, field.copy(boundary = null), listOf(whole)))
        assertNull(wholeFieldPerimeterAdjustment(field.copy(boundary = null), proposed, listOf(whole)))
        assertNull(wholeFieldPerimeterAdjustment(field, field.copy(boundary = oldBoundary), listOf(whole)))
    }

    @Test
    fun adjustmentIsWithheldWhenTheLoneWholeFieldSectorIsNotLivestockOrOtherConflictsRemain() {
        val field = field(LIVESTOCK_ONLY)
        val agriculturalWhole =
            sector("whole", SectorClassification.AGRICULTURAL, shape(0, 0, 10, 10), wholeField = true)
        val proposed = field.copy(boundary = shrunkBoundary)
        assertNull(wholeFieldPerimeterAdjustment(field, proposed, listOf(agriculturalWhole)))

        val whole = sector("whole", SectorClassification.LIVESTOCK, shape(0, 0, 10, 10), wholeField = true)
        assertNull(wholeFieldPerimeterAdjustment(field, proposed.copy(activities = AGRICULTURE_ONLY), listOf(whole)))

        val archived = whole.copy(archived = true)
        val otherWhole = sector("other", SectorClassification.LIVESTOCK, shape(0, 0, 10, 10), wholeField = true)
        assertNull(wholeFieldPerimeterAdjustment(field, proposed, listOf(whole, otherWhole)))
        val manualCoincident = sector("manual", SectorClassification.LIVESTOCK, shape(0, 0, 10, 10))
        assertNull(wholeFieldPerimeterAdjustment(field, proposed, listOf(archived, manualCoincident)))
        assertNull(wholeFieldPerimeterAdjustment(field, proposed, listOf(whole.copy(wholeField = false))))
    }

    @Test
    fun geometryCoincidesOnlyWithTheExactNormalizedPerimeterRing() {
        val boundary = oldBoundary
        assertTrue(boundary.matchesGeometry(shape(0, 0, 10, 10)))
        assertFalse(boundary.matchesGeometry(shape(0, 0, 6, 6)))
        val rotatedRing =
            requireNotNull(
                SectorGeometry.create(
                    listOf(
                        SectorPolygon(
                            listOf(
                                GeoPoint(0.0, 0.01),
                                GeoPoint(0.01, 0.01),
                                GeoPoint(0.01, 0.0),
                                GeoPoint(0.0, 0.0),
                            ),
                        ),
                    ),
                ),
            )
        assertFalse(boundary.matchesGeometry(rotatedRing))
        val withHole =
            requireNotNull(
                SectorGeometry.create(
                    listOf(
                        SectorPolygon(
                            listOf(
                                GeoPoint(0.0, 0.0),
                                GeoPoint(0.0, 0.01),
                                GeoPoint(0.01, 0.01),
                                GeoPoint(0.01, 0.0),
                            ),
                            listOf(
                                listOf(
                                    GeoPoint(0.002, 0.002),
                                    GeoPoint(0.002, 0.004),
                                    GeoPoint(0.004, 0.004),
                                    GeoPoint(0.004, 0.002),
                                ),
                            ),
                        ),
                    ),
                ),
            )
        assertFalse(boundary.matchesGeometry(withHole))
    }

    private fun rejected(
        sector: FieldSector,
        problem: SectorProblem,
    ) = SectorPartitionIssue.Invalid(sector.id, problem)

    private fun sector(
        id: String,
        classification: SectorClassification,
        geometry: SectorGeometry,
        wholeField: Boolean = false,
    ) = FieldSector(
        id = assertNotNull(SectorId.parse(id)),
        fieldId = fieldId,
        classification = classification,
        name = null,
        geometry = geometry,
        createdAt = time,
        modifiedAt = time,
        wholeField = wholeField,
    )

    private fun field(activities: FieldActivities) =
        Field.create(
            fieldId,
            FieldValues(assertNotNull(FieldName.parse("Campo")), assertNotNull(Hectares.parse("12")), activities),
            time,
            oldBoundary,
        )

    private fun shape(
        left: Int,
        bottom: Int,
        right: Int,
        top: Int,
    ): SectorGeometry =
        requireNotNull(
            SectorGeometry.create(
                listOf(
                    SectorPolygon(
                        listOf(
                            GeoPoint(bottom * SCALE, left * SCALE),
                            GeoPoint(bottom * SCALE, right * SCALE),
                            GeoPoint(top * SCALE, right * SCALE),
                            GeoPoint(top * SCALE, left * SCALE),
                        ),
                    ),
                ),
            ),
        )

    private fun boundary(
        left: Int,
        bottom: Int,
        right: Int,
        top: Int,
    ): FieldBoundary =
        assertNotNull(
            FieldBoundary.create(
                listOf(
                    GeoPoint(bottom * SCALE, left * SCALE),
                    GeoPoint(bottom * SCALE, right * SCALE),
                    GeoPoint(top * SCALE, right * SCALE),
                    GeoPoint(top * SCALE, left * SCALE),
                ),
            ),
        )

    private companion object {
        // A 0.01° box keeps every fixture strictly inside the WGS84 limits used by the boundary validator.
        const val SCALE = 0.001
        val LIVESTOCK_ONLY = FieldActivities(agriculture = false, livestock = true)
        val AGRICULTURE_ONLY = FieldActivities(agriculture = true, livestock = false)
    }
}
