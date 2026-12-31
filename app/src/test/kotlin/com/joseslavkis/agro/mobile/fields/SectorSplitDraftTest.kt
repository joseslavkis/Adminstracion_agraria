package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SectorSplitDraftTest {
    private val source =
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

    @Test
    fun previewsPartitionForConnectedLine() {
        val validation =
            validateSplitLine(
                source,
                listOf(GeoPoint(-37.82, -58.275), GeoPoint(-37.81, -58.275)),
            )
        val preview = assertNotNull(validation.preview)
        assertEquals(2, preview.pieces.size)
        assertTrue(validation.startConnected)
        assertTrue(validation.endConnected)
        assertNull(validation.problem)
    }

    @Test
    fun rejectsDisconnectedAndBoundaryOnlyLines() {
        val disconnected =
            validateSplitLine(
                source,
                listOf(GeoPoint(-37.815, -58.275), GeoPoint(-37.815, -58.27)),
            )
        assertNull(disconnected.preview)
        assertEquals(SectorSplitProblem.DISCONNECTED_ENDPOINTS, disconnected.problem)
        val boundaryOnly =
            validateSplitLine(
                source,
                listOf(GeoPoint(-37.82, -58.28), GeoPoint(-37.82, -58.27)),
            )
        assertNull(boundaryOnly.preview)
        assertEquals(SectorSplitProblem.INVALID_DIVISION, boundaryOnly.problem)
    }

    @Test
    fun reportsInvalidLineAndIncompleteDraft() {
        val crossing =
            validateSplitLine(
                source,
                listOf(
                    GeoPoint(-37.82, -58.28),
                    GeoPoint(-37.81, -58.275),
                    GeoPoint(-37.82, -58.275),
                    GeoPoint(-37.81, -58.28),
                ),
            )
        assertNull(crossing.preview)
        assertTrue(crossing.problem == SectorSplitProblem.INVALID_LINE)
        val single = validateSplitLine(source, listOf(GeoPoint(-37.82, -58.275)))
        assertNull(single.preview)
        assertNull(single.problem)
        assertTrue(single.startConnected)
        val empty = validateSplitLine(source, emptyList())
        assertNull(empty.preview)
        assertNull(empty.problem)
    }
}
