@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase.

package com.joseslavkis.agro.mobile.livestock.chart

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroCard
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockGranularity
import com.joseslavkis.agro.mobile.ui.FullscreenChartHost
import com.joseslavkis.agro.mobile.ui.rememberFullscreenChartState

@Composable
fun LivestockChartScreen(
    viewModel: LivestockChartViewModel,
    modifier: Modifier = Modifier,
    scopeLabel: String = "",
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val fullscreen = rememberFullscreenChartState()
    val title = stringResource(R.string.livestock_chart_title) + if (scopeLabel.isEmpty()) "" else " · $scopeLabel"
    FullscreenChartHost(
        state = fullscreen,
        title = title,
        modifier = modifier,
        expandedContent = { LivestockChartContent(state, viewModel, expanded = true) },
    ) { expandAction ->
        Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.md),
        ) {
            AgroCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                    )
                    expandAction()
                }
                LivestockChartContent(state, viewModel, expanded = false)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LivestockChartContent(
    state: LivestockChartUiState,
    viewModel: LivestockChartViewModel,
    expanded: Boolean,
) {
    Column(
        Modifier.fillMaxWidth().padding(top = AgroSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
            LivestockChip(stringResource(R.string.livestock_chart_all_cattle), state.category == null) {
                viewModel.selectCategory(null)
            }
            CattleCategory.entries.forEach { category ->
                LivestockChip(stringResource(category.labelRes), state.category == category) {
                    viewModel.selectCategory(category)
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
            LivestockChartPreset.entries.forEach { preset ->
                val selected = state.range == preset.rangeEnding(state.range.endInclusive)
                LivestockChip(stringResource(preset.labelRes), selected) { viewModel.selectPreset(preset) }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
            LivestockGranularity.entries.forEach { granularity ->
                LivestockChip(stringResource(granularity.labelRes), state.granularity == granularity) {
                    viewModel.selectGranularity(granularity)
                }
            }
        }
        val chart = state.chart
        if (state.isLoading) {
            Text(stringResource(R.string.loading), style = MaterialTheme.typography.bodyMedium)
        } else if (chart != null && state.hasKnownStock) {
            LivestockChart(chart, expanded = expanded)
        } else {
            Text(
                stringResource(R.string.livestock_chart_unknown),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LivestockChip(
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

internal val LivestockGranularity.labelRes: Int
    get() =
        when (this) {
            LivestockGranularity.WEEK -> R.string.livestock_chart_weekly
            LivestockGranularity.MONTH -> R.string.livestock_chart_monthly
            LivestockGranularity.YEAR -> R.string.livestock_chart_yearly
        }
private val CattleCategory.labelRes: Int
    get() =
        when (this) {
            CattleCategory.COW -> R.string.livestock_chart_cow
            CattleCategory.HEIFER -> R.string.livestock_chart_heifer
            CattleCategory.STEER -> R.string.livestock_chart_steer
            CattleCategory.YOUNG_STEER -> R.string.livestock_chart_young_steer
            CattleCategory.MALE_CALF -> R.string.livestock_chart_male_calf
            CattleCategory.FEMALE_CALF -> R.string.livestock_chart_female_calf
            CattleCategory.BULL -> R.string.livestock_chart_bull
        }
private val LivestockChartPreset.labelRes: Int
    get() =
        when (this) {
            LivestockChartPreset.SIX_WEEKS -> R.string.livestock_chart_range_six_weeks
            LivestockChartPreset.ONE_YEAR -> R.string.livestock_chart_range_one_year
            LivestockChartPreset.FIVE_YEARS -> R.string.livestock_chart_range_five_years
        }
