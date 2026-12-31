package com.joseslavkis.agro.mobile.core.domain.fields

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SectorDivisionTest {
    @Test
    fun dividesWithBoundaryEndpointsWithoutChangingSourceCoordinates() {
        val ring = listOf(point(0, 0), point(8, 0), point(8, 8), point(0, 8))
        val source = shape(ring)
        val parts = assertNotNull(source.dividedBy(listOf(point(4, 0), point(4, 8))))
        assertEquals(2, parts.size)
        assertFalse(parts.first().overlapsAreaWith(parts.last()))
        assertEquals(ring, source.polygons.single().shell)
    }

    @Test
    fun concaveSourceCanProduceMoreThanTwoPieces() {
        val ring =
            listOf(
                point(0, 0),
                point(8, 0),
                point(8, 2),
                point(2, 2),
                point(2, 6),
                point(8, 6),
                point(8, 8),
                point(0, 8),
            )
        val cut = listOf(point(4, 0), point(4, 2), point(4, 6), point(4, 8))
        val parts = assertNotNull(shape(ring).dividedBy(cut))
        assertEquals(3, parts.size)
        assertEquals(2, parts.count { it.areaSquareMeters < 100_000 })
    }

    @Test
    fun rejectsDisconnectedDegenerateAndBoundaryOnlyLines() {
        val source = shape(listOf(point(0, 0), point(8, 0), point(8, 8), point(0, 8)))
        assertNull(source.dividedBy(listOf(point(4, 1), point(4, 7))))
        assertNull(source.dividedBy(listOf(point(4, 0), point(4, 0))))
        assertNull(source.dividedBy(listOf(point(0, 0), point(8, 0))))
        assertNull(source.dividedBy(listOf(point(0, 0), point(8, 8), point(1, 8), point(8, 0))))
    }

    @Test
    fun exactObliqueEndpointProducesSharedPiecesWithoutMovingTheOriginalRing() {
        val a = GeoPoint(-34.0, -60.0)
        val b = GeoPoint(-33.998, -59.997)
        val junction = GeoPoint(-33.999, -59.9985)
        val north = GeoPoint(-33.996, -59.999)
        val original = listOf(a, b, north)
        val source = shape(original)
        val parts = assertNotNull(source.dividedBy(listOf(junction, north)))
        val commonRefinement = shape(listOf(a, junction, b, north))

        assertEquals(2, parts.size)
        assertEquals(original, source.polygons.single().shell)
        assertEquals(commonRefinement.areaSquareMeters, parts.sumOf { it.areaSquareMeters }, 1e-5)
        assertFalse(parts.first().overlapsAreaWith(parts.last()))
    }

    @Test
    fun snapsNearbyObliqueEndpointsOnlyOnEphemeralRings() {
        val a = GeoPoint(-34.1234567, -60.7654321)
        val b = GeoPoint(-34.1111111, -60.1111111)
        val c = GeoPoint(-34.2, -59.99)
        val d = GeoPoint(-34.3, -60.7)
        val ring = listOf(a, b, c, d)
        val boundary = assertNotNull(FieldBoundary.create(ring))
        val source = shape(ring)
        val projected =
            GeoPoint(
                a.latitude + 0.5 * (b.latitude - a.latitude),
                a.longitude + 0.5 * (b.longitude - a.longitude),
            )
        assertTrue(source.touchesBoundary(projected))
        assertFalse(source.touchesBoundary(GeoPoint(projected.latitude + 1e-6, projected.longitude)))
        val parts = assertNotNull(source.dividedBy(listOf(projected, c)))
        assertEquals(2, parts.size)
        assertTrue(parts.all { it.isWithin(boundary) })
        assertFalse(parts.first().overlapsAreaWith(parts.last()))
        assertEquals(ring, source.polygons.single().shell)
    }

    private fun shape(ring: List<GeoPoint>): SectorGeometry =
        assertNotNull(
            SectorGeometry.create(listOf(SectorPolygon(ring))),
        )

    private fun point(
        x: Int,
        y: Int,
    ): GeoPoint = GeoPoint(y * 0.001, x * 0.001)
}
