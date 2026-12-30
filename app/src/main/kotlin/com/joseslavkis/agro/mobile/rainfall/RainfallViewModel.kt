package com.joseslavkis.agro.mobile.rainfall

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.FLOW_STOP_TIMEOUT_MS
import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallGranularity
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallPeriod
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRange
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallReading
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRepository
import com.joseslavkis.agro.mobile.core.domain.rainfall.suggestedGranularity
import com.joseslavkis.agro.mobile.core.domain.rainfall.summarizeRainfall
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.time.DateTimeException
import java.time.LocalDate
import kotlin.coroutines.coroutineContext

/**
 * Reactive query state for Registro de lluvias.
 *
 * Field choices come from [FieldRepository.fields], while measurements use a single
 * [RainfallRepository.readings] flow for the active selection and range. Summaries are derived
 * once per query snapshot with [summarizeRainfall] on [computeDispatcher]. Filter, period, tab and
 * granularity survive recreation through [SavedStateHandle]; an entry without saved state starts
 * with [initialFieldId] selected when provided, or every field otherwise.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("TooManyFunctions") // Query actions, saved-state persistence and flow wiring form one state machine.
internal class RainfallViewModel(
    private val fieldRepository: FieldRepository,
    private val rainfallRepository: RainfallRepository,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    initialFieldId: FieldId? = null,
    private val today: () -> LocalDate = LocalDate::now,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val config = MutableStateFlow(restoredConfig(savedStateHandle, initialFieldId, today()))
    private val retryToken = MutableStateFlow(0)

    private val fieldsFlow: Flow<LoadState<List<RainfallFieldOption>>> =
        retryToken.flatMapLatest {
            flow<LoadState<List<RainfallFieldOption>>> {
                emit(LoadState.Loading)
                emitAll(
                    fieldRepository.fields().map { fields -> fieldChoicesOf(fields) },
                )
            }.catch { emit(LoadState.Error) }
        }

    private val readingsFlow: Flow<ReadingsSnapshot> =
        combine(
            config.map { it.readingsSpec }.distinctUntilChanged(),
            retryToken,
        ) { spec, _ -> spec }
            .flatMapLatest(::readingsFor)

    private val querySpecFlow: Flow<QuerySpec> =
        config.map { it.querySpec }.distinctUntilChanged()

    private val queryStateFlow: Flow<QuerySnapshot> =
        combine(fieldsFlow, readingsFlow.flowOn(computeDispatcher), querySpecFlow, ::QueryInput)
            .mapLatest { (fields, readings, spec) ->
                val query = queryStateOf(fields, readings, spec)
                QuerySnapshot(spec, fields, query)
            }.buffer(0)
            .filter { it.spec == config.value.querySpec }

    private val initialUiState = config.value.toUiState(QuerySnapshot.initial(config.value.querySpec))

    val uiState: StateFlow<RainfallUiState> =
        combine(config, queryStateFlow, ::Pair)
            .runningFold(initialUiState) { previous, (current, snapshot) -> current.toUiState(snapshot, previous) }
            .drop(1)
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(FLOW_STOP_TIMEOUT_MS),
                initialUiState,
            )

    fun selectTab(tab: RainfallTab) {
        updateConfig { it.copy(tab = tab) }
    }

    fun selectAllFields() {
        updateConfig { it.copy(fieldFilter = RainfallFieldFilter.AllFields) }
    }

    fun selectFields(fieldIds: Set<FieldId>) {
        updateConfig { it.copy(fieldFilter = RainfallFieldFilter.SelectedFields(fieldIds.toSet())) }
    }

    fun selectPeriod(period: RainfallPeriod) {
        applyPeriod(RainfallPeriodFilter.Preset(period))
    }

    /** A reversed range is ignored so the current query always remains valid. */
    fun selectCustomRange(
        start: LocalDate,
        endInclusive: LocalDate,
    ) {
        if (endInclusive.isBefore(start)) return
        applyPeriod(RainfallPeriodFilter.Custom(RainfallRange(start, endInclusive)))
    }

    fun selectGranularity(granularity: RainfallGranularity) {
        updateConfig { it.copy(granularityOverride = granularity) }
    }

    fun useSuggestedGranularity() {
        updateConfig { it.copy(granularityOverride = null) }
    }

    fun retry() {
        retryToken.update { it + 1 }
    }

    private fun applyPeriod(period: RainfallPeriodFilter) {
        val range = period.rangeAt(today())
        updateConfig { it.copy(periodFilter = period, range = range, granularityOverride = null) }
    }

    private fun updateConfig(transform: (QueryConfig) -> QueryConfig) {
        val next = transform(config.value)
        if (next == config.value) return
        config.value = next
        saveConfig(next)
    }

    private fun saveConfig(next: QueryConfig) {
        savedStateHandle[KEY_TAB] = next.tab.name
        saveFieldFilter(next.fieldFilter)
        savePeriodFilter(next.periodFilter)
        val granularity = next.granularityOverride
        if (granularity == null) {
            savedStateHandle.remove<String>(KEY_GRANULARITY)
        } else {
            savedStateHandle[KEY_GRANULARITY] = granularity.name
        }
    }

    private fun saveFieldFilter(filter: RainfallFieldFilter) {
        when (filter) {
            RainfallFieldFilter.AllFields -> {
                savedStateHandle[KEY_FIELD_MODE] = FIELD_MODE_ALL
                savedStateHandle.remove<ArrayList<String>>(KEY_FIELD_IDS)
            }

            is RainfallFieldFilter.SelectedFields -> {
                savedStateHandle[KEY_FIELD_MODE] = FIELD_MODE_SELECTED
                savedStateHandle[KEY_FIELD_IDS] =
                    ArrayList(filter.fieldIds.map { it.value }.sorted())
            }
        }
    }

    private fun savePeriodFilter(filter: RainfallPeriodFilter) {
        when (filter) {
            is RainfallPeriodFilter.Preset -> {
                savedStateHandle[KEY_PERIOD_MODE] = PERIOD_MODE_PRESET
                savedStateHandle[KEY_PERIOD_PRESET] = filter.period.name
                savedStateHandle.remove<String>(KEY_PERIOD_START)
                savedStateHandle.remove<String>(KEY_PERIOD_END)
            }

            is RainfallPeriodFilter.Custom -> {
                savedStateHandle[KEY_PERIOD_MODE] = PERIOD_MODE_CUSTOM
                savedStateHandle[KEY_PERIOD_START] = filter.range.start.toString()
                savedStateHandle[KEY_PERIOD_END] = filter.range.endInclusive.toString()
                savedStateHandle.remove<String>(KEY_PERIOD_PRESET)
            }
        }
    }

    private fun readingsFor(spec: ReadingsSpec): Flow<ReadingsSnapshot> =
        flow<ReadingsSnapshot> {
            emit(ReadingsSnapshot(spec, LoadState.Loading))
            val selection =
                when (val filter = spec.fieldFilter) {
                    RainfallFieldFilter.AllFields -> null
                    is RainfallFieldFilter.SelectedFields -> filter.fieldIds
                }
            emitAll(
                rainfallRepository
                    .readings(selection, spec.range)
                    .map { readings ->
                        ReadingsSnapshot(
                            spec,
                            LoadState.Content(readings.sortedWith(HISTORY_ORDER)),
                        )
                    },
            )
        }.catch { emit(ReadingsSnapshot(spec, LoadState.Error)) }

    private suspend fun queryStateOf(
        fields: LoadState<List<RainfallFieldOption>>,
        readings: ReadingsSnapshot,
        spec: QuerySpec,
    ): RainfallQueryState {
        val loaded = loadedReadings(readings)
        return when {
            fields is LoadState.Error -> {
                RainfallQueryState.Error
            }

            readings.spec != spec.readingsSpec -> {
                RainfallQueryState.Loading
            }

            readings.state is LoadState.Error -> {
                RainfallQueryState.Error
            }

            fields is LoadState.Loading || loaded == null -> {
                RainfallQueryState.Loading
            }

            else -> {
                withContext(computeDispatcher) { readyState(fields, loaded, spec) }
            }
        }
    }

    private suspend fun readyState(
        fields: LoadState<List<RainfallFieldOption>>,
        readings: List<RainfallReading>,
        spec: QuerySpec,
    ): RainfallQueryState.Ready {
        val allFieldIds =
            when (fields) {
                is LoadState.Content -> fields.value.map { it.id }
                else -> emptyList()
            }
        val summaryFieldIds =
            when (val filter = spec.fieldFilter) {
                RainfallFieldFilter.AllFields -> allFieldIds
                is RainfallFieldFilter.SelectedFields -> allFieldIds.filter { it in filter.fieldIds }
            }
        val context = coroutineContext
        val checkCancelled = { context.ensureActive() }
        val summaries = summarizeRainfall(summaryFieldIds, spec.range, readings, spec.granularity, checkCancelled)
        val showChart = summaries.size <= MAX_TEMPORAL_SERIES && summaries.any { it.totalTenths != null }
        return RainfallQueryState.Ready(
            readings = readings,
            fieldSummaries = summaries,
            periodChart =
                if (showChart) {
                    prepareRainfallChart(spec.range, spec.granularity, summaries, accumulated = false, checkCancelled)
                } else {
                    null
                },
            accumulatedChart =
                if (showChart) {
                    prepareRainfallChart(spec.range, spec.granularity, summaries, accumulated = true, checkCancelled)
                } else {
                    null
                },
        )
    }

    private fun QueryConfig.toUiState(
        snapshot: QuerySnapshot,
        previous: RainfallUiState? = null,
    ): RainfallUiState {
        // Only reuse what was already visible, never publish a late result for an intervening scale.
        val retained =
            previous?.takeIf {
                it.query is RainfallQueryState.Ready && it.fieldFilter == fieldFilter && it.range == range
            }
        val query =
            when {
                snapshot.fieldChoices is LoadState.Error -> RainfallQueryState.Error
                snapshot.spec.readingsSpec != readingsSpec -> RainfallQueryState.Loading
                snapshot.spec == querySpec || snapshot.query is RainfallQueryState.Error -> snapshot.query
                else -> retained?.query ?: RainfallQueryState.Loading
            }
        val holdingPrevious = query is RainfallQueryState.Ready && snapshot.spec != querySpec
        val visible = retained?.takeIf { holdingPrevious }
        return RainfallUiState(
            fieldChoices = snapshot.fieldChoices,
            fieldFilter = fieldFilter,
            periodFilter = periodFilter,
            range = range,
            tab = tab,
            suggestedGranularity = suggestedGranularity,
            granularity = visible?.granularity ?: granularity,
            granularityIsCustom = visible?.granularityIsCustom ?: (granularityOverride != null),
            query = query,
        )
    }
}

