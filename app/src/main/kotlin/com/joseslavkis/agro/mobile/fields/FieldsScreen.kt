@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.fields

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.FLOW_STOP_TIMEOUT_MS
import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroEmptyState
import com.joseslavkis.agro.mobile.core.designsystem.AgroPrimaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldClassification
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.displayText
import com.joseslavkis.agro.mobile.ui.ScreenHeader
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class FieldListItem(
    val id: FieldId,
    val name: String,
    val area: Hectares,
    val classification: FieldClassification,
)

internal fun Field.toListItem(): FieldListItem = FieldListItem(id, name.value, area, activities.classification)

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
) : ViewModel() {
    val uiState: StateFlow<LoadState<FieldListItem>> =
        fieldRepository
            .field(fieldId)
            .map { field -> field?.let { LoadState.Content(it.toListItem()) } ?: LoadState.Empty }
            .catch { emit(LoadState.Error) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(FLOW_STOP_TIMEOUT_MS), LoadState.Loading)
}

@Composable
fun FieldsScreen(
    viewModel: FieldsViewModel,
    onBack: () -> Unit,
    onAddField: () -> Unit,
    onOpenField: (FieldId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    LazyColumn(
        modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.md),
        verticalArrangement = Arrangement.spacedBy(AgroSpacing.md),
    ) {
        item { ScreenHeader(stringResource(R.string.fields_title), onBack) }
        when (val current = state) {
            LoadState.Loading -> {
                item { Text(stringResource(R.string.loading), color = colors.onSurfaceVariant, style = type.bodyLarge) }
            }

            LoadState.Empty -> {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(AgroSpacing.md)) {
                        AgroEmptyState(
                            stringResource(R.string.home_empty_title),
                            stringResource(R.string.home_empty_body),
                        )
                        AgroPrimaryButton(stringResource(R.string.action_add_field), onAddField)
                    }
                }
            }

            is LoadState.Content -> {
                items(current.value, key = { it.id.value }) { item ->
                    FieldRow(item, onClick = { onOpenField(item.id) })
                }
                item { AgroPrimaryButton(stringResource(R.string.action_add_field), onAddField) }
            }

            LoadState.Error -> {
                item { Text(stringResource(R.string.fields_load_error), color = colors.error, style = type.bodyLarge) }
            }
        }
    }
}

@Composable
private fun FieldRow(
    item: FieldListItem,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = AgroSpacing.minTouchTarget)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics(mergeDescendants = true) {}
                .padding(vertical = AgroSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(AgroSpacing.xxs),
    ) {
        Text(item.name, color = colors.onBackground, style = type.titleLarge)
        Text(
            stringResource(
                R.string.field_area_and_classification,
                item.area.displayText(),
                classificationLabel(item.classification),
            ),
            color = colors.onSurfaceVariant,
            style = type.bodyLarge,
        )
    }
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
