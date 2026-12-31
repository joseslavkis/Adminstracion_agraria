package com.joseslavkis.agro.mobile.livestock.chart

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.FLOW_STOP_TIMEOUT_MS
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.DailyLivestockDelta
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockChartModel
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockDateRange
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockGranularity
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockRepository
import com.joseslavkis.agro.mobile.core.domain.livestock.prepareLivestockChart
import com.joseslavkis.agro.mobile.core.domain.livestock.suggestedLivestockGranularity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate

sealed interface LivestockChartScope {
    data object Global : LivestockChartScope

    data class FieldScope(
        val fieldId: FieldId,
    ) : LivestockChartScope

    data class SectorScope(
        val sectorId: SectorId,
    ) : LivestockChartScope
}

fun LivestockChartScope.sectorFilter(): SectorId? = (this as? LivestockChartScope.SectorScope)?.sectorId

fun LivestockChartScope.fieldFilter(): FieldId? = (this as? LivestockChartScope.FieldScope)?.fieldId

enum class LivestockChartPreset(
    val days: Long,
) {
    SIX_WEEKS(SIX_WEEKS_DAYS),
    ONE_YEAR(YEAR_DAYS),
    FIVE_YEARS(FIVE_YEARS_DAYS),
    ;

    fun rangeEnding(today: LocalDate): LivestockDateRange = LivestockDateRange(today.minusDays(days - 1L), today)
}

data class LivestockChartUiState(
    val isLoading: Boolean,
    val category: CattleCategory?,
    val range: LivestockDateRange,
    val granularity: LivestockGranularity,
    val isManualGranularity: Boolean,
    val chart: LivestockChartModel?,
) {
    val hasKnownStock: Boolean get() = chart?.hasKnownStock == true
}

@OptIn(ExperimentalCoroutinesApi::class)
class LivestockChartViewModel(
    private val livestockRepository: LivestockRepository,
    private val scope: LivestockChartScope,
    initialCategory: CattleCategory? = null,
    initialRange: LivestockDateRange? = null,
    private val today: () -> LocalDate = LocalDate::now,
) : ViewModel() {
    private val defaultRange = initialRange ?: today().let { LivestockDateRange(it.minusDays(YEAR_DAYS - 1L), it) }
    private val config = MutableStateFlow(ChartConfig(initialCategory, defaultRange, null))
    private val deltas: Flow<DeltasSnapshot> =
        config
            .map { it.category to it.range.endInclusive }
            .distinctUntilChanged()
            .flatMapLatest { (category, endInclusive) -> deltasFor(category, endInclusive) }
    private val initialUiState = config.value.toUiState(null)
    val uiState: StateFlow<LivestockChartUiState> =
        combine(config, deltas) { current, snapshot -> current.toUiState(snapshot) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(FLOW_STOP_TIMEOUT_MS), initialUiState)

    fun selectCategory(category: CattleCategory?) = update { it.copy(category = category) }

    fun selectRange(range: LivestockDateRange) = update { it.copy(range = range, manualGranularity = null) }

    fun selectPreset(preset: LivestockChartPreset) = selectRange(preset.rangeEnding(today()))

    fun selectGranularity(granularity: LivestockGranularity) = update { it.copy(manualGranularity = granularity) }

    private fun update(transform: (ChartConfig) -> ChartConfig) {
        config.value = transform(config.value)
    }

    private fun deltasFor(
        category: CattleCategory?,
        endInclusive: LocalDate,
    ): Flow<DeltasSnapshot> =
        livestockRepository
            .dailyDeltas(scope.sectorFilter(), scope.fieldFilter(), category, minOf(endInclusive, today()))
            .map { DeltasSnapshot(category, endInclusive, it) }

    private fun ChartConfig.toUiState(snapshot: DeltasSnapshot?): LivestockChartUiState {
        val loaded = snapshot?.takeIf { it.category == category && it.endInclusive == range.endInclusive }
        val granularity = manualGranularity ?: suggestedLivestockGranularity(range.start, range.endInclusive)
        return LivestockChartUiState(
            isLoading = loaded == null,
            category = category,
            range = range,
            granularity = granularity,
            isManualGranularity = manualGranularity != null,
            chart = loaded?.let { prepareLivestockChart(it.deltas, range, granularity, today()) },
        )
    }
}

private data class DeltasSnapshot(
    val category: CattleCategory?,
    val endInclusive: LocalDate,
    val deltas: List<DailyLivestockDelta>,
)

private data class ChartConfig(
    val category: CattleCategory?,
    val range: LivestockDateRange,
    val manualGranularity: LivestockGranularity?,
)

private const val YEAR_DAYS = 365L
private const val SIX_WEEKS_DAYS = 42L
private const val FIVE_YEARS_DAYS = 1_825L