private data class ReadingsSpec(
    val fieldFilter: RainfallFieldFilter,
    val range: RainfallRange,
)

private data class ReadingsSnapshot(
    val spec: ReadingsSpec,
    val state: LoadState<List<RainfallReading>>,
)

private data class QuerySpec(
    val fieldFilter: RainfallFieldFilter,
    val range: RainfallRange,
    val granularity: RainfallGranularity,
) {
    val readingsSpec: ReadingsSpec
        get() = ReadingsSpec(fieldFilter, range)
}

private data class QuerySnapshot(
    val spec: QuerySpec,
    val fieldChoices: LoadState<List<RainfallFieldOption>>,
    val query: RainfallQueryState,
) {
    companion object {
        fun initial(spec: QuerySpec): QuerySnapshot = QuerySnapshot(spec, LoadState.Loading, RainfallQueryState.Loading)
    }
}

private data class QueryInput(
    val fields: LoadState<List<RainfallFieldOption>>,
    val readings: ReadingsSnapshot,
    val spec: QuerySpec,
)

private data class QueryConfig(
    val tab: RainfallTab,
    val fieldFilter: RainfallFieldFilter,
    val periodFilter: RainfallPeriodFilter,
    val range: RainfallRange,
    val granularityOverride: RainfallGranularity?,
) {
    val suggestedGranularity: RainfallGranularity
        get() = range.suggestedGranularity()

    val granularity: RainfallGranularity
        get() = granularityOverride ?: suggestedGranularity

    val querySpec: QuerySpec
        get() = QuerySpec(fieldFilter, range, granularity)

    val readingsSpec: ReadingsSpec
        get() = ReadingsSpec(fieldFilter, range)
}

