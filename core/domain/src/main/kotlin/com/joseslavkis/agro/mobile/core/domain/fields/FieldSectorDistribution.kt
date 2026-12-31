package com.joseslavkis.agro.mobile.core.domain.fields

import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.TopologyException
import org.locationtech.jts.operation.overlayng.OverlayNG
import java.util.Collections

/**
 * Pure, derived surface distribution for a field; none of these values are persisted.
 *
 * Category totals sum the immutable geodesic area of each validated sector. The unclassified
 * surface is derived from the JTS difference between the exterior boundary and the union of all
 * sector geometries on exact decimal incidence nodes, then measured with GeographicLib on its
 * resulting rings; it covers interior holes and disjoint components.
 *
 * Percentages use the measured cartographic area ([FieldBoundary.area], rounded by [Hectares] to
 * whole square metres) as denominator, never [Field.area] (the declared area). Sector and
 * remainder measurements stay as unrounded GeographicLib ring areas: noding shared edges or
 * geodesic refinement can leave tiny differences against the boundary total, so values are not
 * rounded, clamped or adjusted to force a sum; rounding belongs to the presentation boundary.
 */
sealed interface FieldSectorDistribution {
    /** The field has no perimeter, so its cartographic area cannot be measured (not zero). */
    data object Unmeasured : FieldSectorDistribution

    /** Sectors violate field invariants; invalid input is never reported as a zero distribution. */
    data class Invalid(
        val issues: List<SectorPartitionIssue>,
    ) : FieldSectorDistribution

    /**
     * Distribution measured from the field perimeter and its valid sectors. [categories] contains
     * only classifications compatible with the field activities, in [SectorClassification] order;
     * a compatible category without sectors is a genuine geometric zero.
     */
    data class Measured(
        /** Measured cartographic area in square metres ([FieldBoundary.area]), the percentage denominator. */
        val cartographicAreaSquareMeters: Double,
        val categories: List<SectorCategoryTotal>,
        val unclassified: UnclassifiedSurface,
    ) : FieldSectorDistribution {
        init {
            require(cartographicAreaSquareMeters.isFinite() && cartographicAreaSquareMeters > 0.0) {
                "The cartographic area must be finite and positive"
            }
        }

        val fullyClassified: Boolean
            get() = unclassified == UnclassifiedSurface.None
    }
}

/** One compatible category total, measured geodetically and relative to the cartographic area. */
data class SectorCategoryTotal(
    val classification: SectorClassification,
    val areaSquareMeters: Double,
    val percentOfCartographicArea: Double,
) {
    init {
        require(areaSquareMeters.isFinite() && areaSquareMeters >= 0.0) {
            "The category area must be finite and non-negative"
        }
        require(percentOfCartographicArea.isFinite() && percentOfCartographicArea >= 0.0) {
            "The category percentage must be finite and non-negative"
        }
    }
}

/** The part of the measured field covered by no sector. */
sealed interface UnclassifiedSurface {
    /** The perimeter minus the union of sectors is topologically empty. */
    data object None : UnclassifiedSurface

    /** No numeric result is shown if the geometric difference cannot be established safely. */
    data object Unavailable : UnclassifiedSurface

    /** A positive geometric remainder derived by difference, with its geodesic ring area. */
    data class Remaining(
        val polygons: List<SectorPolygon>,
        val areaSquareMeters: Double,
        val percentOfCartographicArea: Double,
    ) : UnclassifiedSurface {
        init {
            require(areaSquareMeters.isFinite() && areaSquareMeters > 0.0) {
                "The unclassified area must be finite and positive"
            }
            require(percentOfCartographicArea.isFinite() && percentOfCartographicArea >= 0.0) {
                "The unclassified percentage must be finite and non-negative"
            }
        }
    }
}

/**
 * Derives the complete distribution of [sectors] for this field without mutating or persisting
 * anything. Invalid sector sets return [FieldSectorDistribution.Invalid]; a field without a
 * perimeter returns [FieldSectorDistribution.Unmeasured].
 */
fun Field.sectorDistribution(sectors: List<FieldSector>): FieldSectorDistribution {
    val issues = validateFieldSectors(this, sectors)
    return when {
        issues.isNotEmpty() -> FieldSectorDistribution.Invalid(issues)
        boundary == null -> FieldSectorDistribution.Unmeasured
        else -> measureDistribution(boundary, activities, sectors)
    }
}

private fun measureDistribution(
    perimeter: FieldBoundary,
    activities: FieldActivities,
    sectors: List<FieldSector>,
): FieldSectorDistribution.Measured {
    val denominator = perimeter.area.squareMeters.toDouble()

    val exterior = listOf(SectorPolygon(perimeter.vertices))
    val sectorParts = sectors.flatMap { it.geometry.polygons }
    val nodes = (exterior.vertices() + sectorParts.vertices()).distinct().toList()
    val unclassified = measureRemainder(exterior, sectors, nodes, denominator)
    val categories =
        SectorClassification.allowedFor(activities).map { classification ->
            val area = sectors.filter { it.classification == classification }.sumOf { it.areaSquareMeters }
            SectorCategoryTotal(classification, area, percentOf(area, denominator))
        }
    return FieldSectorDistribution.Measured(denominator, categories, unclassified)
}

private fun measureRemainder(
    exterior: List<SectorPolygon>,
    sectors: List<FieldSector>,
    nodes: List<GeoPoint>,
    denominator: Double,
): UnclassifiedSurface =
    try {
        val remainder = unclassifiedRemainder(exterior.nodeAt(nodes).toTopology(), sectors, nodes)
        when {
            remainder.isEmpty -> UnclassifiedSurface.None
            !remainder.isValid -> UnclassifiedSurface.Unavailable
            else -> remainder.measuredRings(nodes, denominator)
        }
    } catch (_: TopologyException) {
        UnclassifiedSurface.Unavailable
    }

private fun Geometry.measuredRings(
    nodes: List<GeoPoint>,
    denominator: Double,
): UnclassifiedSurface {
    val polygons = toSectorPolygons(nodes) ?: return UnclassifiedSurface.Unavailable
    val area = polygons.sumOf { it.geodesicArea() }
    val rings = Collections.unmodifiableList(polygons.map { it.normalizedSnapshot() })
    return if (area.isFinite() && area > 0) {
        UnclassifiedSurface.Remaining(rings, area, percentOf(area, denominator))
    } else {
        UnclassifiedSurface.Unavailable
    }
}

private fun unclassifiedRemainder(
    exterior: Geometry,
    sectors: List<FieldSector>,
    nodes: List<GeoPoint>,
): Geometry {
    if (sectors.isEmpty()) return exterior
    val topologies: List<Geometry> =
        sectors.map { sector ->
            val polygons = sector.geometry.polygons
            polygons.nodeAt(nodes).toTopology()
        }
    val union = topologies.reduce { accumulated, next -> OverlayNG.overlay(accumulated, next, OverlayNG.UNION) }
    return OverlayNG.overlay(exterior, union, OverlayNG.DIFFERENCE)
}

private fun percentOf(
    areaSquareMeters: Double,
    denominatorSquareMeters: Double,
): Double = areaSquareMeters * PERCENT_FACTOR / denominatorSquareMeters

private const val PERCENT_FACTOR = 100.0
