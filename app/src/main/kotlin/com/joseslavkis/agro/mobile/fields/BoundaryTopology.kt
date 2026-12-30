package com.joseslavkis.agro.mobile.fields

/** Whether the drawn vertices currently form an open polyline or a closed ring. */
enum class BoundaryTopology {
    OPEN,
    CLOSED,
    ;

    fun segmentCount(vertexCount: Int): Int =
        when (this) {
            CLOSED -> if (vertexCount >= MIN_CLOSED_VERTICES) vertexCount else 0
            OPEN -> (vertexCount - 1).coerceAtLeast(0)
        }

    fun isValidSegment(
        edge: Int,
        vertexCount: Int,
    ): Boolean = edge in 0 until segmentCount(vertexCount)

    fun <T> segmentEndpoints(
        vertices: List<T>,
        edge: Int,
    ): Pair<T, T>? {
        if (!isValidSegment(edge, vertices.size)) return null
        return vertices[edge] to vertices[(edge + 1) % vertices.size]
    }
}

private const val MIN_CLOSED_VERTICES = 3