private val HISTORY_ORDER: Comparator<RainfallReading> =
    compareByDescending<RainfallReading> { it.on }
        .thenByDescending { it.createdAt }
        .thenBy { it.id.value }

private fun fieldChoicesOf(fields: List<Field>): LoadState<List<RainfallFieldOption>> =
    if (fields.isEmpty()) {
        LoadState.Empty
    } else {
        LoadState.Content(fields.map { field -> RainfallFieldOption(field.id, field.name.value) })
    }

private fun loadedReadings(readings: ReadingsSnapshot): List<RainfallReading>? =
    when (val state = readings.state) {
        is LoadState.Content -> state.value
        else -> null
    }

private fun restoredConfig(
    savedStateHandle: SavedStateHandle,
    initialFieldId: FieldId?,
    today: LocalDate,
): QueryConfig {
    val tab = savedStateHandle.get<String>(KEY_TAB).toEnum<RainfallTab>() ?: RainfallTab.SUMMARY
    val fieldFilter = restoredFieldFilter(savedStateHandle, initialFieldId)
    val periodFilter =
        restoredPeriodFilter(savedStateHandle) ?: RainfallPeriodFilter.Preset(RainfallPeriod.LAST_30_DAYS)
    val range = periodFilter.rangeAt(today)
    val granularity =
        savedStateHandle
            .get<String>(KEY_GRANULARITY)
            .toEnum<RainfallGranularity>()
    return QueryConfig(tab, fieldFilter, periodFilter, range, granularity)
}

