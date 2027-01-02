@file:Suppress("ktlint:standard:function-naming", "TooManyFunctions")

package com.joseslavkis.agro.mobile.livestock.operation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joseslavkis.agro.mobile.LocalGlobalNotice
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroBanner
import com.joseslavkis.agro.mobile.core.designsystem.AgroCard
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroInlineLoading
import com.joseslavkis.agro.mobile.core.designsystem.AgroNoticeCard
import com.joseslavkis.agro.mobile.core.designsystem.AgroPrimaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreenHeader
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroTonalButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroTone
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorName
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockOperation
import com.joseslavkis.agro.mobile.core.domain.livestock.parseCattleCount

private typealias ScreenMode = LivestockOperationMode

@Composable
fun LivestockOperationScreen(
    viewModel: LivestockOperationViewModel,
    onCancel: () -> Unit,
    onSaved: (LivestockOperation) -> Unit,
    modifier: Modifier = Modifier,
    onAddSector: ((FieldId) -> Unit)? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var pick by rememberSaveable { mutableStateOf<PickTarget?>(null) }
    var wholeFieldConfirmation by rememberSaveable { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(state.saved) {
        state.saved?.let { operation ->
            onSaved(operation)
            viewModel.consumeSaved()
        }
    }
    BackHandler { if (!state.saving) onCancel() }
    val mode = state.activeMode
    Scaffold(
        modifier = modifier.fillMaxSize().imePadding(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = { OperationBottomBar(state, mode, viewModel::confirm, onCancel) },
    ) { insets ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(insets)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.md),
            verticalArrangement = Arrangement.spacedBy(AgroSpacing.md),
        ) {
            AgroScreenHeader(
                title = stringResource(mode.titleRes()),
                onBack = onCancel,
                backLabel = stringResource(R.string.action_back),
                backEnabled = !state.saving,
            )
            LocalGlobalNotice.current()
            if (state.loading) {
                AgroInlineLoading(stringResource(R.string.loading))
            } else {
                OperationBody(state, viewModel, onAddSector, { wholeFieldConfirmation = it }) { pick = it }
            }
        }
    }
    pick?.let { target -> PickerDialog(target, state, viewModel) { pick = null } }
    wholeFieldConfirmation?.let { forTransfer ->
        val name = requireNotNull(SectorName.parse(stringResource(R.string.livestock_whole_field_name)))
        WholeFieldConfirmation(
            forTransfer = forTransfer,
            onDismiss = { wholeFieldConfirmation = null },
            onConfirm = {
                wholeFieldConfirmation = null
                viewModel.useWholeField(name, forTransfer)
            },
        )
    }
}

@Composable
private fun WholeFieldConfirmation(
    forTransfer: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val body = if (forTransfer) R.string.livestock_whole_field_transfer else R.string.livestock_whole_field_initial
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.livestock_whole_field_confirmation)) },
        text = { Text(stringResource(body)) },
        confirmButton = { AgroTextButton(stringResource(R.string.livestock_whole_field_use), onConfirm) },
        dismissButton = { AgroTextButton(stringResource(R.string.livestock_op_cancel), onDismiss) },
    )
}

@Composable
private fun OperationBottomBar(
    state: LivestockOperationUiState,
    mode: ScreenMode?,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val blocked = mode == ScreenMode.TRANSFER && state.transferOptions?.hasAnyDestination != true
    Surface(color = MaterialTheme.colorScheme.background) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
        ) {
            AgroTextButton(stringResource(R.string.livestock_op_cancel), onCancel, enabled = !state.saving)
            AgroPrimaryButton(
                stringResource(R.string.livestock_op_confirm),
                onConfirm,
                modifier = Modifier.weight(1f),
                enabled = mode != null && !blocked && !state.saving,
                loading = state.saving,
            )
        }
    }
}

