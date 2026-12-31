@file:Suppress("ktlint:standard:function-naming", "TooManyFunctions")

package com.joseslavkis.agro.mobile.livestock.operation

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockMovementType
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockOperation
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ERROR_MESSAGES =
    mapOf(
        LivestockOperationError.FUTURE_DATE to R.string.livestock_op_error_future_date,
        LivestockOperationError.INVALID_QUANTITIES to R.string.livestock_op_error_invalid_quantities,
        LivestockOperationError.MISSING_CATEGORIES to R.string.livestock_op_error_missing_categories,
        LivestockOperationError.SECTOR_NOT_FOUND to R.string.livestock_op_error_sector_not_found,
        LivestockOperationError.INELIGIBLE_SECTOR to R.string.livestock_op_error_ineligible_sector,
        LivestockOperationError.SAME_TRANSFER_SECTORS to R.string.livestock_op_error_same_transfer_sectors,
        LivestockOperationError.SAME_CATEGORY to R.string.livestock_op_error_same_category,
        LivestockOperationError.INITIAL_LOAD_NOT_ALLOWED to R.string.livestock_op_error_initial_not_allowed,
        LivestockOperationError.NO_CHANGES to R.string.livestock_op_error_no_changes,
        LivestockOperationError.NEGATIVE_STOCK to R.string.livestock_op_error_negative_stock,
        LivestockOperationError.CORRECTION_TARGET_NOT_FOUND to R.string.livestock_op_error_target_not_found,
        LivestockOperationError.MISSING_DESTINATION to R.string.livestock_op_error_missing_destination,
        LivestockOperationError.CONFLICT to R.string.livestock_op_error_conflict,
        LivestockOperationError.STORAGE to R.string.livestock_op_error_storage,
    )

internal fun LivestockOperationError.messageRes(): Int = ERROR_MESSAGES[this] ?: R.string.livestock_op_error_storage

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChoiceChips(
    labels: List<String>,
    selected: Int?,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
        labels.forEachIndexed { index, label ->
            FilterChip(
                selected = index == selected,
                onClick = { onSelect(index) },
                enabled = enabled,
                label = { Text(label) },
            )
        }
    }
}

@Composable
internal fun QuantityField(
    label: String,
    value: String,
    hint: String?,
    enabled: Boolean,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        supportingText = if (hint != null) ({ Text(hint) }) else null,
    )
}

@Composable
internal fun PickerRow(
    @StringRes title: Int,
    value: String,
    target: PickTarget,
    onPick: (PickTarget) -> Unit,
    enabled: Boolean = true,
) {
    ChoiceRow(stringResource(title), value, enabled) { onPick(target) }
}

@Composable
private fun ChoiceRow(
    title: String,
    value: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = AgroSpacing.minTouchTarget)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(vertical = AgroSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(AgroSpacing.xxs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Icon(painterResource(AgroIcons.ChevronRight), contentDescription = null)
            }
            Text(value, style = MaterialTheme.typography.titleMedium)
        }
    }
}

internal enum class PickTarget { FIELD, SECTOR, DEST_FIELD, DEST_SECTOR, FROM, TO, DATE }

@Composable
internal fun PickerDialog(
    target: PickTarget,
    state: LivestockOperationUiState,
    viewModel: LivestockOperationViewModel,
    onDismiss: () -> Unit,
) {
    if (target == PickTarget.DATE) {
        OperationDatePicker(state.effectiveOn, LocalDate.now(), onDismiss) { day ->
            viewModel.updateDate(day)
            onDismiss()
        }
        return
    }
    val entries = pickerEntries(target, state, viewModel, stringResource(R.string.sector_unnamed))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(target.titleRes())) },
        confirmButton = { AgroTextButton(stringResource(R.string.livestock_op_close), onDismiss) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
            ) {
                entries.forEach { (label, action) ->
                    AgroTextButton(
                        label,
                        {
                            action()
                            onDismiss()
                        },
                        Modifier.fillMaxWidth(),
                    )
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OperationDatePicker(
    day: LocalDate,
    latest: LocalDate,
    onDismiss: () -> Unit,
    onSelect: (LocalDate) -> Unit,
) {
    val deviceConfig = LocalConfiguration.current
    val allowed =
        remember(latest) {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= latest.datePickerMillis()

                override fun isSelectableYear(year: Int) = year <= latest.year
            }
        }
    val picker =
        remember(day, latest) {
            DatePickerState(
                locale = Locale.forLanguageTag("es-AR"),
                initialSelectedDateMillis = minOf(day, latest).datePickerMillis(),
                initialDisplayMode = if (deviceConfig.fontScale >= 1.5f) DisplayMode.Input else DisplayMode.Picker,
                selectableDates = allowed,
            )
        }
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            AgroTextButton(
                stringResource(R.string.livestock_op_apply),
                {
                    picker.selectedDateMillis?.let {
                        onSelect(Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate())
                    }
                },
                enabled = picker.selectedDateMillis != null,
            )
        },
        dismissButton = { AgroTextButton(stringResource(R.string.livestock_op_cancel), onDismiss) },
    ) {
        DatePicker(state = picker, title = null, headline = null)
    }
}

private fun LocalDate.datePickerMillis(): Long = atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()

