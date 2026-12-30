@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase.

package com.joseslavkis.agro.mobile.rainfall

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joseslavkis.agro.mobile.LocalGlobalNotice
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroPrimaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreenHeader
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallAmount
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallId
import com.joseslavkis.agro.mobile.core.domain.rainfall.parseRainfallDay
import java.time.LocalDate

@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod")
// Hosts the draft and its independent modal states.
@Composable
internal fun RainfallFormScreen(
    viewModel: RainfallFormViewModel,
    fields: List<RainfallFieldOption>,
    initialFieldId: FieldId?,
    onBack: () -> Unit,
    onSaved: () -> Boolean,
    onCorrect: (RainfallId) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var initialSelectionApplied by rememberSaveable { mutableStateOf(false) }
    var dirty by rememberSaveable { mutableStateOf(false) }
    var askDiscard by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(fields) {
        // The field Flow starts without a synchronous value on recreation; do not clear a restored selection.
        if (fields.isEmpty()) return@LaunchedEffect
        val ids = fields.map { it.id }
        viewModel.updateAvailableFields(ids)
        if (!initialSelectionApplied && state.editId == null) {
            if (state.selectedFieldIds.isEmpty()) {
                viewModel.setSelectedFields(initialRainfallSelection(ids, initialFieldId))
            }
            initialSelectionApplied = true
        }
    }
    LaunchedEffect(state.saveOutcome) {
        if (state.saveOutcome != null && onSaved()) viewModel.consumeSaveOutcome()
    }

    fun exit() {
        if (state.canLeave) {
            if (dirty) askDiscard = true else onBack()
        }
    }
    BackHandler { exit() }
    Scaffold(
        modifier = Modifier.fillMaxSize().imePadding(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (state.loadStatus == RainfallFormLoadStatus.READY) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    AgroPrimaryButton(
                        stringResource(R.string.rain_action_save),
                        viewModel::save,
                        modifier = Modifier.padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.xs),
                        enabled = state.canEdit && (state.editId != null || fields.isNotEmpty()),
                        loading = state.saveStatus == RainfallSaveStatus.SAVING,
                    )
                }
            }
        },
    ) { insets ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(insets)
                .verticalScroll(rememberScrollState())
                .padding(AgroSpacing.screenPadding),
            verticalArrangement = Arrangement.spacedBy(AgroSpacing.md),
        ) {
            val title = if (state.editId == null) R.string.rain_action_entry else R.string.rain_edit_title
            AgroScreenHeader(
                stringResource(title),
                ::exit,
                stringResource(R.string.action_back),
                backEnabled = state.canLeave,
            )
            LocalGlobalNotice.current()
            when (state.loadStatus) {
                RainfallFormLoadStatus.LOADING -> {
                    Text(stringResource(R.string.loading))
                }

                RainfallFormLoadStatus.NOT_FOUND -> {
                    Text(stringResource(R.string.rain_missing_reading))
                }

                RainfallFormLoadStatus.ERROR -> {
                    Text(stringResource(R.string.rain_query_error))
                    AgroTextButton(stringResource(R.string.rain_retry), viewModel::retryLoad)
                }

                RainfallFormLoadStatus.READY -> {
                    RainfallInputs(state, fields, viewModel) { dirty = true }
                }
            }
        }
    }
    if (state.saveStatus == RainfallSaveStatus.AWAITING_CONFIRMATION) {
        ExistingRainfallDialog(state, fields, viewModel) { id ->
            viewModel.dismissSameDayConfirmation()
            onCorrect(id)
        }
    }
    if (askDiscard) {
        AlertDialog(
            onDismissRequest = { askDiscard = false },
            title = { Text(stringResource(R.string.rain_discard_title)) },
            confirmButton = {
                AgroTextButton(
                    stringResource(R.string.rain_discard),
                    {
                        askDiscard = false
                        onBack()
                    },
                )
            },
            dismissButton = {
                AgroTextButton(stringResource(R.string.rain_continue), { askDiscard = false })
            },
        )
    }
}

