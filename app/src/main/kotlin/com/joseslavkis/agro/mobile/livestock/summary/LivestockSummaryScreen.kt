@file:Suppress("ktlint:standard:function-naming", "TooManyFunctions")

package com.joseslavkis.agro.mobile.livestock.summary

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroCard
import com.joseslavkis.agro.mobile.core.designsystem.AgroEmptyState
import com.joseslavkis.agro.mobile.core.designsystem.AgroInlineLoading
import com.joseslavkis.agro.mobile.core.designsystem.AgroPrimaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreen
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreenHeader
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroTonalButton
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockScopeSummary
import com.joseslavkis.agro.mobile.fields.formatSectorArea
import com.joseslavkis.agro.mobile.livestock.operation.LivestockOperationMode

private val EMPTY_TITLE = R.string.livestock_summary_empty_title
private val EMPTY_BODY = R.string.livestock_summary_empty_body
private val NO_LIVESTOCK = R.string.livestock_summary_no_livestock
private val NO_SECTOR = R.string.sector_split_no_sector_title
private val NO_SECTOR_BODY = R.string.sector_edit_stale_body
private val MISSING_FIELD_TITLE = R.string.field_not_found_error
private val MISSING_FIELD_BODY = R.string.field_not_found_body

@Suppress("LongParameterList")
@Composable
fun LivestockSummaryScreen(
    viewModel: LivestockSummaryViewModel,
    onRegisterMovement: (LivestockOperationMode?) -> Unit,
    onOpenHistory: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenChart: (() -> Unit)? = null,
    onAddSector: ((FieldId) -> Unit)? = null,
    onOpenSector: ((SectorId) -> Unit)? = null,
    onOpenField: ((FieldId) -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    onOpenFields: (() -> Unit)? = null,
    showHeader: Boolean = true,
    archivedEntry: @Composable () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LivestockSummaryContent(
        state,
        onRegisterMovement,
        onOpenHistory,
        modifier,
        onOpenChart,
        onAddSector,
        onOpenSector,
        onOpenField,
        onBack,
        onOpenFields,
        showHeader,
        archivedEntry,
    )
}

@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod")
@Composable
internal fun LivestockSummaryContent(
    state: LivestockSummaryUiState,
    onRegister: (LivestockOperationMode?) -> Unit,
    onHistory: () -> Unit,
    modifier: Modifier = Modifier,
    onChart: (() -> Unit)? = null,
    addSector: ((FieldId) -> Unit)? = null,
    openSector: ((SectorId) -> Unit)? = null,
    openField: ((FieldId) -> Unit)? = null,
    back: (() -> Unit)? = null,
    openFields: (() -> Unit)? = null,
    showHeader: Boolean = true,
    archivedEntry: @Composable () -> Unit = {},
) {
    AgroScreen(modifier) {
        val unnamed = stringResource(R.string.sector_unnamed)
        val title =
            when (state.scope) {
                is LivestockSummaryScope.Sector -> state.sector?.name?.value ?: unnamed
                is LivestockSummaryScope.Field -> state.field?.name?.value
                LivestockSummaryScope.Global -> null
            }
        if (showHeader) {
            AgroScreenHeader(
                title ?: stringResource(R.string.field_activity_livestock),
                back,
                stringResource(R.string.action_back),
            )
        }
        if (state.isLoading) {
            AgroInlineLoading(stringResource(R.string.loading))
            return@AgroScreen
        }
        val scope = state.scope
        if (scope == LivestockSummaryScope.Global) Text(stringResource(R.string.livestock_summary_global_note))
        if (scope is LivestockSummaryScope.Sector) {
            if (!state.sectorFound || state.sector == null) {
                EmptyMessage(NO_SECTOR, NO_SECTOR_BODY)
            } else if (!state.fieldSupportsLivestock) {
                EmptyMessage(EMPTY_TITLE, NO_LIVESTOCK)
            } else if (state.livestockSectors.isEmpty()) {
                EmptyMessage(EMPTY_TITLE, EMPTY_BODY)
            } else if (!state.sectorHasKnownStock) {
                val area = stringResource(R.string.field_area_value, formatSectorArea(state.summary.areaSquareMeters))
                AgroCard {
                    Strong("${stringResource(R.string.livestock_summary_area_label)}: $area")
                    Text(stringResource(R.string.livestock_summary_initial_load_hint))
                }
                Actions(true, onRegister, onHistory, onChart)
            } else {
                ConsolidatedBlocks(state, onRegister, onHistory, onChart)
            }
            return@AgroScreen
        }
        if (scope is LivestockSummaryScope.Field) {
            if (state.field == null) {
                EmptyMessage(MISSING_FIELD_TITLE, MISSING_FIELD_BODY)
            } else if (!state.fieldSupportsLivestock) {
                EmptyMessage(EMPTY_TITLE, NO_LIVESTOCK)
            } else if (state.canStartWholeField) {
                WholeFieldSummaryEntry(onRegister, onHistory, onChart)
            } else if (state.livestockSectors.isEmpty()) {
                val add = addSector
                AgroEmptyState(
                    stringResource(EMPTY_TITLE),
                    stringResource(EMPTY_BODY),
                    action = {
                        if (add != null) {
                            AgroPrimaryButton(stringResource(R.string.field_sector_add), { add(scope.fieldId) })
                        }
                    },
                )
                HistoryAndChart(onHistory, onChart)
            } else {
                ConsolidatedBlocks(state, onRegister, onHistory, onChart)
                BreakdownRows(state, openSector, null)
            }
            archivedEntry()
            return@AgroScreen
        }
        if (state.livestockSectors.isEmpty() && state.canStartWholeField) {
            WholeFieldSummaryEntry(onRegister, onHistory, onChart)
        } else if (state.livestockSectors.isEmpty()) {
            AgroEmptyState(
                stringResource(EMPTY_TITLE),
                stringResource(EMPTY_BODY),
                action = {
                    if (openFields != null) {
                        AgroPrimaryButton(stringResource(R.string.fields_title), openFields)
                    }
                },
            )
            HistoryAndChart(onHistory, onChart)
        } else {
            ConsolidatedBlocks(state, onRegister, onHistory, onChart)
            BreakdownRows(state, null, openField)
        }
    }
}

@Composable
private fun WholeFieldSummaryEntry(
    onRegister: (LivestockOperationMode?) -> Unit,
    onHistory: () -> Unit,
    onChart: (() -> Unit)?,
) {
    Text(stringResource(R.string.livestock_whole_field_summary_hint))
    Actions(true, onRegister, onHistory, onChart)
}

@Composable
private fun EmptyMessage(
    title: Int,
    body: Int,
) {
    AgroEmptyState(stringResource(title), stringResource(body))
}

@Composable
private fun ConsolidatedBlocks(
    state: LivestockSummaryUiState,
    onRegister: (LivestockOperationMode?) -> Unit,
    onHistory: () -> Unit,
    onChart: (() -> Unit)?,
) {
    val noRecords = stringResource(R.string.livestock_summary_no_records)
    AgroCard {
        Text(stringResource(R.string.livestock_summary_total_label))
        val head = if (state.hasRecordedStock) state.summary.head.toString() else noRecords
        Text(head, color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.headlineLarge)
        val area = stringResource(R.string.field_area_value, formatSectorArea(state.summary.areaSquareMeters))
        Text("${stringResource(R.string.livestock_summary_area_label)}: $area")
        for ((category, categoryHead) in categoriesForDisplay(state)) {
            Strong("${cattleCategoryLabel(category)}: $categoryHead")
        }
    }
    var showHelp by remember { mutableStateOf(false) }
    AgroCard {
        Text(stringResource(R.string.livestock_summary_density_label))
        Strong(densityText(state.summary, state.hasRecordedStock))
        AgroTextButton(stringResource(R.string.livestock_summary_density_how), { showHelp = !showHelp })
        if (showHelp) Text(stringResource(R.string.livestock_summary_how_body))
    }
    if (state.summary.isPartial || state.summary.hasUnrecordedSectors) {
        Text(
            stringResource(R.string.livestock_summary_partial_notice),
            color = MaterialTheme.colorScheme.error,
        )
    }
    Actions(false, onRegister, onHistory, onChart)
}

@Composable
private fun Actions(
    initialLoad: Boolean,
    onRegister: (LivestockOperationMode?) -> Unit,
    onHistory: () -> Unit,
    onChart: (() -> Unit)?,
) {
    var menuOpen by remember { mutableStateOf(false) }
    if (initialLoad) {
        val initial = LivestockOperationMode.INITIAL_LOAD
        AgroPrimaryButton(stringResource(R.string.livestock_summary_initial_load), { onRegister(initial) })
    } else {
        AgroPrimaryButton(stringResource(R.string.livestock_summary_register_movement), { menuOpen = !menuOpen })
        if (menuOpen) {
            val options =
                listOf(
                    R.string.livestock_summary_mode_addition to LivestockOperationMode.ADDITION,
                    R.string.livestock_summary_mode_transfer to LivestockOperationMode.TRANSFER,
                    R.string.livestock_summary_mode_reclassification to LivestockOperationMode.RECLASSIFICATION,
                    R.string.livestock_summary_mode_mortality to LivestockOperationMode.MORTALITY,
                    R.string.livestock_summary_mode_recount to LivestockOperationMode.RECOUNT_CORRECTION,
                )
            Column(verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
                for ((label, mode) in options) {
                    AgroTonalButton(stringResource(label), { onRegister(mode) }, Modifier.fillMaxWidth())
                }
            }
        }
    }
    HistoryAndChart(onHistory, onChart)
}

@Composable
private fun HistoryAndChart(
    onHistory: () -> Unit,
    onChart: (() -> Unit)?,
) {
    AgroTextButton(stringResource(R.string.livestock_summary_view_history), onHistory)
    if (onChart != null) AgroTextButton(stringResource(R.string.livestock_summary_view_chart), onChart)
}

@Composable
private fun BreakdownRows(
    state: LivestockSummaryUiState,
    onOpenSector: ((SectorId) -> Unit)?,
    onOpenField: ((FieldId) -> Unit)?,
) {
    if (state.sectorRows.isEmpty() && state.fieldRows.isEmpty()) return
    val titleRes = if (state.sectorRows.isNotEmpty()) R.string.sector_list_title else R.string.livestock_summary_fields
    Strong(stringResource(titleRes), Modifier.semantics { heading() })
    val noRecords = stringResource(R.string.livestock_summary_no_records)
    val unnamed = stringResource(R.string.sector_unnamed)
    for (row in state.sectorRows) {
        val onClick = onOpenSector?.let { open -> { open(row.sector.id) } }
        AgroCard(modifier = Modifier.semantics(mergeDescendants = true) {}, onClick = onClick) {
            Strong(row.sector.name?.value ?: unnamed)
            Text(
                row.stock
                    ?.takeIf { it.hasHistory }
                    ?.totalHead
                    ?.toString() ?: noRecords,
            )
        }
    }
    for (row in state.fieldRows) {
        val onClick = onOpenField?.let { open -> { open(row.field.id) } }
        val density = densityText(row.summary, row.summary.byCategory.isNotEmpty())
        AgroCard(modifier = Modifier.semantics(mergeDescendants = true) {}, onClick = onClick) {
            Strong(row.field.name.value)
            Text(if (row.summary.byCategory.isEmpty()) noRecords else row.summary.head.toString())
            Text("${stringResource(R.string.livestock_summary_density_label)}: $density")
        }
    }
}

@Composable
private fun Strong(
    text: String,
    modifier: Modifier = Modifier,
) = Text(text, modifier, color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleMedium)

@Composable
private fun densityText(
    summary: LivestockScopeSummary,
    hasRecorded: Boolean,
): String {
    if (!hasRecorded) return stringResource(R.string.livestock_summary_no_records)
    return formatDensityNumber(summary.density) ?: stringResource(R.string.livestock_summary_density_unavailable)
}

@Suppress("ReturnCount")
private fun categoriesForDisplay(state: LivestockSummaryUiState): List<Pair<CattleCategory, Long>> {
    if (state.scope is LivestockSummaryScope.Sector) {
        val stock = state.sectorStock?.takeIf { it.hasHistory } ?: return emptyList()
        return CattleCategory.entries.filter { it in stock.knownCategories }.map { it to (stock.totals[it] ?: 0L) }
    }
    return CattleCategory.entries.mapNotNull { category -> state.summary.byCategory[category]?.let { category to it } }
}

private fun cattleCategoryLabel(category: CattleCategory): String = category.id.replaceFirstChar { it.uppercase() }
