package com.joseslavkis.agro.mobile.core.domain.fields

import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.GeometryFactory
import org.locationtech.jts.geom.LineString
import org.locationtech.jts.geom.Polygon
import org.locationtech.jts.geom.TopologyException
import org.locationtech.jts.operation.overlayng.OverlayNG
import org.locationtech.jts.operation.polygonize.Polygonizer
import org.locationtech.jts.operation.relate.RelateOp

/** Previews a partition by a simple open line with endpoints connected to the boundary. */
fun SectorGeometry.dividedBy(line: List<GeoPoint>): List<SectorGeometry>? {
    if (line.size < 2 || !FieldBoundary.isValidOpenPath(line)) return null
    return try {
        prepareGuide(line)?.let { prepared ->
            polygonizeDivision(prepared.source, prepared.guide, prepared.nodes)
        }
    } catch (_: TopologyException) {
        null // Reject an ambiguous guide without moving or trimming the source.
    }
}

private class PreparedGuide(
    val source: Geometry,
    val guide: LineString,
    val nodes: List<GeoPoint>,
)

private fun SectorGeometry.prepareGuide(line: List<GeoPoint>): PreparedGuide? {
    val noded = polygons.nodeAt(line)
    val nodedBoundary = noded.toTopology().boundary
    val endpoints = listOf(line.first(), line.last())
    val covered =
        endpoints.map { endpoint ->
            RelateOp
                .relate(
                    nodedBoundary,
                    guideFactory.createPoint(Coordinate(endpoint.longitude, endpoint.latitude)),
                ).isCovers
        }
    if (covered.all { it }) {
        val nodes = (polygons.vertices() + line.asSequence()).distinct().toList()
        val source = noded.nodeAt(nodes).toTopology()
        return PreparedGuide(source, source.factory.lineString(line), nodes)
    }
    return snappedGuide(noded, line, covered)
}

private fun SectorGeometry.snappedGuide(
    noded: List<SectorPolygon>,
    line: List<GeoPoint>,
    covered: List<Boolean>,
): PreparedGuide? {
    val endpoints = listOf(line.first(), line.last())
    val resolved =
        endpoints.mapIndexed { index, endpoint ->
            if (covered[index]) {
                endpoint
            } else {
                polygons.nearestBoundaryPoint(endpoint, ENDPOINT_SNAP_TOLERANCE_DEGREES)
            }
        }
    val targets = resolved.takeIf { points -> points.none { it == null } }?.filterNotNull()
    return targets?.let { points ->
        val shape = points.fold(noded as List<SectorPolygon>?) { current, point -> current?.insertBoundaryPoint(point) }
        shape?.let { expanded ->
            val snapped = line.toMutableList()
            snapped[0] = points[0]
            snapped[snapped.lastIndex] = points[1]
            val nodes = (expanded.vertices() + snapped.asSequence()).distinct().toList()
            val source = expanded.nodeAt(nodes).toTopology()
            PreparedGuide(source, source.factory.lineString(snapped), nodes)
        }
    }
}

private val guideFactory = GeometryFactory()

private fun GeometryFactory.lineString(points: List<GeoPoint>): LineString =
    createLineString(points.map { Coordinate(it.longitude, it.latitude) }.toTypedArray())

private fun List<SectorPolygon>.insertBoundaryPoint(point: GeoPoint): List<SectorPolygon>? {
    var bestDistance = Double.MAX_VALUE
    var bestPolygon = -1
    var bestHole = -1
    var bestEdge = -1
    forEachIndexed { polygonIndex, polygon ->
        val rings = listOf(-1 to polygon.shell) + polygon.holes.mapIndexed { hole, ring -> hole to ring }
        for ((holeIndex, ring) in rings) {
            for (edge in ring.indices) {
                val start = ring[edge]
                val end = ring[(edge + 1) % ring.size]
                val dx = end.longitude - start.longitude
                val dy = end.latitude - start.latitude
                val t = segmentParameter(point, start, dx, dy, dx * dx + dy * dy)
                val candidate = GeoPoint(start.latitude + dy * t, start.longitude + dx * t)
                val ddx = candidate.longitude - point.longitude
                val ddy = candidate.latitude - point.latitude
                val distance = ddx * ddx + ddy * ddy
                if (distance < bestDistance) {
                    bestDistance = distance
                    bestPolygon = polygonIndex
                    bestHole = holeIndex
                    bestEdge = edge
                }
            }
        }
    }
    if (bestPolygon < 0) return null
    return mapIndexed { polygonIndex, polygon ->
        if (polygonIndex != bestPolygon) {
            polygon
        } else {
            SectorPolygon(
                shell = polygon.shell.insertAfterEdge(bestEdge, if (bestHole == -1) point else null),
                holes =
                    polygon.holes.mapIndexed { hole, ring ->
                        ring.insertAfterEdge(bestEdge, if (bestHole == hole) point else null)
                    },
            )
        }
    }
}

private fun List<GeoPoint>.insertAfterEdge(
    edge: Int,
    point: GeoPoint?,
): List<GeoPoint> =
    if (point == null) {
        this
    } else {
        toMutableList().apply { add(edge + 1, point) }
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
