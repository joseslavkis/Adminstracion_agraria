@file:Suppress("TooManyFunctions") // Cohesive WGS84 geometry, topology and tap containment helpers.

package com.joseslavkis.agro.mobile.core.domain.fields

import net.sf.geographiclib.Geodesic
import net.sf.geographiclib.PolygonArea
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.GeometryFactory
import org.locationtech.jts.geom.IntersectionMatrix
import org.locationtech.jts.geom.LinearRing
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.Polygon
import org.locationtech.jts.operation.relate.RelateOp
import java.util.Collections
import kotlin.math.abs

/** Unclosed WGS84 rings. [SectorGeometry.create] validates and snapshots them. */
data class SectorPolygon(
    val shell: List<GeoPoint>,
    val holes: List<List<GeoPoint>> = emptyList(),
)

class SectorGeometry private constructor(
    val polygons: List<SectorPolygon>,
    val areaSquareMeters: Double,
    private val topology: MultiPolygon,
) {
    fun isWithin(boundary: FieldBoundary): Boolean {
        val exterior = listOf(SectorPolygon(boundary.vertices))
        val window = exterior.toTopology()
        return window.envelopeInternal.covers(topology.envelopeInternal) &&
            relate(exterior, polygons).isCovers
    }

    fun overlapsAreaWith(other: SectorGeometry): Boolean =
        topology.envelopeInternal.intersects(other.topology.envelopeInternal) &&
            relate(polygons, other.polygons).matches(INTERIOR_AREA_INTERSECTION)

    /** True for interior and boundary points of this geometry; holes and exterior are excluded. */
    fun contains(point: GeoPoint): Boolean =
        point.isTapCandidate() && topology.covers(factory.createPoint(Coordinate(point.longitude, point.latitude)))

    /** True when [point] lies on any shell or hole ring within floating-point snapping tolerance. */
    fun touchesBoundary(point: GeoPoint): Boolean =
        point.isTapCandidate() &&
            polygons.nearestBoundaryPoint(point, ENDPOINT_SNAP_TOLERANCE_DEGREES) != null

    override fun equals(other: Any?): Boolean = other is SectorGeometry && polygons == other.polygons

    override fun hashCode(): Int = polygons.hashCode()

    companion object {
        private const val MIN_RING_VERTICES = 3
        private const val MAX_LATITUDE = 90.0
        private const val INTERIOR_AREA_INTERSECTION = "2********"

        fun create(polygons: List<SectorPolygon>): SectorGeometry? {
            if (polygons.isEmpty() || !polygons.hasSupportedVertexCount()) return null
            val snapshot = polygons.map { it.normalizedSnapshot() }.immutable()
            return snapshot.takeIf { it.hasValidRings() }?.let { validatedGeometry(it) }
        }

        private fun validatedGeometry(snapshot: List<SectorPolygon>): SectorGeometry? {
            val topology = snapshot.nodeAt(snapshot.vertices().distinct().toList()).toTopology()
            if (!topology.isValid) return null

            val partAreas = snapshot.map { it.geodesicArea() }
            return partAreas
                .takeIf { areas -> areas.all { it.isFinite() && it > 0 } }
                ?.let { SectorGeometry(snapshot, it.sum(), topology) }
        }

        private fun List<SectorPolygon>.hasSupportedVertexCount(): Boolean {
            var remaining = FieldBoundary.MAX_VERTICES
            for (ring in rings()) {
                if (ring.size !in MIN_RING_VERTICES..remaining) return false
                remaining -= ring.size
            }
            return true
        }

        private fun List<SectorPolygon>.hasValidRings(): Boolean {
            val rings = rings().toList()
            val points = rings.flatten()
            return rings.all { it.isValidRing() } &&
                points.maxOf(GeoPoint::longitude) - points.minOf(GeoPoint::longitude) < MAX_LONGITUDE
        }

        private fun List<SectorPolygon>.rings(): Sequence<List<GeoPoint>> =
            asSequence().flatMap { sequenceOf(it.shell) + it.holes.asSequence() }

        private fun List<GeoPoint>.isValidRing(): Boolean =
            all {
                it.latitude.isFinite() &&
                    it.longitude.isFinite() &&
                    abs(it.latitude) < MAX_LATITUDE &&
                    it.longitude >= -MAX_LONGITUDE &&
                    it.longitude < MAX_LONGITUDE
            } &&
                toSet().size == size
    }
}

internal fun SectorPolygon.normalizedSnapshot(): SectorPolygon =
    SectorPolygon(
        shell.normalizedRing(),
        holes.map { it.normalizedRing() }.immutable(),
    )

private fun List<GeoPoint>.normalizedRing(): List<GeoPoint> =
    map {
        val longitude = if (it.longitude == MAX_LONGITUDE) -MAX_LONGITUDE else it.longitude + 0.0
        GeoPoint(it.latitude + 0.0, longitude)
    }.immutable()

