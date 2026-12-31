package com.joseslavkis.agro.mobile.livestock.chart

import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.DailyLivestockDelta
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockCommand
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockHistoryFilter
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockOperation
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockRepository
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockWriteResult
import com.joseslavkis.agro.mobile.core.domain.livestock.SectorLivestockStock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import java.time.LocalDate

internal data class DailyDeltasCall(
    val sectorId: SectorId?,
    val fieldId: FieldId?,
    val category: CattleCategory?,
    val toInclusive: LocalDate,
)

internal class FakeLivestockChartRepository(
    initial: List<DailyLivestockDelta> = emptyList(),
) : LivestockRepository {
    val stored = MutableStateFlow(initial)
    val calls = mutableListOf<DailyDeltasCall>()
    var activeCollectors = 0
        private set
    var maxActiveCollectors = 0
        private set
    var beforeEmit: suspend (DailyDeltasCall) -> Unit = {}

    override fun dailyDeltas(
        sectorId: SectorId?,
        fieldId: FieldId?,
        category: CattleCategory?,
        toInclusive: LocalDate,
    ): Flow<List<DailyLivestockDelta>> =
        flow {
            val call = DailyDeltasCall(sectorId, fieldId, category, toInclusive)
            calls += call
            activeCollectors += 1
            maxActiveCollectors = maxOf(maxActiveCollectors, activeCollectors)
            try {
                beforeEmit(call)
                emitAll(stored.map { deltas -> deltas.filter { !it.day.isAfter(toInclusive) } })
            } finally {
                activeCollectors -= 1
            }
        }

    override fun sectorStock(): Flow<Map<SectorId, SectorLivestockStock>> = MutableStateFlow(emptyMap())

    override fun history(
        filter: LivestockHistoryFilter,
        limit: Int,
    ): Flow<List<LivestockOperation>> = MutableStateFlow(emptyList())

    override fun hasAnyHistory(fieldId: FieldId): Flow<Boolean> = MutableStateFlow(false)

    override suspend fun record(command: LivestockCommand): LivestockWriteResult {
        error("not part of the chart query contract")
    }
}
