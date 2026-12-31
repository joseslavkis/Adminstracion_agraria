package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldEditWithBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveRejection
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.clearFieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.createField
import com.joseslavkis.agro.mobile.core.domain.fields.editField
import com.joseslavkis.agro.mobile.core.domain.fields.editFieldWithBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.setFieldBoundary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class FakeFieldRepository(
    initialFields: List<Field> = emptyList(),
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-26T12:00:00Z"), ZoneOffset.UTC),
) : FieldRepository,
    FieldEditWithBoundary {
    data class CreateRequest(
        val id: FieldId,
        val values: FieldValues,
        val boundary: FieldBoundary? = null,
    )

    data class EditRequest(
        val id: FieldId,
        val values: FieldValues,
    )

    data class EditWithBoundaryRequest(
        val id: FieldId,
        val values: FieldValues,
        val boundary: FieldBoundary?,
    )

    private val stored = MutableStateFlow(initialFields)
    val createRequests = mutableListOf<CreateRequest>()
    val editRequests = mutableListOf<EditRequest>()
    val editWithBoundaryRequests = mutableListOf<EditWithBoundaryRequest>()
    var fieldsFailure: Exception? = null
    var createFailure: Exception? = null
    var editFailure: Exception? = null
    var rejection: FieldSaveRejection? = null
    var editRejection: FieldSaveRejection? = null
    var createGate: CompletableDeferred<FieldSaveResult>? = null
    var editGate: CompletableDeferred<FieldSaveResult>? = null
    var boundaryFailure: Exception? = null
    var boundaryRejection: FieldSaveRejection? = null

    override fun fields(): Flow<List<Field>> =
        flow {
            fieldsFailure?.let { throw it }
            emitAll(stored)
        }

    override fun field(id: FieldId): Flow<Field?> =
        flow {
            fieldsFailure?.let { throw it }
            emitAll(stored.map { fields -> fields.firstOrNull { it.id == id } })
        }

    fun replaceStored(field: Field) {
        stored.value = stored.value.map { if (it.id == field.id) field else it }
    }

    override fun count(): Flow<Int> =
        flow {
            fieldsFailure?.let { throw it }
            emitAll(stored.map { it.size })
        }

    override fun totalArea(): Flow<Hectares?> =
        flow {
            fieldsFailure?.let { throw it }
            emitAll(
                stored.map { fields ->
                    fields.takeIf { it.isNotEmpty() }?.let { present -> present.map { it.area }.reduce(Hectares::plus) }
                },
            )
        }

    override suspend fun create(
        id: FieldId,
        values: FieldValues,
        boundary: FieldBoundary?,
    ): FieldSaveResult {
        createRequests += CreateRequest(id, values, boundary)
        return createGate?.await()
            ?: createFailure?.let { throw it }
            ?: rejection?.let { FieldSaveResult.Rejected(it) }
            ?: run {
                val existing = stored.value.firstOrNull { it.id == id }
                createField(existing, id, values, clock.instant(), boundary).also { result ->
                    if (result is FieldSaveResult.Saved && existing == null) {
                        stored.value = stored.value + result.field
                    }
                }
            }
    }

    override suspend fun edit(
        id: FieldId,
        values: FieldValues,
    ): FieldSaveResult {
        editRequests += EditRequest(id, values)
        return editGate?.await()
            ?: editFailure?.let { throw it }
            ?: editRejection?.let { FieldSaveResult.Rejected(it) }
            ?: run {
                val existing = stored.value.firstOrNull { it.id == id }
                editField(existing, id, values, clock.instant()).also { result ->
                    if (result is FieldSaveResult.Saved && result.field != existing) {
                        stored.value = stored.value.map { if (it.id == id) result.field else it }
                    }
                }
            }
    }

    override suspend fun editWithBoundary(
        id: FieldId,
        values: FieldValues,
        boundary: FieldBoundary?,
    ): FieldSaveResult {
        editWithBoundaryRequests += EditWithBoundaryRequest(id, values, boundary)
        return editGate?.await()
            ?: editFailure?.let { throw it }
            ?: editRejection?.let { FieldSaveResult.Rejected(it) }
            ?: run {
                val existing = stored.value.firstOrNull { it.id == id }
                editFieldWithBoundary(existing, id, values, boundary, clock.instant()).also { result ->
                    if (result is FieldSaveResult.Saved && result.field != existing) {
                        stored.value = stored.value.map { if (it.id == id) result.field else it }
                    }
                }
            }
    }

    override suspend fun setBoundary(
        id: FieldId,
        boundary: FieldBoundary,
    ): FieldSaveResult {
        boundaryFailure?.let { throw it }
        boundaryRejection?.let { return FieldSaveResult.Rejected(it) }
        val result = setFieldBoundary(stored.value.firstOrNull { it.id == id }, id, boundary, clock.instant())
        return result.also { saved -> if (saved is FieldSaveResult.Saved) replaceStored(saved.field) }
    }

    override suspend fun clearBoundary(id: FieldId): FieldSaveResult {
        boundaryFailure?.let { throw it }
        boundaryRejection?.let { return FieldSaveResult.Rejected(it) }
        return clearFieldBoundary(stored.value.firstOrNull { it.id == id }, id, clock.instant()).also { result ->
            if (result is FieldSaveResult.Saved) replaceStored(result.field)
        }
    }
}

fun testField(
    id: String,
    name: String,
    area: String,
    agriculture: Boolean,
    livestock: Boolean,
): Field =
    Field.create(
        id = requireNotNull(FieldId.parse(id)),
        values =
            FieldValues(
                name = requireNotNull(FieldName.parse(name)),
                area = requireNotNull(Hectares.parse(area)),
                activities = requireNotNull(FieldActivities.of(agriculture, livestock)),
            ),
        at = Instant.parse("2026-12-26T12:00:00Z"),
    )
