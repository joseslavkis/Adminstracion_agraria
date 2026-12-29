package com.joseslavkis.agro.mobile.core.domain.fields

import net.sf.geographiclib.Geodesic
import net.sf.geographiclib.PolygonArea
import java.util.Collections
import kotlin.math.abs
import kotlin.math.roundToLong

/** A WGS84 coordinate in degrees. Boundary construction validates its range. */
data class GeoPoint(
    val latitude: Double,
    val longitude: Double,
)

/** One simple exterior ring; its first vertex is not repeated at the end. */
class FieldBoundary private constructor(
    val vertices: List<GeoPoint>,
    val area: Hectares,
    val perimeterMeters: Double,
) {
    override fun equals(other: Any?): Boolean = other is FieldBoundary && vertices == other.vertices

    override fun hashCode(): Int = vertices.hashCode()

    companion object {
        const val MAX_VERTICES = 2048
        private const val MIN_VERTICES = 3
        private const val MAX_LATITUDE = 90.0
        private const val MAX_LONGITUDE = 180.0
        private const val ORIENTATION_RELATIVE_ERROR = 1e-14

        fun create(points: List<GeoPoint>): FieldBoundary? {
            val ring =
                normalizedRing(points)
                    ?.takeUnless { it.toSet().size != it.size || hasIntersectingEdges(it) } ?: return null
            val result = measure(ring)
            return area(result.area)
                ?.takeIf { result.perimeter.isFinite() && result.perimeter > 0 }
                ?.let { FieldBoundary(Collections.unmodifiableList(ring), it, result.perimeter) }
        }

        /** Geodesic feedback for editing only. A non-null result does not establish a simple polygon. */
        fun estimateArea(points: List<GeoPoint>): Hectares? = normalizedRing(points)?.let { area(measure(it).area) }

        private fun measure(ring: List<GeoPoint>) =
            PolygonArea(Geodesic.WGS84, false).run {
                ring.forEach { AddPoint(it.latitude, it.longitude) }
                Compute(false, true)
            }

        private fun area(signedMeters: Double): Hectares? =
            signedMeters.takeIf(Double::isFinite)?.let { Hectares.fromSquareMeters(abs(it).roundToLong()) }

        private fun normalizedRing(points: List<GeoPoint>): List<GeoPoint>? {
            val validCoordinates =
                points.size in MIN_VERTICES..MAX_VERTICES + 1 &&
                    points.all { abs(it.latitude) < MAX_LATITUDE && abs(it.longitude) <= MAX_LONGITUDE }
            if (!validCoordinates) return null
            val normalized =
                points.map { point ->
                    val longitude = if (point.longitude == MAX_LONGITUDE) -MAX_LONGITUDE else point.longitude + 0.0
                    GeoPoint(point.latitude + 0.0, longitude)
                }
            val ring = if (normalized.first() == normalized.last()) normalized.dropLast(1) else normalized
            return ring.takeIf {
                it.size in MIN_VERTICES..MAX_VERTICES &&
                    it.maxOf(GeoPoint::longitude) - it.minOf(GeoPoint::longitude) < MAX_LONGITUDE
            }
        }

        private fun hasIntersectingEdges(ring: List<GeoPoint>): Boolean =
            // Intersections use the straight coordinate-space edges of the exterior ring, not a planar area formula.
            ring.indices.any { i ->
                val a = ring[i]
                val b = ring[(i + 1) % ring.size]
                val c = ring[(i + 2) % ring.size]
                val backtracks = orientation(a, b, c) == 0 && !inBounds(a, c, b)
                backtracks ||
                    (i + 2 until ring.size).any { j ->
                        !(i == 0 && j == ring.lastIndex) && intersects(a, b, ring[j], ring[(j + 1) % ring.size])
                    }
            }

        private fun intersects(
            a: GeoPoint,
            b: GeoPoint,
            c: GeoPoint,
            d: GeoPoint,
        ): Boolean {
            if (!rangesOverlap(a.latitude, b.latitude, c.latitude, d.latitude) ||
                !rangesOverlap(a.longitude, b.longitude, c.longitude, d.longitude)
            ) {
                return false
            }
            val abC = orientation(a, b, c)
            val abD = orientation(a, b, d)
            val cdA = orientation(c, d, a)
            val cdB = orientation(c, d, b)
            return (abC * abD < 0 && cdA * cdB < 0) ||
                (abC == 0 && inBounds(a, b, c)) ||
                (abD == 0 && inBounds(a, b, d)) ||
                (cdA == 0 && inBounds(c, d, a)) ||
                (cdB == 0 && inBounds(c, d, b))
        }

        private fun rangesOverlap(
            a: Double,
            b: Double,
            c: Double,
            d: Double,
        ): Boolean = maxOf(minOf(a, b), minOf(c, d)) <= minOf(maxOf(a, b), maxOf(c, d))

        private fun inBounds(
            a: GeoPoint,
            b: GeoPoint,
            p: GeoPoint,
        ): Boolean =
            p.latitude in minOf(a.latitude, b.latitude)..maxOf(a.latitude, b.latitude) &&
                p.longitude in minOf(a.longitude, b.longitude)..maxOf(a.longitude, b.longitude)

        private fun orientation(
            a: GeoPoint,
            b: GeoPoint,
            c: GeoPoint,
        ): Int {
            val left = (b.longitude - a.longitude) * (c.latitude - a.latitude)
            val right = (b.latitude - a.latitude) * (c.longitude - a.longitude)
            val determinant = left - right
            if (abs(determinant) > (abs(left) + abs(right)) * ORIENTATION_RELATIVE_ERROR) {
                return determinant.compareTo(0.0)
            }
            val ax = a.longitude.toBigDecimal()
            val ay = a.latitude.toBigDecimal()
            return (
                (b.longitude.toBigDecimal() - ax) * (c.latitude.toBigDecimal() - ay) -
                    (b.latitude.toBigDecimal() - ay) * (c.longitude.toBigDecimal() - ax)
            ).signum()
        }
    }
}
