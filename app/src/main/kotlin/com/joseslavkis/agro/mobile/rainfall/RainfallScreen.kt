@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase.

package com.joseslavkis.agro.mobile.rainfall

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.LocalGlobalNotice
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroDivider
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroPrimaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreenHeader
import com.joseslavkis.agro.mobile.core.designsystem.AgroSnackbarHost
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallGranularity
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallId
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallPeriod
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRange
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallReading
import com.joseslavkis.agro.mobile.ui.FullscreenChartHost
import com.joseslavkis.agro.mobile.ui.rememberFullscreenChartState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigInteger
import java.time.LocalDate

@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod")
// One query surface drives summary, history and its confirmation.
@Composable
internal fun RainfallScreen(
    viewModel: RainfallViewModel,
    onBack: (() -> Unit)?,
    onAddField: () -> Unit,
    onAddReading: (RainfallFieldFilter) -> Unit,
    onEdit: (RainfallId) -> Unit,
    onDelete: suspend (RainfallId) -> Boolean,
    savedNotice: Boolean,
    onSavedNoticeShown: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val choices = (state.fieldChoices as? LoadState.Content)?.value.orEmpty()
    val names = remember(choices) { choices.associate { it.id to it.name } }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val notice = stringResource(R.string.rain_saved)
    val deleteError = stringResource(R.string.rain_delete_error)
    val history by produceState<List<RainfallHistoryGroup>?>(null, state.tab, state.readings) {
        value =
            if (state.tab == RainfallTab.HISTORY) {
                withContext(Dispatchers.Default) { state.readings.historyGroups() }
            } else {
                null
            }
    }
    var deletion by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var accumulated by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val chartFullscreen = rememberFullscreenChartState()
    val chartSelection = rememberRainfallChartSelection(state.range)
    val readyState = state.query as? RainfallQueryState.Ready
    val chartModel = readyState?.let { if (accumulated) it.accumulatedChart else it.periodChart }
    val chartTitle = stringResource(if (accumulated) R.string.rain_chart_cumulative else R.string.rain_chart_period)
    LaunchedEffect(savedNotice) {
        if (savedNotice) {
            snackbar.showSnackbar(notice)
            onSavedNoticeShown()
        }
    }
    FullscreenChartHost(
        state = chartFullscreen,
        title = chartTitle,
        expandedContent = {
            if (chartModel != null) {
                RainfallChartControls(state.granularity, viewModel::selectGranularity, accumulated) {
                    accumulated = it
                }
                RainfallChart(chartModel, names, accumulated, chartSelection, chartTitle)
            } else {
                RainfallChartUnavailable(readyState)
            }
        },
    ) { expandAction ->
        Scaffold(
            snackbarHost = { AgroSnackbarHost(snackbar) },
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
        ) { padding ->
            LazyColumn(
                Modifier.fillMaxSize().padding(padding).background(MaterialTheme.colorScheme.background),
                state = listState,
                contentPadding = PaddingValues(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.md),
                verticalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
            ) {
                if (onBack != null) {
                    item("header") {
                        AgroScreenHeader(
                            stringResource(R.string.rain_title),
                            onBack,
                            stringResource(R.string.action_back),
                        )
                        LocalGlobalNotice.current()
                    }
                }
                if (choices.isNotEmpty()) {
                    item("filters") {
                        RainfallFilters(state, choices, viewModel)
                    }
                    item("register") {
                        AgroPrimaryButton(
                            stringResource(R.string.rain_action_entry),
                            { onAddReading(state.fieldFilter) },
                            icon = AgroIcons.Add,
                        )
                    }
                    item("tabs") {
                        RainfallTabs(state.tab, viewModel::selectTab)
                    }
                }
                when {
                    state.hasNoFields -> {
                        item {
                            Text(stringResource(R.string.rain_no_fields))
                            AgroPrimaryButton(
                                stringResource(R.string.action_add_field),
                                onAddField,
                                icon = AgroIcons.Add,
                            )
                        }
                    }

                    state.query is RainfallQueryState.Error -> {
                        item {
                            Text(stringResource(R.string.rain_query_error), color = MaterialTheme.colorScheme.error)
                            AgroTextButton(stringResource(R.string.rain_retry), viewModel::retry)
                        }
                    }

                    state.query is RainfallQueryState.Loading -> {
                        item { Text(stringResource(R.string.loading)) }
                    }

                    state.isEmptySelection -> {
                        item { Text(stringResource(R.string.rain_empty_selection)) }
                    }

                    state.tab == RainfallTab.HISTORY -> {
                        rainfallHistory(history, names, onEdit) { deletion = it.value }
                    }

                    else -> {
                        val ready = state.query as RainfallQueryState.Ready
                        rainfallStatistics(ready, names)
                        item("chart-controls") {
                            RainfallChartControls(state.granularity, viewModel::selectGranularity, accumulated) {
                                accumulated = it
                            }
                        }
                        item("chart") {
                            val model = if (accumulated) ready.accumulatedChart else ready.periodChart
                            if (model != null) {
                                Column(verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
                                    ) {
                                        Text(
                                            chartTitle,
                                            Modifier.weight(1f).semantics { heading() },
                                            style = MaterialTheme.typography.titleLarge,
                                        )
                                        expandAction()
                                    }
                                    RainfallChart(model, names, accumulated, chartSelection, chartTitle)
                                }
                            } else {
                                RainfallChartUnavailable(ready)
                            }
                        }
                    }
                }
            }
        }
    }
    deletion?.let(RainfallId::parse)?.let { id ->
        AlertDialog(
            onDismissRequest = { if (!deleting) deletion = null },
            title = { Text(stringResource(R.string.rain_delete_question)) },
            text = { Text(stringResource(R.string.rain_delete_explanation)) },
            confirmButton = {
                AgroTextButton(
                    stringResource(R.string.rain_delete),
                    onClick = {
                        if (!deleting) {
                            deleting = true
                            scope.launch {
                                val removed =
                                    try {
                                        onDelete(id)
                                    } catch (error: CancellationException) {
                                        throw error
                                    } catch (_: Exception) {
                                        false
                                    }
                                deleting = false
                                deletion = null
                                if (!removed) snackbar.showSnackbar(deleteError)
                            }
                        }
                    },
                    enabled = !deleting,
                )
            },
            dismissButton = {
                AgroTextButton(stringResource(R.string.rain_cancel), { deletion = null }, enabled = !deleting)
            },
        )
    }
}

