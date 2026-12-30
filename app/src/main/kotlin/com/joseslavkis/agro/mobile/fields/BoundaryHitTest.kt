package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import kotlin.math.hypot

internal data class BoundaryScreenPoint(
    val x: Float,
    val y: Float,
) {
    operator fun plus(other: BoundaryScreenPoint) = BoundaryScreenPoint(x + other.x, y + other.y)

    operator fun minus(other: BoundaryScreenPoint) = BoundaryScreenPoint(x - other.x, y - other.y)

    operator fun times(fraction: Float) = BoundaryScreenPoint(x * fraction, y * fraction)

    fun distanceTo(other: BoundaryScreenPoint): Float = hypot(x - other.x, y - other.y)

    fun dot(other: BoundaryScreenPoint): Float = x * other.x + y * other.y
}

internal data class BoundaryHandle(
    val edge: Int,
    val position: BoundaryScreenPoint,
)

internal val BoundaryHit.DragTarget.vertexIndex: Int
    get() =
        when (this) {
            is BoundaryHit.Vertex -> index
            is BoundaryHit.Midpoint -> edge + 1
        }

internal fun BoundaryHit.DragTarget.resultingEdges(): List<Int> =
    when (this) {
        is BoundaryHit.Vertex -> emptyList()
        is BoundaryHit.Midpoint -> listOf(edge, edge + 1)
    }

sealed interface BoundaryHit {
    data object Background : BoundaryHit

    data object Ambiguous : BoundaryHit

    data class Edge(
        val index: Int,
    ) : BoundaryHit

    sealed interface DragTarget : BoundaryHit

    data class Vertex(
        val index: Int,
    ) : DragTarget

    data class Midpoint(
        val edge: Int,
    ) : DragTarget
}

internal fun resolveBoundaryHit(
    vertices: List<BoundaryScreenPoint>,
    handles: List<BoundaryHandle>,
    query: BoundaryScreenPoint,
    density: Float,
    topology: BoundaryTopology,
): BoundaryHit {
    val pointHits = NearestBoundaryHit(POINT_RADIUS_DP * density, AMBIGUITY_DP * density)
    vertices.forEachIndexed { index, position ->
        pointHits.consider(BoundaryHit.Vertex(index), position.distanceTo(query))
    }
    handles.forEach { handle ->
        pointHits.consider(BoundaryHit.Midpoint(handle.edge), handle.position.distanceTo(query))
    }
    // A close call between points is not permission to fall through to the edge.
    return pointHits.resolved() ?: resolveBoundaryEdge(vertices, query, density, topology)
}

private fun resolveBoundaryEdge(
    vertices: List<BoundaryScreenPoint>,
    query: BoundaryScreenPoint,
    density: Float,
    topology: BoundaryTopology,
): BoundaryHit {
    val segmentCount = topology.segmentCount(vertices.size)
    if (segmentCount == 0) return BoundaryHit.Background
    val edgeHits = NearestBoundaryHit(EDGE_RADIUS_DP * density, AMBIGUITY_DP * density)
    for (edge in 0 until segmentCount) {
        val (start, end) = topology.segmentEndpoints(vertices, edge) ?: continue
        edgeHits.consider(BoundaryHit.Edge(edge), distanceToSegment(query, start, end))
    }
    return edgeHits.resolved() ?: BoundaryHit.Background
}

internal fun boundaryMidpoints(
    vertices: List<BoundaryScreenPoint>,
    edges: List<Int>,
    minimumSpacing: Float,
    topology: BoundaryTopology,
): List<BoundaryHandle> {
    if (vertices.isEmpty() || vertices.size >= FieldBoundary.MAX_VERTICES) return emptyList()
    val candidates =
        edges.distinct().mapNotNull { edge ->
            val (start, end) = topology.segmentEndpoints(vertices, edge) ?: return@mapNotNull null
            val midpoint = (start + end) * MIDPOINT_FRACTION
            BoundaryHandle(edge, midpoint).takeIf {
                vertices.none { vertex -> vertex.distanceTo(midpoint) < minimumSpacing }
            }
        }
    return candidates.filter { candidate ->
        candidates.none { other ->
            other.edge != candidate.edge && other.position.distanceTo(candidate.position) < minimumSpacing
        }
    }
}

internal fun moveBoundaryPoint(
    vertices: List<GeoPoint>,
    target: BoundaryHit.DragTarget,
    point: GeoPoint,
    topology: BoundaryTopology,
): List<GeoPoint>? {
    if (!point.isValidCoordinate()) return null
    return when (target) {
        is BoundaryHit.Vertex -> {
            vertices
                .takeIf { target.index in it.indices }
                ?.toMutableList()
                ?.apply { set(target.index, point) }
        }

        is BoundaryHit.Midpoint -> {
            vertices
                .takeIf {
                    it.size < FieldBoundary.MAX_VERTICES &&
                        topology.isValidSegment(target.edge, it.size)
                }?.toMutableList()
                ?.apply { add(target.edge + 1, point) }
        }
    }
}

private fun distanceToSegment(
    query: BoundaryScreenPoint,
    start: BoundaryScreenPoint,
    end: BoundaryScreenPoint,
): Float {
    val segment = end - start
    val squareLength = segment.dot(segment)
    if (squareLength == 0f) return query.distanceTo(start)
    val fraction = ((query - start).dot(segment) / squareLength).coerceIn(0f, 1f)
    return query.distanceTo(start + segment * fraction)
}

private class NearestBoundaryHit(
    private val radius: Float,
    private val ambiguity: Float,
) {
    private var nearest: BoundaryHit? = null
    private var nearestDistance = Float.POSITIVE_INFINITY
    private var secondDistance = Float.POSITIVE_INFINITY

    fun consider(
        hit: BoundaryHit,
        distance: Float,
    ) {
        if (distance < nearestDistance) {
            secondDistance = nearestDistance
            nearestDistance = distance
            nearest = hit
        } else if (distance < secondDistance) {
            secondDistance = distance
        }
    }

    fun resolved(): BoundaryHit? =
        when {
            nearestDistance > radius -> null
            secondDistance - nearestDistance < ambiguity -> BoundaryHit.Ambiguous
            else -> nearest
        }
}

private const val POINT_RADIUS_DP = 24f
private const val EDGE_RADIUS_DP = 16f
private const val AMBIGUITY_DP = 5f
private const val MIDPOINT_FRACTION = 0.5f
