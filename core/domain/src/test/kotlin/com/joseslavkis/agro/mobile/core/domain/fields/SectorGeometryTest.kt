package com.joseslavkis.agro.mobile.core.domain.fields

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SectorGeometryTest {
    @Test
    fun measuresEachRingAndComponentWithoutDoubleCountingAHole() {
        val shell = rectangle(0, 0, 4, 4)
        val lagoon = rectangle(1, 1, 3, 3)
        val detached = rectangle(6, 0, 8, 2)
        val geometry =
            assertNotNull(
                SectorGeometry.create(
                    listOf(SectorPolygon(shell, listOf(lagoon)), SectorPolygon(detached)),
                ),
            )
        // At the equator the net size is four 0.0005° by 0.0005° squares, about 12,309 m².
        assertEquals(12_309.0, geometry.areaSquareMeters, absoluteTolerance = 1.0)
        assertFalse(geometry.overlapsAreaWith(geometry(lagoon)))
    }

    @Test
    fun rejectsInvalidCoordinatesDuplicatePointsAndDegenerateRings() {
        val ring = rectangle(0, 0, 4, 4)
        val invalid =
            listOf(
                ring + GeoPoint(Double.NaN, 0.0),
                ring + GeoPoint(90.0, 0.0),
                ring + GeoPoint(0.0, 181.0),
                ring + ring[1],
                listOf(point(0, 0), point(1, 1), point(2, 2)),
                listOf(point(0, 0), point(4, 4), point(4, 0), point(0, 4)),
                listOf(GeoPoint(0.0, 179.9), GeoPoint(0.0, -179.9), GeoPoint(0.1, -179.9)),
            )
        invalid.forEach { assertNull(SectorGeometry.create(listOf(SectorPolygon(it)))) }
        assertNull(SectorGeometry.create(emptyList()))
    }

    @Test
    fun rejectsHolesOutsideTheirShellAndComponentsThatOverlap() {
        val shell = rectangle(0, 0, 4, 4)
        val crossing = rectangle(3, 3, 6, 6)
        assertNull(SectorGeometry.create(listOf(SectorPolygon(shell, listOf(crossing)))))
        assertNull(SectorGeometry.create(listOf(SectorPolygon(shell, listOf(rectangle(0, 1, 2, 2))))))
        val overlappingHoles = listOf(rectangle(1, 1, 3, 3), rectangle(2, 2, 3, 3))
        assertNull(SectorGeometry.create(listOf(SectorPolygon(shell, overlappingHoles))))
        assertNull(SectorGeometry.create(listOf(SectorPolygon(shell), SectorPolygon(crossing))))
    }

    @Test
    fun containmentUsesCompleteEdgesOfAConcavePerimeter() {
        val perimeter =
            assertNotNull(
                FieldBoundary.create(
                    listOf(point(0, 0), point(6, 0), point(6, 2), point(2, 2), point(2, 6), point(0, 6)),
                ),
            )
        val inside = geometry(rectangle(0, 0, 2, 2))
        val spansNotch = geometry(listOf(point(1, 1), point(5, 1), point(1, 5)))
        assertTrue(inside.isWithin(perimeter))
        assertFalse(spansNotch.isWithin(perimeter))
    }

    @Test
    fun differentiatesPointAndSegmentContactFromInteriorOverlap() {
        val base = geometry(rectangle(0, 0, 4, 4))
        assertFalse(base.overlapsAreaWith(geometry(rectangle(4, 4, 8, 8))))
        assertFalse(base.overlapsAreaWith(geometry(rectangle(4, 0, 8, 4))))
        assertTrue(base.overlapsAreaWith(geometry(rectangle(3, 3, 8, 8))))
        assertTrue(base.overlapsAreaWith(base))
        val almost = rectangle(4, 0, 8, 4).map { it.copy(longitude = it.longitude - 1e-12) }
        assertTrue(base.overlapsAreaWith(geometry(almost)))
    }

    @Test
    fun anExactDecimalMidpointOnAnObliqueEdgeDoesNotCreateOverlapOrEscape() {
        val a = GeoPoint(-34.0, -60.0)
        val b = GeoPoint(-33.998, -59.997)
        val midpoint = GeoPoint(-33.999, -59.9985)
        val north = GeoPoint(-33.996, -59.999)
        val south = GeoPoint(-34.002, -59.997)
        val boundary = assertNotNull(FieldBoundary.create(listOf(a, b, north)))
        val below = geometry(listOf(a, south, b))
        val full = geometry(listOf(a, midpoint, b, north))
        val partial = geometry(listOf(a, midpoint, north))

        assertTrue(full.isWithin(boundary))
        assertTrue(partial.isWithin(boundary))
        assertFalse(full.overlapsAreaWith(below))
        assertFalse(below.overlapsAreaWith(partial))
        assertEquals(listOf(a, b, north), boundary.vertices)
        assertEquals(listOf(a, midpoint, b, north), full.polygons.single().shell)
    }

    @Test
    fun tinyObliqueOffsetsRemainDistinctInEitherWindingAndOperandOrder() {
        val a = GeoPoint(-34.0, -60.0)
        val b = GeoPoint(-33.998, -59.997)
        val north = GeoPoint(-33.996, -59.999)
        val south = GeoPoint(-34.002, -59.997)
        for (winding in listOf(false, true)) {
            val boundaryRing = listOf(a, b, north).withWinding(winding)
            val boundary = assertNotNull(FieldBoundary.create(boundaryRing))
            val neighbor = geometry(listOf(a, south, b).withWinding(winding))
            for (offset in listOf(0.0, 1e-9, -1e-9)) {
                val middle = GeoPoint(-33.999 + offset, -59.9985)
                val ring = listOf(a, middle, north).withWinding(winding)
                val sector = geometry(ring)
                assertEquals(offset >= 0, sector.isWithin(boundary))
                assertEquals(offset < 0, sector.overlapsAreaWith(neighbor))
                assertEquals(offset < 0, neighbor.overlapsAreaWith(sector))
                assertEquals(ring, sector.polygons.single().shell)
            }
            assertEquals(boundaryRing, boundary.vertices)
        }
    }

    @Test
    fun acceptsThePositiveMeridianAliasWithoutAllowingACrossing() {
        val ring =
            listOf(
                GeoPoint(-34.0, 180.0),
                GeoPoint(-34.0, -179.999),
                GeoPoint(-33.999, -179.999),
                GeoPoint(-33.999, 180.0),
            )
        val perimeter = assertNotNull(FieldBoundary.create(ring))
        val sector = geometry(ring)
        assertTrue(sector.isWithin(perimeter))
        assertEquals(perimeter.vertices, sector.polygons.single().shell)
        assertEquals(geometry(perimeter.vertices), sector)
        assertNull(SectorGeometry.create(listOf(SectorPolygon(ring + perimeter.vertices.first()))))
        val crossesMeridian = ring.map { if (it.longitude == 180.0) it.copy(longitude = 179.999) else it }
        assertNull(SectorGeometry.create(listOf(SectorPolygon(crossesMeridian))))
    }

    @Test
    fun doesNotKeepMutableRingInputOrRoundSmallPositiveAreasToZero() {
        val original = rectangle(0, 0, 1, 1).map { GeoPoint(it.latitude / 100, it.longitude / 100) }
        val input = original.toMutableList()
        val geometry = geometry(input)
        input.clear()
        assertEquals(original, geometry.polygons.single().shell)
        assertTrue(geometry.areaSquareMeters in 0.07..0.08)
    }

    @Test
    fun copiesEveryRingAndMeasuresAHoleIndependentlyOfWinding() {
        val shell = rectangle(0, 0, 4, 4).map { GeoPoint(it.latitude - 34, it.longitude - 60) }
        val hole = rectangle(1, 1, 3, 3).map { GeoPoint(it.latitude - 34, it.longitude - 60) }
        val holeInput = hole.toMutableList()
        val holesInput = mutableListOf<List<GeoPoint>>(holeInput)
        val parts = mutableListOf(SectorPolygon(shell.toMutableList(), holesInput))
        val sector = assertNotNull(SectorGeometry.create(parts))
        val reversedPolygon = SectorPolygon(shell.reversed(), listOf(hole.reversed()))
        val reversed = assertNotNull(SectorGeometry.create(listOf(reversedPolygon)))
        val hash = sector.hashCode()
        holeInput.clear()
        holesInput.clear()
        parts.clear()

        val stored = sector.polygons.single()
        assertEquals(listOf(hole), stored.holes)
        assertEquals(hash, sector.hashCode())
        assertFailsWith<UnsupportedOperationException> { (sector.polygons as MutableList).clear() }
        assertFailsWith<UnsupportedOperationException> { (stored.holes.single() as MutableList).clear() }
        assertEquals(sector.areaSquareMeters, reversed.areaSquareMeters, absoluteTolerance = 1e-5)
    }

    @Test
    fun obliqueHoleKeepsArrayBackedCoordinatesAndDoesNotDoubleCountAContact() {
        val shell =
            listOf(
                GeoPoint(-34.01, -60.01),
                GeoPoint(-34.01, -59.98),
                GeoPoint(-33.98, -59.98),
                GeoPoint(-33.98, -60.01),
            )
        val a = GeoPoint(-34.0, -60.0)
        val b = GeoPoint(-33.998, -59.997)
        val north = GeoPoint(-33.996, -59.999)
        val hole = listOf(a, b, north)
        val shellInput = shell.toTypedArray()
        val holeInput = hole.toTypedArray()
        val parts = arrayOf(SectorPolygon(shellInput.asList(), listOf(holeInput.asList())))
        val sector = assertNotNull(SectorGeometry.create(parts.asList()))
        val contact = geometry(listOf(a, GeoPoint(-33.999, -59.9985), north))
        shellInput[0] = north
        holeInput[0] = b
        parts[0] = SectorPolygon(emptyList())

        assertFalse(sector.overlapsAreaWith(contact))
        assertFalse(contact.overlapsAreaWith(sector))
        assertEquals(listOf(SectorPolygon(shell, listOf(hole))), sector.polygons)
        assertEquals(geometry(shell).areaSquareMeters, sector.areaSquareMeters + geometry(hole).areaSquareMeters, 1e-5)
    }

    private fun geometry(ring: List<GeoPoint>): SectorGeometry =
        assertNotNull(
            SectorGeometry.create(listOf(SectorPolygon(ring))),
        )

    private fun List<GeoPoint>.withWinding(reverse: Boolean): List<GeoPoint> = if (reverse) reversed() else this

    private fun rectangle(
        left: Int,
        bottom: Int,
        right: Int,
        top: Int,
    ): List<GeoPoint> = listOf(point(left, bottom), point(right, bottom), point(right, top), point(left, top))

    private fun point(
        x: Int,
        y: Int,
    ): GeoPoint = GeoPoint(y * 0.00025, x * 0.00025)
}
