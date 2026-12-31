package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.contains
import kotlin.math.roundToLong

enum class SectorDraftProblem {
    INVALID_GEOMETRY,
    OUTSIDE_PERIMETER,
    OVERLAP,
    MISSING_PERIMETER,
    INCOMPATIBLE_CLASSIFICATION,
}

internal data class SectorDraftValidation(
    val valid: Boolean,
    val problem: SectorDraftProblem?,
    val area: Hectares?,
)

/** Pure draft validation for the sector editor; never modifies the field or stored sectors. */
internal fun validateSectorDraft(
    field: Field?,
    sectors: List<FieldSector>,
    vertices: List<GeoPoint>,
    closed: Boolean,
): SectorDraftValidation {
    val boundary = field?.boundary
    return when {
        boundary == null -> invalid(SectorDraftProblem.MISSING_PERIMETER)
        !closed -> validateOpenPath(boundary, vertices)
        vertices.size < MIN_SECTOR_VERTICES -> invalid(SectorDraftProblem.INVALID_GEOMETRY)
        else -> validateClosed(boundary, sectors, vertices)
    }
}

private fun validateClosed(
    boundary: FieldBoundary,
    sectors: List<FieldSector>,
    vertices: List<GeoPoint>,
): SectorDraftValidation {
    val geometry =
        SectorGeometry.create(listOf(SectorPolygon(vertices)))
            ?: return invalid(SectorDraftProblem.INVALID_GEOMETRY)
    return when {
        !geometry.isWithin(boundary) -> {
            invalid(SectorDraftProblem.OUTSIDE_PERIMETER)
        }

        sectors.any { it.geometry.overlapsAreaWith(geometry) } -> {
            invalid(SectorDraftProblem.OVERLAP)
        }

        else -> {
            val area = Hectares.fromSquareMeters(geometry.areaSquareMeters.roundToLong())
            SectorDraftValidation(valid = true, problem = null, area = area)
        }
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
