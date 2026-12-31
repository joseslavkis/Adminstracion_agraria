@file:Suppress("ktlint:standard:function-naming", "LongMethod", "CyclomaticComplexMethod")

package com.joseslavkis.agro.mobile.livestock.history

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joseslavkis.agro.mobile.core.designsystem.AgroCard
import com.joseslavkis.agro.mobile.core.designsystem.AgroEmptyState
import com.joseslavkis.agro.mobile.core.designsystem.AgroErrorState
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreenHeader
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroTonalButton
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleOperationId

@Composable
fun LivestockHistoryScreen(
    viewModel: LivestockHistoryViewModel,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    onCorrectOperation: ((CattleOperationId) -> Unit)? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    val showFilters = !state.loadFailed && (state.filters.activeCount > 0 || state.operations.isNotEmpty())
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = scheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).background(scheme.background),
            contentPadding = PaddingValues(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.md),
            verticalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
        ) {
            if (onBack != null) item("header") { AgroScreenHeader("Historial ganadero", onBack, "Volver") }
            if (showFilters) item("filters") { state.HistoryFilters(viewModel) }
            if (state.isLoading) {
                item("loading") { Text("Cargando…", style = MaterialTheme.typography.bodyLarge) }
            } else if (state.loadFailed) {
                item("error") {
                    AgroErrorState("No se pudo cargar el historial", "Probá de nuevo en unos instantes.")
                }
            } else if (state.operations.isEmpty()) {
                val filtered = state.filters.activeCount > 0
                item("empty") {
                    AgroEmptyState(
                        title = if (filtered) "No hay movimientos con estos filtros" else "Todavía no hay movimientos",
                        body =
                            if (filtered) {
                                "Probá con otro período, categoría o ubicación."
                            } else {
                                "Cuando registres ganado o movimientos, vas a verlos acá."
                            },
                        action =
                            if (filtered) {
                                { AgroTextButton("Limpiar filtros", viewModel::clearFilters) }
                            } else {
                                null
                            },
                    )
                }
            } else {
                items(state.operations, key = { it.id.value }) { card ->
                    AgroCard {
                        Column(verticalArrangement = Arrangement.spacedBy(AgroSpacing.xxs)) {
                            Text(card.title, style = MaterialTheme.typography.titleMedium)
                            Text(
                                card.date,
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                            card.location?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                            card.direction?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
                            card.summary?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
                            if (card.quantities.isNotEmpty()) {
                                Text(card.quantities.joinToString(" · "), style = MaterialTheme.typography.bodyLarge)
                            }
                            card.correctsOperationId?.let {
                                Text(
                                    "Corrige una operación anterior",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant,
                                )
                            }
                            if (card.canCorrect && onCorrectOperation != null) {
                                AgroTextButton("Corregir operación", { onCorrectOperation(card.id) })
                            }
                        }
                    }
                }
                if (state.canLoadMore) item("load-more") { AgroTonalButton("Cargar más", viewModel::loadMore) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LivestockHistoryUiState.HistoryFilters(viewModel: LivestockHistoryViewModel) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
        HistoryPeriod.entries.forEach { period ->
            HistoryChip(period.label, filters.period == period) { viewModel.selectPeriod(period) }
        }
        HistoryChip("Todas", filters.category == null) { viewModel.selectCategory(null) }
        CattleCategory.entries.forEach { category ->
            val label = category.id.replaceFirstChar { it.uppercase() }
            HistoryChip(label, filters.category == category) { viewModel.selectCategory(category) }
        }
        if (scope is LivestockHistoryScope.Global) {
            HistoryChip("Todos los campos", filters.fieldId == null) { viewModel.selectFieldFilter(null) }
            names.fieldNames.forEach { (id, name) ->
                HistoryChip(name, filters.fieldId == id) { viewModel.selectFieldFilter(id) }
            }
        }
        val scopeField = (scope as? LivestockHistoryScope.FieldScope)?.fieldId
        if (scopeField != null) {
            HistoryChip("Todos los sectores", filters.sectorId == null) { viewModel.selectSectorFilter(null) }
            names.sectorsByField[scopeField].orEmpty().forEach { id ->
                HistoryChip(names.sectorNames[id] ?: NO_SECTOR, filters.sectorId == id) {
                    viewModel.selectSectorFilter(id)
                }
            }
        }
        if (filters.activeCount > 0) {
            AgroTextButton("Limpiar filtros (${filters.activeCount})", viewModel::clearFilters)
        }
    }
}

@Composable
private fun HistoryChip(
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
