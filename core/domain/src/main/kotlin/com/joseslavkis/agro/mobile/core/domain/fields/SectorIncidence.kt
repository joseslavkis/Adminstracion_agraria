package com.joseslavkis.agro.mobile.core.domain.fields

internal fun List<SectorPolygon>.vertices(): Sequence<GeoPoint> =
    asSequence().flatMap { part -> part.shell.asSequence() + part.holes.asSequence().flatten() }

/** Refines only comparison rings; all added nodes are existing, exactly incident WGS84 points. */
internal fun List<SectorPolygon>.nodeAt(points: List<GeoPoint>): List<SectorPolygon> =
    map { part -> SectorPolygon(part.shell.nodeRingAt(points), part.holes.map { it.nodeRingAt(points) }) }

private fun List<GeoPoint>.nodeRingAt(points: List<GeoPoint>): List<GeoPoint> =
    buildList {
        for (index in this@nodeRingAt.indices) {
            val start = this@nodeRingAt[index]
            val end = this@nodeRingAt[(index + 1) % this@nodeRingAt.size]
            add(start)
            addAll(incidentNodes(start, end, points))
        }
    }

private fun incidentNodes(
    start: GeoPoint,
    end: GeoPoint,
    points: List<GeoPoint>,
): List<GeoPoint> {
    val useLongitude = start.longitude != end.longitude
    val ascending = if (useLongitude) start.longitude < end.longitude else start.latitude < end.latitude
    val latitudeRange = minOf(start.latitude, end.latitude)..maxOf(start.latitude, end.latitude)
    val longitudeRange = minOf(start.longitude, end.longitude)..maxOf(start.longitude, end.longitude)
    return points
        .filter {
            it != start && it != end && it.latitude in latitudeRange && it.longitude in longitudeRange &&
                (start.latitude == end.latitude || !useLongitude || collinearInDecimal(start, end, it))
        }.sortedBy { point ->
            val dimension = if (useLongitude) point.longitude else point.latitude
            if (ascending) dimension else -dimension
        }
}

// JTS operates on binary doubles; use the same decimal interpretation as FieldBoundary for incidence.
private fun collinearInDecimal(
    start: GeoPoint,
    end: GeoPoint,
    point: GeoPoint,
): Boolean {
    val x = start.longitude.toBigDecimal()
    val y = start.latitude.toBigDecimal()
    val left = (end.longitude.toBigDecimal() - x) * (point.latitude.toBigDecimal() - y)
    val right = (end.latitude.toBigDecimal() - y) * (point.longitude.toBigDecimal() - x)
    return left.compareTo(right) == 0
}
