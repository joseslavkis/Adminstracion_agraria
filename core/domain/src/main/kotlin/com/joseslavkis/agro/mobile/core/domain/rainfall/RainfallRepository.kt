package com.joseslavkis.agro.mobile.core.domain.rainfall

import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.util.Collections

data class RainfallValues(
    val on: LocalDate,
    val amount: RainfallAmount,
    val notes: String?,
)

/** Keep the operation ID and this exact selection with the draft until the outcome is known. */
class RainfallBatch(
    val operationId: String,
    fieldIds: Set<FieldId>,
    val values: RainfallValues,
) {
    val fieldIds: Set<FieldId> = Collections.unmodifiableSet(LinkedHashSet(fieldIds))

    init {
        require(operationId.isNotBlank())
        require(this.fieldIds.isNotEmpty())
    }
}

enum class RainfallWriteResult {
    SAVED,
    FUTURE_DAY,
    NOT_FOUND,
    OPERATION_CONFLICT,
}

interface RainfallRepository {
    /** A null selection queries every field; an empty set queries none. */
    fun readings(
        fieldIds: Set<FieldId>?,
        range: RainfallRange,
    ): Flow<List<RainfallReading>>

    suspend fun find(id: RainfallId): RainfallReading?

    /** A replay of an operation already committed has no effect on subsequent edits or deletions. */
    suspend fun record(batch: RainfallBatch): RainfallWriteResult

    suspend fun edit(
        id: RainfallId,
        values: RainfallValues,
    ): RainfallWriteResult

    suspend fun delete(id: RainfallId): Boolean
}