@Composable
private fun OperationBody(
    state: LivestockOperationUiState,
    viewModel: LivestockOperationViewModel,
    onAddSector: ((FieldId) -> Unit)?,
    onUseWholeField: (Boolean) -> Unit,
    onPick: (PickTarget) -> Unit,
) {
    val mode = state.activeMode
    if (mode != ScreenMode.OPERATION_CORRECTION) OriginSection(state, onAddSector, { onUseWholeField(false) }, onPick)
    if (mode == null) return
    if (state.availableModes.size > 1) {
        ChoiceChips(
            labels = state.availableModes.map { stringResource(it.labelRes()) },
            selected = state.availableModes.indexOf(state.activeMode),
            enabled = !state.saving,
        ) { viewModel.selectMode(state.availableModes[it]) }
    }
    state.error?.let { message ->
        AgroBanner(stringResource(message.messageRes()), AgroTone.Error, AgroIcons.Error)
    }
    when (mode) {
        ScreenMode.INITIAL_LOAD, ScreenMode.ADDITION, ScreenMode.MORTALITY -> {
            QuantitiesInput(state, viewModel, mode)
            TotalPreview(state, mode)
        }

        ScreenMode.TRANSFER -> {
            TransferDestination(state, viewModel, onAddSector, { onUseWholeField(true) }, onPick)
            if (state.transferOptions?.hasAnyDestination != true) return
            QuantitiesInput(state, viewModel, mode)
            TotalPreview(state, mode)
        }

        ScreenMode.RECLASSIFICATION -> {
            ReclassificationInput(state, viewModel, onPick)
        }

        ScreenMode.RECOUNT_CORRECTION -> {
            QuantitiesInput(state, viewModel, mode)
        }

        ScreenMode.OPERATION_CORRECTION -> {
            CorrectionInfo(state)
        }
    }
    DateObservation(state, viewModel, onPick)
}

@Composable
private fun OriginSection(
    state: LivestockOperationUiState,
    onAddSector: ((FieldId) -> Unit)?,
    onUseWholeField: () -> Unit,
    onPick: (PickTarget) -> Unit,
) {
    val field = state.originField
    val sector = state.originSector
    if (state.sectorLocked) {
        val sectorName = if (sector != null) sectorLabel(sector) else ""
        val context = listOfNotNull(field?.name?.value, sectorName.takeIf { it.isNotEmpty() })
        Text(context.joinToString(" · "), style = MaterialTheme.typography.titleMedium)
        return
    }
    if (!state.fieldLocked) {
        PickerRow(
            R.string.livestock_op_field,
            field?.name?.value ?: stringResource(R.string.livestock_op_choose_field),
            PickTarget.FIELD,
            onPick,
            enabled = !state.saving,
        )
    }
    val fieldSectors =
        state.sectors.filter { it.fieldId == field?.id && it.classification == SectorClassification.LIVESTOCK }
    if (state.wholeFieldOrigin != null) {
        Text(state.wholeFieldOrigin.name.value, style = MaterialTheme.typography.titleMedium)
    } else if (state.canUseWholeField) {
        AgroTonalButton(stringResource(R.string.livestock_whole_field_use), onUseWholeField, enabled = !state.saving)
    } else if (field != null && fieldSectors.isEmpty()) {
        Text(stringResource(R.string.livestock_op_no_sectors), style = MaterialTheme.typography.bodyLarge)
        if (onAddSector != null) {
            AgroTonalButton(
                stringResource(R.string.sector_notice_delimit),
                { onAddSector(field.id) },
                enabled = !state.saving,
            )
        }
    } else {
        val label = if (sector != null) sectorLabel(sector) else stringResource(R.string.livestock_op_choose_sector)
        PickerRow(
            R.string.livestock_op_sector,
            label,
            PickTarget.SECTOR,
            onPick,
            enabled = !state.saving && field != null,
        )
    }
}

