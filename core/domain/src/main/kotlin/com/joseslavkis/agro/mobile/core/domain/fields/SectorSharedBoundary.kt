@file:Suppress("TooManyFunctions") // Shared boundary discovery and preview form one cohesive topology module.

package com.joseslavkis.agro.mobile.core.domain.fields

import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.LineString
import org.locationtech.jts.geom.MultiLineString
import org.locationtech.jts.geom.TopologyException
import org.locationtech.jts.operation.overlayng.OverlayNG
import org.locationtech.jts.operation.relate.RelateOp
import java.time.Instant
import java.util.Collections

/** A request to preview moving the shared boundary between two contiguous sectors. */
data class SharedBoundaryEditRequest(
    val field: Field,
    val sectors: List<FieldSector>,
    val firstSectorId: SectorId,
    val secondSectorId: SectorId,
    val selectedBoundary: List<GeoPoint>,
    val replacementBoundary: List<GeoPoint>,
    val at: Instant,
)

/** A valid preview; [sectors] is the complete proposed set with both selected sectors updated. */
data class SharedBoundaryEditPreview(
    val first: FieldSector,
    val second: FieldSector,
    val sectors: List<FieldSector>,
)

private const val MAX_LONGITUDE = 180.0

private data class BoundaryFrame(
    val first: FieldSector,
    val second: FieldSector,
    val replacement: List<GeoPoint>,
    val nodes: List<GeoPoint>,
    val firstTopology: Geometry,
    val secondTopology: Geometry,
    val union: SectorGeometry,
)

private enum class Owner {
    FIRST,
    SECOND,
    NEITHER,
}

/**
 * Derives the single connected shared boundary between two contiguous sectors, or null when they
 * are not adjacent or their shared limit is disconnected or ambiguous.
 */
fun sharedBoundaryBetween(
    first: FieldSector,
    second: FieldSector,
): List<GeoPoint>? {
    if (first.id == second.id || first.fieldId != second.fieldId) return null
    val nodes = (first.geometry.polygons.vertices() + second.geometry.polygons.vertices()).distinct().toList()
    val firstTopology =
        first.geometry.polygons
            .nodeAt(nodes)
            .toTopology()
    val secondTopology =
        second.geometry.polygons
            .nodeAt(nodes)
            .toTopology()
    return try {
        OverlayNG
            .overlay(firstTopology.boundary, secondTopology.boundary, OverlayNG.INTERSECTION)
            .toSharedLine()
    } catch (_: TopologyException) {
        null
    }
}

private fun Geometry.toSharedLine(): List<GeoPoint>? {
    val line =
        when {
            this is LineString && !isEmpty -> this
            this is MultiLineString && numGeometries == 1 -> getGeometryN(0) as? LineString
            else -> null
        } ?: return null
    val points =
        (0 until line.numPoints).map { index ->
            val coordinate = line.getCoordinateN(index)
            GeoPoint(coordinate.y + 0.0, coordinate.x + 0.0)
        }
    return points.takeIf { it.size >= 2 && it.toSet().size == it.size }
}

/**
 * Previews a coordinated edit of the single shared boundary between two contiguous sectors.
 *
 * The replacement line must keep the exact endpoints of the selected shared line and stay inside
 * their original union without touching its outer perimeter. The resulting pieces must reconstruct
 * that union without overlap, and each piece is mapped to its sector by old-sector ownership rather
 * than by position. Returns null for invalid, stale, ambiguous or interfering requests.
 */
fun previewSharedBoundaryEdit(request: SharedBoundaryEditRequest): SharedBoundaryEditPreview? =
    try {
        request.selectedSectors()?.let { (first, second) ->
            request.previewFor(first, second)
        }
    } catch (_: TopologyException) {
        null // Numeric ambiguity is a rejected preview, not a geometry repair.
    }

private fun SharedBoundaryEditRequest.selectedSectors(): Pair<FieldSector, FieldSector>? =
    takeIf { firstSectorId != secondSectorId && validateFieldSectors(field, sectors).isEmpty() }
        ?.let { request ->
            val first = request.sectors.singleOrNull { it.id == request.firstSectorId }
            val second = request.sectors.singleOrNull { it.id == request.secondSectorId }
            if (first != null && second != null) first to second else null
        }

private fun SharedBoundaryEditRequest.previewFor(
    first: FieldSector,
    second: FieldSector,
): SharedBoundaryEditPreview? =
    boundaryFrame(first, second)
        ?.takeIf(BoundaryFrame::replacementConnects)
        ?.let { frame ->
            frame.union
                .dividedBy(frame.replacement)
                ?.let { pieces -> frame.mapPieces(pieces) }
                ?.let { (firstGeometry, secondGeometry) ->
                    proposedPreview(frame, firstGeometry, secondGeometry)
                }
        }

