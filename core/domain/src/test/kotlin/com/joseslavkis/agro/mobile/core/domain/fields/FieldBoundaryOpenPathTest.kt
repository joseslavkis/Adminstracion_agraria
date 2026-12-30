package com.joseslavkis.agro.mobile.core.domain.fields

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FieldBoundaryOpenPathTest {
    @Test
    fun `open path validity accepts short simple paths and rejects duplicates or drawn crossings`() {
        val a = GeoPoint(-37.82, -58.28)
        val b = GeoPoint(-37.82, -58.27)
        val rectangle =
            listOf(
                a,
                b,
                GeoPoint(-37.81, -58.27),
                GeoPoint(-37.81, -58.28),
            )
        assertTrue(FieldBoundary.isValidOpenPath(emptyList()))
        assertTrue(FieldBoundary.isValidOpenPath(listOf(a)))
        assertTrue(FieldBoundary.isValidOpenPath(listOf(a, b)))
        assertTrue(FieldBoundary.isValidOpenPath(rectangle))
        assertFalse(FieldBoundary.isValidOpenPath(listOf(a, a)))
        assertFalse(FieldBoundary.isValidOpenPath(listOf(a, b, a)))
        assertFalse(
            FieldBoundary.isValidOpenPath(
                listOf(
                    GeoPoint(0.0, 0.0),
                    GeoPoint(0.0, 2.0),
                    GeoPoint(0.0, 1.0),
                ),
            ),
        )
        assertFalse(
            FieldBoundary.isValidOpenPath(
                listOf(
                    GeoPoint(0.0, 0.0),
                    GeoPoint(2.0, 2.0),
                    GeoPoint(0.0, 2.0),
                    GeoPoint(2.0, 0.0),
                ),
            ),
        )
        assertFalse(FieldBoundary.isValidOpenPath(listOf(GeoPoint(91.0, 0.0))))
        assertFalse(
            FieldBoundary.isValidOpenPath(
                List(FieldBoundary.MAX_VERTICES + 1) { index -> GeoPoint(0.0, index.toDouble() / 1000.0) },
            ),
        )
    }

    @Test
    fun `open path validity ignores the future closing segment until closure is requested`() {
        val spiral =
            listOf(
                GeoPoint(0.0, 0.0),
                GeoPoint(4.0, 0.0),
                GeoPoint(4.0, 1.0),
                GeoPoint(1.0, 1.0),
                GeoPoint(1.0, 4.0),
                GeoPoint(4.0, 4.0),
                GeoPoint(4.0, 3.0),
            )
        assertTrue(FieldBoundary.isValidOpenPath(spiral))
        assertNull(FieldBoundary.create(spiral))
        assertNotNull(FieldBoundary.estimateArea(spiral))
    }
}