private fun pickerEntries(
    target: PickTarget,
    state: LivestockOperationUiState,
    viewModel: LivestockOperationViewModel,
    unnamed: String,
): List<Pair<String, () -> Unit>> =
    when (target) {
        PickTarget.FIELD -> {
            state.fields.filter { it.activities.livestock }.map { field ->
                field.name.value to { viewModel.selectField(field.id) }
            }
        }

        PickTarget.SECTOR -> {
            state.sectors
                .filter { it.fieldId == state.originField?.id && it.classification == SectorClassification.LIVESTOCK }
                .map { sector -> (sector.name?.value ?: unnamed) to { viewModel.selectSector(sector.id) } }
        }

        PickTarget.DEST_FIELD -> {
            state.transferOptions
                ?.otherFieldOptions
                .orEmpty()
                .map { option -> option.field.name.value to { viewModel.selectDestinationField(option.field.id) } }
        }

        PickTarget.DEST_SECTOR -> {
            destinationSectors(state).map { sector ->
                (sector.name?.value ?: unnamed) to { viewModel.selectDestinationSector(sector.id) }
            }
        }

        PickTarget.FROM -> {
            CattleCategory.entries.map { category ->
                categoryLabel(category) to { viewModel.selectFromCategory(category) }
            }
        }

        PickTarget.TO -> {
            CattleCategory.entries
                .filter { it != state.fromCategory }
                .map { category -> categoryLabel(category) to { viewModel.selectToCategory(category) } }
        }

        PickTarget.DATE -> {
            emptyList()
        }
    }

private fun destinationSectors(state: LivestockOperationUiState): List<FieldSector> {
    val options = state.transferOptions ?: return emptyList()
    val scope = state.transferScope?.takeIf { it in state.availableScopes } ?: state.availableScopes.singleOrNull()
    return when (scope) {
        TransferScope.SAME_FIELD -> {
            options.sameFieldSectors
        }

        TransferScope.OTHER_FIELD -> {
            options.otherFieldOptions
                .firstOrNull { it.field.id == state.destinationFieldId }
                ?.sectors
                .orEmpty()
        }

        null -> {
            emptyList()
        }
    }
}

@Composable
internal fun sectorLabel(sector: FieldSector): String = sector.name?.value ?: stringResource(R.string.sector_unnamed)

internal fun categoryLabel(category: CattleCategory): String = category.id.replaceFirstChar { it.uppercase() }

internal fun signed(value: Long): String = if (value > 0L) "+$value" else value.toString()

internal fun dayLabel(day: LocalDate): String = day.format(DAY_FORMAT)

internal fun operationHead(operation: LivestockOperation): Long =
    maxOf(
        operation.entries.sumOf { maxOf(it.deltaHead, 0L) },
        -operation.entries.sumOf { minOf(it.deltaHead, 0L) },
    )

private val DAY_FORMAT = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.forLanguageTag("es-AR"))

private val MODE_TITLES =
    mapOf(
        LivestockOperationMode.INITIAL_LOAD to R.string.livestock_op_title_initial,
        LivestockOperationMode.ADDITION to R.string.livestock_op_title_addition,
        LivestockOperationMode.TRANSFER to R.string.livestock_op_title_transfer,
        LivestockOperationMode.RECLASSIFICATION to R.string.livestock_op_title_reclassification,
        LivestockOperationMode.MORTALITY to R.string.livestock_op_title_mortality,
        LivestockOperationMode.RECOUNT_CORRECTION to R.string.livestock_op_title_recount,
        LivestockOperationMode.OPERATION_CORRECTION to R.string.livestock_op_title_correction,
    )

private val MODE_LABELS =
    mapOf(
        LivestockOperationMode.INITIAL_LOAD to R.string.livestock_op_title_initial,
        LivestockOperationMode.ADDITION to R.string.livestock_op_title_addition,
        LivestockOperationMode.TRANSFER to R.string.livestock_op_mode_transfer,
        LivestockOperationMode.RECLASSIFICATION to R.string.livestock_op_mode_reclassification,
        LivestockOperationMode.MORTALITY to R.string.livestock_op_mode_mortality,
        LivestockOperationMode.RECOUNT_CORRECTION to R.string.livestock_op_mode_recount,
        LivestockOperationMode.OPERATION_CORRECTION to R.string.livestock_op_title_correction,
    )

private val TYPE_LABELS =
    mapOf(
        LivestockMovementType.INITIAL_LOAD to R.string.livestock_op_title_initial,
        LivestockMovementType.ADDITION to R.string.livestock_op_title_addition,
        LivestockMovementType.TRANSFER to R.string.livestock_op_mode_transfer,
        LivestockMovementType.RECLASSIFICATION to R.string.livestock_op_mode_reclassification,
        LivestockMovementType.MORTALITY to R.string.livestock_op_mode_mortality,
        LivestockMovementType.ADJUSTMENT to R.string.livestock_op_type_adjustment,
    )

private val SCOPE_LABELS =
    mapOf(
        TransferScope.SAME_FIELD to R.string.livestock_op_scope_same,
        TransferScope.OTHER_FIELD to R.string.livestock_op_scope_other,
    )

private val PICK_TITLES =
    mapOf(
        PickTarget.FIELD to R.string.livestock_op_field,
        PickTarget.SECTOR to R.string.livestock_op_sector,
        PickTarget.DEST_FIELD to R.string.livestock_op_destination_field,
        PickTarget.DEST_SECTOR to R.string.livestock_op_destination_sector,
        PickTarget.FROM to R.string.livestock_op_from_category,
        PickTarget.TO to R.string.livestock_op_to_category,
        PickTarget.DATE to R.string.livestock_op_date,
    )

@StringRes
internal fun LivestockOperationMode?.titleRes(): Int = MODE_TITLES[this] ?: R.string.livestock_op_title_default

@StringRes
internal fun LivestockOperationMode.labelRes(): Int = MODE_LABELS.getValue(this)

@StringRes
internal fun LivestockMovementType.labelRes(): Int = TYPE_LABELS.getValue(this)

@StringRes
internal fun TransferScope.labelRes(): Int = SCOPE_LABELS.getValue(this)

@StringRes
internal fun PickTarget.titleRes(): Int = PICK_TITLES.getValue(this)
