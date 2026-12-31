@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.fields

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.LocalGlobalNotice
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroCard
import com.joseslavkis.agro.mobile.core.designsystem.AgroDelayedLoading
import com.joseslavkis.agro.mobile.core.designsystem.AgroDetailSkeleton
import com.joseslavkis.agro.mobile.core.designsystem.AgroDivider
import com.joseslavkis.agro.mobile.core.designsystem.AgroEmptyState
import com.joseslavkis.agro.mobile.core.designsystem.AgroErrorState
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroPrimaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreen
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreenHeader
import com.joseslavkis.agro.mobile.core.designsystem.AgroSecondaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroTonalButton
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldClassification
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.displayText
import com.joseslavkis.agro.mobile.livestock.LivestockFieldNotice
import com.joseslavkis.agro.mobile.livestock.archive.ArchivedSectorsScreen
import com.joseslavkis.agro.mobile.ui.SavedFieldSnackbarEffect

@Suppress("LongParameterList", "LongMethod") // Explicit screen callbacks, dialogs and saved-field feedback.
@Composable
fun FieldDetailScreen(
    viewModel: FieldDetailViewModel,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
    savedFieldName: String? = null,
    onSavedFieldShown: () -> Unit = {},
    onEditBoundary: () -> Unit = {},
    onOpenRainfall: (() -> Unit)? = null,
    onOpenMap: () -> Unit = {},
    onAddSector: () -> Unit = {},
    onEditSectorMap: (FieldSector) -> Unit = {},
    onSplitSector: (FieldSector) -> Unit = {},
    onSplitSurface: () -> Unit = {},
    onEditSharedBoundary: (FieldSector) -> Unit = {},
    onRegisterLivestock: (() -> Unit)? = null,
    onOpenLivestock: (() -> Unit)? = null,
    onOpenSectorLivestock: ((FieldSector) -> Unit)? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    val sectorNotice by viewModel.sectorNotice.collectAsStateWithLifecycle()
    val livestockNotice by viewModel.livestockNotice.collectAsStateWithLifecycle()
    val livestockNoticeDismissError by viewModel.livestockNoticeDismissError.collectAsStateWithLifecycle()
    val adminStatus by viewModel.sectorAdminStatus.collectAsStateWithLifecycle()
    val archivedSectors by viewModel.archivedSectors.collectAsStateWithLifecycle()
    var editingSector by remember { mutableStateOf<FieldSector?>(null) }
    var deletingSector by remember { mutableStateOf<FieldSector?>(null) }
    var archivingSector by remember { mutableStateOf<FieldSector?>(null) }
    var showArchivedSectors by rememberSaveable { mutableStateOf(false) }
    val snackbarHost = remember { SnackbarHostState() }
    val adminFailure = adminFailureText(adminStatus)
    SavedFieldSnackbarEffect(snackbarHost, savedFieldName, onSavedFieldShown)
    LaunchedEffect(adminStatus.failed) {
        if (adminStatus.failed && editingSector == null && adminFailure != null) {
            snackbarHost.showSnackbar(adminFailure)
            viewModel.clearSectorAdminStatus()
        }
    }
    LaunchedEffect(adminStatus.completed) {
        if (adminStatus.completed != null) {
            editingSector = null
            deletingSector = null
            viewModel.clearSectorAdminStatus()
        }
    }
    if (showArchivedSectors) {
        ArchivedSectorsScreen(
            archivedSectors = archivedSectors,
            onBack = { showArchivedSectors = false },
            modifier = modifier,
            historyViewModelFactory = viewModel.sectorHistoryFactory,
        )
        return
    }
    AgroScreen(modifier, snackbarHostState = snackbarHost) {
        AgroScreenHeader(
            title = stringResource(R.string.field_detail_title),
            onBack = onBack,
            backLabel = stringResource(R.string.action_back),
        )
        LocalGlobalNotice.current()
        FieldDetailContent(
            state,
            selection,
            viewModel::onMapTap,
            viewModel::select,
            viewModel.mapViewport,
            onOpenMap,
            onAddSector,
            onEditSector = { sector ->
                viewModel.clearSectorAdminStatus()
                editingSector = sector
            },
            onDeleteSector = { sector ->
                viewModel.clearSectorAdminStatus()
                deletingSector = sector
            },
            onArchiveSector = { sector ->
                viewModel.clearSectorAdminStatus()
                archivingSector = sector
            },
            onSplitSector = onSplitSector,
            onSplitSurface = onSplitSurface,
            onEditSharedBoundary = onEditSharedBoundary,
            onBack,
            onEdit,
            onEditBoundary,
            onOpenRainfall,
            onOpenLivestock = onOpenLivestock,
            onOpenSectorLivestock = onOpenSectorLivestock,
            sectorNotice = sectorNotice,
            onPostponeSectorNotice = viewModel::postponeSectorNotice,
            onDismissSectorNotice = viewModel::dismissSectorNotice,
            livestockNotice = livestockNotice,
            livestockNoticeDismissError = livestockNoticeDismissError,
            onRegisterLivestock = onRegisterLivestock,
            onPostponeLivestockNotice = viewModel::postponeLivestockNotice,
            onDismissLivestockNotice = viewModel::dismissLivestockNotice,
            archivedSectors = archivedSectors,
            onOpenArchivedSectors = { showArchivedSectors = true },
        )
    }
    val currentItem = (state as? LoadState.Content)?.value
    editingSector?.let { sector ->
        currentItem?.let { item ->
            SectorEditDialog(
                sector = sector,
                fieldClassification = item.classification,
                saving = adminStatus.saving,
                failureText = adminFailure,
                onDismiss = {
                    editingSector = null
                    viewModel.clearSectorAdminStatus()
                },
                onConfirm = { classification, name ->
                    viewModel.updateSector(sector.id, classification, name)
                },
                onEditMap = {
                    editingSector = null
                    onEditSectorMap(sector)
                },
            )
        }
    }
    deletingSector?.let { sector ->
        BoundaryConfirmationDialog(
            title = stringResource(R.string.sector_delete_title),
            body =
                stringResource(
                    R.string.sector_delete_body,
                    sector.name?.value ?: stringResource(R.string.sector_unnamed),
                ),
            confirmLabel = stringResource(R.string.sector_delete_confirm),
            dismissLabel = stringResource(R.string.boundary_cancel),
            onConfirm = {
                deletingSector = null
                viewModel.deleteSector(sector.id)
            },
            onDismiss = { deletingSector = null },
        )
    }
    archivingSector?.let { sector ->
        BoundaryConfirmationDialog(
            title = stringResource(R.string.sector_archive_title),
            body = stringResource(R.string.sector_archive_body),
            confirmLabel = stringResource(R.string.sector_archive_confirm),
            dismissLabel = stringResource(R.string.boundary_cancel),
            onConfirm = {
                archivingSector = null
                viewModel.archiveSector(sector.id)
            },
            onDismiss = { archivingSector = null },
        )
    }
}

