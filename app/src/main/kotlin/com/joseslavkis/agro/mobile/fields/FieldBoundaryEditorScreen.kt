@file:Suppress("ktlint:standard:function-naming", "TooManyFunctions") // Screen UI pieces share editor state.

package com.joseslavkis.agro.mobile.fields

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroDelayedLoading
import com.joseslavkis.agro.mobile.core.designsystem.AgroDivider
import com.joseslavkis.agro.mobile.core.designsystem.AgroEmptyState
import com.joseslavkis.agro.mobile.core.designsystem.AgroErrorState
import com.joseslavkis.agro.mobile.core.designsystem.AgroFormSkeleton
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroInlineLoading
import com.joseslavkis.agro.mobile.core.designsystem.AgroPrimaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreenHeader
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroTonalButton
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.displayText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import java.io.ByteArrayOutputStream
import java.io.IOException

@Composable
fun FieldBoundaryEditorScreen(
    viewModel: FieldBoundaryEditorViewModel,
    onExit: () -> Unit,
    onBoundaryConfirmed: (FieldBoundary) -> Unit = {},
    onSaved: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val importController = rememberBoundaryImportController(viewModel)
    var showDiscardDialog by rememberSaveable { mutableStateOf(false) }
    val requestExit: () -> Unit = {
        val current = viewModel.uiState.value
        when {
            current.saving -> Unit
            current.isDirty -> showDiscardDialog = true
            else -> onExit()
        }
    }
    BackHandler { requestExit() }
    LaunchedEffect(state.saved) {
        if (state.saved) {
            viewModel.consumeSaved()
            onSaved()
        }
    }
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AgroScreenHeader(
            title =
                stringResource(
                    if (viewModel.isExisting) {
                        R.string.boundary_editor_title_existing
                    } else {
                        R.string.boundary_editor_title_new
                    },
                ),
            onBack = requestExit,
            backLabel = stringResource(R.string.action_back),
            backEnabled = !state.saving,
            modifier = Modifier.padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.xs),
        )
        BoundaryLoadContent(state, viewModel, importController, onBoundaryConfirmed)
    }
    if (showDiscardDialog) {
        BoundaryConfirmationDialog(
            title = stringResource(R.string.boundary_discard_title),
            body = stringResource(R.string.boundary_discard_body),
            confirmLabel = stringResource(R.string.action_discard),
            dismissLabel = stringResource(R.string.action_keep_editing),
            onConfirm = {
                showDiscardDialog = false
                onExit()
            },
            onDismiss = { showDiscardDialog = false },
        )
    }
}

@Composable
private fun BoundaryLoadContent(
    state: BoundaryEditorUiState,
    viewModel: FieldBoundaryEditorViewModel,
    importController: BoundaryImportController,
    onBoundaryConfirmed: (FieldBoundary) -> Unit,
) {
    when (state.loadStatus) {
        BoundaryEditorLoadStatus.LOADING -> {
            BoundaryLoadBox {
                AgroDelayedLoading(stringResource(R.string.loading)) { AgroFormSkeleton() }
            }
        }

        BoundaryEditorLoadStatus.NOT_FOUND -> {
            BoundaryLoadBox {
                AgroEmptyState(
                    title = stringResource(R.string.field_not_found_error),
                    body = stringResource(R.string.field_not_found_body),
                    icon = AgroIcons.LandPlot,
                )
            }
        }

        BoundaryEditorLoadStatus.ERROR -> {
            BoundaryLoadBox {
                AgroErrorState(
                    stringResource(R.string.fields_load_error),
                    stringResource(R.string.load_error_body),
                )
            }
        }

        BoundaryEditorLoadStatus.READY -> {
            BoundaryEditorContent(state, viewModel, importController, onBoundaryConfirmed)
        }
    }
}

@Composable
private fun BoundaryLoadBox(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.md)) {
        content()
    }
}