@Suppress("LongMethod", "CyclomaticComplexMethod") // Single accessible reading order for form inputs.
@Composable
private fun RainfallInputs(
    state: RainfallFormUiState,
    fields: List<RainfallFieldOption>,
    viewModel: RainfallFormViewModel,
    onDirty: () -> Unit,
) {
    var pickingFields by rememberSaveable { mutableStateOf(false) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    val today = LocalDate.now()
    val selectedDay = parseRainfallDay(state.date, today)
    val count = state.selectedFieldIds.size
    val fieldName = fields.firstOrNull { it.id == state.selectedFieldIds.singleOrNull() }?.name
    if (state.editId != null) {
        fieldName?.let { Text(it, style = MaterialTheme.typography.titleLarge) }
    } else {
        val selection =
            when {
                state.allFieldsSelected -> stringResource(R.string.rain_all_fields)
                count == 1 -> fieldName ?: stringResource(R.string.rain_select_fields)
                count > 1 -> pluralStringResource(R.plurals.rain_selected_count, count, count)
                else -> stringResource(R.string.rain_select_fields)
            }
        val canSelect = state.canEdit && fields.isNotEmpty()
        RainfallChoice(stringResource(R.string.rain_fields), selection, canSelect) { pickingFields = true }
        RainfallCheckbox(stringResource(R.string.rain_same_in_all), state.allFieldsSelected, canSelect) {
            onDirty()
            viewModel.selectAllFields(it)
        }
        if (fields.isEmpty()) Text(stringResource(R.string.rain_no_fields))
        if (state.selectionError) RainfallErrorText(stringResource(R.string.rain_empty_selection))
    }
    RainfallChoice(stringResource(R.string.rain_date), selectedDay?.rainfallLabel() ?: state.date, state.canEdit) {
        pickingDate = true
    }
    if (state.dateError) RainfallErrorText(stringResource(R.string.rain_bad_date))
    OutlinedTextField(
        value = state.amount,
        onValueChange = {
            onDirty()
            viewModel.onAmountChange(it)
        },
        modifier = Modifier.fillMaxWidth(),
        enabled = state.canEdit,
        label = { Text(stringResource(R.string.rain_amount)) },
        suffix = { Text(stringResource(R.string.rain_unit)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        isError = state.amountError,
        supportingText =
            if (state.amountError) ({ RainfallErrorText(stringResource(R.string.rain_bad_amount)) }) else null,
    )
    OutlinedTextField(
        value = state.notes,
        onValueChange = {
            onDirty()
            viewModel.onNotesChange(it)
        },
        modifier = Modifier.fillMaxWidth(),
        enabled = state.canEdit,
        label = { Text(stringResource(R.string.rain_notes)) },
    )
    val amount = RainfallAmount.parse(state.amount)
    val previewBatch = state.editId == null && count > 0
    if (previewBatch && selectedDay != null && amount != null) {
        val units = stringResource(R.string.rain_mm, amount.toString().replace('.', ','))
        val number = pluralStringResource(R.plurals.rain_selected_count, count, count)
        Text(stringResource(R.string.rain_confirm_values, units, selectedDay.rainfallLabel(), number))
    }
    state.saveError?.let { error ->
        val message =
            when (error) {
                RainfallSaveError.OPERATION_CONFLICT -> R.string.rain_conflict
                RainfallSaveError.FUTURE_DAY -> R.string.rain_bad_date
                RainfallSaveError.NOT_FOUND -> R.string.rain_missing_reading
                else -> R.string.rain_save_error
            }
        RainfallErrorText(stringResource(message))
    }
    if (pickingFields) {
        RainfallFieldPicker(fields, state.selectedFieldIds, onDismiss = { pickingFields = false }) {
            onDirty()
            viewModel.setSelectedFields(it)
            pickingFields = false
        }
    }
    if (pickingDate) {
        RainfallDatePicker(selectedDay ?: today, today, onDismiss = { pickingDate = false }) {
            onDirty()
            viewModel.onDateChange(it.toString())
            pickingDate = false
        }
    }
}

@Composable
private fun RainfallErrorText(message: String) {
    Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExistingRainfallDialog(
    state: RainfallFormUiState,
    fields: List<RainfallFieldOption>,
    viewModel: RainfallFormViewModel,
    onCorrect: (RainfallId) -> Unit,
) {
    AlertDialog(
        onDismissRequest = viewModel::dismissSameDayConfirmation,
        title = { Text(stringResource(R.string.rain_duplicate_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
            ) {
                Text(stringResource(R.string.rain_duplicate_body))
                Text(stringResource(R.string.rain_edit_existing), style = MaterialTheme.typography.titleMedium)
                state.sameDayExisting.forEach { reading ->
                    val name = fields.firstOrNull { it.id == reading.fieldId }?.name.orEmpty()
                    val value = stringResource(R.string.rain_mm, reading.amount.toString().replace('.', ','))
                    RainfallChoice(name, value) { onCorrect(reading.id) }
                    reading.notes?.let { Text(it) }
                }
            }
        },
        confirmButton = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
                AgroTextButton(stringResource(R.string.rain_cancel), viewModel::dismissSameDayConfirmation)
                AgroTextButton(stringResource(R.string.rain_add_measurement), viewModel::confirmSave)
            }
        },
    )
}
