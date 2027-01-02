package com.joseslavkis.agro.mobile.core.domain.fields

import kotlinx.coroutines.flow.Flow
import java.time.Instant

sealed interface FieldSaveResult {
    data class Saved(
        val field: Field,
    ) : FieldSaveResult

    data class Rejected(
        val reason: FieldSaveRejection,
    ) : FieldSaveResult
}

enum class FieldSaveRejection {
    CONFLICT,
    NOT_FOUND,
    INCOMPATIBLE_SECTORS,
}

fun createField(
    existing: Field?,
    id: FieldId,
    values: FieldValues,
    at: Instant,
    boundary: FieldBoundary? = null,
): FieldSaveResult =
    when {
        existing == null -> FieldSaveResult.Saved(Field.create(id, values, at, boundary))
        existing.matches(id, values) && existing.boundary == boundary -> FieldSaveResult.Saved(existing)
        else -> FieldSaveResult.Rejected(FieldSaveRejection.CONFLICT)
    }

fun editField(
    existing: Field?,
    id: FieldId,
    values: FieldValues,
    at: Instant,
): FieldSaveResult =
    when {
        existing == null || existing.id != id -> FieldSaveResult.Rejected(FieldSaveRejection.NOT_FOUND)
        existing.matches(id, values) -> FieldSaveResult.Saved(existing)
        else -> FieldSaveResult.Saved(existing.edited(values, at))
    }

fun editFieldWithBoundary(
    existing: Field?,
    id: FieldId,
    values: FieldValues,
    boundary: FieldBoundary?,
    at: Instant,
): FieldSaveResult =
    when {
        existing == null || existing.id != id -> FieldSaveResult.Rejected(FieldSaveRejection.NOT_FOUND)
        existing.boundary == boundary && existing.matches(id, values) -> FieldSaveResult.Saved(existing)
        else -> FieldSaveResult.Saved(existing.edited(values, at).withBoundary(boundary, at))
    }

fun setFieldBoundary(
    existing: Field?,
    id: FieldId,
    boundary: FieldBoundary,
    at: Instant,
): FieldSaveResult =
    when {
        existing == null || existing.id != id -> FieldSaveResult.Rejected(FieldSaveRejection.NOT_FOUND)
        existing.boundary == boundary -> FieldSaveResult.Saved(existing)
        else -> FieldSaveResult.Saved(existing.withBoundary(boundary, at))
    }

fun clearFieldBoundary(
    existing: Field?,
    id: FieldId,
    at: Instant,
): FieldSaveResult =
    when {
        existing == null || existing.id != id -> FieldSaveResult.Rejected(FieldSaveRejection.NOT_FOUND)
        existing.boundary == null -> FieldSaveResult.Saved(existing)
        else -> FieldSaveResult.Saved(existing.withBoundary(null, at))
    }

private fun Field.matches(
    id: FieldId,
    values: FieldValues,
): Boolean =
    this.id == id &&
        name == values.name &&
        area == values.area &&
        activities == values.activities

/**
 * Persistence contract for productive fields.
 *
 * Implementations must execute [createField] or [editField] and the corresponding write in one
 * transaction, using an injected clock for timestamps.
 *
 * - [fields] emits fields in stable creation order (`createdAt`, then `id`).
 * - [field] emits the requested field or `null` when it does not exist.
 * - [count] emits the number of stored fields.
 * - [totalArea] emits the exact area sum or `null` when no fields exist.
 * - [create] is idempotent by identifier: retrying the same request returns the existing field
 *   without changing timestamps or duplicating records; different content with the same
 *   identifier is rejected with [FieldSaveRejection.CONFLICT].
 * - [edit] preserves identity and creation; retrying the same request returns the existing field
 *   unchanged; an unknown identifier is rejected with [FieldSaveRejection.NOT_FOUND].
 * - [create] accepts an optional boundary and writes it atomically with the field.
 * - [edit] edits manual business values and preserves the existing boundary.
 * - [setBoundary] and [clearBoundary] change only the optional boundary and are idempotent.
 * - [FieldEditWithBoundary] is an optional capability that atomically edits values and the
 *   optional boundary; an unknown identifier is rejected with [FieldSaveRejection.NOT_FOUND].
 * - Changing activities or boundary in a way that invalidates stored sectors is rejected with
 *   [FieldSaveRejection.INCOMPATIBLE_SECTORS], leaving the stored field and sectors unchanged.
 */
