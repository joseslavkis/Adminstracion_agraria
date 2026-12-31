package com.joseslavkis.agro.mobile.core.domain.fields

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SectorContainmentTest {
    private val square =
        listOf(
            GeoPoint(-37.82, -58.28),
            GeoPoint(-37.82, -58.27),
            GeoPoint(-37.81, -58.27),
            GeoPoint(-37.81, -58.28),
        )
    private val hole =
        listOf(
            GeoPoint(-37.818, -58.278),
            GeoPoint(-37.817, -58.278),
            GeoPoint(-37.817, -58.277),
            GeoPoint(-37.818, -58.277),
        )
    private val boundary = requireNotNull(FieldBoundary.create(square))
    private val sector = requireNotNull(SectorGeometry.create(listOf(SectorPolygon(square, listOf(hole)))))

    @Test
    fun fieldBoundaryIncludesInteriorAndBoundaryButNotExteriorOrInvalidPoints() {
        assertTrue(boundary.contains(GeoPoint(-37.815, -58.275)))
        assertTrue(boundary.contains(square.first()))
        assertFalse(boundary.contains(GeoPoint(-37.9, -58.275)))
        assertFalse(boundary.contains(GeoPoint(Double.NaN, -58.275)))
        assertFalse(boundary.contains(GeoPoint(-37.815, Double.POSITIVE_INFINITY)))
    }

    @Test
    fun sectorGeometryExcludesItsHoleAndExterior() {
        assertTrue(sector.contains(GeoPoint(-37.819, -58.279)))
        assertTrue(sector.contains(square.first()))
        assertFalse(sector.contains(GeoPoint(-37.8175, -58.2775)))
        assertFalse(sector.contains(GeoPoint(-37.9, -58.275)))
    }
}
