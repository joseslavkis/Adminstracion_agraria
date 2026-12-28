@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.fields

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroPrimaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreen
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.ui.ScreenHeader

private data class FieldInput(
    val label: String,
    val error: String?,
    val keyboardOptions: KeyboardOptions,
)

@Composable
fun FieldForm(
    state: FieldFormUiState,
    viewModel: FieldFormViewModel,
    modifier: Modifier = Modifier,
) {
    val enabled = state.canEdit
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(AgroSpacing.md),
    ) {
        FormTextField(
            state.name,
            viewModel::onNameChange,
            FieldInput(
                stringResource(R.string.field_name_label),
                if (state.nameError) stringResource(R.string.field_name_error) else null,
                KeyboardOptions(imeAction = ImeAction.Next),
            ),
            enabled,
        )
        FormTextField(
            state.area,
            viewModel::onAreaChange,
            FieldInput(
                stringResource(R.string.field_area_label),
                if (state.areaError) stringResource(R.string.field_area_error) else null,
                KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            ),
            enabled,
        )
        ActivityFields(state, enabled, viewModel)
        if (state.saveStatus == FieldSaveStatus.FAILED) {
            FormErrorText(stringResource(R.string.field_save_error))
        }
        AgroPrimaryButton(
            text =
                if (state.saveStatus == FieldSaveStatus.SAVING) {
                    stringResource(R.string.field_saving)
                } else {
                    stringResource(R.string.action_save)
                },
            onClick = viewModel::save,
            enabled = enabled,
        )
    }
}

@Composable
private fun ActivityFields(
    state: FieldFormUiState,
    enabled: Boolean,
    viewModel: FieldFormViewModel,
) {
    Column(verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
        Text(
            stringResource(R.string.field_activities_label),
            Modifier.semantics { heading() },
            color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.titleMedium,
        )
        ActivityCheckbox(
            stringResource(R.string.field_activity_agriculture),
            state.agriculture,
            enabled,
            viewModel::onAgricultureChange,
        )
        ActivityCheckbox(
            stringResource(R.string.field_activity_livestock),
            state.livestock,
            enabled,
            viewModel::onLivestockChange,
        )
        if (state.activitiesError) {
            FormErrorText(stringResource(R.string.field_activities_error))
        }
    }
}

@Composable
private fun FormTextField(
    value: String,
    onValueChange: (String) -> Unit,
    input: FieldInput,
    enabled: Boolean,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth().semantics { input.error?.let { error(it) } },
        enabled = enabled,
        label = { Text(input.label) },
        isError = input.error != null,
        supportingText =
            input.error?.let { message ->
                { Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            },
        singleLine = true,
        keyboardOptions = input.keyboardOptions,
    )
}

@Composable
private fun FormErrorText(text: String) {
    Text(
        text,
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun ActivityCheckbox(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange)
                .minimumInteractiveComponentSize(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Spacer(Modifier.width(AgroSpacing.xs))
        Text(label, color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
fun FieldFormScreen(
    title: String,
    viewModel: FieldFormViewModel,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showDiscardDialog by rememberSaveable { mutableStateOf(false) }
    val requestExit = {
        val current = viewModel.uiState.value
        if (current.canLeave) {
            if (current.isDirty) showDiscardDialog = true else onExit()
        }
    }
    LaunchedEffect(state.saveStatus) {
        if (state.saveStatus == FieldSaveStatus.SAVED) onExit()
    }
    BackHandler(onBack = requestExit)
    if (showDiscardDialog && state.isDirty) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text(stringResource(R.string.discard_title)) },
            text = { Text(stringResource(R.string.discard_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDiscardDialog = false
                        if (viewModel.uiState.value.canLeave) onExit()
                    },
                ) { Text(stringResource(R.string.action_discard)) }
            },
            dismissButton = {
                TextButton({ showDiscardDialog = false }) { Text(stringResource(R.string.action_keep_editing)) }
            },
        )
    }
    AgroScreen(modifier) {
        ScreenHeader(title, requestExit, backEnabled = state.canLeave)
        FieldFormContent(state, viewModel)
    }
}

@Composable
private fun FieldFormContent(
    state: FieldFormUiState,
    viewModel: FieldFormViewModel,
) {
    when (state.loadStatus) {
        FieldFormLoadStatus.READY -> {
            FieldForm(state, viewModel)
        }

        FieldFormLoadStatus.LOADING -> {
            Text(
                stringResource(R.string.loading),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge,
            )
        }

        FieldFormLoadStatus.NOT_FOUND -> {
            FormErrorText(stringResource(R.string.field_not_found_error))
        }

        FieldFormLoadStatus.ERROR -> {
            FormErrorText(stringResource(R.string.fields_load_error))
        }
    }
}
