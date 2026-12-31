package com.joseslavkis.agro.mobile.core.domain.fields

import java.time.Instant
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FieldSectorDistributionTest {
    private val time = Instant.parse("2026-12-30T12:00:00Z")
    private val fieldId = assertNotNull(FieldId.parse("field"))
    private val agricultural = FieldActivities(agriculture = true, livestock = false)
    private val livestock = FieldActivities(agriculture = false, livestock = true)
    private val mixed = FieldActivities(agriculture = true, livestock = true)

    @Test
    fun noPerimeterIsUnmeasuredRatherThanZero() {
        val unmeasuredField = field(boundary = null, activities = agricultural)
        assertEquals(FieldSectorDistribution.Unmeasured, unmeasuredField.sectorDistribution(emptyList()))

        val sector = sector("lot", SectorClassification.AGRICULTURAL)
        val invalid = assertIs<FieldSectorDistribution.Invalid>(unmeasuredField.sectorDistribution(listOf(sector)))
        assertEquals(
            listOf(SectorPartitionIssue.Invalid(sector.id, SectorProblem.MISSING_PERIMETER)),
            invalid.issues,
        )
    }

    @Test
    fun emptySectorsKeepRelevantCategoriesAtGeometricZeroAndDeriveWholeUnclassifiedGeometry() {
        val perimeter = boundary(box(0, 0, 8, 8))
        val measured =
            assertIs<FieldSectorDistribution.Measured>(
                field(perimeter, agricultural).sectorDistribution(emptyList()),
            )
        assertEquals(perimeter.area.squareMeters.toDouble(), measured.cartographicAreaSquareMeters)
        assertEquals(
            listOf(SectorClassification.AGRICULTURAL, SectorClassification.NON_PRODUCTIVE),
            measured.categories.map { it.classification },
        )
        measured.categories.forEach { total ->
            assertEquals(0.0, total.areaSquareMeters)
            assertEquals(0.0, total.percentOfCartographicArea)
        }

        val remainder = assertIs<UnclassifiedSurface.Remaining>(measured.unclassified)
        assertFalse(measured.fullyClassified)
        val wholeBoundary = geometry(listOf(SectorPolygon(perimeter.vertices)))
        assertEquals(wholeBoundary.polygons, remainder.polygons)
        assertEquals(wholeBoundary.areaSquareMeters, remainder.areaSquareMeters)
        assertEquals(
            remainder.areaSquareMeters * 100.0 / measured.cartographicAreaSquareMeters,
            remainder.percentOfCartographicArea,
        )
        assertEquals(100.0, remainder.percentOfCartographicArea, 1e-3)
    }

    @Test
    fun includesOnlyClassificationsCompatibleWithFieldActivities() {
        val perimeter = boundary(box(0, 0, 8, 8))
        val expected =
            mapOf(
                agricultural to
                    listOf(SectorClassification.AGRICULTURAL, SectorClassification.NON_PRODUCTIVE),
                livestock to
                    listOf(SectorClassification.LIVESTOCK, SectorClassification.NON_PRODUCTIVE),
                mixed to
                    listOf(
                        SectorClassification.AGRICULTURAL,
                        SectorClassification.LIVESTOCK,
                        SectorClassification.NON_PRODUCTIVE,
                    ),
            )
        for ((activities, classifications) in expected) {
            val measured =
                assertIs<FieldSectorDistribution.Measured>(
                    field(perimeter, activities).sectorDistribution(emptyList()),
                )
            assertEquals(classifications, measured.categories.map { it.classification })
        }
    }

    @Test
    fun distributedHolesCanExceedAnIndividualSectorsVertexBudget() {
        val perimeter = boundary(box(0, 0, 8, 8))
        val sectors =
            (1..3).map { index ->
                val ring =
                    List(700) { vertex ->
                        val angle = 2 * Math.PI * vertex / 700
                        GeoPoint(0.004 + sin(angle) * 0.0005, index * 0.002 + cos(angle) * 0.0005)
                    }
                sector("lot-$index", SectorClassification.AGRICULTURAL, shape(ring))
            }
        val field = field(perimeter, agricultural)
        val measured = assertIs<FieldSectorDistribution.Measured>(field.sectorDistribution(sectors))
        val unclassified = assertIs<UnclassifiedSurface.Remaining>(measured.unclassified)
        val polygon = unclassified.polygons.single()
        assertEquals(3, polygon.holes.size)
        assertTrue(unclassified.areaSquareMeters > 0.0)
    }

    @Test
    fun percentagesUseMeasuredCartographicAreaInsteadOfDeclaredArea() {
        val perimeter = boundary(box(0, 0, 8, 8))
        val declared = field(perimeter, agricultural, area = assertNotNull(Hectares.parse("150")))
        val lot = sector("lot", SectorClassification.AGRICULTURAL, shape(box(0, 0, 4, 8)))
        val measured = assertIs<FieldSectorDistribution.Measured>(declared.sectorDistribution(listOf(lot)))
        val agriculturalTotal =
            measured.categories.single { it.classification == SectorClassification.AGRICULTURAL }
        assertEquals(perimeter.area.squareMeters.toDouble(), measured.cartographicAreaSquareMeters)
        assertEquals(lot.areaSquareMeters, agriculturalTotal.areaSquareMeters)
        assertEquals(
            lot.areaSquareMeters * 100.0 / perimeter.area.squareMeters.toDouble(),
            agriculturalTotal.percentOfCartographicArea,
            1e-12,
        )
        assertEquals(50.0, agriculturalTotal.percentOfCartographicArea, 0.05)
        val declaredShare = lot.areaSquareMeters * 100.0 / declared.area.squareMeters.toDouble()
        assertTrue(abs(agriculturalTotal.percentOfCartographicArea - declaredShare) > 10.0)
    }

    @Test
    fun derivesAnUnclassifiedHoleByDifferenceWithoutDoubleCountingTheSector() {
        val perimeter = boundary(box(0, 0, 8, 8))
        val lot = sector("lot", SectorClassification.AGRICULTURAL, shape(box(2, 2, 6, 6)))
        val measured =
            assertIs<FieldSectorDistribution.Measured>(
                field(perimeter, agricultural).sectorDistribution(listOf(lot)),
            )
        val remainder = assertIs<UnclassifiedSurface.Remaining>(measured.unclassified)
        val holeRing = box(2, 2, 6, 6)
        val polygon = remainder.polygons.single()
        assertEquals(box(0, 0, 8, 8).toSet(), polygon.shell.toSet())
        assertEquals(listOf(holeRing.toSet()), polygon.holes.map { it.toSet() })
        assertFalse(geometry(remainder.polygons).overlapsAreaWith(lot.geometry))
        assertTrue(lot.geometry.isWithin(perimeter))
        val expected = geometry(listOf(SectorPolygon(box(0, 0, 8, 8), listOf(holeRing))))
        assertEquals(expected.areaSquareMeters, remainder.areaSquareMeters, 1e-5)
        assertEquals(
            lot.areaSquareMeters,
            measured.categories.single { it.classification == SectorClassification.AGRICULTURAL }.areaSquareMeters,
        )
        assertEquals(
            0.0,
            measured.categories.single { it.classification == SectorClassification.NON_PRODUCTIVE }.areaSquareMeters,
        )
        assertEquals(
            perimeter.area.squareMeters.toDouble(),
            lot.areaSquareMeters + remainder.areaSquareMeters,
            1.0,
        )
        assertFalse(measured.fullyClassified)
    }

    @Test
    fun derivesMultipleDisjointUnclassifiedComponents() {
        val perimeter = boundary(box(0, 0, 8, 8))
        val band = sector("band", SectorClassification.AGRICULTURAL, shape(box(2, 0, 6, 8)))
        val measured =
            assertIs<FieldSectorDistribution.Measured>(
                field(perimeter, agricultural).sectorDistribution(listOf(band)),
            )
        val remainder = assertIs<UnclassifiedSurface.Remaining>(measured.unclassified)
        val expectedComponents = listOf(box(0, 0, 2, 8).toSet(), box(6, 0, 8, 8).toSet()).toSet()
        assertEquals(expectedComponents, remainder.polygons.map { it.shell.toSet() }.toSet())
        assertFalse(geometry(remainder.polygons).overlapsAreaWith(band.geometry))
        val left = shape(box(0, 0, 2, 8))
        val right = shape(box(6, 0, 8, 8))
        assertEquals(left.areaSquareMeters + right.areaSquareMeters, remainder.areaSquareMeters, 1e-5)
        assertEquals(
            perimeter.area.squareMeters.toDouble(),
            band.areaSquareMeters + remainder.areaSquareMeters,
            1.0,
        )
    }

    @Test
    fun lagoonExcludedFromAgriculturalLotRestoresFullCoverageWithoutDoubleCounting() {
        val perimeter = boundary(box(0, 0, 8, 8))
        val lotGeometry =
            assertNotNull(
                SectorGeometry.create(
                    listOf(SectorPolygon(box(0, 0, 8, 8), listOf(box(2, 2, 6, 6)))),
                ),
            )
        val lagoonGeometry = shape(box(2, 2, 6, 6))
        val lot = sector("lot", SectorClassification.AGRICULTURAL, lotGeometry)
        val lagoon = sector("lagoon", SectorClassification.NON_PRODUCTIVE, lagoonGeometry)
        val currentField = field(perimeter, agricultural)
        assertTrue(validateFieldSectors(currentField, listOf(lot, lagoon)).isEmpty())

        val measured =
            assertIs<FieldSectorDistribution.Measured>(
                currentField.sectorDistribution(listOf(lot, lagoon)),
            )
        val agriculturalTotal =
            measured.categories.single { it.classification == SectorClassification.AGRICULTURAL }
        val nonProductiveTotal =
            measured.categories.single { it.classification == SectorClassification.NON_PRODUCTIVE }
        assertEquals(lotGeometry.areaSquareMeters, agriculturalTotal.areaSquareMeters)
        assertEquals(lagoonGeometry.areaSquareMeters, nonProductiveTotal.areaSquareMeters)
        assertTrue(agriculturalTotal.areaSquareMeters < shape(box(0, 0, 8, 8)).areaSquareMeters)
        assertEquals(
            perimeter.area.squareMeters.toDouble(),
            agriculturalTotal.areaSquareMeters + nonProductiveTotal.areaSquareMeters,
            1.0,
        )
        assertEquals(UnclassifiedSurface.None, measured.unclassified)
        assertTrue(measured.fullyClassified)
    }

    @Test
    fun sharedBoundaryPartitionCoversTheFieldWithoutOverlapOrRemainder() {
        val perimeter = boundary(box(0, 0, 8, 8))
        val agriculturalLot = sector("lot", SectorClassification.AGRICULTURAL, shape(box(0, 0, 4, 8)))
        val livestockLot = sector("pasture", SectorClassification.LIVESTOCK, shape(box(4, 0, 8, 8)))
        val currentField = field(perimeter, mixed)
        assertTrue(validateFieldSectors(currentField, listOf(agriculturalLot, livestockLot)).isEmpty())

        val measured =
            assertIs<FieldSectorDistribution.Measured>(
                currentField.sectorDistribution(listOf(agriculturalLot, livestockLot)),
            )
        val totals = measured.categories.associateBy { it.classification }
        assertEquals(
            listOf(
                SectorClassification.AGRICULTURAL,
                SectorClassification.LIVESTOCK,
                SectorClassification.NON_PRODUCTIVE,
            ),
            measured.categories.map { it.classification },
        )
        assertEquals(
            agriculturalLot.areaSquareMeters,
            totals.getValue(SectorClassification.AGRICULTURAL).areaSquareMeters,
        )
        assertEquals(
            livestockLot.areaSquareMeters,
            totals.getValue(SectorClassification.LIVESTOCK).areaSquareMeters,
        )
        assertEquals(0.0, totals.getValue(SectorClassification.NON_PRODUCTIVE).areaSquareMeters)
        assertEquals(
            perimeter.area.squareMeters.toDouble(),
            agriculturalLot.areaSquareMeters + livestockLot.areaSquareMeters,
            1.0,
        )
        assertEquals(UnclassifiedSurface.None, measured.unclassified)
        assertTrue(measured.fullyClassified)
    }

    @Test
    fun invalidSectorSetsAreReportedInsteadOfBeingPresentedAsZero() {
        val perimeter = boundary(box(0, 0, 8, 8))
        val first = sector("lot", SectorClassification.AGRICULTURAL, shape(box(0, 0, 4, 8)))
        val overlapping = sector("overlap", SectorClassification.AGRICULTURAL, shape(box(2, 0, 6, 8)))
        val mixedField = field(perimeter, mixed)
        val overlap =
            assertIs<FieldSectorDistribution.Invalid>(
                mixedField.sectorDistribution(listOf(first, overlapping)),
            )
        assertEquals(listOf(SectorPartitionIssue.Overlap(first.id, overlapping.id)), overlap.issues)

        val livestockSector = sector("pasture", SectorClassification.LIVESTOCK)
        val incompatible =
            assertIs<FieldSectorDistribution.Invalid>(
                field(perimeter, agricultural).sectorDistribution(listOf(livestockSector)),
            )
        assertEquals(
            listOf(
                SectorPartitionIssue.Invalid(
                    livestockSector.id,
                    SectorProblem.INCOMPATIBLE_CLASSIFICATION,
                ),
            ),
            incompatible.issues,
        )

        val outside = sector("outside", SectorClassification.AGRICULTURAL, shape(box(6, 0, 10, 8)))
        val outsidePerimeter =
            assertIs<FieldSectorDistribution.Invalid>(
                mixedField.sectorDistribution(listOf(outside)),
            )
        assertEquals(
            listOf(SectorPartitionIssue.Invalid(outside.id, SectorProblem.OUTSIDE_PERIMETER)),
            outsidePerimeter.issues,
        )
    }

    @Test
    fun fullCoverageDoesNotForceGeodesicValuesToEqualTheRoundedCartographicArea() {
        val perimeter = boundary(box(0, 0, 8, 8))
        val lotGeometry = shape(box(0, 0, 8, 8))
        val lot = sector("lot", SectorClassification.AGRICULTURAL, lotGeometry)
        val measured =
            assertIs<FieldSectorDistribution.Measured>(
                field(perimeter, agricultural).sectorDistribution(listOf(lot)),
            )
        val agriculturalTotal =
            measured.categories.single { it.classification == SectorClassification.AGRICULTURAL }
        assertEquals(UnclassifiedSurface.None, measured.unclassified)
        assertTrue(measured.fullyClassified)
        assertEquals(lotGeometry.areaSquareMeters, agriculturalTotal.areaSquareMeters)
        assertTrue(abs(lotGeometry.areaSquareMeters - perimeter.area.squareMeters.toDouble()) > 0.0)
        assertEquals(
            lotGeometry.areaSquareMeters * 100.0 / perimeter.area.squareMeters.toDouble(),
            agriculturalTotal.percentOfCartographicArea,
            1e-12,
        )
    }

    private fun field(
        boundary: FieldBoundary?,
        activities: FieldActivities,
        area: Hectares = assertNotNull(Hectares.parse("12")),
    ) = Field.create(
        fieldId,
        FieldValues(assertNotNull(FieldName.parse("Campo")), area, activities),
        time,
        boundary,
    )

    private fun boundary(ring: List<GeoPoint>): FieldBoundary = assertNotNull(FieldBoundary.create(ring))

    private fun sector(
        id: String,
        classification: SectorClassification,
        geometry: SectorGeometry = shape(box(0, 0, 2, 2)),
    ) = FieldSector(
        assertNotNull(SectorId.parse(id)),
        fieldId,
        classification,
        null,
        geometry,
        time,
        time,
    )

    private fun geometry(parts: List<SectorPolygon>): SectorGeometry = assertNotNull(SectorGeometry.create(parts))

    private fun shape(ring: List<GeoPoint>): SectorGeometry = geometry(listOf(SectorPolygon(ring)))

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
