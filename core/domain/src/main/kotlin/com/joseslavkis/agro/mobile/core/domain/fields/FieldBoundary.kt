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

    @Suppress("TooManyFunctions") // Cohesive WGS84 ring, path and intersection helpers.
    companion object {
        const val MAX_VERTICES = 2048
        private const val MIN_VERTICES = 3
        private const val MAX_LATITUDE = 90.0
        private const val MAX_LONGITUDE = 180.0
        private const val ORIENTATION_RELATIVE_ERROR = 1e-14

        fun create(points: List<GeoPoint>): FieldBoundary? {
            val ring =
                normalizedRing(points)
                    ?.takeUnless {
                        it.toSet().size != it.size || hasIntersectingEdges(it, closed = true)
                    } ?: return null
            val result = measure(ring)
            return area(result.area)
                ?.takeIf { result.perimeter.isFinite() && result.perimeter > 0 }
                ?.let { FieldBoundary(Collections.unmodifiableList(ring), it, result.perimeter) }
        }

        /** Validity of the segments actually drawn for an open polyline; future closure is not evaluated. */
        fun isValidOpenPath(points: List<GeoPoint>): Boolean {
            val normalized =
                points
                    .takeIf { it.size <= MAX_VERTICES }
                    ?.map(::normalizedPoint)
                    ?.takeIf { candidates -> candidates.none { it == null } }
                    ?.filterNotNull()
            return normalized != null &&
                normalized.toSet().size == normalized.size &&
                (normalized.size < 2 || !hasIntersectingEdges(normalized, closed = false))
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
            val normalized =
                points
                    .takeIf { it.size in MIN_VERTICES..MAX_VERTICES + 1 }
                    ?.map(::normalizedPoint)
            if (normalized == null || normalized.any { it == null }) return null
            val pointsNormalized = normalized.filterNotNull()
            val ring =
                if (pointsNormalized.first() == pointsNormalized.last()) {
                    pointsNormalized.dropLast(1)
                } else {
                    pointsNormalized
                }
            return ring.takeIf {
                it.size in MIN_VERTICES..MAX_VERTICES &&
                    it.maxOf(GeoPoint::longitude) - it.minOf(GeoPoint::longitude) < MAX_LONGITUDE
            }
        }

        private fun normalizedPoint(point: GeoPoint): GeoPoint? {
            val valid =
                point.latitude.isFinite() &&
                    point.longitude.isFinite() &&
                    abs(point.latitude) < MAX_LATITUDE &&
                    abs(point.longitude) <= MAX_LONGITUDE
            return if (valid) {
                val longitude = if (point.longitude == MAX_LONGITUDE) -MAX_LONGITUDE else point.longitude + 0.0
                GeoPoint(point.latitude + 0.0, longitude)
            } else {
                null
            }
        }

        private fun hasIntersectingEdges(
            points: List<GeoPoint>,
            closed: Boolean,
        ): Boolean {
            // Intersections use the straight coordinate-space edges of the drawn path, not a planar area formula.
            val n = points.size
            val segmentCount = if (closed) n else n - 1
            if (segmentCount < 2) return false
            val tripleCount = if (closed) n else n - 2
            val backtracks =
                (0 until tripleCount).any { i ->
                    val a = points[i]
                    val b = points[(i + 1) % n]
                    val c = points[(i + 2) % n]
                    orientation(a, b, c) == 0 && !inBounds(a, c, b)
                }
            val crosses =
                (0 until segmentCount).any { i ->
                    val a = points[i]
                    val b = points[(i + 1) % n]
                    (i + 2 until segmentCount).any { j ->
                        !(closed && i == 0 && j == segmentCount - 1) &&
                            intersects(a, b, points[j], points[(j + 1) % n])
                    }
                }
            return backtracks || crosses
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