@Composable
private fun BoundaryEditorContent(
    state: BoundaryEditorUiState,
    viewModel: FieldBoundaryEditorViewModel,
    importController: BoundaryImportController,
    onBoundaryConfirmed: (FieldBoundary) -> Unit,
) {
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    val dialogs = remember { BoundaryDialogController() }
    val scrollState = rememberScrollState()
    LaunchedEffect(state.fitRevision) {
        if (state.fitRevision > 0) scrollState.scrollTo(0)
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val panelMaxHeight = maxHeight * PANEL_MAX_HEIGHT_FRACTION
        Column(Modifier.fillMaxSize()) {
            BoundaryMapPanel(
                state = state,
                onMapReady = { map = it },
                onAddVertex = viewModel::addVertex,
                onSelectVertex = viewModel::selectVertex,
                onCameraIdle = viewModel::onCameraIdle,
                modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = AgroSpacing.screenPadding),
            )
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = panelMaxHeight)
                        .verticalScroll(scrollState)
                        .padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
            ) {
                BoundaryControls(
                    state = state,
                    viewModel = viewModel,
                    map = map,
                    importLoading = importController.loading,
                    onImport = importController.start,
                    onGoTo = { dialogs.showGoTo = true },
                    onShowVertices = { dialogs.showVertices = true },
                    onEditVertex = { dialogs.editingVertexIndex = it },
                    onDeleteExisting = { dialogs.showDelete = true },
                )
            }
            BoundaryConfirmBar(state, viewModel, onBoundaryConfirmed)
        }
    }
    BoundaryDialogHost(state, viewModel, map, dialogs)
}

@Composable
private fun BoundaryDialogHost(
    state: BoundaryEditorUiState,
    viewModel: FieldBoundaryEditorViewModel,
    map: MapLibreMap?,
    dialogs: BoundaryDialogController,
) {
    if (dialogs.showDelete) {
        BoundaryConfirmationDialog(
            title = stringResource(R.string.boundary_delete_existing_title),
            body = stringResource(R.string.boundary_delete_existing_body),
            confirmLabel = stringResource(R.string.boundary_delete_existing_confirm),
            dismissLabel = stringResource(R.string.boundary_cancel),
            onConfirm = {
                dialogs.showDelete = false
                viewModel.clearExisting()
            },
            onDismiss = { dialogs.showDelete = false },
        )
    }
    if (dialogs.showGoTo) {
        GoToCoordinateDialog(map, onDismiss = { dialogs.showGoTo = false })
    }
    if (dialogs.showVertices) {
        VerticesDialog(
            vertices = state.vertices,
            selectedVertex = state.selectedVertex,
            onSelect = viewModel::selectVertex,
            onDismiss = { dialogs.showVertices = false },
        )
    }
    if (dialogs.editingVertexIndex >= 0) {
        EditVertexCoordinateDialog(state, viewModel, dialogs)
    }
    state.importPreview?.let { preview ->
        ImportPreviewDialog(
            preview = preview,
            onConfirm = viewModel::confirmImport,
            onDismiss = viewModel::dismissImportPreview,
        )
    }
    state.importError?.let { problem ->
        ImportErrorDialog(problem = problem, onDismiss = viewModel::dismissImportError)
    }
}

