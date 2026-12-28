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
}

fun createField(
    existing: Field?,
    id: FieldId,
    values: FieldValues,
    at: Instant,
): FieldSaveResult =
    when {
        existing == null -> FieldSaveResult.Saved(Field.create(id, values, at))
        existing.matches(id, values) -> FieldSaveResult.Saved(existing)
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
 */
interface FieldRepository {
    fun fields(): Flow<List<Field>>

    fun field(id: FieldId): Flow<Field?>

    fun count(): Flow<Int>

    fun totalArea(): Flow<Hectares?>

    suspend fun create(
        id: FieldId,
        values: FieldValues,
    ): FieldSaveResult

    suspend fun edit(
        id: FieldId,
        values: FieldValues,
    ): FieldSaveResult
}