@Suppress("LongMethod") // Coordinate the two filter dialogs and the saved range.
@Composable
private fun RainfallFilters(
    state: RainfallUiState,
    fields: List<RainfallFieldOption>,
    viewModel: RainfallViewModel,
) {
    var fieldPicker by rememberSaveable { mutableStateOf(false) }
    var periodPicker by rememberSaveable { mutableStateOf(false) }
    var custom by rememberSaveable { mutableStateOf(false) }
    val allIds = remember(fields) { fields.map { it.id }.toSet() }
    val selected = (state.fieldFilter as? RainfallFieldFilter.SelectedFields)?.fieldIds
    val summary =
        when (selected?.size) {
            null -> stringResource(R.string.rain_all_fields)
            0 -> stringResource(R.string.rain_empty_selection)
            1 -> fields.firstOrNull { it.id == selected.single() }?.name ?: stringResource(R.string.rain_select_fields)
            else -> pluralStringResource(R.plurals.rain_selected_count, selected.size, selected.size)
        }
    RainfallChoice(stringResource(R.string.rain_fields), summary) { fieldPicker = true }
    val period = (state.periodFilter as? RainfallPeriodFilter.Preset)?.period
    val rangeText =
        stringResource(
            R.string.rain_range_label,
            state.range.start.rainfallLabel(),
            state.range.endInclusive.rainfallLabel(),
        )
    RainfallChoice(stringResource(R.string.rain_period), period?.let { stringResource(it.label) } ?: rangeText) {
        periodPicker = true
    }
    if (fieldPicker) {
        RainfallFieldPicker(fields, selected ?: allIds, onDismiss = { fieldPicker = false }) { ids ->
            if (ids == allIds) viewModel.selectAllFields() else viewModel.selectFields(ids)
            fieldPicker = false
        }
    }
    if (periodPicker) {
        AlertDialog(
            onDismissRequest = { periodPicker = false },
            title = { Text(stringResource(R.string.rain_period)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    RainfallPeriod.entries.forEach { candidate ->
                        AgroTextButton(
                            stringResource(candidate.label),
                            {
                                viewModel.selectPeriod(candidate)
                                periodPicker = false
                            },
                        )
                    }
                    AgroTextButton(
                        stringResource(R.string.rain_period_custom),
                        {
                            periodPicker = false
                            custom = true
                        },
                    )
                }
            },
            confirmButton = {
                AgroTextButton(stringResource(R.string.rain_close), { periodPicker = false })
            },
        )
    }
    if (custom) {
        RainfallCustomRange(state.range, onDismiss = { custom = false }) { start, end ->
            viewModel.selectCustomRange(start, end)
            custom = false
        }
    }
}

