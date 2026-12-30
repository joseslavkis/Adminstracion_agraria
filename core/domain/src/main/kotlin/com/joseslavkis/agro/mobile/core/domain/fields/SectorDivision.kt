package com.joseslavkis.agro.mobile.core.domain.fields

import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.LineString
import org.locationtech.jts.geom.Polygon
import org.locationtech.jts.geom.TopologyException
import org.locationtech.jts.operation.overlayng.OverlayNG
import org.locationtech.jts.operation.polygonize.Polygonizer
import org.locationtech.jts.operation.relate.RelateOp

/** Previews a partition by a simple open line with explicitly connected endpoints. */
fun SectorGeometry.dividedBy(line: List<GeoPoint>): List<SectorGeometry>? {
    if (line.size < 2 || !FieldBoundary.isValidOpenPath(line)) return null
    val nodes = (polygons.vertices() + line.asSequence()).distinct().toList()
    val source = polygons.nodeAt(nodes).toTopology()
    val guide = source.factory.createLineString(line.map { Coordinate(it.longitude, it.latitude) }.toTypedArray())

    return try {
        polygonizeDivision(source, guide, nodes)
    } catch (_: TopologyException) {
        null // Reject an ambiguous guide without moving or trimming the source.
    }
}

private fun polygonizeDivision(
    source: Geometry,
    guide: LineString,
    nodes: List<GeoPoint>,
): List<SectorGeometry>? {
    val boundary = source.boundary
    if (!RelateOp.relate(boundary, guide.startPoint).isCovers ||
        !RelateOp.relate(boundary, guide.endPoint).isCovers ||
        RelateOp.relate(boundary, guide).matches("1********")
    ) {
        return null
    }

    // For concave inputs the guide can leave and reenter; only the interior linework is used.
    val cut = OverlayNG.overlay(guide, source, OverlayNG.INTERSECTION)
    val linework = OverlayNG.overlay(boundary, cut, OverlayNG.UNION)
    val polygonizer = Polygonizer()
    polygonizer.add(linework)
    val faces = polygonizer.polygons.filterIsInstance<Polygon>().filter { RelateOp.relate(source, it).isCovers }
    val pieces =
        faces
            .takeIf { it.size > source.numGeometries && polygonizer.hasClosedFaces() && it.conserves(source) }
            ?.mapNotNull { it.toSectorGeometry(nodes) }
    return pieces?.takeIf { it.size == faces.size && !it.hasAreaOverlap() }
}

private fun Polygonizer.hasClosedFaces(): Boolean =
    listOf(dangles, cutEdges, invalidRingLines).all { edges ->
        edges.isEmpty()
    }

private fun List<Polygon>.conserves(source: Geometry): Boolean {
    val empty: Geometry = source.factory.createPolygon()
    val merged = fold(empty) { union, face -> OverlayNG.overlay(union, face, OverlayNG.UNION) }
    return RelateOp.relate(source, merged).isEquals(source.dimension, merged.dimension)
}

private fun List<SectorGeometry>.hasAreaOverlap(): Boolean =
    indices.any { first ->
        (first + 1 until size).any { second -> this[first].overlapsAreaWith(this[second]) }
    }
