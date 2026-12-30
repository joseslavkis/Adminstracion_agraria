package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint

/** Pure geometry handed to each MapLibre layer; fill and outline never share coordinates ambiguously. */
internal data class BoundaryRenderGeometry(
    val fillRing: List<GeoPoint>?,
    val outlineLine: List<GeoPoint>,
    val vertexPoints: List<GeoPoint>,
    val selectedEdgeLines: List<Pair<GeoPoint, GeoPoint>>,
)

internal fun boundaryRenderGeometry(
    vertices: List<GeoPoint>,
    drawing: Boolean,
    invalid: Boolean,
    selectedEdges: List<Int>,
): BoundaryRenderGeometry {
    val closedRing = !drawing && vertices.size >= MIN_RING_VERTICES
    val ring = if (closedRing) vertices + vertices.first() else null
    val outline =
        when {
            vertices.size < MIN_LINE_VERTICES -> emptyList()
            ring != null -> ring
            else -> vertices
        }
    val edges =
        if (closedRing) {
            selectedEdges.distinct().filter { it in vertices.indices }.map { edge ->
                vertices[edge] to vertices[(edge + 1) % vertices.size]
            }
        } else {
            emptyList()
        }
    return BoundaryRenderGeometry(
        fillRing = ring?.takeUnless { invalid },
        outlineLine = outline,
        vertexPoints = vertices,
        selectedEdgeLines = edges,
    )
}

private const val MIN_RING_VERTICES = 3
private const val MIN_LINE_VERTICES = 2
