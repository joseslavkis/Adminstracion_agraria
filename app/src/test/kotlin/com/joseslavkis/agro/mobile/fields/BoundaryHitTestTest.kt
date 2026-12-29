package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
        val target = boundaryMidpoints(box, listOf(0), minimumSpacing = 48f).single()
        assertEquals(BoundaryHit.Vertex(0), hit(box, point(12, 0), listOf(target)))
        assertEquals(BoundaryHit.Midpoint(0), hit(box, point(89, 5), listOf(target)))
        assertEquals(BoundaryHit.Edge(0), hit(box, point(89, 5)))
        assertEquals(BoundaryHit.Background, hit(box, point(89, 30)))
    }

    @Test
    fun zoomedOutAndCrowdedMidpointsAreSuppressedWithoutChangingTheRing() {
        val zoomedOut = box.map { BoundaryScreenPoint(it.x / 2, it.y / 2) }
        val crowded = listOf(point(0, 0), point(180, 0), point(94, 3), point(0, 160))
        assertEquals(emptyList(), boundaryMidpoints(zoomedOut, listOf(0), minimumSpacing = 48f))
        assertEquals(emptyList(), boundaryMidpoints(crowded, listOf(0), minimumSpacing = 48f))
        assertEquals(BoundaryHandle(0, point(90, 0)), boundaryMidpoints(box, listOf(0), minimumSpacing = 48f).single())
    }

    @Test
    fun insertionOnClosingEdgeKeepsBothEndpointsAndOffersTwoNewMidpoints() {
        assertEquals(BoundaryHit.Edge(3), hit(box, point(0, 80)))
        val start = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 2.0), GeoPoint(-2.0, 2.0), GeoPoint(-2.0, 0.0))
        val moved = GeoPoint(-1.0, -0.3)
        val target = BoundaryHit.Midpoint(3)
        assertEquals(start + moved, moveBoundaryPoint(start, target, moved))
        val points = box + point(-80, 80)
        assertEquals(listOf(3, 4), boundaryMidpoints(points, listOf(3, 4), minimumSpacing = 48f).map { it.edge })
    }

    @Test
    fun movingVertexReplacesThatIndexAndCannotMutateTheStartingSnapshot() {
        val start = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 2.0), GeoPoint(-2.0, 2.0))
        val moved = GeoPoint(-1.0, 2.5)
        assertEquals(listOf(start[0], moved, start[2]), moveBoundaryPoint(start, BoundaryHit.Vertex(1), moved))
        assertEquals(GeoPoint(0.0, 2.0), start[1])
        assertNull(moveBoundaryPoint(start, BoundaryHit.Vertex(3), moved))
        assertNull(moveBoundaryPoint(start, BoundaryHit.Midpoint(3), moved))
    }

    private fun hit(
        vertices: List<BoundaryScreenPoint>,
        query: BoundaryScreenPoint,
        handles: List<BoundaryHandle> = emptyList(),
    ) = resolveBoundaryHit(vertices, handles, query, density = 1f)

    private fun point(
        x: Int,
        y: Int,
    ) = BoundaryScreenPoint(x.toFloat(), y.toFloat())
}