@Composable
private fun adminFailureText(status: SectorAdminStatus): String? =
    when {
        status.livestockHeadRemaining -> {
            stringResource(R.string.sector_problem_livestock_head_remaining)
        }

        status.livestockHistory -> {
            stringResource(R.string.sector_problem_livestock_history)
        }

        status.failed -> {
            stringResource(R.string.sector_admin_error)
        }

        else -> {
            null
        }
    }

@Suppress("LongParameterList", "LongMethod") // Screen state plus navigation callbacks for the loaded detail.
@Composable
private fun FieldDetailContent(
    state: LoadState<FieldListItem>,
    selection: SectorSelection,
    onMapTap: (GeoPoint) -> Unit,
    onSelect: (SectorSelection) -> Unit,
    mapViewport: SectorMapViewport,
    onOpenMap: () -> Unit,
    onAddSector: () -> Unit,
    onEditSector: (FieldSector) -> Unit,
    onDeleteSector: (FieldSector) -> Unit,
    onArchiveSector: (FieldSector) -> Unit,
    onSplitSector: (FieldSector) -> Unit,
    onSplitSurface: () -> Unit,
    onEditSharedBoundary: (FieldSector) -> Unit,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onEditBoundary: () -> Unit,
    onOpenRainfall: (() -> Unit)?,
    onOpenLivestock: (() -> Unit)?,
    onOpenSectorLivestock: ((FieldSector) -> Unit)?,
    sectorNotice: FieldSectorNoticeState,
    onPostponeSectorNotice: () -> Unit,
    onDismissSectorNotice: () -> Unit,
    livestockNotice: LivestockFieldNotice?,
    livestockNoticeDismissError: Boolean,
    onRegisterLivestock: (() -> Unit)?,
    onPostponeLivestockNotice: () -> Unit,
    onDismissLivestockNotice: () -> Unit,
    archivedSectors: List<FieldSector>,
    onOpenArchivedSectors: () -> Unit,
) {
    when (val current = state) {
        LoadState.Loading -> {
            AgroDelayedLoading(stringResource(R.string.loading)) { AgroDetailSkeleton() }
        }

        LoadState.Empty -> {
            AgroEmptyState(
                title = stringResource(R.string.field_not_found_error),
                body = stringResource(R.string.field_not_found_body),
                icon = AgroIcons.LandPlot,
                action = {
                    AgroSecondaryButton(
                        stringResource(R.string.action_back),
                        onBack,
                        icon = AgroIcons.Back,
                    )
                },
            )
        }

        LoadState.Error -> {
            AgroErrorState(
                stringResource(R.string.fields_load_error),
                stringResource(R.string.load_error_body),
            )
        }

        is LoadState.Content -> {
            val item = current.value
            Text(
                text = item.name,
                modifier = Modifier.semantics { heading() },
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.headlineLarge,
            )
            AgroCard {
                DetailValue(
                    stringResource(R.string.field_detail_area_label),
                    stringResource(R.string.field_area_value, item.area.displayText()),
                )
                AgroDivider(Modifier.padding(vertical = AgroSpacing.sm))
                DetailValue(
                    stringResource(R.string.field_detail_classification_label),
                    classificationLabel(item.classification),
                )
            }
            FieldInlineNoticeSlot(
                sectorNotice = sectorNotice,
                sectorActions =
                    FieldSectorNoticeActions(
                        onDelimitSectors = onAddSector,
                        onPostpone = onPostponeSectorNotice,
                        onDismiss = onDismissSectorNotice,
                        onEditBoundary = onEditBoundary,
                    ),
                livestockNotice = livestockNotice,
                livestockDismissError = livestockNoticeDismissError,
                onLivestockPrimary = { notice ->
                    startLivestockRegistration(notice, onRegisterLivestock, onAddSector)
                },
                onLivestockLater = onPostponeLivestockNotice,
                onLivestockDismissForever = onDismissLivestockNotice,
            )
            val supportsLivestock = item.classification != FieldClassification.AGRICULTURAL
            if (supportsLivestock && onOpenLivestock != null) {
                AgroTonalButton(
                    text = stringResource(R.string.field_activity_livestock),
                    onClick = onOpenLivestock,
                    icon = AgroIcons.Sprout,
                )
            }
            FieldSectorMapSection(item, selection, mapViewport, onMapTap, onOpenMap)
            if (item.boundary != null) {
                SectorDistributionSection(
                    item,
                    selection,
                    onSelect,
                    onEditSector = onEditSector,
                    onDeleteSector = onDeleteSector,
                    onSplitSector = onSplitSector,
                    onSplitSurface = onSplitSurface,
                    onEditSharedBoundary = onEditSharedBoundary,
                    onArchiveSector = onArchiveSector,
                    onOpenSectorLivestock = onOpenSectorLivestock.takeIf { supportsLivestock },
                )
                AgroTonalButton(
                    text = stringResource(R.string.field_sector_add),
                    onClick = onAddSector,
                    icon = AgroIcons.Add,
                )
            }
            ArchivedSectorsLink(archivedSectors = archivedSectors, onClick = onOpenArchivedSectors)
            BoundaryDetailCard(item.boundary, onEditBoundary)
            if (onOpenRainfall != null) FieldRainfallLink(onOpenRainfall)
            AgroPrimaryButton(
                stringResource(R.string.action_edit),
                onEdit,
                icon = AgroIcons.Edit,
            )
        }
    }
}

