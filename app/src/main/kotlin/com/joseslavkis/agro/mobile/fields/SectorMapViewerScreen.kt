@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.fields

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroDelayedLoading
import com.joseslavkis.agro.mobile.core.designsystem.AgroDetailSkeleton
import com.joseslavkis.agro.mobile.core.designsystem.AgroEmptyState
import com.joseslavkis.agro.mobile.core.designsystem.AgroErrorState
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreenHeader
import com.joseslavkis.agro.mobile.core.designsystem.AgroSecondaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroTonalButton
import com.joseslavkis.agro.mobile.core.designsystem.rememberAgroReduceMotion
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSectorDistribution
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.livestock.SectorLivestockStock

@Suppress("LongParameterList") // Explicit routes for the expanded map's editing actions.
@Composable
fun SectorMapViewerScreen(
    viewModel: FieldDetailViewModel,
    onBack: () -> Unit,
    onEditBoundary: () -> Unit,
    modifier: Modifier = Modifier,
    onAddSector: () -> Unit = {},
    onEditSector: (FieldSector) -> Unit = {},
    livestockActions: MapLivestockActions? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    val sectorStock by viewModel.sectorStock.collectAsStateWithLifecycle()
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AgroScreenHeader(
            title = stringResource(R.string.sector_viewer_title),
            onBack = onBack,
            backLabel = stringResource(R.string.field_sector_map_collapse),
            modifier = Modifier.padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.xs),
        )
        when (val current = state) {
            LoadState.Loading -> {
                Box(Modifier.weight(1f).fillMaxWidth().padding(AgroSpacing.screenPadding)) {
                    AgroDelayedLoading(stringResource(R.string.loading)) { AgroDetailSkeleton() }
                }
            }

            LoadState.Empty -> {
                Box(Modifier.weight(1f).fillMaxWidth().padding(AgroSpacing.screenPadding)) {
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
            }

            LoadState.Error -> {
                Box(Modifier.weight(1f).fillMaxWidth().padding(AgroSpacing.screenPadding)) {
                    AgroErrorState(
                        stringResource(R.string.fields_load_error),
                        stringResource(R.string.load_error_body),
                    )
                }
            }

            is LoadState.Content -> {
                ViewerMapContent(
                    item = current.value,
                    selection = selection,
                    viewport = viewModel.mapViewport,
                    onSectorTap = viewModel::onMapTap,
                    onEditBoundary = onEditBoundary,
                    onAddSector = onAddSector,
                    onEditSector = onEditSector,
                    onSelect = viewModel::select,
                    sectorStock = sectorStock,
                    livestockActions = livestockActions,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Suppress("LongMethod", "LongParameterList") // Full-screen read-only map wires controls and contextual panel together.
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ViewerMapContent(
    item: FieldListItem,
    selection: SectorSelection,
    viewport: SectorMapViewport,
    onSectorTap: (GeoPoint) -> Unit,
    onEditBoundary: () -> Unit,
    onAddSector: () -> Unit,
    onEditSector: (FieldSector) -> Unit,
    onSelect: (SectorSelection) -> Unit,
    sectorStock: Map<SectorId, SectorLivestockStock>,
    livestockActions: MapLivestockActions?,
    modifier: Modifier = Modifier,
) {
    val boundary = item.boundary
    if (boundary == null) {
        Box(modifier.fillMaxWidth().padding(AgroSpacing.screenPadding)) {
            AgroEmptyState(
                title = stringResource(R.string.sector_viewer_no_boundary),
                body = stringResource(R.string.field_boundary_none),
                icon = AgroIcons.LandPlot,
            )
        }
        return
    }
    val reduceMotion = rememberAgroReduceMotion()
    val online = rememberNetworkAvailable()
    var layerName by rememberSaveable { mutableStateOf(BoundaryBaseLayer.DEFAULT.name) }
    val layer = BoundaryBaseLayer.fromName(layerName)
    val effectiveLayer = BoundaryMapLayers.effectiveLayer(layer, online)
    var showSectors by rememberSaveable { mutableStateOf(true) }
    var fitRevision by rememberSaveable { mutableIntStateOf(0) }
    var imageryFailed by remember { mutableStateOf(false) }
    LaunchedEffect(layer, online) {
        imageryFailed = false
    }
    Column(modifier) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            ReadOnlySectorMap(
                boundary = boundary,
                sectors = item.sectors,
                distribution = item.distribution,
                selection = selection,
                viewport = viewport,
                showSectors = showSectors,
                baseLayer = layer,
                online = online,
                reduceMotion = reduceMotion,
                fitRevision = fitRevision,
                onSectorTap = onSectorTap,
                onImageryError = { imageryFailed = true },
                modifier = Modifier.matchParentSize(),
            )
        }
        val panelHeight = (LocalConfiguration.current.screenHeightDp * VIEWER_PANEL_HEIGHT_FRACTION).dp
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.heightIn(max = panelHeight)) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
            ) {
                SectorViewerControls(
                    layer = layer,
                    showSectors = showSectors,
                    fieldSelected = selection == SectorSelection.Field,
                    onCycleLayer = { layerName = nextSectorMapLayer(layer).name },
                    onToggleSectors = { showSectors = !showSectors },
                    onCenter = { fitRevision++ },
                    onSelectField = { onSelect(SectorSelection.Field) },
                    onEditBoundary = onEditBoundary,
                    onAddSector = onAddSector,
                )
                when {
                    !online && layer.usesRaster -> {
                        Text(
                            stringResource(R.string.boundary_offline_notice),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }

                    online && imageryFailed && layer.usesRaster -> {
                        Text(
                            stringResource(R.string.boundary_imagery_error),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                if (selection is SectorSelection.Ambiguous) {
                    Text(
                        stringResource(R.string.field_sector_selection_ambiguous),
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                val measured = item.distribution as? FieldSectorDistribution.Measured
                val selected =
                    (selection as? SectorSelection.Sector)?.let { active ->
                        item.sectors.firstOrNull { it.id == active.id }
                    }
                if (measured != null) {
                    SectorSelectionPanel(
                        item,
                        measured,
                        selection,
                        onEditSector = selected?.let { sector -> { onEditSector(sector) } },
                        stockBySector = sectorStock,
                        livestockActions = livestockActions,
                        onSelect = onSelect,
                    )
                }
                MapAttribution(layer = effectiveLayer)
            }
        }
    }
}

@Suppress("LongParameterList") // Explicit controls for the expanded map toolbar.
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SectorViewerControls(
    layer: BoundaryBaseLayer,
    showSectors: Boolean,
    fieldSelected: Boolean,
    onCycleLayer: () -> Unit,
    onToggleSectors: () -> Unit,
    onCenter: () -> Unit,
    onSelectField: () -> Unit,
    onEditBoundary: () -> Unit,
    onAddSector: () -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
    ) {
        AgroTonalButton(
            text = stringResource(R.string.sector_viewer_layer, stringResource(layer.labelRes)),
            onClick = onCycleLayer,
            icon = AgroIcons.Map,
        )
        AgroTonalButton(
            text =
                stringResource(
                    if (showSectors) R.string.sector_viewer_hide_sectors else R.string.sector_viewer_show_sectors,
                ),
            onClick = onToggleSectors,
            icon = AgroIcons.LandPlot,
        )
        AgroTonalButton(
            text = stringResource(R.string.sector_viewer_center),
            onClick = onCenter,
            icon = AgroIcons.Locate,
        )
        AgroTonalButton(
            text = stringResource(R.string.sector_viewer_select_field),
            onClick = onSelectField,
            enabled = !fieldSelected,
            icon = AgroIcons.LandPlot,
        )
        AgroTextButton(
            text = stringResource(R.string.sector_viewer_edit_boundary),
            onClick = onEditBoundary,
            icon = AgroIcons.Edit,
        )
        AgroTextButton(
            text = stringResource(R.string.field_sector_add),
            onClick = onAddSector,
            icon = AgroIcons.Add,
        )
    }
}

internal fun nextSectorMapLayer(layer: BoundaryBaseLayer): BoundaryBaseLayer {
    val entries = BoundaryBaseLayer.entries
    return entries[(layer.ordinal + 1) % entries.size]
}

private const val VIEWER_PANEL_HEIGHT_FRACTION = 0.45f
