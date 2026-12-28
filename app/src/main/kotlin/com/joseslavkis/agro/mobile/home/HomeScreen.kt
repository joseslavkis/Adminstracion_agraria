@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.home

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.FLOW_STOP_TIMEOUT_MS
import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroEmptyState
import com.joseslavkis.agro.mobile.core.designsystem.AgroPrimaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreen
import com.joseslavkis.agro.mobile.core.designsystem.AgroSecondaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroWordmark
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.displayText
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class HomeSummary(
    val fieldCount: Int,
    val totalArea: Hectares,
)

class HomeViewModel(
    fieldRepository: FieldRepository,
) : ViewModel() {
    val uiState: StateFlow<LoadState<HomeSummary>> =
        fieldRepository
            .fields()
            .map { fields ->
                // Count and area must describe the same SQLite snapshot.
                if (fields.isEmpty()) {
                    LoadState.Empty
                } else {
                    try {
                        val total = fields.asSequence().map { it.area }.reduce(Hectares::plus)
                        LoadState.Content(HomeSummary(fields.size, total))
                    } catch (_: ArithmeticException) {
                        LoadState.Error
                    }
                }
            }.catch { emit(LoadState.Error) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(FLOW_STOP_TIMEOUT_MS), LoadState.Loading)
}

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onAddField: () -> Unit,
    onOpenFields: () -> Unit,
    onOpenUpdates: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    AgroScreen(modifier) {
        AgroWordmark(stringResource(R.string.app_name))
        Text(
            stringResource(R.string.home_title),
            Modifier.semantics { heading() },
            color = colors.onBackground,
            style = type.headlineMedium,
        )
        HorizontalDivider()
        when (val current = state) {
            LoadState.Loading -> {
                Text(stringResource(R.string.loading), color = colors.onSurfaceVariant, style = type.bodyLarge)
            }

            LoadState.Empty -> {
                AgroEmptyState(stringResource(R.string.home_empty_title), stringResource(R.string.home_empty_body))
                AgroPrimaryButton(stringResource(R.string.action_add_field), onAddField)
            }

            is LoadState.Content -> {
                Text(
                    stringResource(R.string.home_establishments, current.value.fieldCount),
                    color = colors.onBackground,
                    style = type.titleLarge,
                )
                Text(
                    stringResource(R.string.home_total_area, current.value.totalArea.displayText()),
                    color = colors.onSurfaceVariant,
                    style = type.bodyLarge,
                )
                AgroPrimaryButton(stringResource(R.string.action_add_field), onAddField)
            }

            LoadState.Error -> {
                Text(stringResource(R.string.fields_load_error), color = colors.error, style = type.bodyLarge)
            }
        }
        if (state is LoadState.Content || state == LoadState.Error) {
            AgroSecondaryButton(stringResource(R.string.action_open_fields), onOpenFields)
        }
        AgroSecondaryButton(stringResource(R.string.updates_title), onOpenUpdates)
        Spacer(Modifier.height(AgroSpacing.xl))
    }
}