private fun restoredFieldFilter(
    savedStateHandle: SavedStateHandle,
    initialFieldId: FieldId?,
): RainfallFieldFilter {
    if (!savedStateHandle.contains(KEY_FIELD_MODE)) {
        return initialFieldId?.let { RainfallFieldFilter.SelectedFields(setOf(it)) }
            ?: RainfallFieldFilter.AllFields
    }
    return when (savedStateHandle.get<String>(KEY_FIELD_MODE)) {
        FIELD_MODE_SELECTED -> {
            val ids =
                savedStateHandle
                    .get<ArrayList<String>>(KEY_FIELD_IDS)
                    .orEmpty()
                    .mapNotNull(FieldId::parse)
                    .toSet()
            RainfallFieldFilter.SelectedFields(ids)
        }

        else -> {
            RainfallFieldFilter.AllFields
        }
    }
}

private fun restoredPeriodFilter(savedStateHandle: SavedStateHandle): RainfallPeriodFilter? =
    when (savedStateHandle.get<String>(KEY_PERIOD_MODE)) {
        PERIOD_MODE_CUSTOM -> {
            restoredCustomRange(savedStateHandle)
        }

        else -> {
            savedStateHandle
                .get<String>(KEY_PERIOD_PRESET)
                .toEnum<RainfallPeriod>()
                ?.let(RainfallPeriodFilter::Preset)
        }
    }

private fun restoredCustomRange(savedStateHandle: SavedStateHandle): RainfallPeriodFilter.Custom? {
    val start = parseCivilDay(savedStateHandle.get(KEY_PERIOD_START))
    val end = parseCivilDay(savedStateHandle.get(KEY_PERIOD_END))
    return if (start != null && end != null && !end.isBefore(start)) {
        RainfallPeriodFilter.Custom(RainfallRange(start, end))
    } else {
        null
    }
}

private fun parseCivilDay(raw: String?): LocalDate? =
    try {
        raw?.let(LocalDate::parse)
    } catch (_: DateTimeException) {
        null
    }

private fun RainfallPeriodFilter.rangeAt(today: LocalDate): RainfallRange =
    when (this) {
        is RainfallPeriodFilter.Preset -> period.rangeEnding(today)
        is RainfallPeriodFilter.Custom -> range
    }

private inline fun <reified T : Enum<T>> String?.toEnum(): T? {
    val candidates = enumValues<T>()
    return candidates.firstOrNull { it.name == this }
}

private const val KEY_TAB = "rainfall.tab"
private const val KEY_FIELD_MODE = "rainfall.fieldFilter.mode"
private const val KEY_FIELD_IDS = "rainfall.fieldFilter.fieldIds"
private const val KEY_PERIOD_MODE = "rainfall.period.mode"
private const val KEY_PERIOD_PRESET = "rainfall.period.preset"
private const val KEY_PERIOD_START = "rainfall.period.start"
private const val KEY_PERIOD_END = "rainfall.period.end"
private const val KEY_GRANULARITY = "rainfall.granularity"
private const val FIELD_MODE_ALL = "all"
private const val FIELD_MODE_SELECTED = "selected"
private const val PERIOD_MODE_PRESET = "preset"
private const val PERIOD_MODE_CUSTOM = "custom"
