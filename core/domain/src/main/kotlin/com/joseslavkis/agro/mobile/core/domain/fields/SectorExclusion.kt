package com.joseslavkis.agro.mobile.core.domain.fields

import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.LineString
import org.locationtech.jts.geom.Polygon
import org.locationtech.jts.geom.TopologyException
import org.locationtech.jts.operation.overlayng.OverlayNG
import org.locationtech.jts.operation.relate.RelateOp

/**
 * Previews an explicit reassignment inside this sector. A cut that would clip, erase or
 * introduce a new point is not an exclusion; it must be corrected or handled explicitly.
 */
fun SectorGeometry.excluding(cut: SectorGeometry): SectorGeometry? {
    val nodes = (polygons.vertices() + cut.polygons.vertices()).distinct().toList()
    val source = polygons.nodeAt(nodes).toTopology()
    val removed = cut.polygons.nodeAt(nodes).toTopology()

    return try {
        if (RelateOp.relate(source, removed).isCovers) {
            OverlayNG
                .overlay(source, removed, OverlayNG.DIFFERENCE)
                .toSectorGeometry(nodes)
                ?.takeIf { restoresSource(source, removed, it, nodes) }
        } else {
            null
        }
    } catch (_: TopologyException) {
        null // Numeric ambiguity is a rejected preview, not a geometry repair.
    }
}

private fun restoresSource(
    source: Geometry,
    removed: Geometry,
    remainder: SectorGeometry,
    nodes: List<GeoPoint>,
): Boolean {
    val geometry = remainder.polygons.nodeAt(nodes).toTopology()
    if (RelateOp.relate(geometry, removed).matches("2********")) return false
    val restored = OverlayNG.overlay(geometry, removed, OverlayNG.UNION)
    return RelateOp.relate(source, restored).isEquals(source.dimension, restored.dimension)
}

internal fun Geometry.toSectorGeometry(nodes: List<GeoPoint>): SectorGeometry? =
    toSectorPolygons(nodes)?.let { parts ->
        SectorGeometry.create(parts)
    }

internal fun Geometry.toSectorPolygons(nodes: List<GeoPoint>): List<SectorPolygon>? {
    val known = nodes.toHashSet()
    val parts =
        (0 until numGeometries).mapNotNull { index ->
            (getGeometryN(index) as? Polygon)?.let { it.toSectorPolygon() }
        }
    if (parts.size != numGeometries || parts.vertices().any { it !in known }) return null
    return parts.nodeAt(nodes)
}

private fun Polygon.toSectorPolygon(): SectorPolygon =
    SectorPolygon(
        exteriorRing.toOpenRing(),
        (0 until numInteriorRing).map { getInteriorRingN(it).toOpenRing() },
    )

private fun LineString.toOpenRing(): List<GeoPoint> =
    (0 until numPoints - 1).map {
        val point = getCoordinateN(it)
        GeoPoint(point.y + 0.0, point.x + 0.0)
    }
