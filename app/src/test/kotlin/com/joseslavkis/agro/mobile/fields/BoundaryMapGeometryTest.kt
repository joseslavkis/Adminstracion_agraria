package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BoundaryMapGeometryTest {
    private val square =
        listOf(
            GeoPoint(-37.82, -58.28),
            GeoPoint(-37.82, -58.27),
            GeoPoint(-37.81, -58.27),
            GeoPoint(-37.81, -58.28),
        )

    @Test
    fun closedValidShapeFeedsFillOutlineVerticesAndClosingEdgeSeparately() {
        val geometry =
            boundaryRenderGeometry(
                vertices = square,
                topology = BoundaryTopology.CLOSED,
                invalid = false,
                selectedEdges = listOf(0, 3),
            )
        assertEquals(square + square.first(), geometry.fillRing)
        assertEquals(square + square.first(), geometry.outlineLine)
        assertEquals(square, geometry.vertexPoints)
        assertEquals(
            listOf(square[0] to square[1], square[3] to square[0]),
            geometry.selectedEdgeLines,
        )
    }

    @Test
    fun closedInvalidShapeKeepsClosedOutlineButDropsFill() {
        val geometry =
            boundaryRenderGeometry(
                vertices = square,
                topology = BoundaryTopology.CLOSED,
                invalid = true,
                selectedEdges = emptyList(),
            )
        assertNull(geometry.fillRing)
        assertEquals(square + square.first(), geometry.outlineLine)
        assertEquals(square, geometry.vertexPoints)
    }

    @Test
    fun openShapeStaysOpenWithoutFillEvenWhenItsClosureWouldBeInvalid() {
        val geometry =
            boundaryRenderGeometry(
                vertices = square,
                topology = BoundaryTopology.OPEN,
                invalid = true,
                selectedEdges = listOf(0, 3),
            )
        assertNull(geometry.fillRing)
        assertEquals(square, geometry.outlineLine)
        assertTrue(geometry.outlineLine.last() != geometry.outlineLine.first())
        assertEquals(square, geometry.vertexPoints)
        assertEquals(listOf(square[0] to square[1]), geometry.selectedEdgeLines)
    }

    @Test
    fun openShapeNeverRendersOrSelectsTheClosingSegment() {
        val open =
            boundaryRenderGeometry(
                vertices = square,
                topology = BoundaryTopology.OPEN,
                invalid = false,
                selectedEdges = listOf(0, 1, 2, 3),
            )
        assertEquals(
            listOf(
                square[0] to square[1],
                square[1] to square[2],
                square[2] to square[3],
            ),
            open.selectedEdgeLines,
        )
        val two =
            boundaryRenderGeometry(
                vertices = square.take(2),
                topology = BoundaryTopology.OPEN,
                invalid = false,
                selectedEdges = listOf(0, 1),
            )
        assertEquals(listOf(square[0] to square[1]), two.selectedEdgeLines)
    }

    @Test
    fun oneAndTwoVertexOpenShapesNeverProduceFillOrClosedOutline() {
        val one =
            boundaryRenderGeometry(
                vertices = listOf(square[0]),
                topology = BoundaryTopology.OPEN,
                invalid = false,
                selectedEdges = emptyList(),
            )
        assertNull(one.fillRing)
        assertTrue(one.outlineLine.isEmpty())
        assertEquals(listOf(square[0]), one.vertexPoints)

        val two =
            boundaryRenderGeometry(
                vertices = square.take(2),
                topology = BoundaryTopology.OPEN,
                invalid = false,
                selectedEdges = emptyList(),
            )
        assertNull(two.fillRing)
        assertEquals(square.take(2), two.outlineLine)
    }

    @Test
    fun emptyGeometryAndOutOfRangeSelectionsAreIgnored() {
        val empty =
            boundaryRenderGeometry(emptyList(), BoundaryTopology.OPEN, invalid = false, selectedEdges = listOf(0))
        assertNull(empty.fillRing)
        assertTrue(empty.outlineLine.isEmpty())
        assertTrue(empty.vertexPoints.isEmpty())
        assertTrue(empty.selectedEdgeLines.isEmpty())

        val selected =
            boundaryRenderGeometry(square, BoundaryTopology.CLOSED, invalid = false, selectedEdges = listOf(7, 1, 1))
        assertEquals(listOf(square[1] to square[2]), selected.selectedEdgeLines)
    }
}
