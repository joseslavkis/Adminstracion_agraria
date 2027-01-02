package com.joseslavkis.agro.mobile.core.domain.fields

import java.time.Instant

data class FieldSector(
    val id: SectorId,
    val fieldId: FieldId,
    val classification: SectorClassification,
    val name: SectorName?,
    val geometry: SectorGeometry,
    val createdAt: Instant,
    val modifiedAt: Instant,
    /** Archived sectors are closed historical records excluded from active operations and geometry checks. */
    val archived: Boolean = false,
    /**
     * Explicit user intent to use the whole establishment as this livestock location. It is distinct from a
     * manual sector that merely coincides with the perimeter.
     */
    val wholeField: Boolean = false,
) {
    init {
        require(!modifiedAt.isBefore(createdAt)) {
            "The modification timestamp cannot precede the creation timestamp"
        }
    }

    val areaSquareMeters: Double
        get() = geometry.areaSquareMeters

    fun edited(
        classification: SectorClassification,
        name: SectorName?,
        geometry: SectorGeometry,
        at: Instant,
    ): FieldSector =
        if (this.classification == classification && this.name == name && this.geometry == geometry) {
            this
        } else {
            copy(classification = classification, name = name, geometry = geometry, modifiedAt = maxOf(modifiedAt, at))
        }
}

enum class SectorProblem {
    DUPLICATE_ID,
    WRONG_FIELD,
    DUPLICATE_WHOLE_FIELD,
    INCOMPATIBLE_CLASSIFICATION,
    MISSING_PERIMETER,
    OUTSIDE_PERIMETER,
    LIVESTOCK_HEAD_REMAINING,
    LIVESTOCK_HISTORY,
}

sealed interface SectorPartitionIssue {
    data class Invalid(
        val sectorId: SectorId,
        val problem: SectorProblem,
    ) : SectorPartitionIssue

    data class Overlap(
        val first: SectorId,
        val second: SectorId,
    ) : SectorPartitionIssue
}

/**
 * Validates the whole proposed active sector set against the proposed field, without changing either.
 *
 * Archived sectors are historical records: they keep their original geometry and classification and never take
 * part in perimeter, classification, duplicate or overlap checks.
 */
fun validateFieldSectors(
    field: Field,
    sectors: List<FieldSector>,
): List<SectorPartitionIssue> {
    val active = sectors.filterNot { it.archived }
    val problems = sectorProblems(field, active)
    if (problems.isNotEmpty()) return problems
    return buildList {
        for ((index, first) in active.withIndex()) {
            for (secondIndex in index + 1 until active.size) {
                val second = active[secondIndex]
                if (first.geometry.overlapsAreaWith(second.geometry)) {
                    add(SectorPartitionIssue.Overlap(first.id, second.id))
                }
            }
        }
    }
}

private fun sectorProblems(
    field: Field,
    sectors: List<FieldSector>,
): List<SectorPartitionIssue.Invalid> {
    val counts = sectors.groupingBy { it.id }.eachCount()
    val wholeFieldCount = sectors.count { it.wholeField }
    return sectors
        .mapNotNull { sector ->
            val problem =
                when {
                    counts.getValue(sector.id) > 1 -> SectorProblem.DUPLICATE_ID
                    sector.fieldId != field.id -> SectorProblem.WRONG_FIELD
                    sector.wholeField && wholeFieldCount > 1 -> SectorProblem.DUPLICATE_WHOLE_FIELD
                    !sector.classification.isAllowedFor(field.activities) -> SectorProblem.INCOMPATIBLE_CLASSIFICATION
                    field.boundary == null -> SectorProblem.MISSING_PERIMETER
                    !sector.geometry.isWithin(field.boundary) -> SectorProblem.OUTSIDE_PERIMETER
                    else -> null
                }
            problem?.let { SectorPartitionIssue.Invalid(sector.id, it) }
        }.distinct()
}
