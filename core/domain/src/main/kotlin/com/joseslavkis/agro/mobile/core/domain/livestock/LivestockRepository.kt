package com.joseslavkis.agro.mobile.core.domain.livestock

import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

sealed interface LivestockWriteResult {
    data class Saved(
        val operation: LivestockOperation,
        val alreadyExisted: Boolean,
    ) : LivestockWriteResult

    data class Rejected(
        val reason: LivestockPlanResult.Rejected,
    ) : LivestockWriteResult

    data object OperationConflict : LivestockWriteResult
}

interface LivestockRepository {
    /** Sectors absent from the map have no entries yet (unknown), unlike a sector present with total 0. */
    fun sectorStock(): Flow<Map<SectorId, SectorLivestockStock>>

    /** Reactive newest-first logical operations; transfers appear once per operation with all their entries. */
    fun history(
        filter: LivestockHistoryFilter = LivestockHistoryFilter(),
        limit: Int = DEFAULT_HISTORY_LIMIT,
    ): Flow<List<LivestockOperation>>

    /** Net signed head movement per effective day up to [toInclusive], without per-period SQL queries. */
    fun dailyDeltas(
        sectorId: SectorId? = null,
        fieldId: FieldId? = null,
        category: CattleCategory? = null,
        toInclusive: LocalDate,
    ): Flow<List<DailyLivestockDelta>>

    /** True once any livestock operation was recorded in the field, even if all current balances later reach zero. */
    fun hasAnyHistory(fieldId: FieldId): Flow<Boolean>

    suspend fun record(command: LivestockCommand): LivestockWriteResult
}

const val DEFAULT_HISTORY_LIMIT = 50
