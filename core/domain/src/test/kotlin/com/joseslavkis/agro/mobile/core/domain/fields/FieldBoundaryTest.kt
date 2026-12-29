package com.joseslavkis.agro.mobile.core.domain.fields

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FieldBoundaryTest {
    private val a = GeoPoint(-37.82, -58.28)
    private val b = GeoPoint(-37.82, -58.27)
    private val c = GeoPoint(-37.81, -58.27)
    private val d = GeoPoint(-37.81, -58.28)
    private val rectangle = listOf(a, b, c, d)

    @Test
    fun `area and perimeter agree with the independent WGS84 reference`() {
        val boundary = assertNotNull(FieldBoundary.create(rectangle))
        // PROJ: 977322.5827655792 m² and 3980.912555457724 m.
        assertEquals(977_323L, boundary.area.squareMeters)
        assertEquals("97.7323", boundary.area.toString())
        assertEquals(3980.912555457724, boundary.perimeterMeters, 0.000_001)
        val reverse = assertNotNull(FieldBoundary.create(rectangle.reversed()))
        assertEquals(boundary.area, reverse.area)
        assertEquals(boundary.perimeterMeters, reverse.perimeterMeters, 0.000_001)
    }

    @Test
    fun `triangles and concave rings are accepted and a repeated closing coordinate is removed`() {
        val triangle = assertNotNull(FieldBoundary.create(listOf(a, b, c)))
        val concave = assertNotNull(FieldBoundary.create(listOf(a, b, c, GeoPoint(-37.815, -58.275), d)))
        val open = assertNotNull(FieldBoundary.create(rectangle))
        val closed = assertNotNull(FieldBoundary.create(rectangle + a))
        assertEquals(open, closed)
        assertEquals(rectangle, closed.vertices)
        assertTrue(triangle.area.squareMeters < concave.area.squareMeters)
        assertTrue(concave.area.squareMeters < open.area.squareMeters)
    }

    @Test
    fun `rejects non-simple rings and segments that collapse or backtrack`() {
        val cases =
            listOf(
                listOf(a, c, b, d),
                listOf(a, b, b, c),
                listOf(a, b, GeoPoint(-37.82, -58.275), c),
                listOf(a, b, c, GeoPoint(-37.82, -58.275), d),
                listOf(a, b, GeoPoint(-37.82, -58.26)),
                listOf(a, b),
            )
        cases.forEach { assertNull(FieldBoundary.create(it), it.toString()) }
    }

    @Test
    fun `rejects invalid coordinates and areas that cannot be represented in whole square meters`() {
        listOf(
            GeoPoint(Double.NaN, 0.0),
            GeoPoint(10.0, Double.POSITIVE_INFINITY),
            GeoPoint(91.0, 0.0),
            GeoPoint(-10.0, 181.0),
        ).forEach { assertNull(FieldBoundary.create(listOf(a, b, it))) }
        assertNull(
            FieldBoundary.create(
                listOf(
                    a,
                    a.copy(longitude = a.longitude + 0.000_000_1),
                    a.copy(latitude = a.latitude + 0.000_000_1),
                ),
            ),
        )
        val antimeridian = listOf(GeoPoint(-36.0, 179.0), GeoPoint(-36.0, -179.0), GeoPoint(-35.0, 179.0))
        assertNull(FieldBoundary.create(antimeridian))
    }

    @Test
    fun `the original input cannot mutate an accepted boundary`() {
        val draft = rectangle.toMutableList()
        val boundary = assertNotNull(FieldBoundary.create(draft))
        draft.clear()
        assertEquals(rectangle, boundary.vertices)
    }

    @Test
    fun `provisional area uses the same geodesic measurement and closure as create`() {
        val exact = assertNotNull(FieldBoundary.create(rectangle)).area
        assertEquals(exact, FieldBoundary.estimateArea(rectangle))
        assertEquals(exact, FieldBoundary.estimateArea((rectangle + a).reversed()))
    }

    @Test
    fun `provisional area does not assert topology or accept coordinates outside the supported range`() {
        val crossing = listOf(a, c, b, d.copy(latitude = -37.805))
        assertNotNull(FieldBoundary.estimateArea(crossing))
        assertNull(FieldBoundary.create(crossing))
        assertNull(FieldBoundary.estimateArea(listOf(a, b)))
        assertNull(FieldBoundary.estimateArea(listOf(a, b, GeoPoint(90.0, b.longitude))))
    }
}