@Suppress("ReturnCount") // Early reject of malformed/stale line anchors keeps the geometry validation flat.
private fun SharedBoundaryEditRequest.boundaryFrame(
    first: FieldSector,
    second: FieldSector,
): BoundaryFrame? {
    val selected = normalizedLine(selectedBoundary) ?: return null
    val replacement = normalizedLine(replacementBoundary) ?: return null
    val forward = replacement.first() == selected.first() && replacement.last() == selected.last()
    val reversed = replacement.first() == selected.last() && replacement.last() == selected.first()
    if (!forward && !reversed) return null
    val nodes =
        (
            first.geometry.polygons.vertices() +
                second.geometry.polygons.vertices() +
                selected.asSequence() +
                replacement.asSequence()
        ).distinct().toList()
    val firstTopology =
        first.geometry.polygons
            .nodeAt(nodes)
            .toTopology()
    val secondTopology =
        second.geometry.polygons
            .nodeAt(nodes)
            .toTopology()
    val selectedLine =
        firstTopology.factory.createLineString(
            selected.map { Coordinate(it.longitude, it.latitude) }.toTypedArray(),
        )
    return if (matchesSharedBoundary(firstTopology, secondTopology, selectedLine)) {
        OverlayNG
            .overlay(firstTopology, secondTopology, OverlayNG.UNION)
            .toSectorGeometry(nodes)
            ?.let { union ->
                BoundaryFrame(first, second, replacement, nodes, firstTopology, secondTopology, union)
            }
    } else {
        null
    }
}

private fun matchesSharedBoundary(
    first: Geometry,
    second: Geometry,
    selectedLine: LineString,
): Boolean {
    val firstBoundary = first.boundary
    val secondBoundary = second.boundary
    val shared = OverlayNG.overlay(firstBoundary, secondBoundary, OverlayNG.INTERSECTION)
    return RelateOp.relate(firstBoundary, selectedLine).isCovers &&
        RelateOp.relate(secondBoundary, selectedLine).isCovers &&
        RelateOp.relate(shared, selectedLine).isEquals(shared.dimension, selectedLine.dimension)
}

private fun BoundaryFrame.replacementConnects(): Boolean {
    val unionTopology = union.polygons.nodeAt(nodes).toTopology()
    val line =
        unionTopology.factory.createLineString(
            replacement.map { Coordinate(it.longitude, it.latitude) }.toTypedArray(),
        )
    return RelateOp.relate(unionTopology, line).isCovers &&
        RelateOp.relate(unionTopology.boundary, line).matches("F********")
}

private fun BoundaryFrame.mapPieces(pieces: List<SectorGeometry>): Pair<SectorGeometry, SectorGeometry>? =
    pieces.takeIf { it.size == 2 }?.let {
        when (it.map { piece -> ownership(piece) }) {
            listOf(Owner.FIRST, Owner.SECOND) -> it[0] to it[1]
            listOf(Owner.SECOND, Owner.FIRST) -> it[1] to it[0]
            listOf(Owner.FIRST, Owner.NEITHER) -> it[0] to it[1]
            listOf(Owner.NEITHER, Owner.FIRST) -> it[1] to it[0]
            listOf(Owner.SECOND, Owner.NEITHER) -> it[1] to it[0]
            listOf(Owner.NEITHER, Owner.SECOND) -> it[0] to it[1]
            else -> null
        }
    }

private fun BoundaryFrame.ownership(piece: SectorGeometry): Owner {
    val topology = piece.polygons.nodeAt(nodes).toTopology()
    val coveredByFirst = RelateOp.relate(firstTopology, topology).isCovers
    val coveredBySecond = RelateOp.relate(secondTopology, topology).isCovers
    return when {
        coveredByFirst && !coveredBySecond -> Owner.FIRST
        coveredBySecond && !coveredByFirst -> Owner.SECOND
        else -> Owner.NEITHER
    }
}

private fun SharedBoundaryEditRequest.proposedPreview(
    frame: BoundaryFrame,
    firstGeometry: SectorGeometry,
    secondGeometry: SectorGeometry,
): SharedBoundaryEditPreview? {
    val unchanged: (Geometry, SectorGeometry) -> Boolean = { oldTopology, geometry ->
        val candidate = geometry.polygons.nodeAt(frame.nodes).toTopology()
        RelateOp.relate(oldTopology, candidate).isEquals(oldTopology.dimension, candidate.dimension)
    }
    val newFirst =
        if (unchanged(frame.firstTopology, firstGeometry)) {
            frame.first
        } else {
            frame.first.edited(frame.first.classification, frame.first.name, firstGeometry, at)
        }
    val newSecond =
        if (unchanged(frame.secondTopology, secondGeometry)) {
            frame.second
        } else {
            frame.second.edited(frame.second.classification, frame.second.name, secondGeometry, at)
        }
    val proposed =
        sectors.map { sector ->
            when (sector.id) {
                newFirst.id -> newFirst
                newSecond.id -> newSecond
                else -> sector
            }
        }
    return if (validateFieldSectors(field, proposed).isEmpty()) {
        SharedBoundaryEditPreview(
            newFirst,
            newSecond,
            Collections.unmodifiableList(ArrayList(proposed)),
        )
    } else {
        null
    }
}

private fun normalizedLine(points: List<GeoPoint>): List<GeoPoint>? =
    points
        .takeIf { it.size >= 2 && FieldBoundary.isValidOpenPath(it) }
        ?.map {
            GeoPoint(
                it.latitude + 0.0,
                if (it.longitude == MAX_LONGITUDE) -MAX_LONGITUDE else it.longitude + 0.0,
            )
        }
