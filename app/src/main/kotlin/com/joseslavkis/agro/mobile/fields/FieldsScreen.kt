@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.fields

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.FLOW_STOP_TIMEOUT_MS
import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroDelayedLoading
import com.joseslavkis.agro.mobile.core.designsystem.AgroEmptyState
import com.joseslavkis.agro.mobile.core.designsystem.AgroErrorState
import com.joseslavkis.agro.mobile.core.designsystem.AgroFieldRow
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroListSkeleton
import com.joseslavkis.agro.mobile.core.designsystem.AgroPrimaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreenHeader
import com.joseslavkis.agro.mobile.core.designsystem.AgroSnackbarHost
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldClassification
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSectorDistribution
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorRepository
import com.joseslavkis.agro.mobile.core.domain.fields.sectorDistribution
import com.joseslavkis.agro.mobile.displayText
import com.joseslavkis.agro.mobile.ui.SavedFieldSnackbarEffect
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

data class FieldListItem(
    val id: FieldId,
    val name: String,
    val area: Hectares,
    val classification: FieldClassification,
    val boundary: FieldBoundary? = null,
    val sectors: List<FieldSector> = emptyList(),
    val distribution: FieldSectorDistribution? = null,
)

internal fun Field.toListItem(
    sectors: List<FieldSector> = emptyList(),
    distribution: FieldSectorDistribution? = null,
): FieldListItem {
    val boundary = boundary
    return FieldListItem(id, name.value, area, activities.classification, boundary, sectors, distribution)
}

class FieldsViewModel(
    fieldRepository: FieldRepository,
) : ViewModel() {
    val uiState: StateFlow<LoadState<List<FieldListItem>>> =
        fieldRepository
            .fields()
            .map { fields ->
                if (fields.isEmpty()) {
                    LoadState.Empty
                } else {
                    LoadState.Content(fields.map { it.toListItem() })
                }
            }.catch { emit(LoadState.Error) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(FLOW_STOP_TIMEOUT_MS), LoadState.Loading)
}

class FieldDetailViewModel(
    fieldRepository: FieldRepository,
    fieldId: FieldId,
    sectorRepository: SectorRepository,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val _selection = MutableStateFlow<SectorSelection>(SectorSelection.Field)
    val selection: StateFlow<SectorSelection> = _selection.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<LoadState<FieldListItem>> =
        combine(
            fieldRepository.field(fieldId),
            sectorRepository.sectors(fieldId),
        ) { field, sectors -> field?.let { it to sectors } }
            .mapLatest { pair ->
                if (pair == null) {
                    LoadState.Empty
                } else {
                    val (field, sectors) = pair
                    val distribution =
                        field.boundary?.let {
                            withContext(computeDispatcher) { field.sectorDistribution(sectors) }
                        }
                    LoadState.Content(field.toListItem(sectors, distribution))
                }
            }.catch { emit(LoadState.Error) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(FLOW_STOP_TIMEOUT_MS), LoadState.Loading)

    fun onMapTap(point: GeoPoint) {
        val value = (uiState.value as? LoadState.Content)?.value ?: return
        val boundary = value.boundary ?: return
        _selection.value = resolveSectorTap(boundary, value.sectors, point)
    }

    fun select(selection: SectorSelection) {
        _selection.value = selection
    }
}

@Suppress("LongParameterList") // // Explicit screen callbacks plus optional saved-field feedback.
@Composable
fun FieldsScreen(
    viewModel: FieldsViewModel,
    onBack: () -> Unit,
    onAddField: () -> Unit,
    onOpenField: (FieldId) -> Unit,
    modifier: Modifier = Modifier,
    savedFieldName: String? = null,
    onSavedFieldShown: () -> Unit = {},
    showHeader: Boolean = true,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    val showCta = state != LoadState.Loading && state != LoadState.Error
    val snackbarHost = remember { SnackbarHostState() }
    SavedFieldSnackbarEffect(snackbarHost, savedFieldName, onSavedFieldShown)
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = scheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { AgroSnackbarHost(snackbarHost) },
        bottomBar = { if (showCta) FieldsBottomBar(onAddField) },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding).background(scheme.background),
            contentPadding = PaddingValues(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.md),
            verticalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
        ) {
            fieldsContent(state, onBack, onOpenField, showHeader)
        }
    }
}

@Composable
private fun FieldsBottomBar(onAddField: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.sm),
        ) {
            AgroPrimaryButton(stringResource(R.string.action_add_field), onAddField, icon = AgroIcons.Add)
        }
    }
}

private fun LazyListScope.fieldsContent(
    state: LoadState<List<FieldListItem>>,
    onBack: () -> Unit,
    onOpenField: (FieldId) -> Unit,
    showHeader: Boolean,
) {
    if (showHeader) {
        item {
            AgroScreenHeader(
                title = stringResource(R.string.fields_title),
                onBack = onBack,
                backLabel = stringResource(R.string.action_back),
            )
        }
    }
    when (state) {
        LoadState.Loading -> {
            item { AgroDelayedLoading(stringResource(R.string.loading)) { AgroListSkeleton() } }
        }

        LoadState.Empty -> {
            item {
                AgroEmptyState(
                    title = stringResource(R.string.home_empty_title),
                    body = stringResource(R.string.home_empty_body),
                    icon = AgroIcons.Sprout,
                )
            }
        }

        is LoadState.Content -> {
            items(state.value, key = { it.id.value }) { item ->
                AgroFieldRow(
                    title = item.name,
                    subtitle =
                        stringResource(
                            R.string.field_area_and_classification,
                            item.area.displayText(),
                            classificationLabel(item.classification),
                        ),
                    onClick = { onOpenField(item.id) },
                )
            }
        }

        LoadState.Error -> {
            item {
                AgroErrorState(
                    stringResource(R.string.fields_load_error),
                    stringResource(R.string.load_error_body),
                )
            }
        }
    }
    item { Spacer(Modifier.height(AgroSpacing.xs)) }
}

@Composable
internal fun classificationLabel(classification: FieldClassification): String =
    stringResource(
        when (classification) {
            FieldClassification.AGRICULTURAL -> R.string.field_classification_agricultural
            FieldClassification.LIVESTOCK -> R.string.field_classification_livestock
            FieldClassification.MIXED -> R.string.field_classification_mixed
        },
    )
