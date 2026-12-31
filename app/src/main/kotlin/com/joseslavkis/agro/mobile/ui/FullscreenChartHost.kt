@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase.

package com.joseslavkis.agro.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing

/**
 * Expansion state for a chart section. Lives above the compact/expanded branches so chart selection
 * and filters survive switching modes; it starts collapsed and never opens on navigation.
 */
@Stable
internal class FullscreenChartState(
    initialExpanded: Boolean = false,
) {
    var expanded by mutableStateOf(initialExpanded)
        private set

    fun expand() {
        expanded = true
    }

    fun collapse() {
        expanded = false
    }
}

internal object FullscreenChartStateSaver : Saver<FullscreenChartState, Boolean> {
    override fun restore(value: Boolean): FullscreenChartState = FullscreenChartState(value)

    override fun SaverScope.save(value: FullscreenChartState): Boolean = value.expanded
}

@Composable
internal fun rememberFullscreenChartState(): FullscreenChartState =
    rememberSaveable(saver = FullscreenChartStateSaver) { FullscreenChartState() }

/**
 * Hosts a chart section with a compact expand action and an opaque full-screen chart mode that
 * keeps its own controls and chart slot, so every chart type can reuse it without sharing models.
 */
@Composable
internal fun FullscreenChartHost(
    state: FullscreenChartState,
    title: String,
    modifier: Modifier = Modifier,
    expandedContent: @Composable () -> Unit,
    compactContent: @Composable (expandAction: @Composable () -> Unit) -> Unit,
) {
    BackHandler(enabled = state.expanded) { state.collapse() }
    if (state.expanded) {
        ExpandedChart(state, title, modifier, expandedContent)
    } else {
        Box(modifier.fillMaxSize()) {
            compactContent {
                ChartFullscreenButton(
                    icon = AgroIcons.MapExpand,
                    label = stringResource(R.string.chart_expand),
                    onClick = state::expand,
                )
            }
        }
    }
}

@Composable
private fun ExpandedChart(
    state: FullscreenChartState,
    title: String,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.md),
            verticalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
            ) {
                Text(
                    title,
                    Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                ChartFullscreenButton(
                    icon = AgroIcons.MapCollapse,
                    label = stringResource(R.string.chart_collapse),
                    onClick = state::collapse,
                )
            }
            content()
        }
    }
}

@Composable
private fun ChartFullscreenButton(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(AgroSpacing.minTouchTarget),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = label,
            modifier = Modifier.size(24.dp),
        )
    }
}