@Composable
private fun QuantitiesInput(
    state: LivestockOperationUiState,
    viewModel: LivestockOperationViewModel,
    mode: ScreenMode,
) {
    if (mode == ScreenMode.INITIAL_LOAD) {
        Text(stringResource(R.string.livestock_op_initial_hint), style = MaterialTheme.typography.bodyMedium)
    }
    if (mode == ScreenMode.ADDITION) {
        Text(stringResource(R.string.livestock_op_addition_note), style = MaterialTheme.typography.bodyMedium)
    }
    CattleCategory.entries.forEach { category ->
        val current = state.originStock?.totals?.get(category) ?: 0L
        val hint =
            when (mode) {
                ScreenMode.RECOUNT_CORRECTION -> stringResource(R.string.livestock_op_current, current)
                ScreenMode.INITIAL_LOAD -> null
                else -> stringResource(R.string.livestock_op_available, current)
            }
        val diff = if (mode == ScreenMode.RECOUNT_CORRECTION) state.countedDifference(category) else null
        val difference = if (diff != null) stringResource(R.string.livestock_op_difference, signed(diff)) else null
        QuantityField(
            label = categoryLabel(category),
            value = state.quantities[category].orEmpty(),
            hint = listOfNotNull(hint, difference).joinToString(" · ").takeIf { it.isNotEmpty() },
            enabled = !state.saving,
        ) { viewModel.updateQuantity(category, it) }
    }
}

