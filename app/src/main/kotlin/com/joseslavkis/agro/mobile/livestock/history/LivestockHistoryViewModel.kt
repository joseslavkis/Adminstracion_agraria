package com.joseslavkis.agro.mobile.livestock.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.FLOW_STOP_TIMEOUT_MS
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorRepository
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleOperationId
import com.joseslavkis.agro.mobile.core.domain.livestock.DEFAULT_HISTORY_LIMIT
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockHistoryFilter
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockOperation
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate

const val MAX_HISTORY_LIMIT = 500
private const val LAST_30_DAYS_OFFSET = 29L
private const val LAST_90_DAYS_OFFSET = 89L
private typealias HistoryScope = LivestockHistoryScope
private typealias UiState = LivestockHistoryUiState

data class HistoryOperationCard(
    val id: CattleOperationId,
    val date: String,
    val title: String,
    val location: String?,
    val direction: String? = null,
    val summary: String? = null,
    val quantities: List<String> = emptyList(),
    val correctsOperationId: CattleOperationId? = null,
    val canCorrect: Boolean = false,
)

sealed interface LivestockHistoryScope {
    data object Global : LivestockHistoryScope

    data class FieldScope(
        val fieldId: FieldId,
    ) : LivestockHistoryScope

    data class SectorScope(
        val sectorId: SectorId,
    ) : LivestockHistoryScope
}

enum class HistoryPeriod(
    val days: Long?,
    val label: String,
) {
    ALL(null, "Todo"),
    LAST_30_DAYS(LAST_30_DAYS_OFFSET, "Últimos 30 días"),
    LAST_90_DAYS(LAST_90_DAYS_OFFSET, "Últimos 90 días"),
}

data class HistoryFilters(
    val category: CattleCategory? = null,
    val period: HistoryPeriod = HistoryPeriod.ALL,
    val fieldId: FieldId? = null,
    val sectorId: SectorId? = null,
) {
    val activeCount: Int
        get() = listOf(category != null, period != HistoryPeriod.ALL, fieldId != null || sectorId != null).count { it }
}

internal fun historyFilterOf(
    scope: HistoryScope,
    filters: HistoryFilters,
    today: LocalDate,
): LivestockHistoryFilter {
    val sectorId = filters.sectorId ?: (scope as? LivestockHistoryScope.SectorScope)?.sectorId
    val fieldId =
        if (sectorId != null) null else filters.fieldId ?: (scope as? LivestockHistoryScope.FieldScope)?.fieldId
    val range = filters.period.days?.let { today.minusDays(it) to today }
    return LivestockHistoryFilter(sectorId, fieldId, filters.category, range?.first, range?.second)
}

data class LivestockHistoryUiState(
    val scope: LivestockHistoryScope = LivestockHistoryScope.Global,
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    val operations: List<HistoryOperationCard> = emptyList(),
    val filters: HistoryFilters = HistoryFilters(),
    val canLoadMore: Boolean = false,
    val names: HistoryNames = HistoryNames(),
)

data class HistoryNames(
    val fieldNames: Map<FieldId, String> = emptyMap(),
    val sectorNames: Map<SectorId, String> = emptyMap(),
    val sectorsByField: Map<FieldId, List<SectorId>> = emptyMap(),
)

private fun Flow<List<FieldSector>>.ignoringLoadErrors(): Flow<List<FieldSector>> =
    catch { error ->
        if (error is CancellationException) throw error
        emit(emptyList())
    }

