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
