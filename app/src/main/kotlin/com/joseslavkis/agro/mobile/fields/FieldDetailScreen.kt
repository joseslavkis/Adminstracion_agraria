@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.fields

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroPrimaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreen
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.displayText
import com.joseslavkis.agro.mobile.ui.ScreenHeader

@Composable
fun FieldDetailScreen(
    viewModel: FieldDetailViewModel,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    AgroScreen(modifier) {
        ScreenHeader(stringResource(R.string.field_detail_title), onBack)
        when (val current = state) {
            LoadState.Loading -> {
                Text(stringResource(R.string.loading), color = colors.onSurfaceVariant, style = type.bodyLarge)
            }

            LoadState.Empty -> {
                Text(stringResource(R.string.field_not_found_error), color = colors.error, style = type.bodyLarge)
            }

            LoadState.Error -> {
                Text(stringResource(R.string.fields_load_error), color = colors.error, style = type.bodyLarge)
            }

            is LoadState.Content -> {
                val item = current.value
                DetailRow(stringResource(R.string.field_name_label), item.name)
                DetailRow(
                    stringResource(R.string.field_detail_area_label),
                    stringResource(R.string.field_area_value, item.area.displayText()),
                )
                DetailRow(
                    stringResource(R.string.field_detail_classification_label),
                    classificationLabel(item.classification),
                )
                AgroPrimaryButton(stringResource(R.string.action_edit), onEdit)
            }
        }
    }
}

@Composable
private fun DetailRow(
    label: String,
    value: String,
) {
    Column(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(AgroSpacing.xxs),
    ) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Text(value, color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleLarge)
    }
}
