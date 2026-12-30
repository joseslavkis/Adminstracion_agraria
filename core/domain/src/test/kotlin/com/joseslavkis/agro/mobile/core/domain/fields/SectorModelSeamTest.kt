package com.joseslavkis.agro.mobile.core.domain.fields

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SectorModelSeamTest {
    private val time = Instant.parse("2026-12-30T12:00:00Z")
    private val fieldId = assertNotNull(FieldId.parse("field"))
    private val field =
        Field.create(
            fieldId,
            FieldValues(
                assertNotNull(FieldName.parse("Campo")),
                assertNotNull(Hectares.parse("100")),
                FieldActivities(agriculture = true, livestock = true),
            ),
            time,
            assertNotNull(FieldBoundary.create(box(0, 0, 10, 10))),
        )

    @Test
    fun coordinatedBoundaryEditUpdatesTheDerivedDistributionWithoutChangingCoverage() {
        val agricultural = sector("agricultural", SectorClassification.AGRICULTURAL, box(0, 0, 4, 4))
        val livestock = sector("livestock", SectorClassification.LIVESTOCK, box(4, 0, 10, 4))
        val sectors = listOf(agricultural, livestock)
        val before = assertIs<FieldSectorDistribution.Measured>(field.sectorDistribution(sectors))
        val preview =
            assertNotNull(
                previewSharedBoundaryEdit(
                    SharedBoundaryEditRequest(
                        field = field,
                        sectors = sectors,
                        firstSectorId = agricultural.id,
                        secondSectorId = livestock.id,
                        selectedBoundary = listOf(point(4, 0), point(4, 4)),
                        replacementBoundary = listOf(point(4, 0), point(3, 2), point(4, 4)),
                        at = time,
                    ),
                ),
            )
        val after = assertIs<FieldSectorDistribution.Measured>(field.sectorDistribution(preview.sectors))
        val beforeArea = before.categories.associate { it.classification to it.areaSquareMeters }
        val afterArea = after.categories.associate { it.classification to it.areaSquareMeters }

        val agriculturalBefore = beforeArea.getValue(SectorClassification.AGRICULTURAL)
        val agriculturalAfter = afterArea.getValue(SectorClassification.AGRICULTURAL)
        val livestockBefore = beforeArea.getValue(SectorClassification.LIVESTOCK)
        val livestockAfter = afterArea.getValue(SectorClassification.LIVESTOCK)
        assertTrue(agriculturalBefore > agriculturalAfter)
        assertTrue(livestockBefore < livestockAfter)
        assertEquals(before.unclassified, after.unclassified)
        assertEquals(
            beforeArea.values.sum(),
            afterArea.values.sum(),
            absoluteTolerance = 1e-5,
        )
        assertEquals(agricultural.id, preview.first.id)
        assertEquals(livestock.id, preview.second.id)
    }

    @Test
    fun anExplicitReassignmentRecordsTheExcludedLagoonWithoutDoubleCounting() {
        val lot = sector("lot", SectorClassification.AGRICULTURAL, box(0, 0, 8, 8))
        val lagoon = sector("lagoon", SectorClassification.NON_PRODUCTIVE, box(2, 2, 4, 4))
        val east = sector("east", SectorClassification.LIVESTOCK, box(8, 0, 10, 8))
        val remainder = assertNotNull(lot.geometry.excluding(lagoon.geometry))
        val proposed = listOf(lot.edited(lot.classification, null, remainder, time), lagoon, east)
        val measured = assertIs<FieldSectorDistribution.Measured>(field.sectorDistribution(proposed))
        val lagoonTotal = measured.categories.single { it.classification == SectorClassification.NON_PRODUCTIVE }
        val lotTotal = measured.categories.single { it.classification == SectorClassification.AGRICULTURAL }
        val unsplit = assertIs<FieldSectorDistribution.Measured>(field.sectorDistribution(listOf(lot, east)))

        assertFalse(proposed.first().geometry.overlapsAreaWith(lagoon.geometry))
        assertEquals(lagoon.geometry.areaSquareMeters, lagoonTotal.areaSquareMeters)
        assertEquals(remainder.areaSquareMeters, lotTotal.areaSquareMeters)
        // Hole boundaries refine the geodesic rings; do not coerce displayed totals to 100.
        assertEquals(
            100.0,
            measured.categories.sumOf { it.percentOfCartographicArea } +
                measured.unclassifiedPercent(),
            1e-3,
        )
        assertEquals(unsplit.unclassified, measured.unclassified)
        assertTrue(measured.unclassifiedPercent() > 0)
    }

    private fun FieldSectorDistribution.Measured.unclassifiedPercent(): Double =
        (unclassified as UnclassifiedSurface.Remaining).percentOfCartographicArea

    private fun sector(
        id: String,
        classification: SectorClassification,
        ring: List<GeoPoint>,
    ): FieldSector =
        FieldSector(
            assertNotNull(SectorId.parse(id)),
            fieldId,
            classification,
            null,
            assertNotNull(SectorGeometry.create(listOf(SectorPolygon(ring)))),
            time,
            time,
        )

    private fun box(
        left: Int,
        bottom: Int,
        right: Int,
        top: Int,
    ): List<GeoPoint> = listOf(point(left, bottom), point(right, bottom), point(right, top), point(left, top))

    private fun point(
        x: Int,
        y: Int,
    ): GeoPoint = GeoPoint(y * 0.001 - 34.0, x * 0.001 - 60.0)
}
