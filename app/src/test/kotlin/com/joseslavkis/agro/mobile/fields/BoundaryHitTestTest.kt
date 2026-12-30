package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BoundaryHitTestTest {
    private val box = listOf(point(0, 0), point(180, 0), point(180, 160), point(0, 160))

    @Test
    fun overlappingTouchAreasOnlySelectWhenOneTargetIsClearlyCloser() {
        val points = listOf(point(0, 0), point(20, 0), point(20, 160), point(0, 160))
        assertEquals(BoundaryHit.Ambiguous, hit(points, point(10, 0)))
        assertEquals(BoundaryHit.Vertex(0), hit(points, point(2, 0)))
    }

    @Test
    fun vertexAndVisibleHandleTakePriorityOverTheirEdge() {
        val target =
            boundaryMidpoints(
                box,
                listOf(0),
                minimumSpacing = 48f,
                topology = BoundaryTopology.CLOSED,
            ).single()
        assertEquals(BoundaryHit.Vertex(0), hit(box, point(12, 0), listOf(target)))
        assertEquals(BoundaryHit.Midpoint(0), hit(box, point(89, 5), listOf(target)))
        assertEquals(BoundaryHit.Edge(0), hit(box, point(89, 5)))
        assertEquals(BoundaryHit.Background, hit(box, point(89, 30)))
    }

    @Test
    fun zoomedOutAndCrowdedMidpointsAreSuppressedWithoutChangingTheRing() {
        val zoomedOut = box.map { BoundaryScreenPoint(it.x / 2, it.y / 2) }
        val crowded = listOf(point(0, 0), point(180, 0), point(94, 3), point(0, 160))
        assertEquals(emptyList(), boundaryMidpoints(zoomedOut, listOf(0), 48f, BoundaryTopology.CLOSED))
        assertEquals(emptyList(), boundaryMidpoints(crowded, listOf(0), 48f, BoundaryTopology.CLOSED))
        assertEquals(
            BoundaryHandle(0, point(90, 0)),
            boundaryMidpoints(box, listOf(0), 48f, BoundaryTopology.CLOSED).single(),
        )
    }

    @Test
    fun insertionOnClosingEdgeKeepsBothEndpointsAndOffersTwoNewMidpoints() {
        assertEquals(BoundaryHit.Edge(3), hit(box, point(0, 80), topology = BoundaryTopology.CLOSED))
        val start = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 2.0), GeoPoint(-2.0, 2.0), GeoPoint(-2.0, 0.0))
        val moved = GeoPoint(-1.0, -0.3)
        val target = BoundaryHit.Midpoint(3)
        assertEquals(start + moved, moveBoundaryPoint(start, target, moved, BoundaryTopology.CLOSED))
        val points = box + point(-80, 80)
        assertEquals(
            listOf(3, 4),
            boundaryMidpoints(points, listOf(3, 4), 48f, BoundaryTopology.CLOSED).map { it.edge },
        )
    }

    @Test
    fun movingVertexReplacesThatIndexAndCannotMutateTheStartingSnapshot() {
        val start = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 2.0), GeoPoint(-2.0, 2.0))
        val moved = GeoPoint(-1.0, 2.5)
        assertEquals(
            listOf(start[0], moved, start[2]),
            moveBoundaryPoint(start, BoundaryHit.Vertex(1), moved, BoundaryTopology.CLOSED),
        )
        assertEquals(GeoPoint(0.0, 2.0), start[1])
        assertNull(moveBoundaryPoint(start, BoundaryHit.Vertex(3), moved, BoundaryTopology.CLOSED))
        assertNull(moveBoundaryPoint(start, BoundaryHit.Midpoint(3), moved, BoundaryTopology.CLOSED))
    }

    @Test
    fun openTopologyEnumeratesOnlyDrawnSegments() {
        assertEquals(BoundaryHit.Edge(0), hit(box, point(90, 0), topology = BoundaryTopology.OPEN))
        assertEquals(BoundaryHit.Edge(1), hit(box, point(180, 80), topology = BoundaryTopology.OPEN))
        assertEquals(BoundaryHit.Edge(2), hit(box, point(90, 160), topology = BoundaryTopology.OPEN))
        assertEquals(BoundaryHit.Background, hit(box, point(0, 80), topology = BoundaryTopology.OPEN))
        assertEquals(BoundaryHit.Edge(3), hit(box, point(0, 80), topology = BoundaryTopology.CLOSED))
    }

    @Test
    fun zeroOneAndTwoVertexTopologiesExposeOnlyExistingTargets() {
        assertEquals(BoundaryHit.Background, hit(emptyList(), point(10, 10), topology = BoundaryTopology.OPEN))
        val single = listOf(point(10, 20))
        assertEquals(BoundaryHit.Vertex(0), hit(single, point(12, 22), topology = BoundaryTopology.OPEN))
        assertEquals(BoundaryHit.Background, hit(single, point(80, 20), topology = BoundaryTopology.OPEN))
        val two = listOf(point(0, 0), point(180, 0))
        assertEquals(BoundaryHit.Edge(0), hit(two, point(90, 0), topology = BoundaryTopology.OPEN))
        assertEquals(BoundaryHit.Background, hit(two, point(90, 0), topology = BoundaryTopology.CLOSED))
        assertEquals(emptyList(), boundaryMidpoints(two, listOf(0), 48f, BoundaryTopology.CLOSED))
        assertEquals(
            listOf(BoundaryHandle(0, point(90, 0))),
            boundaryMidpoints(two, listOf(0), 48f, BoundaryTopology.OPEN),
        )
        assertEquals(
            listOf(BoundaryHandle(0, point(90, 0))),
            boundaryMidpoints(two, listOf(0, 1), 48f, BoundaryTopology.OPEN),
        )
    }

    @Test
    fun openMidpointInsertionWorksAtFirstAndLastSegmentsButNotOnTheAbsentClosingEdge() {
        val open =
            listOf(
                GeoPoint(0.0, 0.0),
                GeoPoint(0.0, 2.0),
                GeoPoint(2.0, 2.0),
                GeoPoint(2.0, 0.0),
            )
        val first = GeoPoint(1.0, 0.5)
        val firstInserted = moveBoundaryPoint(open, BoundaryHit.Midpoint(0), first, BoundaryTopology.OPEN)
        assertEquals(listOf(open[0], first, open[1], open[2], open[3]), firstInserted)
        assertEquals(1, BoundaryHit.Midpoint(0).vertexIndex)
        assertEquals(listOf(0, 1), BoundaryHit.Midpoint(0).resultingEdges())
        assertTrue(BoundaryTopology.OPEN.isValidSegment(0, firstInserted!!.size))
        assertTrue(BoundaryTopology.OPEN.isValidSegment(1, firstInserted.size))

        val last = GeoPoint(1.0, 1.0)
        val lastInserted = moveBoundaryPoint(open, BoundaryHit.Midpoint(2), last, BoundaryTopology.OPEN)
        assertEquals(listOf(open[0], open[1], open[2], last, open[3]), lastInserted)
        assertEquals(3, BoundaryHit.Midpoint(2).vertexIndex)
        assertEquals(listOf(2, 3), BoundaryHit.Midpoint(2).resultingEdges())
        assertTrue(BoundaryTopology.OPEN.isValidSegment(2, lastInserted!!.size))
        assertTrue(BoundaryTopology.OPEN.isValidSegment(3, lastInserted.size))

        assertNull(moveBoundaryPoint(open, BoundaryHit.Midpoint(3), last, BoundaryTopology.OPEN))
        val points = box + point(90, 80)
        assertEquals(
            listOf(2, 3),
            boundaryMidpoints(points, listOf(2, 3), 48f, BoundaryTopology.OPEN).map { it.edge },
        )
    }

    private fun hit(
        vertices: List<BoundaryScreenPoint>,
        query: BoundaryScreenPoint,
        handles: List<BoundaryHandle> = emptyList(),
        topology: BoundaryTopology = BoundaryTopology.CLOSED,
    ) = resolveBoundaryHit(vertices, handles, query, density = 1f, topology = topology)

    private fun point(
        x: Int,
        y: Int,
    ) = BoundaryScreenPoint(x.toFloat(), y.toFloat())
}