@OptIn(ExperimentalCoroutinesApi::class)
class LivestockHistoryViewModel(
    private val livestockRepository: LivestockRepository,
    private val fieldRepository: FieldRepository,
    private val sectorRepository: SectorRepository,
    val scope: LivestockHistoryScope = LivestockHistoryScope.Global,
    private val today: () -> LocalDate = LocalDate::now,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val config = MutableStateFlow<Pair<HistoryFilters, Int>>(HistoryFilters() to DEFAULT_HISTORY_LIMIT)
    private val initialState = LivestockHistoryUiState(scope = scope)
    val limit = config.map { it.second }.stateIn(viewModelScope, SharingStarted.Eagerly, DEFAULT_HISTORY_LIMIT)
    private val namesFlow: Flow<HistoryNames> =
        fieldRepository
            .fields()
            .flatMapLatest { fields ->
                if (fields.isEmpty()) {
                    flow { emit(HistoryNames()) }
                } else {
                    val activeFlows = fields.map { sectorRepository.sectors(it.id).ignoringLoadErrors() }
                    val archivedFlows = fields.map { sectorRepository.archivedSectors(it.id).ignoringLoadErrors() }
                    combine(activeFlows + archivedFlows) { lists ->
                        val activeLists = lists.take(fields.size)
                        val allSectors = lists.toList().flatten()
                        HistoryNames(
                            fields.associate { it.id to it.name.value },
                            allSectors.mapNotNull { sector -> sector.name?.value?.let { sector.id to it } }.toMap(),
                            fields.mapIndexed { index, field -> field.id to activeLists[index].map { it.id } }.toMap(),
                        )
                    }
                }
            }.catch { error ->
                if (error is CancellationException) throw error
                emit(HistoryNames())
            }
    private val queryFlow: Flow<Result<List<LivestockOperation>>?> =
        config.flatMapLatest { (filters, limit) ->
            flow {
                emit(null)
                val filter = historyFilterOf(scope, filters, today())
                emitAll(livestockRepository.history(filter, limit).map { Result.success(it) })
            }.catch { error ->
                if (error is CancellationException) throw error
                emit(Result.failure<List<LivestockOperation>>(error))
            }
        }
    val uiState =
        combine(config, queryFlow, namesFlow) { current, query, names -> Triple(current, query, names) }
            .runningFold(initialState) { previous, (current, query, names) -> previous.reduce(current, query, names) }
            .flowOn(computeDispatcher)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(FLOW_STOP_TIMEOUT_MS), initialState)

    fun selectCategory(category: CattleCategory?) = updateFilters { it.copy(category = category) }

    fun selectPeriod(period: HistoryPeriod) = updateFilters { it.copy(period = period) }

    fun selectFieldFilter(fieldId: FieldId?) {
        if (scope is LivestockHistoryScope.Global) updateFilters { it.copy(fieldId = fieldId, sectorId = null) }
    }

    fun selectSectorFilter(sectorId: SectorId?) {
        if (scope is LivestockHistoryScope.FieldScope) updateFilters { it.copy(sectorId = sectorId, fieldId = null) }
    }

    fun clearFilters() = updateFilters { HistoryFilters() }

    fun loadMore() {
        if (uiState.value.canLoadMore) {
            config.value =
                config.value.first to minOf(config.value.second + DEFAULT_HISTORY_LIMIT, MAX_HISTORY_LIMIT)
        }
    }

    private fun updateFilters(transform: (HistoryFilters) -> HistoryFilters) {
        val next = transform(config.value.first)
        if (next != config.value.first) config.value = next to DEFAULT_HISTORY_LIMIT
    }
}

private fun UiState.reduce(
    cfg: Pair<HistoryFilters, Int>,
    query: Result<List<LivestockOperation>>?,
    names: HistoryNames,
): UiState {
    val (filters, limit) = cfg
    val base = copy(filters = filters, names = names)
    val ops = query?.getOrNull()
    return if (query != null && query.isFailure) {
        base.copy(isLoading = false, loadFailed = true, operations = emptyList(), canLoadMore = false)
    } else if (ops == null) {
        if (isLoading || loadFailed) {
            base.copy(isLoading = true, loadFailed = false, operations = emptyList(), canLoadMore = false)
        } else {
            base.copy(canLoadMore = operations.size == limit && limit < MAX_HISTORY_LIMIT)
        }
    } else {
        val cards = ops.map { describeOperation(it, scope, names) }
        base.copy(
            isLoading = false,
            loadFailed = false,
            operations = cards,
            canLoadMore = cards.size == limit && limit < MAX_HISTORY_LIMIT,
        )
    }
}
