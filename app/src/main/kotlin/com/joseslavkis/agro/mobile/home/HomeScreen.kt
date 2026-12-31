@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.FLOW_STOP_TIMEOUT_MS
import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroCard
import com.joseslavkis.agro.mobile.core.designsystem.AgroDelayedLoading
import com.joseslavkis.agro.mobile.core.designsystem.AgroDivider
import com.joseslavkis.agro.mobile.core.designsystem.AgroEmptyState
import com.joseslavkis.agro.mobile.core.designsystem.AgroErrorState
import com.joseslavkis.agro.mobile.core.designsystem.AgroHomeSkeleton
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroPrimaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreen
import com.joseslavkis.agro.mobile.core.designsystem.AgroSecondaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroWordmark
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorRepository
import com.joseslavkis.agro.mobile.displayText
import com.joseslavkis.agro.mobile.ui.SavedFieldSnackbarEffect
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class HomeSummary(
    val fieldCount: Int,
    val totalArea: Hectares,
    val containsUndelimitedFields: Boolean = false,
    val containsFieldsReadyForSectors: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(
    fieldRepository: FieldRepository,
    sectorRepository: SectorRepository? = null,
) : ViewModel() {
    private val entries: Flow<List<Pair<Field, Boolean>>> =
        if (sectorRepository == null) {
            fieldRepository.fields().map { fields -> fields.map { it to false } }
        } else {
            fieldRepository.fields().flatMapLatest { fields ->
                if (fields.isEmpty()) {
                    flowOf(emptyList())
                } else {
                    combine(
                        fields.map { field ->
                            sectorRepository.sectors(field.id).map { sectors -> field to sectors.isEmpty() }
                        },
                    ) { statuses ->
                        statuses.toList()
                    }
                }
            }
        }

    val uiState: StateFlow<LoadState<HomeSummary>> =
        entries
            .map { fields ->
                // Count and area must describe the same SQLite snapshot.
                if (fields.isEmpty()) {
                    LoadState.Empty
                } else {
                    try {
                        val total = fields.asSequence().map { it.first.area }.reduce(Hectares::plus)
                        LoadState.Content(
                            HomeSummary(
                                fieldCount = fields.size,
                                totalArea = total,
                                containsUndelimitedFields = fields.any { it.first.boundary == null },
                                containsFieldsReadyForSectors =
                                    fields.any { (field, sectorsEmpty) ->
                                        field.boundary != null && sectorsEmpty
                                    },
                            ),
                        )
                    } catch (_: ArithmeticException) {
                        LoadState.Error
                    }
                }
            }.catch { emit(LoadState.Error) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(FLOW_STOP_TIMEOUT_MS), LoadState.Loading)
}

@Suppress("LongParameterList") // // Explicit screen callbacks plus optional saved-field feedback.
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onAddField: () -> Unit,
    onOpenFields: () -> Unit,
    modifier: Modifier = Modifier,
    savedFieldName: String? = null,
    onSavedFieldShown: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHost = remember { SnackbarHostState() }
    SavedFieldSnackbarEffect(snackbarHost, savedFieldName, onSavedFieldShown)
    AgroScreen(modifier, snackbarHostState = snackbarHost) {
        AgroWordmark(stringResource(R.string.app_name))
        AgroDivider()
        when (val current = state) {
            LoadState.Loading -> {
                AgroDelayedLoading(stringResource(R.string.loading)) { AgroHomeSkeleton() }
            }

            LoadState.Empty -> {
                AgroEmptyState(
                    title = stringResource(R.string.home_empty_title),
                    body = stringResource(R.string.home_empty_body),
                    icon = AgroIcons.Sprout,
                )
                AgroPrimaryButton(
                    stringResource(R.string.action_add_field),
                    onAddField,
                    icon = AgroIcons.Add,
                )
            }

            is LoadState.Content -> {
                HomeSummaryCard(current.value)
                AgroPrimaryButton(
                    stringResource(R.string.action_add_field),
                    onAddField,
                    icon = AgroIcons.Add,
                )
            }

            LoadState.Error -> {
                AgroErrorState(
                    stringResource(R.string.fields_load_error),
                    stringResource(R.string.load_error_body),
                )
            }
        }
        if (state is LoadState.Content || state == LoadState.Error) {
            AgroSecondaryButton(
                stringResource(R.string.action_open_fields),
                onOpenFields,
                icon = AgroIcons.LandPlot,
            )
        }
    }
}

@Composable
private fun HomeSummaryCard(summary: HomeSummary) {
    AgroCard(contentPadding = PaddingValues(horizontal = AgroSpacing.md, vertical = AgroSpacing.sm)) {
        LedgerRow(stringResource(R.string.home_establishments_label), summary.fieldCount.toString())
        AgroDivider(Modifier.padding(vertical = 10.dp))
        LedgerRow(
            stringResource(R.string.home_total_area_label),
            stringResource(R.string.field_area_value, summary.totalArea.displayText()),
        )
    }
}

@Composable
private fun LedgerRow(
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(
            text = value,
            color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.titleLarge,
        )
    }
}