interface FieldRepository {
    fun fields(): Flow<List<Field>>

    fun field(id: FieldId): Flow<Field?>

    fun count(): Flow<Int>

    fun totalArea(): Flow<Hectares?>

    suspend fun create(
        id: FieldId,
        values: FieldValues,
        boundary: FieldBoundary? = null,
    ): FieldSaveResult

    suspend fun edit(
        id: FieldId,
        values: FieldValues,
    ): FieldSaveResult

    suspend fun setBoundary(
        id: FieldId,
        boundary: FieldBoundary,
    ): FieldSaveResult

    suspend fun clearBoundary(id: FieldId): FieldSaveResult
}

/**
 * Optional capability for atomically editing manual values and the optional boundary.
 *
 * Implementations must execute [editFieldWithBoundary] and the corresponding write in one
 * transaction using a single clock instant. Retrying the same request returns the existing field
 * unchanged; an unknown identifier is rejected with [FieldSaveRejection.NOT_FOUND].
 */
interface FieldEditWithBoundary {
    suspend fun editWithBoundary(
        id: FieldId,
        values: FieldValues,
        boundary: FieldBoundary?,
    ): FieldSaveResult
}

/** Consented perimeter change for the single explicit whole-field livestock sector of a field. */
data class WholeFieldPerimeterAdjustment(
    val sectorId: SectorId,
    val expectedBoundary: FieldBoundary,
    val boundary: FieldBoundary,
    val geometry: SectorGeometry,
)

/**
 * Returns the active explicit whole-field livestock sector eligible to follow [proposed]'s perimeter, or null.
 *
 * The user must have explicitly chosen the sector for the whole field, it must be the only active whole-field
 * sector, classified `LIVESTOCK` and geometrically equal to [current]'s perimeter, and replacing only its geometry
 * must leave the complete active sector set valid against [proposed]. A manual sector that merely coincides with
 * the perimeter, an archived sector, a reclassified sector or any other remaining conflict never qualifies.
 */
@Suppress("ReturnCount") // Each precondition rejects the offer immediately.
fun wholeFieldPerimeterAdjustment(
    current: Field,
    proposed: Field,
    sectors: List<FieldSector>,
): WholeFieldPerimeterAdjustment? {
    val oldBoundary = current.boundary ?: return null
    val newBoundary = proposed.boundary ?: return null
    if (oldBoundary == newBoundary) return null
    val active = sectors.filterNot { it.archived }
    val wholeField = active.singleOrNull { it.wholeField } ?: return null
    if (wholeField.classification != SectorClassification.LIVESTOCK) return null
    if (!oldBoundary.matchesGeometry(wholeField.geometry)) return null
    val geometry = SectorGeometry.create(listOf(SectorPolygon(newBoundary.vertices))) ?: return null
    val adjusted = active.map { if (it.id == wholeField.id) wholeField.copy(geometry = geometry) else it }
    if (validateFieldSectors(proposed, adjusted).isNotEmpty()) return null
    if (validateFieldSectors(proposed, active).isEmpty()) return null
    return WholeFieldPerimeterAdjustment(wholeField.id, oldBoundary, newBoundary, geometry)
}

/**
 * Optional capability for atomically moving a field perimeter with the single explicit whole-field livestock
 * sector that coincides with the previous perimeter.
 *
 * Implementations must reject a stale consent premise with [FieldSaveRejection.CONFLICT] and an incompatible
 * sector set with [FieldSaveRejection.INCOMPATIBLE_SECTORS], writing nothing in both cases. Retrying an already
 * committed request returns the stored field unchanged. The adjusted sector preserves its identity, name,
 * classification, whole-field flag and creation time, and its livestock history and stock are untouched.
 */
interface FieldWholeFieldPerimeterRepository {
    suspend fun setBoundaryWithWholeField(
        id: FieldId,
        adjustment: WholeFieldPerimeterAdjustment,
    ): FieldSaveResult

    suspend fun editWithBoundaryAndWholeField(
        id: FieldId,
        values: FieldValues,
        adjustment: WholeFieldPerimeterAdjustment,
    ): FieldSaveResult
}
