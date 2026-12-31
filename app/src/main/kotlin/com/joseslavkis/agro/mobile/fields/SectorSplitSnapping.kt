package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import kotlin.math.cos

/**
 * Snaps [point] to the nearest point of [geometry] rings when within [toleranceMeters].
 *
 * The tolerance is supplied by the screen in metres derived from the current zoom and touch
 * radius, so it never becomes a fixed geographic tolerance. Returns null when nothing is close.
 */
internal fun snapToSurfaceBoundary(
    point: GeoPoint,
    geometry: SectorGeometry,
    toleranceMeters: Double,
): GeoPoint? {
    if (!point.isValidCoordinate() || !toleranceMeters.isFinite() || toleranceMeters <= 0.0) return null
    val nearest = NearestSnap(point, toleranceMeters, cos(Math.toRadians(point.latitude)))
    for (ring in geometry.polygons.boundaryRings()) {
        for (index in ring.indices) {
            nearest.consider(ring[index], ring[(index + 1) % ring.size])
        }
    }
    return nearest.resolved()
}

private fun List<SectorPolygon>.boundaryRings(): Sequence<List<GeoPoint>> =
    asSequence().flatMap { polygon -> sequenceOf(polygon.shell) + polygon.holes.asSequence() }

private class NearestSnap(
    private val point: GeoPoint,
    toleranceMeters: Double,
    private val cosLatitude: Double,
) {
    private var best: GeoPoint? = null
    private var bestDistance = toleranceMeters * toleranceMeters

    fun consider(
        start: GeoPoint,
        end: GeoPoint,
    ) {
        val candidate = closestPoint(start, end)
        val dx = (candidate.longitude - point.longitude) * cosLatitude * METERS_PER_DEGREE
        val dy = (candidate.latitude - point.latitude) * METERS_PER_DEGREE
        val distance = dx * dx + dy * dy
        if (distance <= bestDistance) {
            best = candidate
            bestDistance = distance
        }
    }

    fun resolved(): GeoPoint? = best

    private fun closestPoint(
        start: GeoPoint,
        end: GeoPoint,
    ): GeoPoint {
        val startX = (start.longitude - point.longitude) * cosLatitude * METERS_PER_DEGREE
        val startY = (start.latitude - point.latitude) * METERS_PER_DEGREE
        val endX = (end.longitude - point.longitude) * cosLatitude * METERS_PER_DEGREE
        val endY = (end.latitude - point.latitude) * METERS_PER_DEGREE
        val dx = endX - startX
        val dy = endY - startY
        val lengthSquared = dx * dx + dy * dy
        val fraction =
            if (lengthSquared == 0.0) {
                0.0
            } else {
                (-(startX * dx + startY * dy) / lengthSquared).coerceIn(0.0, 1.0)
            }
        return when {
            fraction <= 0.0 -> {
                start
            }

            fraction >= 1.0 -> {
                end
            }

            else -> {
                GeoPoint(
                    start.latitude + (end.latitude - start.latitude) * fraction,
                    start.longitude + (end.longitude - start.longitude) * fraction,
                )
            }
        }
    }
}

private const val METERS_PER_DEGREE = 111_320.0