/** Discreet entry to the archived sectors list; it stays hidden while the field has no archived sectors. */
@Composable
internal fun ArchivedSectorsLink(
    archivedSectors: List<FieldSector>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (archivedSectors.isEmpty()) return
    AgroTextButton(
        text = stringResource(R.string.sector_archived_title),
        onClick = onClick,
        modifier = modifier,
        icon = AgroIcons.Clock,
    )
}

@Composable
private fun FieldRainfallLink(onOpenRainfall: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = AgroSpacing.primaryControlHeight)
            .clickable(role = Role.Button, onClick = onOpenRainfall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
    ) {
        Icon(painterResource(AgroIcons.Rain), contentDescription = null)
        Text(stringResource(R.string.rain_title), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Icon(painterResource(AgroIcons.ChevronRight), contentDescription = null)
    }
}

@Composable
private fun BoundaryDetailCard(
    boundary: FieldBoundary?,
    onEditBoundary: () -> Unit,
) {
    AgroCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
        ) {
            Icon(
                painter = painterResource(AgroIcons.LandPlot),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                stringResource(R.string.field_boundary_section_title),
                modifier = Modifier.semantics { heading() },
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.titleMedium,
            )
        }
        if (boundary == null) {
            Text(
                stringResource(R.string.field_boundary_none),
                modifier = Modifier.padding(top = AgroSpacing.xs, bottom = AgroSpacing.xs),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            BoundaryFacts(boundary, Modifier.padding(top = AgroSpacing.xs, bottom = AgroSpacing.xs))
        }
        AgroTonalButton(
            text =
                stringResource(
                    if (boundary == null) R.string.field_boundary_add else R.string.field_boundary_edit,
                ),
            onClick = onEditBoundary,
            icon = AgroIcons.Map,
        )
        Text(
            stringResource(R.string.boundary_disclaimer),
            modifier = Modifier.padding(top = AgroSpacing.xs),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun DetailValue(
    label: String,
    value: String,
) {
    Column(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(value, color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleLarge)
    }
}

@Suppress("LongParameterList", "LongMethod") // Quick edits and an entry into geometry editing.
@Composable
private fun SectorEditDialog(
    sector: FieldSector,
    fieldClassification: FieldClassification,
    saving: Boolean,
    failureText: String?,
    onDismiss: () -> Unit,
    onConfirm: (SectorClassification, String) -> Unit,
    onEditMap: () -> Unit,
) {
    val allowed = remember(fieldClassification) { allowedSectorClassifications(fieldClassification) }
    var classification by remember(sector.id) { mutableStateOf(sector.classification) }
    var name by remember(sector.id) { mutableStateOf(sector.name?.value.orEmpty()) }
    val unchanged = classification == sector.classification && name == sector.name?.value.orEmpty()
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(R.string.sector_edit_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
            ) {
                AgroTonalButton(
                    text = stringResource(R.string.sector_edit_map),
                    onClick = onEditMap,
                    icon = AgroIcons.Map,
                    enabled = !saving && unchanged,
                )
                allowed.forEach { option ->
                    ClassificationOption(
                        classification = option,
                        selected = classification == option,
                        enabled = !saving,
                        onSelect = { classification = option },
                    )
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (!saving) name = it },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !saving,
                    singleLine = true,
                    label = { Text(stringResource(R.string.sector_editor_name_label)) },
                )
                failureText?.let { message ->
                    Text(
                        message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            AgroPrimaryButton(
                text = stringResource(R.string.sector_edit_save),
                onClick = { onConfirm(classification, name) },
                enabled = !saving && classification in allowed,
                loading = saving,
            )
        },
        dismissButton = {
            AgroTextButton(
                text = stringResource(R.string.boundary_cancel),
                onClick = onDismiss,
                enabled = !saving,
            )
        },
    )
}
