package com.joseslavkis.agro.mobile.core.domain.fields

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SectorExclusionTest {
    @Test
    fun interiorLagoonLeavesAHoleWithoutCountingItsAreaTwice() {
        val source = geometry(box(0, 0, 8, 8))
        val lagoon = geometry(box(2, 2, 4, 4))
        val original = source.polygons
        val remainder = assertNotNull(source.excluding(lagoon))

        val holes = remainder.polygons.single().holes
        val lagoonShell = lagoon.polygons.single().shell
        assertEquals(1, holes.size)
        assertEquals(lagoonShell.toSet(), holes.single().toSet())
        assertFalse(remainder.overlapsAreaWith(lagoon))
        assertEquals(source.areaSquareMeters, remainder.areaSquareMeters + lagoon.areaSquareMeters, 1e-6)
        assertEquals(original, source.polygons)
    }

    @Test
    fun aBandConnectingTwoEdgesCanLeaveDisjointComponents() {
        val left = box(0, 0, 2, 8)
        val right = box(4, 0, 8, 8)
        val source = geometry(box(0, 0, 8, 8))
        val band = geometry(box(2, 0, 4, 8))
        val remainder = assertNotNull(source.excluding(band))

        assertEquals(setOf(left.toSet(), right.toSet()), remainder.polygons.map { it.shell.toSet() }.toSet())
        assertFalse(remainder.overlapsAreaWith(band))
    }

    @Test
    fun refusesToClipOrRemoveTheEntireSectorDuringExclusion() {
        val source = geometry(box(0, 0, 8, 8))
        val original = source.polygons
        assertNull(source.excluding(geometry(box(6, 0, 10, 4))))
        assertNull(source.excluding(geometry(box(8, 0, 10, 4))))
        assertNull(source.excluding(source))
        assertEquals(original, source.polygons)
    }

    private fun geometry(ring: List<GeoPoint>): SectorGeometry =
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
