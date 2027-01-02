package com.joseslavkis.agro.mobile.core.domain.fields

import org.locationtech.jts.geom.TopologyException
import org.locationtech.jts.operation.overlayng.OverlayNG

/** Intersects a sketch with unclassified land without editing the perimeter or any sector. */
fun Field.clipSectorDraft(
    sketch: List<SectorPolygon>,
    sectors: List<FieldSector>,
    editingSectorId: SectorId? = null,
): SectorGeometry? {
    val perimeter = boundary
    val drawn = SectorGeometry.create(sketch)
    if (perimeter == null || drawn == null) return null
    val obstacles = sectors.filter { !it.archived && it.id != editingSectorId }
    val distribution = sectorDistribution(obstacles) as? FieldSectorDistribution.Measured
    val available = (distribution?.unclassified as? UnclassifiedSurface.Remaining)?.polygons
    return available?.let {
        intersectDraft(drawn.polygons, it)?.takeIf { clipped ->
            clipped.isWithin(perimeter) && obstacles.none { obstacle -> obstacle.geometry.overlapsAreaWith(clipped) }
        }
    }
}

private fun intersectDraft(
    drawn: List<SectorPolygon>,
    available: List<SectorPolygon>,
): SectorGeometry? {
    val nodes = (drawn.vertices() + available.vertices()).distinct().toList()
    return try {
        val input = drawn.nodeAt(nodes).toTopology()
        val mask = available.nodeAt(nodes).toTopology()
        val overlay = OverlayNG(input, mask, OverlayNG.INTERSECTION)
        overlay.setStrictMode(true)
        val result = overlay.result
        // Clipping introduces intersection nodes; only the floating-precision overlay may supply them.
        val intersections = result.coordinates.map { GeoPoint(it.y + 0.0, it.x + 0.0) }
        result.toSectorGeometry((nodes + intersections).distinct())?.takeIf {
            relate(drawn, it.polygons).isCovers && relate(available, it.polygons).isCovers
        }
    } catch (_: TopologyException) {
        null
    }
}
