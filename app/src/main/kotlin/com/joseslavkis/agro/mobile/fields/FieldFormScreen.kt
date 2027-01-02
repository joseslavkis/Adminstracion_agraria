@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.fields

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joseslavkis.agro.mobile.LocalGlobalNotice
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroDelayedLoading
import com.joseslavkis.agro.mobile.core.designsystem.AgroEmptyState
import com.joseslavkis.agro.mobile.core.designsystem.AgroErrorState
import com.joseslavkis.agro.mobile.core.designsystem.AgroFormSkeleton
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroPrimaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreen
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreenHeader
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroStatusPill
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import com.joseslavkis.agro.mobile.core.designsystem.AgroTone
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares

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
    onEditBoundary: () -> Unit = {},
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
        FieldBoundarySection(
            boundary = state.boundary,
            declaredArea = Hectares.parse(state.area),
            // Existing boundaries are form drafts too, so the remove action stays available until save.
            isNew = state.baseValues == null || state.boundary != null,
            enabled = enabled,
            onEditBoundary = onEditBoundary,
            onUseMeasuredArea = viewModel::useMeasuredArea,
            onRemoveDraft = viewModel::clearDraftBoundary,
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
            loading = state.saveStatus == FieldSaveStatus.SAVING,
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
        Text(
            stringResource(R.string.field_activities_helper),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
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
        val classification = FieldActivities.of(state.agriculture, state.livestock)?.classification
        if (classification != null) {
            AgroStatusPill(
                text = stringResource(R.string.field_classification_summary, classificationLabel(classification)),
                tone = AgroTone.Info,
                icon = AgroIcons.LandPlot,
            )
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
        shape = MaterialTheme.shapes.small,
        textStyle = MaterialTheme.typography.bodyLarge,
        keyboardOptions = input.keyboardOptions,
    )
}

@Composable
private fun FormErrorText(text: String) {
    Row(
        modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
    ) {
        Icon(
            painter = painterResource(AgroIcons.Alert),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.error,
        )
        Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ActivityCheckbox(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = AgroTheme.colors
    val shape = MaterialTheme.shapes.medium
    val borderColor =
        when {
            !enabled -> colors.disabledOutline
            checked -> colors.selectedIndicator
            else -> scheme.outline
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = AgroSpacing.primaryControlHeight)
                .clip(shape)
                .background(if (checked) colors.selectedContainer else Color.Transparent)
                .border(1.dp, borderColor, shape)
                .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange)
                .padding(horizontal = AgroSpacing.sm, vertical = AgroSpacing.xs)
                .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors =
                CheckboxDefaults.colors(
                    checkedColor = scheme.primary,
                    checkmarkColor = scheme.onPrimary,
                    uncheckedColor = scheme.outline,
                    disabledCheckedColor = colors.disabledOutline,
                    disabledUncheckedColor = colors.disabledOutline,
                ),
        )
        Text(
            label,
            color = if (enabled) scheme.onBackground else colors.onDisabled,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Suppress("LongParameterList") // Explicit screen callbacks plus optional boundary editor.
@Composable
fun FieldFormScreen(
    title: String,
    viewModel: FieldFormViewModel,
    onExit: () -> Unit,
    onSaved: (String) -> Unit = { onExit() },
    modifier: Modifier = Modifier,
    onEditBoundary: () -> Unit = {},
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
        if (state.saveStatus == FieldSaveStatus.SAVED) onSaved(state.name.trim())
    }
    BackHandler(onBack = requestExit)
    if (showDiscardDialog && state.isDirty) {
        DiscardChangesDialog(
            onConfirm = {
                if (viewModel.uiState.value.canLeave) {
                    showDiscardDialog = false
                    onExit()
                }
            },
            onDismiss = { showDiscardDialog = false },
        )
    }
    if (state.wholeFieldAdjustment != null) {
        WholeFieldAdjustmentDialog(
            onConfirm = viewModel::confirmWholeFieldAdjustment,
            onDismiss = viewModel::cancelWholeFieldAdjustment,
        )
    } else if (state.blockedSectors.isNotEmpty()) {
        SectorConflictDialog(
            title = stringResource(R.string.field_sector_conflict_title),
            body = stringResource(R.string.field_sector_conflict_body),
            advice = stringResource(R.string.field_sector_conflict_advice),
            sectors = state.blockedSectors,
            onDismiss = viewModel::dismissBlockedSectors,
        )
    }
    AgroScreen(modifier) {
        AgroScreenHeader(
            title = title,
            onBack = requestExit,
            backLabel = stringResource(R.string.action_back),
            backEnabled = state.canLeave,
        )
        LocalGlobalNotice.current()
        FieldFormContent(state, viewModel, onEditBoundary)
    }
}

@Composable
private fun DiscardChangesDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surface,
        icon = {
            Icon(
                painter = painterResource(AgroIcons.Warning),
                contentDescription = null,
                modifier = Modifier.size(28.dp),
                tint = AgroTheme.colors.warning,
            )
        },
        title = {
            Text(
                stringResource(R.string.discard_title),
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.headlineSmall,
            )
        },
        text = {
            Text(
                stringResource(R.string.discard_body),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge,
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.heightIn(min = AgroSpacing.minTouchTarget),
            ) {
                Text(stringResource(R.string.action_discard), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = AgroSpacing.minTouchTarget),
            ) {
                Text(stringResource(R.string.action_keep_editing), color = MaterialTheme.colorScheme.primary)
            }
        },
    )
}

@Composable
private fun FieldFormContent(
    state: FieldFormUiState,
    viewModel: FieldFormViewModel,
    onEditBoundary: () -> Unit,
) {
    when (state.loadStatus) {
        FieldFormLoadStatus.READY -> {
            FieldForm(state, viewModel, onEditBoundary = onEditBoundary)
        }

        FieldFormLoadStatus.LOADING -> {
            AgroDelayedLoading(stringResource(R.string.loading)) { AgroFormSkeleton() }
        }

        FieldFormLoadStatus.NOT_FOUND -> {
            AgroEmptyState(
                title = stringResource(R.string.field_not_found_error),
                body = stringResource(R.string.field_not_found_body),
                icon = AgroIcons.LandPlot,
            )
        }

        FieldFormLoadStatus.ERROR -> {
            AgroErrorState(
                stringResource(R.string.fields_load_error),
                stringResource(R.string.load_error_body),
            )
        }
    }
}
