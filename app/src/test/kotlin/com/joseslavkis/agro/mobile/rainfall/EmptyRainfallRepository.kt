package com.joseslavkis.agro.mobile.rainfall

import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallBatch
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallId
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRange
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallReading
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRepository
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallValues
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallWriteResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** Read-only empty repository for rendering and navigation frame tests. */
internal class EmptyRainfallRepository : RainfallRepository {
    override fun readings(
        fieldIds: Set<FieldId>?,
        range: RainfallRange,
    ): Flow<List<RainfallReading>> = flowOf(emptyList())

    override suspend fun find(id: RainfallId): RainfallReading? = null

    override suspend fun record(batch: RainfallBatch): RainfallWriteResult {
        error("Rainfall writes are not part of this test fixture")
    }

    override suspend fun edit(
        id: RainfallId,
        values: RainfallValues,
    ): RainfallWriteResult = error("Rainfall writes are not part of this test fixture")

    override suspend fun delete(id: RainfallId): Boolean {
        error("Rainfall writes are not part of this test fixture")
    }
}