@Composable
private fun RainfallCustomRange(
    range: RainfallRange,
    onDismiss: () -> Unit,
    onSelect: (LocalDate, LocalDate) -> Unit,
) {
    var start by rememberSaveable { mutableStateOf(range.start.toString()) }
    var end by rememberSaveable { mutableStateOf(range.endInclusive.toString()) }
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    val first = LocalDate.parse(start)
    val last = LocalDate.parse(end)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rain_period_custom)) },
        text = {
            Column {
                RainfallChoice(stringResource(R.string.rain_start), first.rainfallLabel()) { editing = 0 }
                RainfallChoice(stringResource(R.string.rain_end), last.rainfallLabel()) { editing = 1 }
                if (last < first) {
                    Text(stringResource(R.string.rain_range_invalid), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            AgroTextButton(stringResource(R.string.rain_apply), { onSelect(first, last) }, enabled = last >= first)
        },
        dismissButton = { AgroTextButton(stringResource(R.string.rain_cancel), onDismiss) },
    )
    val active = editing
    if (active != null) {
        RainfallDatePicker(if (active == 0) first else last, LocalDate.now(), onDismiss = { editing = null }) {
            if (active == 0) start = it.toString() else end = it.toString()
            editing = null
        }
    }
}

@Composable
private fun RainfallTabs(
    tab: RainfallTab,
    onSelect: (RainfallTab) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = AgroSpacing.xs)) {
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            RainfallTab.entries.forEach { candidate ->
                val selected = candidate == tab
                Column(
                    Modifier
                        .weight(1f)
                        .heightIn(min = AgroSpacing.minTouchTarget)
                        .selectable(selected, role = Role.Tab) { onSelect(candidate) }
                        .padding(top = AgroSpacing.xs),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    val label =
                        when (candidate) {
                            RainfallTab.SUMMARY -> R.string.rain_summary
                            RainfallTab.HISTORY -> R.string.rain_history
                        }
                    Text(
                        stringResource(label),
                        style = MaterialTheme.typography.titleSmall,
                        color =
                            if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        textAlign = TextAlign.Center,
                    )
                    Box(
                        Modifier
                            .padding(top = AgroSpacing.xs)
                            .width(48.dp)
                            .height(2.dp)
                            .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent),
                    )
                }
            }
        }
        AgroDivider()
    }
}

private fun LazyListScope.rainfallStatistics(
    state: RainfallQueryState.Ready,
    names: Map<FieldId, String>,
) {
    item("statistics-title") {
        if (state.readings.isEmpty()) Text(stringResource(R.string.rain_no_history))
        Text(stringResource(R.string.rain_total_by_field), style = MaterialTheme.typography.titleLarge)
    }
    items(state.fieldSummaries, key = { "total:${it.fieldId.value}" }) { summary ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(AgroSpacing.sm)) {
            val value =
                summary.totalTenths?.let { stringResource(R.string.rain_mm, it.rainfallMillimeters()) }
                    ?: stringResource(R.string.rain_no_readings)
            Text(names[summary.fieldId].orEmpty(), Modifier.weight(2f))
            Text(value, Modifier.weight(1f), textAlign = TextAlign.End)
        }
    }
    state.fieldSummaries.singleOrNull()?.let { summary ->
        item("statistics-details") {
            Column(verticalArrangement = Arrangement.spacedBy(AgroSpacing.sm)) {
                summary.lastRecordedOn?.let { Text(stringResource(R.string.rain_latest_record, it.rainfallLabel())) }
                if (summary.totalTenths != null) {
                    Text(pluralStringResource(R.plurals.rain_wet_days, summary.rainyDays, summary.rainyDays))
                }
                summary.wettestDay?.let {
                    val amount = stringResource(R.string.rain_mm, it.tenths.rainfallMillimeters())
                    Text(stringResource(R.string.rain_wettest_day, it.start.rainfallLabel(), amount))
                }
            }
        }
    }
    item("statistics-divider") { AgroDivider() }
}

