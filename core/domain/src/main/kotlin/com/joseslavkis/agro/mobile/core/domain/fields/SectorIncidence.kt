package com.joseslavkis.agro.mobile.core.domain.fields

import java.math.BigDecimal
import kotlin.math.abs

internal fun List<SectorPolygon>.vertices(): Sequence<GeoPoint> =
    asSequence().flatMap { part -> part.shell.asSequence() + part.holes.asSequence().flatten() }

/** Refines only comparison rings, including correctly rounded nodes at oblique intersections. */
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
                (start.latitude == end.latitude || !useLongitude || incidentToObliqueEdge(start, end, it))
        }.sortedBy { point ->
            val dimension = if (useLongitude) point.longitude else point.latitude
            if (ascending) dimension else -dimension
        }
}

private fun incidentToObliqueEdge(
    start: GeoPoint,
    end: GeoPoint,
    point: GeoPoint,
): Boolean {
    if (collinearInDecimal(start, end, point)) return true
    val byLongitude = abs(end.longitude - start.longitude) >= abs(end.latitude - start.latitude)
    val startAlong = BigDecimal(if (byLongitude) start.longitude else start.latitude)
    val startAcross = BigDecimal(if (byLongitude) start.latitude else start.longitude)
    val along = BigDecimal(if (byLongitude) point.longitude else point.latitude) - startAlong
    val across = if (byLongitude) point.latitude else point.longitude
    val length = BigDecimal(if (byLongitude) end.longitude else end.latitude) - startAlong
    val rise = BigDecimal(if (byLongitude) end.latitude else end.longitude) - startAcross
    val residual = (BigDecimal(across) - startAcross) * length - along * rise
    // Use the exact rounding cell of the stored ordinate, not a spatial tolerance or coordinate grid.
    val towardEdge =
        if (residual.signum() == length.signum()) Math.nextDown(across) else Math.nextUp(across)
    val roundingWidth = (BigDecimal(towardEdge) - BigDecimal(across)).abs()
    val distance = residual.abs() * BigDecimal.valueOf(2L)
    val limit = length.abs() * roundingWidth
    return distance < limit || (distance.compareTo(limit) == 0 && across.toBits() and 1L == 0L)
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
