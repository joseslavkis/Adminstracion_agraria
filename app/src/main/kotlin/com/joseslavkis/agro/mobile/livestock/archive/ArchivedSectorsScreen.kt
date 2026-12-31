@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.livestock.archive

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroCard
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreenHeader
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
import com.joseslavkis.agro.mobile.fields.BoundaryConfirmationDialog
import com.joseslavkis.agro.mobile.fields.categoryLabelRes
import com.joseslavkis.agro.mobile.fields.formatSectorArea
import com.joseslavkis.agro.mobile.livestock.history.LivestockHistoryScreen
import com.joseslavkis.agro.mobile.livestock.history.LivestockHistoryViewModel

/**
 * Discreet historical view of archived sectors; it only renders the archived list passed by the field detail, so
 * archived records never mix with active sectors. When [historyViewModelFactory] is absent the conserved sector data
 * stays visible with a brief note instead of movements.
 */
@Composable
fun ArchivedSectorsScreen(
    archivedSectors: List<FieldSector>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    historyViewModelFactory: ((SectorId) -> LivestockHistoryViewModel)? = null,
    onDeleteArchived: (suspend (SectorId) -> SectorSaveResult)? = null,
) {
    var selectedSectorId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = selectedSectorId?.let { raw -> archivedSectors.firstOrNull { it.id.value == raw } }
    BackHandler { if (selected != null) selectedSectorId = null else onBack() }
    if (selected == null) {
        val deletion = onDeleteArchived?.let { delete -> viewModel { ArchivedSectorDeletionViewModel(delete) } }
        ArchivedSectorList(
            archivedSectors = archivedSectors,
            onBack = onBack,
            onViewMovements = { sector -> selectedSectorId = sector.id.value },
            modifier = modifier,
            deletion = deletion,
        )
    } else {
        ArchivedSectorDetail(
            sector = selected,
            onBack = { selectedSectorId = null },
            historyViewModelFactory = historyViewModelFactory,
            modifier = modifier,
        )
    }
}

@Composable
private fun ArchiveDeletionFeedback(
    deletion: ArchivedSectorDeletionViewModel,
    snackbar: SnackbarHostState,
) {
    val status by deletion.status.collectAsStateWithLifecycle()
    val message =
        when (status) {
            ArchivedSectorDeletionViewModel.Status.PROTECTED -> {
                stringResource(R.string.sector_archived_delete_protected)
            }

            ArchivedSectorDeletionViewModel.Status.FAILED -> {
                stringResource(R.string.sector_archived_delete_failed)
            }

            else -> {
                null
            }
        }
    LaunchedEffect(status) {
        if (message != null) {
            snackbar.showSnackbar(message)
            deletion.clearStatus()
        }
    }
}

@Composable
private fun ArchivedSectorList(
    archivedSectors: List<FieldSector>,
    onBack: () -> Unit,
    onViewMovements: (FieldSector) -> Unit,
    modifier: Modifier = Modifier,
    deletion: ArchivedSectorDeletionViewModel?,
) {
    val scheme = MaterialTheme.colorScheme
    val snackbar = remember { SnackbarHostState() }
    if (deletion != null) ArchiveDeletionFeedback(deletion, snackbar)
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = scheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).background(scheme.background),
            contentPadding = PaddingValues(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.md),
            verticalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
        ) {
            item("header") {
                AgroScreenHeader(
                    title = stringResource(R.string.sector_archived_title),
                    onBack = onBack,
                    backLabel = stringResource(R.string.action_back),
                )
            }
            if (archivedSectors.isEmpty()) {
                item("empty") {
                    Text(
                        stringResource(R.string.sector_archived_empty),
                        color = scheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            } else {
                items(archivedSectors, key = { it.id.value }) { sector ->
                    ArchivedSectorCard(
                        sector,
                        onViewMovements = { onViewMovements(sector) },
                        onDelete = deletion?.let { { it.delete(sector.id) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun ArchivedSectorCard(
    sector: FieldSector,
    onViewMovements: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    AgroCard {
        Column(verticalArrangement = Arrangement.spacedBy(AgroSpacing.xxs)) {
            val name = sector.name?.value ?: stringResource(R.string.sector_unnamed)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (onDelete != null) {
                    ArchivedSectorDeleteButton(name, onDelete)
                }
            }
            SectorConservedData(sector)
            AgroTextButton(
                text = stringResource(R.string.sector_archived_view_movements),
                onClick = onViewMovements,
            )
        }
    }
}

@Composable
private fun ArchivedSectorDeleteButton(
    name: String,
    onDelete: () -> Unit,
) {
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }
    IconButton(
        onClick = { confirmingDelete = true },
        modifier = Modifier.size(AgroSpacing.minTouchTarget),
    ) {
        Icon(
            painterResource(AgroIcons.Trash),
            contentDescription = stringResource(R.string.sector_archived_delete_label, name),
        )
    }
    if (confirmingDelete) {
        BoundaryConfirmationDialog(
            title = stringResource(R.string.sector_archived_delete_title),
            body = stringResource(R.string.sector_archived_delete_body, name),
            confirmLabel = stringResource(R.string.sector_archived_delete),
            dismissLabel = stringResource(R.string.boundary_cancel),
            onConfirm = {
                confirmingDelete = false
                onDelete()
            },
            onDismiss = { confirmingDelete = false },
        )
    }
}

@Composable
private fun ArchivedSectorDetail(
    sector: FieldSector,
    onBack: () -> Unit,
    historyViewModelFactory: ((SectorId) -> LivestockHistoryViewModel)?,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier.fillMaxSize().background(scheme.background)) {
        AgroScreenHeader(
            title = stringResource(R.string.sector_archived_title),
            onBack = onBack,
            backLabel = stringResource(R.string.action_back),
            modifier = Modifier.padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.xs),
        )
        AgroCard(modifier = Modifier.padding(horizontal = AgroSpacing.screenPadding)) {
            Text(
                sector.name?.value ?: stringResource(R.string.sector_unnamed),
                style = MaterialTheme.typography.titleLarge,
            )
            SectorConservedData(sector, Modifier.padding(top = AgroSpacing.xs))
        }
        if (historyViewModelFactory == null) {
            Text(
                stringResource(R.string.sector_archived_history_unavailable),
                modifier = Modifier.padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.md),
                color = scheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            ArchivedSectorHistory(sector.id, historyViewModelFactory, Modifier.weight(1f))
        }
    }
}

@Composable
private fun ArchivedSectorHistory(
    sectorId: SectorId,
    historyViewModelFactory: (SectorId) -> LivestockHistoryViewModel,
    modifier: Modifier = Modifier,
) {
    val historyViewModel =
        viewModel<LivestockHistoryViewModel>(key = "archived-sector-history-${sectorId.value}") {
            historyViewModelFactory(sectorId)
        }
    LivestockHistoryScreen(
        viewModel = historyViewModel,
        onBack = null,
        modifier = modifier,
    )
}

@Composable
private fun SectorConservedData(
    sector: FieldSector,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(AgroSpacing.xxs)) {
        Text(
            stringResource(categoryLabelRes(sector.classification)),
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            stringResource(R.string.sector_archived_area, formatSectorArea(sector.areaSquareMeters)),
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            stringResource(R.string.sector_archived_note),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