@Composable
private fun GoToCoordinateDialog(
    map: MapLibreMap?,
    onDismiss: () -> Unit,
) {
    val center =
        map?.cameraPosition?.target?.let { target ->
            GeoPoint(latitude = target.latitude, longitude = target.longitude)
        }
    CoordinateDialog(
        title = stringResource(R.string.boundary_goto_title),
        confirmLabel = stringResource(R.string.boundary_goto_confirm),
        initial = center,
        onConfirm = { point ->
            map?.let { active ->
                val zoom = maxOf(active.cameraPosition.zoom, GOTO_MIN_ZOOM)
                active.animateCamera(
                    CameraUpdateFactory.newLatLngZoom(LatLng(point.latitude, point.longitude), zoom),
                    GOTO_ANIMATION_MS,
                )
            }
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

@Composable
private fun EditVertexCoordinateDialog(
    state: BoundaryEditorUiState,
    viewModel: FieldBoundaryEditorViewModel,
    dialogs: BoundaryDialogController,
) {
    val index = dialogs.editingVertexIndex
    val vertex = state.vertices.getOrNull(index) ?: return
    CoordinateDialog(
        title = stringResource(R.string.boundary_vertex_edit_title, index + 1),
        confirmLabel = stringResource(R.string.boundary_edit_vertex_confirm),
        initial = vertex,
        onConfirm = { point ->
            viewModel.moveVertex(index, point)
            dialogs.editingVertexIndex = NO_VERTEX_EDIT
        },
        onDismiss = { dialogs.editingVertexIndex = NO_VERTEX_EDIT },
    )
}

@Suppress("LongParameterList") // Map panel forwards viewer callbacks.
@Composable
private fun BoundaryMapPanel(
    state: BoundaryEditorUiState,
    onMapReady: (MapLibreMap?) -> Unit,
    onAddVertex: (GeoPoint) -> Unit,
    onSelectVertex: (Int?) -> Unit,
    onCameraIdle: (BoundaryEditorCamera) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = MaterialTheme.shapes.medium
    Box(
        modifier =
            modifier
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
    ) {
        FieldBoundaryMap(
            state = state,
            onMapReady = onMapReady,
            onAddVertex = onAddVertex,
            onSelectVertex = onSelectVertex,
            onCameraIdle = onCameraIdle,
            modifier = Modifier.fillMaxSize(),
        )
        val showCrosshair =
            state.mode == BoundaryEditorMode.CROSSHAIR ||
                (state.mode == BoundaryEditorMode.VERTEX && state.selectedVertex != null)
        if (showCrosshair) {
            CrosshairOverlay(Modifier.align(Alignment.Center).fillMaxSize())
        }
        MapAttribution(
            showBaseMap = state.showBaseMap,
            modifier = Modifier.align(Alignment.BottomStart).padding(AgroSpacing.xs),
        )
    }
}

@Composable
private fun CrosshairOverlay(modifier: Modifier = Modifier) {
    val ink = MaterialTheme.colorScheme.primary
    val paper = MaterialTheme.colorScheme.background
    Canvas(modifier.clearAndSetSemantics {}) {
        val arm = CROSSHAIR_ARM_DP.dp.toPx()
        for ((color, width) in listOf(ink to 5.dp, paper to 2.dp)) {
            drawLine(color, center - Offset(arm, 0f), center + Offset(arm, 0f), width.toPx())
            drawLine(color, center - Offset(0f, arm), center + Offset(0f, arm), width.toPx())
        }
    }
}

@Composable
private fun MapAttribution(
    showBaseMap: Boolean,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val label =
        stringResource(
            if (showBaseMap) R.string.boundary_attribution_osm else R.string.boundary_attribution_offline,
        )
    val shape = MaterialTheme.shapes.small
    Surface(
        modifier = modifier.semantics(mergeDescendants = true) {},
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Box(
            modifier =
                Modifier
                    .heightIn(min = AgroSpacing.minTouchTarget)
                    .then(
                        if (showBaseMap) {
                            Modifier.clickable(role = Role.Button) {
                                uriHandler.openUri(OSM_COPYRIGHT_URL)
                            }
                        } else {
                            Modifier
                        },
                    ).padding(horizontal = AgroSpacing.xs),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Suppress("LongParameterList") // Controls compose map, import, dialogs and persistence callbacks.
@Composable
private fun BoundaryControls(
    state: BoundaryEditorUiState,
    viewModel: FieldBoundaryEditorViewModel,
    map: MapLibreMap?,
    importLoading: Boolean,
    onImport: () -> Unit,
    onGoTo: () -> Unit,
    onShowVertices: () -> Unit,
    onEditVertex: (Int) -> Unit,
    onDeleteExisting: () -> Unit,
) {
    BoundaryMetrics(state)
    BoundaryModeSelector(state.mode, viewModel::changeMode)
    Text(
        stringResource(modeHelp(state.mode)),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
    BoundaryVertexActions(state, map, viewModel, onShowVertices, onEditVertex)
    BoundaryToolActions(state, map, importLoading, viewModel, onImport, onGoTo)
    if (viewModel.isExisting && state.hasStoredBoundary) {
        AgroTextButton(
            text = stringResource(R.string.boundary_delete_existing),
            onClick = onDeleteExisting,
            enabled = !state.saving,
            icon = AgroIcons.Trash,
        )
    }
    if (importLoading) {
        AgroInlineLoading(stringResource(R.string.boundary_import_loading))
    }
    Text(
        stringResource(R.string.boundary_disclaimer),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
    )
    Text(
        stringResource(R.string.boundary_base_map_note),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun BoundaryConfirmBar(
    state: BoundaryEditorUiState,
    viewModel: FieldBoundaryEditorViewModel,
    onBoundaryConfirmed: (FieldBoundary) -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
        ) {
            AgroDivider()
            if (state.saveFailed) {
                BoundaryErrorText(stringResource(R.string.boundary_save_error))
            }
            if (viewModel.isExisting) {
                AgroPrimaryButton(
                    text =
                        if (state.saving) {
                            stringResource(R.string.field_saving)
                        } else {
                            stringResource(R.string.boundary_confirm_existing)
                        },
                    onClick = viewModel::saveExisting,
                    enabled = state.canConfirm,
                    loading = state.saving,
                )
            } else {
                AgroPrimaryButton(
                    text = stringResource(R.string.boundary_confirm_new),
                    onClick = { state.boundary?.let(onBoundaryConfirmed) },
                    enabled = state.canConfirm,
                )
            }
        }
    }
}

@Composable
private fun BoundaryMetrics(state: BoundaryEditorUiState) {
    val boundary = state.boundary
    Column(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        when {
            boundary != null -> {
                Text(
                    text = stringResource(R.string.boundary_measured_area, boundary.area.displayText()),
                    modifier = Modifier.semantics { heading() },
                    color = MaterialTheme.colorScheme.onBackground,
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text =
                        stringResource(
                            R.string.boundary_perimeter_and_points,
                            formatMeters(boundary.perimeterMeters),
                            state.vertices.size,
                        ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            state.invalidShape -> {
                Text(
                    text = stringResource(R.string.boundary_measure_invalid_title),
                    modifier = Modifier.semantics { heading() },
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.titleLarge,
                )
                BoundaryErrorText(stringResource(R.string.boundary_measure_invalid_body))
            }

            else -> {
                Text(
                    text = stringResource(R.string.boundary_measure_none),
                    modifier = Modifier.semantics { heading() },
                    color = MaterialTheme.colorScheme.onBackground,
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = stringResource(R.string.boundary_points_progress, state.vertices.size),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        if (state.atMaxVertices) {
            Text(
                text = stringResource(R.string.boundary_points_max, FieldBoundary.MAX_VERTICES),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun BoundaryModeSelector(
    mode: BoundaryEditorMode,
    onChange: (BoundaryEditorMode) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
    ) {
        for (candidate in BoundaryEditorMode.entries) {
            FilterChip(
                selected = mode == candidate,
                onClick = { onChange(candidate) },
                modifier = Modifier.heightIn(min = AgroSpacing.minTouchTarget),
                label = { Text(stringResource(modeLabel(candidate))) },
            )
        }
    }
}

@Composable
private fun BoundaryVertexActions(
    state: BoundaryEditorUiState,
    map: MapLibreMap?,
    viewModel: FieldBoundaryEditorViewModel,
    onShowVertices: () -> Unit,
    onEditVertex: (Int) -> Unit,
) {
    if (state.mode == BoundaryEditorMode.CROSSHAIR) {
        CrosshairAddAction(state, map, viewModel)
    }
    if (state.mode == BoundaryEditorMode.VERTEX) {
        val selected = state.selectedVertex
        if (selected != null) {
            SelectedVertexActions(state, selected, map, viewModel, onEditVertex)
        }
        if (state.vertices.isNotEmpty()) {
            AgroTextButton(
                text = stringResource(R.string.boundary_vertices_list, state.vertices.size),
                onClick = onShowVertices,
                enabled = !state.saving,
                icon = AgroIcons.Map,
            )
        }
    }
}

@Composable
private fun CrosshairAddAction(
    state: BoundaryEditorUiState,
    map: MapLibreMap?,
    viewModel: FieldBoundaryEditorViewModel,
) {
    AgroTonalButton(
        text = stringResource(R.string.boundary_add_at_crosshair),
        onClick = {
            map?.cameraPosition?.target?.let { target ->
                viewModel.addVertex(GeoPoint(latitude = target.latitude, longitude = target.longitude))
            }
        },
        enabled = map != null && state.canAddVertex && !state.saving,
        icon = AgroIcons.Add,
    )
}

@Composable
private fun SelectedVertexActions(
    state: BoundaryEditorUiState,
    selected: Int,
    map: MapLibreMap?,
    viewModel: FieldBoundaryEditorViewModel,
    onEditVertex: (Int) -> Unit,
) {
    state.vertices.getOrNull(selected)?.let { vertex ->
        Text(
            text =
                stringResource(
                    R.string.boundary_selected_vertex,
                    selected + 1,
                    formatCoordinate(vertex.latitude),
                    formatCoordinate(vertex.longitude),
                ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
    ) {
        AgroTonalButton(
            text = stringResource(R.string.boundary_move_to_crosshair),
            onClick = {
                map?.cameraPosition?.target?.let { target ->
                    val point = GeoPoint(latitude = target.latitude, longitude = target.longitude)
                    viewModel.moveSelectedVertex(point)
                }
            },
            enabled = map != null && !state.saving,
        )
        AgroTextButton(
            text = stringResource(R.string.boundary_edit_vertex_coordinates),
            onClick = { onEditVertex(selected) },
            enabled = !state.saving,
            icon = AgroIcons.Edit,
        )
        AgroTextButton(
            text = stringResource(R.string.boundary_delete_vertex),
            onClick = viewModel::deleteSelectedVertex,
            enabled = !state.saving,
            icon = AgroIcons.Trash,
        )
    }
}

@Suppress("LongParameterList") // Tool actions share mode, map and dialog callbacks.
@Composable
private fun BoundaryToolActions(
    state: BoundaryEditorUiState,
    map: MapLibreMap?,
    importLoading: Boolean,
    viewModel: FieldBoundaryEditorViewModel,
    onImport: () -> Unit,
    onGoTo: () -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
    ) {
        AgroTextButton(
            text = stringResource(R.string.boundary_undo),
            onClick = viewModel::undo,
            enabled = state.canUndo && !state.saving,
            icon = AgroIcons.Undo,
        )
        AgroTextButton(
            text = stringResource(R.string.boundary_zoom_in),
            onClick = { map?.animateCamera(CameraUpdateFactory.zoomIn()) },
            enabled = map != null,
        )
        AgroTextButton(
            text = stringResource(R.string.boundary_zoom_out),
            onClick = { map?.animateCamera(CameraUpdateFactory.zoomOut()) },
            enabled = map != null,
        )
        AgroTextButton(
            text = stringResource(R.string.boundary_goto_coordinates),
            onClick = onGoTo,
            enabled = map != null,
            icon = AgroIcons.Locate,
        )
        AgroTonalButton(
            text = stringResource(R.string.boundary_import),
            onClick = onImport,
            enabled = !state.saving && !importLoading,
            icon = AgroIcons.Upload,
        )
    }
    FilterChip(
        selected = state.showBaseMap,
        onClick = viewModel::toggleBaseMap,
        modifier = Modifier.heightIn(min = AgroSpacing.minTouchTarget),
        label = { Text(stringResource(R.string.boundary_base_map_toggle)) },
    )
}

@Composable
private fun BoundaryErrorText(text: String) {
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
private fun rememberBoundaryImportController(viewModel: FieldBoundaryEditorViewModel): BoundaryImportController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loading by rememberSaveable { mutableStateOf(false) }
    val openDocument =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                loading = true
                scope.launch {
                    val result = readBoundaryFile(context, uri)
                    loading = false
                    when (result) {
                        is BoundaryFileRead.Success -> viewModel.previewImport(result.name, result.bytes)
                        is BoundaryFileRead.Failure -> viewModel.reportImportProblem(result.problem)
                    }
                }
            }
        }
    return BoundaryImportController(
        start = { openDocument.launch(IMPORT_MIME_TYPES) },
        loading = loading,
    )
}

private fun modeLabel(mode: BoundaryEditorMode): Int =
    when (mode) {
        BoundaryEditorMode.EXPLORE -> R.string.boundary_mode_explore
        BoundaryEditorMode.CROSSHAIR -> R.string.boundary_mode_crosshair
        BoundaryEditorMode.TAP -> R.string.boundary_mode_tap
        BoundaryEditorMode.VERTEX -> R.string.boundary_mode_vertex
    }

private fun modeHelp(mode: BoundaryEditorMode): Int =
    when (mode) {
        BoundaryEditorMode.EXPLORE -> R.string.boundary_help_explore
        BoundaryEditorMode.CROSSHAIR -> R.string.boundary_help_crosshair
        BoundaryEditorMode.TAP -> R.string.boundary_help_tap
        BoundaryEditorMode.VERTEX -> R.string.boundary_help_vertex
    }

private class BoundaryImportController(
    val start: () -> Unit,
    val loading: Boolean,
)

private class BoundaryDialogController {
    var showDelete by mutableStateOf(false)
    var showGoTo by mutableStateOf(false)
    var showVertices by mutableStateOf(false)
    var editingVertexIndex by mutableStateOf(NO_VERTEX_EDIT)
}

private sealed interface BoundaryFileRead {
    data class Success(
        val name: String,
        val bytes: ByteArray,
    ) : BoundaryFileRead

    data class Failure(
        val problem: BoundaryImportProblem,
    ) : BoundaryFileRead
}

private suspend fun readBoundaryFile(
    context: Context,
    uri: Uri,
): BoundaryFileRead =
    withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            val name = boundaryFileName(resolver, uri)
            val stream = resolver.openInputStream(uri)
            if (stream == null) {
                BoundaryFileRead.Failure(BoundaryImportProblem.READ_FAILED)
            } else {
                stream.use { input ->
                    readBounded(input, name)
                }
            }
        } catch (_: IOException) {
            BoundaryFileRead.Failure(BoundaryImportProblem.READ_FAILED)
        } catch (_: SecurityException) {
            BoundaryFileRead.Failure(BoundaryImportProblem.READ_FAILED)
        }
    }

private fun boundaryFileName(
    resolver: android.content.ContentResolver,
    uri: Uri,
): String =
    runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: DEFAULT_BOUNDARY_FILE_NAME

private fun readBounded(
    input: java.io.InputStream,
    name: String,
): BoundaryFileRead {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(READ_BUFFER_BYTES)
    var total = 0
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        total += read
        if (total > MAX_BOUNDARY_IMPORT_BYTES) {
            return BoundaryFileRead.Failure(BoundaryImportProblem.TOO_LARGE)
        }
        output.write(buffer, 0, read)
    }
    return BoundaryFileRead.Success(name, output.toByteArray())
}

private const val OSM_COPYRIGHT_URL = "https://www.openstreetmap.org/copyright"
private const val DEFAULT_BOUNDARY_FILE_NAME = "perimetro"
private const val READ_BUFFER_BYTES = 8_192
private const val CROSSHAIR_ARM_DP = 13
private const val GOTO_MIN_ZOOM = 15.0
private const val GOTO_ANIMATION_MS = 300
private const val PANEL_MAX_HEIGHT_FRACTION = 0.42f
private const val NO_VERTEX_EDIT = -1
private val IMPORT_MIME_TYPES =
    arrayOf(
        "application/json",
        "application/geo+json",
        "application/vnd.google-earth.kml+xml",
        "application/xml",
        "text/xml",
        "text/plain",
        "application/octet-stream",
    )