@Composable
private fun RainfallChartUnavailable(ready: RainfallQueryState.Ready?) {
    when {
        ready == null -> Text(stringResource(R.string.loading))
        ready.fieldSummaries.none { it.totalTenths != null } -> Text(stringResource(R.string.rain_chart_no_records))
        else -> Text(stringResource(R.string.rain_chart_limit, MAX_TEMPORAL_SERIES))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RainfallChartControls(
    granularity: RainfallGranularity,
    onGranularity: (RainfallGranularity) -> Unit,
    accumulated: Boolean,
    onAccumulated: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(AgroSpacing.sm)) {
        Text(stringResource(R.string.rain_granularity))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
            RainfallGranularity.entries.forEach {
                RainfallChip(stringResource(it.label), granularity == it) { onGranularity(it) }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
            RainfallChip(stringResource(R.string.rain_by_period), !accumulated) { onAccumulated(false) }
            RainfallChip(stringResource(R.string.rain_cumulative), accumulated) { onAccumulated(true) }
        }
    }
}

private data class RainfallHistoryGroup(
    val day: LocalDate,
    val fieldId: FieldId,
    val records: List<RainfallReading>,
    val total: BigInteger,
)

private fun List<RainfallReading>.historyGroups(): List<RainfallHistoryGroup> =
    groupBy { it.on to it.fieldId }.map { (key, readings) ->
        RainfallHistoryGroup(key.first, key.second, readings, readings.sumOf { it.amount.tenths.toBigInteger() })
    }

@OptIn(ExperimentalLayoutApi::class)
private fun LazyListScope.rainfallHistory(
    groups: List<RainfallHistoryGroup>?,
    names: Map<FieldId, String>,
    onEdit: (RainfallId) -> Unit,
    onDelete: (RainfallId) -> Unit,
) {
    if (groups == null) item("history-loading") { Text(stringResource(R.string.loading)) }
    if (groups?.isEmpty() == true) item("history-empty") { Text(stringResource(R.string.rain_no_history)) }
    groups.orEmpty().forEach { group ->
        item(key = "group:${group.day}:${group.fieldId.value}") {
            val field = names[group.fieldId].orEmpty()
            Text(
                stringResource(R.string.rain_named_value, group.day.rainfallLabel(), field),
                style = MaterialTheme.typography.titleMedium,
            )
            if (group.records.size > 1) {
                val total = stringResource(R.string.rain_mm, group.total.rainfallMillimeters())
                Text(stringResource(R.string.rain_daily_total, total))
            }
        }
        items(group.records, key = { "reading:${it.id.value}" }) { record ->
            Column(verticalArrangement = Arrangement.spacedBy(AgroSpacing.xxs)) {
                val total =
                    record.amount.tenths
                        .toBigInteger()
                        .rainfallMillimeters()
                val amount = stringResource(R.string.rain_mm, total)
                Text(amount, style = MaterialTheme.typography.titleMedium)
                record.notes?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
                    AgroTextButton(stringResource(R.string.action_edit), { onEdit(record.id) })
                    AgroTextButton(stringResource(R.string.rain_delete), { onDelete(record.id) })
                }
                AgroDivider()
            }
        }
    }
}

@Composable
private fun RainfallChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        modifier = Modifier.heightIn(min = AgroSpacing.minTouchTarget),
    )
}

private val RainfallPeriod.label: Int
    get() =
        when (this) {
            RainfallPeriod.LAST_7_DAYS -> R.string.rain_period_7
            RainfallPeriod.LAST_30_DAYS -> R.string.rain_period_30
            RainfallPeriod.THIS_MONTH -> R.string.rain_period_month
            RainfallPeriod.LAST_12_MONTHS -> R.string.rain_period_12_months
            RainfallPeriod.THIS_YEAR -> R.string.rain_period_year
        }

private val RainfallGranularity.label: Int
    get() =
        when (this) {
            RainfallGranularity.DAY -> R.string.rain_daily
            RainfallGranularity.WEEK -> R.string.rain_weekly
            RainfallGranularity.MONTH -> R.string.rain_monthly
            RainfallGranularity.YEAR -> R.string.rain_yearly
        }
