package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPartitionIssue
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.SectorProblem
import com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.contains
import com.joseslavkis.agro.mobile.core.domain.fields.excluding
import kotlin.math.roundToLong

enum class SectorDraftProblem {
    INVALID_GEOMETRY,
    OUTSIDE_PERIMETER,
    OVERLAP,
    MISSING_PERIMETER,
    INCOMPATIBLE_CLASSIFICATION,
    LIVESTOCK_HISTORY,
}

/** Explicit reassignment preview: the draft is carved out of one existing sector. */
data class SectorExclusionPlan(
    val affected: FieldSector,
    val remainder: SectorGeometry,
    val newArea: Hectares?,
) {
    val remainingArea: Hectares?
        get() = Hectares.fromSquareMeters(remainder.areaSquareMeters.roundToLong())

    val affectedArea: Hectares?
        get() = Hectares.fromSquareMeters(affected.areaSquareMeters.roundToLong())
}

internal data class SectorDraftValidation(
    val valid: Boolean,
    val problem: SectorDraftProblem?,
    val area: Hectares?,
    val exclusion: SectorExclusionPlan? = null,
)

/** Pure draft validation for the sector editor; never modifies the field or stored sectors. */
internal fun validateSectorDraft(
    field: Field?,
    sectors: List<FieldSector>,
    vertices: List<GeoPoint>,
    closed: Boolean,
    polygons: List<SectorPolygon>? = null,
): SectorDraftValidation {
    val boundary = field?.boundary
    return when {
        boundary == null -> {
            invalid(SectorDraftProblem.MISSING_PERIMETER)
        }

        !closed -> {
            validateOpenPath(boundary, vertices)
        }

        vertices.size < MIN_SECTOR_VERTICES -> {
            invalid(SectorDraftProblem.INVALID_GEOMETRY)
        }

        else -> {
            validateClosed(
                boundary,
                sectors,
                polygons ?: listOf(SectorPolygon(vertices)),
                allowExclusion = polygons == null,
            )
        }
    }
}

private fun validateClosed(
    boundary: FieldBoundary,
    sectors: List<FieldSector>,
    polygons: List<SectorPolygon>,
    allowExclusion: Boolean,
): SectorDraftValidation {
    val geometry = SectorGeometry.create(polygons)
    return when {
        geometry == null -> invalid(SectorDraftProblem.INVALID_GEOMETRY)
        !geometry.isWithin(boundary) -> invalid(SectorDraftProblem.OUTSIDE_PERIMETER)
        else -> closedValidation(sectors, geometry, allowExclusion)
    }
}

private fun closedValidation(
    sectors: List<FieldSector>,
    geometry: SectorGeometry,
    allowExclusion: Boolean,
): SectorDraftValidation {
    val area = Hectares.fromSquareMeters(geometry.areaSquareMeters.roundToLong())
    val overlapping = sectors.filter { it.geometry.overlapsAreaWith(geometry) }
    return when {
        overlapping.isEmpty() -> SectorDraftValidation(valid = true, problem = null, area = area)
        allowExclusion -> exclusionValidation(geometry, overlapping, area) ?: invalid(SectorDraftProblem.OVERLAP)
        else -> invalid(SectorDraftProblem.OVERLAP)
    }
}

/**
 * A draft qualifies as an explicit exclusion only when it lies entirely inside a single existing
 * sector and leaves a positive valid remainder. Partial or multi-sector overlaps stay rejected.
 */
private fun exclusionValidation(
    geometry: SectorGeometry,
    overlapping: List<FieldSector>,
    area: Hectares?,
): SectorDraftValidation? =
    overlapping.singleOrNull()?.let { affected ->
        affected.geometry.excluding(geometry)?.let { remainder ->
            val plan = SectorExclusionPlan(affected, remainder, area)
            SectorDraftValidation(valid = true, problem = null, area = area, exclusion = plan)
        }
    }

private fun validateOpenPath(
    boundary: FieldBoundary,
    vertices: List<GeoPoint>,
): SectorDraftValidation {
    val problem =
        when {
            vertices.any { !boundary.contains(it) } -> SectorDraftProblem.OUTSIDE_PERIMETER
            !FieldBoundary.isValidOpenPath(vertices) -> SectorDraftProblem.INVALID_GEOMETRY
            else -> null
        }
    return SectorDraftValidation(valid = problem == null, problem = problem, area = null)
}

private fun invalid(problem: SectorDraftProblem): SectorDraftValidation =
    SectorDraftValidation(valid = false, problem = problem, area = null)

internal const val MIN_SECTOR_VERTICES = 3

internal fun SectorSaveResult?.isLivestockHistoryRejection(): Boolean =
    this is SectorSaveResult.Rejected &&
        issues.any { issue ->
            issue is SectorPartitionIssue.Invalid && issue.problem == SectorProblem.LIVESTOCK_HISTORY
        }
