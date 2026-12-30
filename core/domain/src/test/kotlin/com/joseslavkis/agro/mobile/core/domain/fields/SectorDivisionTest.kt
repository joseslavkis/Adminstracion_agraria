package com.joseslavkis.agro.mobile.core.domain.fields

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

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

    private fun shape(ring: List<GeoPoint>): SectorGeometry =
        assertNotNull(
            SectorGeometry.create(listOf(SectorPolygon(ring))),
        )

    private fun point(
        x: Int,
        y: Int,
    ): GeoPoint = GeoPoint(y * 0.001, x * 0.001)
}
