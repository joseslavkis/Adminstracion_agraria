@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase.

package com.joseslavkis.agro.mobile.rainfall

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroPrimaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

@Composable
internal fun RainfallChoice(
    title: String,
    value: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = AgroSpacing.minTouchTarget)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = AgroSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(AgroSpacing.xxs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Icon(painterResource(AgroIcons.ChevronRight), contentDescription = null)
            }
            Text(value, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RainfallFieldPicker(
    fields: List<RainfallFieldOption>,
    selected: Set<FieldId>,
    onDismiss: () -> Unit,
    onApply: (Set<FieldId>) -> Unit,
) {
    var ids by rememberSaveable { mutableStateOf(ArrayList(selected.map { it.value })) }
    val selectedIds = ids.toSet()
    val sheet =
        rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        )
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.fillMaxWidth().padding(horizontal = AgroSpacing.screenPadding)) {
            Text(stringResource(R.string.rain_select_fields), style = MaterialTheme.typography.titleLarge)
            val allSelected = selectedIds.size == fields.size
            AgroTextButton(
                stringResource(if (allSelected) R.string.rain_clear_selection else R.string.rain_all_fields),
                {
                    ids =
                        if (allSelected) {
                            arrayListOf()
                        } else {
                            ArrayList(fields.map { it.id.value })
                        }
                },
            )
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = 360.dp),
                contentPadding = PaddingValues(vertical = AgroSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
            ) {
                items(fields, key = { it.id.value }) { field ->
                    val id = field.id.value
                    RainfallCheckbox(field.name, checked = id in selectedIds, enabled = true) { checked ->
                        ids = ArrayList(if (checked) selectedIds + id else selectedIds - id)
                    }
                }
            }
            AgroPrimaryButton(
                stringResource(R.string.rain_apply),
                onClick = { onApply(fields.mapNotNull { it.id.takeIf { id -> id.value in selectedIds } }.toSet()) },
                modifier = Modifier.padding(vertical = AgroSpacing.sm),
            )
        }
    }
}

@Composable
internal fun RainfallCheckbox(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = AgroSpacing.minTouchTarget)
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Text(label, Modifier.padding(start = AgroSpacing.sm), style = MaterialTheme.typography.bodyLarge)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RainfallDatePicker(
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
                stringResource(R.string.rain_apply),
                {
                    picker.selectedDateMillis?.let {
                        onSelect(Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate())
                    }
                },
                enabled = picker.selectedDateMillis != null,
            )
        },
        dismissButton = { AgroTextButton(stringResource(R.string.rain_cancel), onDismiss) },
    ) {
        DatePicker(state = picker, title = null, headline = null)
    }
}

private fun LocalDate.datePickerMillis(): Long = atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