@Composable
private fun TotalPreview(
    state: LivestockOperationUiState,
    mode: ScreenMode,
) {
    val current = state.currentTotal
    val result = state.resultingTotal
    val text =
        when (mode) {
            ScreenMode.INITIAL_LOAD -> stringResource(R.string.livestock_op_total_initial, state.enteredTotal)
            ScreenMode.ADDITION -> stringResource(R.string.livestock_op_total_addition, current, result)
            ScreenMode.MORTALITY -> stringResource(R.string.livestock_op_total_mortality, current, result)
            ScreenMode.TRANSFER -> stringResource(R.string.livestock_op_total_transfer, state.enteredTotal)
            else -> null
        }
    if (text != null) Text(text, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun TransferDestination(
    state: LivestockOperationUiState,
    viewModel: LivestockOperationViewModel,
    onAddSector: ((FieldId) -> Unit)?,
    onUseWholeField: () -> Unit,
    onPick: (PickTarget) -> Unit,
) {
    val options = state.transferOptions
    if (options == null || !options.hasAnyDestination) {
        val fieldId = state.originField?.id
        AgroNoticeCard(
            title = stringResource(R.string.livestock_op_no_dest_title),
            body = stringResource(R.string.livestock_op_no_dest_body),
            icon = AgroIcons.Map,
        ) {
            if (onAddSector != null && fieldId != null) {
                AgroTonalButton(
                    stringResource(R.string.sector_notice_delimit),
                    { onAddSector(fieldId) },
                    enabled = !state.saving,
                )
            }
        }
        return
    }
    val scope = state.transferScope?.takeIf { it in state.availableScopes } ?: state.availableScopes.singleOrNull()
    if (state.availableScopes.isNotEmpty()) {
        ChoiceChips(
            labels = state.availableScopes.map { stringResource(it.labelRes()) },
            selected = state.availableScopes.indexOf(scope),
            enabled = !state.saving,
        ) { viewModel.selectTransferScope(state.availableScopes[it]) }
    }
    if (scope == TransferScope.SAME_FIELD) {
        val destination = options.sameFieldSectors.firstOrNull { it.id == state.destinationSectorId }
        val label = if (destination != null) sectorLabel(destination) else chooseSector()
        PickerRow(R.string.livestock_op_destination_sector, label, PickTarget.DEST_SECTOR, onPick, !state.saving)
    }
    if (scope == TransferScope.OTHER_FIELD) {
        OtherFieldDestination(state, onUseWholeField, onPick)
    }
}

@Composable
private fun OtherFieldDestination(
    state: LivestockOperationUiState,
    onUseWholeField: () -> Unit,
    onPick: (PickTarget) -> Unit,
) {
    val option = state.transferOptions?.otherFieldOptions?.firstOrNull { it.field.id == state.destinationFieldId }
    val fieldLabel = option?.field?.name?.value ?: stringResource(R.string.livestock_op_choose_field)
    PickerRow(R.string.livestock_op_destination_field, fieldLabel, PickTarget.DEST_FIELD, onPick, !state.saving)
    val confirmed = state.wholeFieldDestination
    if (confirmed != null) {
        Text(confirmed.name.value, style = MaterialTheme.typography.titleMedium)
    } else if (option?.requiresWholeFieldConfirmation == true) {
        AgroTonalButton(stringResource(R.string.livestock_whole_field_use), onUseWholeField, enabled = !state.saving)
    } else if (option != null) {
        val destination = option.sectors.firstOrNull { it.id == state.destinationSectorId }
        val label = if (destination != null) sectorLabel(destination) else chooseSector()
        PickerRow(R.string.livestock_op_destination_sector, label, PickTarget.DEST_SECTOR, onPick, !state.saving)
    }
}

@Composable
private fun ReclassificationInput(
    state: LivestockOperationUiState,
    viewModel: LivestockOperationViewModel,
    onPick: (PickTarget) -> Unit,
) {
    val from = state.fromCategory
    val to = state.toCategory
    val choose = chooseCategory()
    PickerRow(
        R.string.livestock_op_from_category,
        from?.let(::categoryLabel) ?: choose,
        PickTarget.FROM,
        onPick,
        enabled = !state.saving,
    )
    PickerRow(
        R.string.livestock_op_to_category,
        to?.let(::categoryLabel) ?: choose,
        PickTarget.TO,
        onPick,
        enabled = !state.saving && from != null,
    )
    val available = from?.let { state.originStock?.totals?.get(it) ?: 0L }
    QuantityField(
        label = stringResource(R.string.livestock_op_quantity),
        value = state.head,
        hint = if (available != null) stringResource(R.string.livestock_op_available, available) else null,
        enabled = !state.saving,
    ) { viewModel.updateHead(it) }
    if (from != null && to != null && from != to) {
        val head = parseCattleCount(state.head)?.takeIf { it > 0L }
        if (head != null) ReclassificationBalance(state, from, to, head)
    }
}

@Composable
private fun ReclassificationBalance(
    state: LivestockOperationUiState,
    from: CattleCategory,
    to: CattleCategory,
    head: Long,
) {
    val fromCurrent = state.originStock?.totals?.get(from) ?: 0L
    val toCurrent = state.originStock?.totals?.get(to) ?: 0L
    Text(
        stringResource(
            R.string.livestock_op_balance,
            categoryLabel(from),
            fromCurrent,
            fromCurrent - head,
            categoryLabel(to),
            toCurrent,
            toCurrent + head,
        ),
        style = MaterialTheme.typography.titleMedium,
    )
}

@Composable
private fun CorrectionInfo(state: LivestockOperationUiState) {
    val target = state.target
    AgroCard {
        val title =
            if (target == null) {
                stringResource(R.string.livestock_op_correction_label)
            } else {
                stringResource(
                    R.string.livestock_op_target_summary,
                    stringResource(target.type.labelRes()),
                    dayLabel(target.effectiveOn),
                    operationHead(target),
                )
            }
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.livestock_op_correction_note), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun DateObservation(
    state: LivestockOperationUiState,
    viewModel: LivestockOperationViewModel,
    onPick: (PickTarget) -> Unit,
) {
    PickerRow(R.string.livestock_op_date, dayLabel(state.effectiveOn), PickTarget.DATE, onPick, !state.saving)
    OutlinedTextField(
        value = state.observation,
        onValueChange = viewModel::updateObservation,
        modifier = Modifier.fillMaxWidth(),
        enabled = !state.saving,
        label = { Text(stringResource(R.string.livestock_op_observation)) },
        maxLines = 3,
    )
}

@Composable
private fun chooseSector(): String = stringResource(R.string.livestock_op_choose_sector)

@Composable
private fun chooseCategory(): String = stringResource(R.string.livestock_op_choose_category)
