package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SectorSplitSnappingTest {
    @Test
    fun snapsPointNearEdgeWithinTolerance() {
        val geometry =
            requireNotNull(
                SectorGeometry.create(
                    listOf(
                        SectorPolygon(
                            listOf(
                                GeoPoint(-37.82, -58.28),
                                GeoPoint(-37.82, -58.27),
                                GeoPoint(-37.81, -58.27),
                                GeoPoint(-37.81, -58.28),
                            ),
                        ),
                    ),
                ),
            )
        val inside = GeoPoint(-37.815, -58.27005)
        val snapped = assertNotNull(snapToSurfaceBoundary(inside, geometry, 10.0))
        assertEquals(-58.27, snapped.longitude, 1e-9)
        assertEquals(-37.815, snapped.latitude, 1e-6)
        assertNull(snapToSurfaceBoundary(inside, geometry, 1.0))
    }

    @Test
    fun snappedObliqueEndpointConnectsToBoundaryForDivision() {
        val a = GeoPoint(-34.1234567, -60.7654321)
        val b = GeoPoint(-34.1111111, -60.1111111)
        val c = GeoPoint(-34.2, -59.99)
        val d = GeoPoint(-34.3, -60.7)
        val source = requireNotNull(SectorGeometry.create(listOf(SectorPolygon(listOf(a, b, c, d)))))
        val midpoint =
            GeoPoint(
                (a.latitude + b.latitude) / 2,
                (a.longitude + b.longitude) / 2,
            )
        val nearEdge = GeoPoint(midpoint.latitude - 0.00003, midpoint.longitude)
        val snapped = assertNotNull(snapToSurfaceBoundary(nearEdge, source, 20.0))
        val validation = validateSplitLine(source, listOf(snapped, c))
        assertNotNull(validation.preview)
        assertEquals(2, validation.preview.pieces.size)
        assertEquals(null, validation.problem)
    }
}