private fun <T> List<T>.immutable(): List<T> = Collections.unmodifiableList(ArrayList(this))

/** Numeric tolerance in degrees (~0.1 mm) for endpoints already snapped by the editor. */
internal const val ENDPOINT_SNAP_TOLERANCE_DEGREES = 1e-9

/**
 * Nearest point on any shell or hole ring when the planar distance is within [tolerance].
 * It is used only to node ephemeral comparison rings and never rewrites stored coordinates.
 */
internal fun List<SectorPolygon>.nearestBoundaryPoint(
    point: GeoPoint,
    tolerance: Double,
): GeoPoint? {
    val nearest = NearestBoundaryPoint(point, tolerance)
    for (ring in boundaryRings()) {
        for (index in ring.indices) {
            nearest.consider(ring[index], ring[(index + 1) % ring.size])
        }
    }
    return nearest.resolved()
}

private fun List<SectorPolygon>.boundaryRings(): Sequence<List<GeoPoint>> =
    asSequence().flatMap { polygon -> sequenceOf(polygon.shell) + polygon.holes.asSequence() }

private class NearestBoundaryPoint(
    private val point: GeoPoint,
    tolerance: Double,
) {
    private var best: GeoPoint? = null
    private var bestDistance = tolerance * tolerance

    fun consider(
        start: GeoPoint,
        end: GeoPoint,
    ) {
        val dx = end.longitude - start.longitude
        val dy = end.latitude - start.latitude
        val t = segmentParameter(point, start, dx, dy, dx * dx + dy * dy)
        val candidate =
            when {
                t <= 0.0 -> start
                t >= 1.0 -> end
                else -> GeoPoint(start.latitude + dy * t + 0.0, start.longitude + dx * t + 0.0)
            }
        val ddx = candidate.longitude - point.longitude
        val ddy = candidate.latitude - point.latitude
        val distance = ddx * ddx + ddy * ddy
        if (distance <= bestDistance) {
            best = candidate
            bestDistance = distance
        }
    }

    fun resolved(): GeoPoint? = best
}

internal fun segmentParameter(
    point: GeoPoint,
    start: GeoPoint,
    dx: Double,
    dy: Double,
    lengthSquared: Double,
): Double =
    if (lengthSquared == 0.0) {
        0.0
    } else {
        (((point.longitude - start.longitude) * dx + (point.latitude - start.latitude) * dy) / lengthSquared)
            .coerceIn(0.0, 1.0)
    }

/** True when [geometry] is exactly the single simple ring of this perimeter. */
fun FieldBoundary.matchesGeometry(geometry: SectorGeometry): Boolean = geometry == ringGeometry(vertices)

private fun ringGeometry(ring: List<GeoPoint>): SectorGeometry? = SectorGeometry.create(listOf(SectorPolygon(ring)))

/** True for interior and boundary points of the simple exterior ring. */
fun FieldBoundary.contains(point: GeoPoint): Boolean =
    point.isTapCandidate() &&
        listOf(SectorPolygon(vertices)).toTopology().covers(
            factory.createPoint(Coordinate(point.longitude, point.latitude)),
        )

private fun GeoPoint.isTapCandidate(): Boolean =
    latitude.isFinite() &&
        longitude.isFinite() &&
        abs(latitude) < MAX_TAP_LATITUDE &&
        longitude >= -MAX_LONGITUDE &&
        longitude < MAX_LONGITUDE

private val factory = GeometryFactory()
private const val MAX_LONGITUDE = 180.0
private const val MAX_TAP_LATITUDE = 90.0

internal fun relate(
    first: List<SectorPolygon>,
    second: List<SectorPolygon>,
): IntersectionMatrix {
    val nodes = (first.vertices() + second.vertices()).distinct().toList()
    // Use the ART-compatible relate implementation, not RelateNG from JTS 1.20.0.
    return RelateOp.relate(first.nodeAt(nodes).toTopology(), second.nodeAt(nodes).toTopology())
}

internal fun List<SectorPolygon>.toTopology(): MultiPolygon =
    factory.createMultiPolygon(
        map { it.toPolygon() }.toTypedArray(),
    )

private fun SectorPolygon.toPolygon(): Polygon =
    factory.createPolygon(
        shell.toLinearRing(),
        holes.map { it.toLinearRing() }.toTypedArray(),
    )

// This plane preserves the drawing's straight edges. It is not a source of metric distances or areas.
private fun List<GeoPoint>.toLinearRing(): LinearRing =
    factory.createLinearRing((this + first()).map { Coordinate(it.longitude, it.latitude) }.toTypedArray())

internal fun SectorPolygon.geodesicArea(): Double = shell.geodesicArea() - holes.sumOf { it.geodesicArea() }

private fun List<GeoPoint>.geodesicArea(): Double =
    PolygonArea(Geodesic.WGS84, false).run {
        forEach { AddPoint(it.latitude, it.longitude) }
        abs(Compute(false, true).area)
    }
