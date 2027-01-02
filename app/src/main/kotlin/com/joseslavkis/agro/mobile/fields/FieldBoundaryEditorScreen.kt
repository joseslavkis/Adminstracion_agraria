@file:Suppress("ktlint:standard:function-naming", "TooManyFunctions") // Screen UI pieces share editor state.

package com.joseslavkis.agro.mobile.fields

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Handler
import android.os.Looper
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroDelayedLoading
import com.joseslavkis.agro.mobile.core.designsystem.AgroDivider
import com.joseslavkis.agro.mobile.core.designsystem.AgroEmptyState
import com.joseslavkis.agro.mobile.core.designsystem.AgroErrorState
import com.joseslavkis.agro.mobile.core.designsystem.AgroFormSkeleton
import com.joseslavkis.agro.mobile.core.designsystem.AgroIcons
import com.joseslavkis.agro.mobile.core.designsystem.AgroPrimaryButton
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreenHeader
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTonalButton
import com.joseslavkis.agro.mobile.core.designsystem.rememberAgroReduceMotion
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

@Suppress("LongMethod") // Back and discard policy span the map and its dialogs.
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
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    val requestExit: () -> Unit = {
        val current = viewModel.uiState.value
        when {
            current.saving -> Unit
            fullscreen -> fullscreen = false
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
        if (!fullscreen || state.loadStatus != BoundaryEditorLoadStatus.READY) {
            val backLabel = if (fullscreen) R.string.map_exit_fullscreen else R.string.action_back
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
                backLabel = stringResource(backLabel),
                backEnabled = !state.saving,
                modifier = Modifier.padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.xs),
            )
        }
        BoundaryLoadContent(state, viewModel, importController, onBoundaryConfirmed, fullscreen) {
            fullscreen = !fullscreen
        }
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
    if (state.wholeFieldAdjustment != null) {
        WholeFieldAdjustmentDialog(
            onConfirm = viewModel::confirmWholeFieldAdjustment,
            onDismiss = viewModel::cancelWholeFieldAdjustment,
        )
    } else if (state.blockedSectors.isNotEmpty()) {
        SectorConflictDialog(
            title = stringResource(R.string.boundary_sector_conflict_title),
            body = stringResource(R.string.boundary_sector_conflict_body),
            advice = stringResource(R.string.boundary_sector_conflict_advice),
            sectors = state.blockedSectors,
            onDismiss = viewModel::dismissBlockedSectors,
        )
    }
}

@Suppress("LongParameterList") // Keep the same map host while the header is hidden.
@Composable
private fun BoundaryLoadContent(
    state: BoundaryEditorUiState,
    viewModel: FieldBoundaryEditorViewModel,
    importController: BoundaryImportController,
    onBoundaryConfirmed: (FieldBoundary) -> Unit,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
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
            BoundaryEditorContent(
                state,
                viewModel,
                importController,
                onBoundaryConfirmed,
                fullscreen,
                onToggleFullscreen,
            )
        }
    }
}

@Composable
private fun BoundaryLoadBox(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.md)) {
        content()
    }
}

@Suppress("LongMethod", "CyclomaticComplexMethod", "LongParameterList") // Overlays and sheets share one editor state.
@Composable
private fun BoundaryEditorContent(
    state: BoundaryEditorUiState,
    viewModel: FieldBoundaryEditorViewModel,
    importController: BoundaryImportController,
    onBoundaryConfirmed: (FieldBoundary) -> Unit,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
) {
    val context = LocalContext.current
    val cameraMemory = remember(context) { BoundaryCameraMemory(context) }
    val startCamera =
        remember {
            val restored = viewModel.uiState.value.camera
            if (restored != BoundaryEditorCamera.Default) restored else cameraMemory.read() ?: restored
        }
    val reduceMotion = rememberAgroReduceMotion()
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    val dialogs = remember { BoundaryDialogController() }
    var layerName by rememberSaveable { mutableStateOf(BoundaryBaseLayer.DEFAULT.name) }
    val selectedLayer = BoundaryBaseLayer.fromName(layerName)
    val online = rememberNetworkAvailable()
    var imageryFailed by remember { mutableStateOf(false) }
    var showLayers by rememberSaveable { mutableStateOf(false) }
    var showMenu by rememberSaveable { mutableStateOf(false) }
    val crosshairVisible = state.drawing || state.crosshair
    LaunchedEffect(selectedLayer, online) {
        imageryFailed = false
    }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            FieldBoundaryMap(
                state = state,
                baseLayer = selectedLayer,
                online = online,
                startCamera = startCamera,
                reduceMotion = reduceMotion,
                onMapReady = { map = it },
                onSelectVertex = viewModel::selectVertex,
                onSelectEdges = viewModel::selectEdges,
                onClearSelection = viewModel::clearSelection,
                onReportNotice = viewModel::reportNotice,
                onStartDrag = viewModel::startDrag,
                onUpdateDrag = viewModel::updateDrag,
                onFinishDrag = viewModel::finishDrag,
                onCancelDrag = viewModel::cancelDrag,
                onCameraIdle = { camera ->
                    viewModel.onCameraIdle(camera)
                    cameraMemory.write(camera)
                },
                onImageryError = { imageryFailed = true },
                modifier = Modifier.fillMaxSize(),
            )
            BoundaryMetricsOverlay(
                state = state,
                modifier =
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(start = AgroSpacing.sm, top = AgroSpacing.sm)
                        .fillMaxWidth()
                        .padding(end = MAP_CONTROLS_RESERVE),
            )
            Column(
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(AgroSpacing.sm)
                        .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
            ) {
                MapFullscreenControl(fullscreen, onToggleFullscreen, enabled = !state.saving && state.drag == null)
                MapControlButton(
                    icon = AgroIcons.Map,
                    label = stringResource(R.string.boundary_layer_title),
                    onClick = { showLayers = true },
                    enabled = !state.saving,
                )
                MapControlButton(
                    icon = AgroIcons.Locate,
                    label = stringResource(R.string.boundary_center_map),
                    onClick = { map?.let { fitBoundaryCamera(it, state.vertices, reduceMotion) } },
                    enabled = map != null && state.vertices.isNotEmpty() && state.drag == null,
                )
                MapControlButton(
                    icon = AgroIcons.Undo,
                    label = stringResource(R.string.boundary_undo),
                    onClick = viewModel::undo,
                    enabled = state.canUndo && !state.saving && state.drag == null,
                )
                MapControlButton(
                    icon = AgroIcons.More,
                    label = stringResource(R.string.boundary_more),
                    onClick = { showMenu = true },
                    enabled = !state.saving && state.drag == null,
                )
            }
            if (crosshairVisible) {
                CrosshairOverlay(Modifier.align(Alignment.Center).fillMaxSize())
            }
            BoundaryMapOverlay(
                state = state,
                online = online,
                imageryFailed = imageryFailed,
                layer = selectedLayer,
                importLoading = importController.loading,
                modifier = Modifier.align(Alignment.BottomStart).padding(AgroSpacing.xs),
            )
        }
        BoundaryBottomBar(
            state = state,
            isExisting = viewModel.isExisting,
            map = map,
            viewModel = viewModel,
            onConfirmNew = onBoundaryConfirmed,
        )
    }
    if (showLayers) {
        BoundaryLayerSheet(
            selected = selectedLayer,
            onSelect = { layerName = it.name },
            onDismiss = { showLayers = false },
        )
    }
    if (showMenu) {
        BoundaryMenuSheet(
            state = state,
            isExisting = viewModel.isExisting,
            importLoading = importController.loading,
            canMoveToCrosshair = map != null,
            onToggleCrosshair = {
                viewModel.setCrosshair(!state.crosshair)
                showMenu = false
            },
            onGoTo = {
                showMenu = false
                dialogs.showGoTo = true
            },
            onShowVertices = {
                showMenu = false
                dialogs.showVertices = true
            },
            onImport = {
                showMenu = false
                importController.start()
            },
            onClearDraft = {
                showMenu = false
                viewModel.clearVertices()
            },
            onDeleteExisting = {
                showMenu = false
                dialogs.showDelete = true
            },
            onEditVertex = { index ->
                showMenu = false
                dialogs.editingVertexIndex = index
            },
            onMoveToCrosshair = {
                showMenu = false
                map?.crosshairPoint()?.let(viewModel::moveSelectedVertex)
            },
            onDeleteVertex = {
                showMenu = false
                viewModel.deleteSelectedVertex()
            },
            onDismiss = { showMenu = false },
        )
    }
    BoundaryDialogHost(state, viewModel, map, dialogs, reduceMotion)
}

@Composable
private fun BoundaryDialogHost(
    state: BoundaryEditorUiState,
    viewModel: FieldBoundaryEditorViewModel,
    map: MapLibreMap?,
    dialogs: BoundaryDialogController,
    reduceMotion: Boolean,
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
        GoToCoordinateDialog(map, reduceMotion, onDismiss = { dialogs.showGoTo = false })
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
    reduceMotion: Boolean,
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
                val update = CameraUpdateFactory.newLatLngZoom(LatLng(point.latitude, point.longitude), zoom)
                if (reduceMotion) active.moveCamera(update) else active.animateCamera(update, GOTO_ANIMATION_MS)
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

@Composable
private fun BoundaryMetricsOverlay(
    state: BoundaryEditorUiState,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = AgroSpacing.sm, vertical = AgroSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            BoundaryMetricText(state)
            if (state.atMaxVertices) {
                Text(
                    text = stringResource(R.string.boundary_points_max, FieldBoundary.MAX_VERTICES),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Suppress("LongMethod", "CyclomaticComplexMethod") // Each editor phase has its own short measurement message.
@Composable
private fun BoundaryMetricText(state: BoundaryEditorUiState) {
    val drag = state.drag
    val area = state.measuredArea
    when {
        state.invalidShape -> {
            val open = state.topology == BoundaryTopology.OPEN
            Text(
                text =
                    stringResource(
                        if (open) R.string.boundary_trace_invalid_title else R.string.boundary_measure_invalid_title,
                    ),
                modifier = Modifier.semantics { heading() },
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text =
                    stringResource(
                        if (open) R.string.boundary_trace_invalid_body else R.string.boundary_measure_invalid_body,
                    ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            drag?.vertices?.getOrNull(drag.vertexIndex)?.let { dragged ->
                Text(
                    text =
                        stringResource(
                            R.string.boundary_drag_coordinates,
                            formatCoordinate(dragged.latitude),
                            formatCoordinate(dragged.longitude),
                        ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        drag != null -> {
            val dragged = drag.vertices.getOrNull(drag.vertexIndex)
            val open = state.topology == BoundaryTopology.OPEN
            val measuring =
                if (open) R.string.boundary_estimated_area_provisional else R.string.boundary_measured_area_provisional
            if (area != null) {
                Text(
                    text = stringResource(measuring, area.displayText()),
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleMedium,
                )
            } else {
                Text(
                    text = stringResource(R.string.boundary_measure_calculating),
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            if (dragged != null) {
                Text(
                    text =
                        stringResource(
                            R.string.boundary_drag_coordinates,
                            formatCoordinate(dragged.latitude),
                            formatCoordinate(dragged.longitude),
                        ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        state.topology == BoundaryTopology.OPEN && area != null -> {
            Text(
                text = stringResource(R.string.boundary_estimated_area, area.displayText()),
                modifier = Modifier.semantics { heading() },
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(R.string.boundary_point_count, state.vertices.size),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        area != null -> {
            val boundary = state.boundary
            Text(
                text = stringResource(R.string.boundary_measured_area, area.displayText()),
                modifier = Modifier.semantics { heading() },
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleMedium,
            )
            if (boundary != null) {
                Text(
                    text =
                        stringResource(
                            R.string.boundary_perimeter_and_points,
                            formatMeters(boundary.perimeterMeters),
                            state.vertices.size,
                        ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        state.validatingShape -> {
            Text(
                text = stringResource(R.string.boundary_measure_calculating),
                modifier = Modifier.semantics { heading() },
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleMedium,
            )
        }

        else -> {
            Text(
                text = stringResource(R.string.boundary_measure_none),
                modifier = Modifier.semantics { heading() },
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(R.string.boundary_points_progress, state.vertices.size),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
internal fun MapControlButton(
    icon: Int,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val shape = MaterialTheme.shapes.medium
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(AgroSpacing.minTouchTarget).semantics { role = Role.Button },
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        contentColor =
            if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(icon),
                contentDescription = label,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
internal fun MapFullscreenControl(
    fullscreen: Boolean,
    onToggle: () -> Unit,
    enabled: Boolean,
) {
    MapControlButton(
        icon = if (fullscreen) AgroIcons.MapCollapse else AgroIcons.MapExpand,
        label = stringResource(if (fullscreen) R.string.map_exit_fullscreen else R.string.map_enter_fullscreen),
        onClick = onToggle,
        enabled = enabled,
    )
}

@Composable
internal fun MapStatusNotice(
    text: String,
    modifier: Modifier = Modifier,
    error: Boolean = false,
) {
    Surface(
        modifier = modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.small,
        color = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surface,
        contentColor = if (error) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
        border =
            BorderStroke(
                1.dp,
                if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant,
            ),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = AgroSpacing.xs, vertical = AgroSpacing.xxs),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
internal fun CrosshairOverlay(modifier: Modifier = Modifier) {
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
internal fun MapAttribution(
    layer: BoundaryBaseLayer,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val label = stringResource(layer.attributionRes)
    val link = layer.attributionUrl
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
                        if (link != null) {
                            Modifier.clickable(role = Role.Button) {
                                uriHandler.openUri(link)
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

@Composable
internal fun BoundaryBottomBar(
    state: BoundaryEditorUiState,
    isExisting: Boolean,
    map: MapLibreMap?,
    viewModel: FieldBoundaryEditorViewModel,
    onConfirmNew: (FieldBoundary) -> Unit,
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
            BoundaryHintSlot(state)
            BoundaryActionSlot(state, isExisting, map, viewModel, onConfirmNew)
            Text(
                text = stringResource(R.string.boundary_disclaimer),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun BoundaryHintSlot(state: BoundaryEditorUiState) {
    Box(Modifier.fillMaxWidth()) {
        for (sample in boundaryHintSamples()) {
            Text(
                text = sample,
                modifier = Modifier.fillMaxWidth().alpha(0f).clearAndSetSemantics {},
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Text(
            text = boundaryHint(state),
            modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun boundaryHintSamples(): List<String> =
    listOf(
        stringResource(R.string.boundary_hint_dragging),
        stringResource(R.string.boundary_hint_vertex_selected, FieldBoundary.MAX_VERTICES),
        stringResource(R.string.boundary_hint_edge_selected),
        stringResource(R.string.boundary_hint_invalid),
        stringResource(R.string.boundary_hint_first_point),
        stringResource(R.string.boundary_hint_closure_blocked),
        stringResource(R.string.boundary_hint_drawing),
        stringResource(R.string.boundary_hint_closed),
    )

@Composable
private fun BoundaryActionSlot(
    state: BoundaryEditorUiState,
    isExisting: Boolean,
    map: MapLibreMap?,
    viewModel: FieldBoundaryEditorViewModel,
    onConfirmNew: (FieldBoundary) -> Unit,
) {
    Box(Modifier.fillMaxWidth()) {
        if (state.drawing) {
            BoundaryPrimaryAction(
                state = state,
                isExisting = isExisting,
                viewModel = viewModel,
                onConfirmNew = onConfirmNew,
                modifier = Modifier.fillMaxWidth().alpha(0f).clearAndSetSemantics {},
                interactive = false,
            )
            BoundaryDrawActions(
                state = state,
                map = map,
                viewModel = viewModel,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            BoundaryDrawActions(
                state = state,
                map = map,
                viewModel = viewModel,
                modifier = Modifier.fillMaxWidth().alpha(0f).clearAndSetSemantics {},
                interactive = false,
            )
            BoundaryPrimaryAction(
                state = state,
                isExisting = isExisting,
                viewModel = viewModel,
                onConfirmNew = onConfirmNew,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun BoundaryDrawActions(
    state: BoundaryEditorUiState,
    map: MapLibreMap?,
    viewModel: FieldBoundaryEditorViewModel,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
) {
    val stacked = LocalDensity.current.fontScale >= STACKED_ACTIONS_FONT_SCALE
    val addPoint: @Composable (Modifier) -> Unit = { buttonModifier ->
        AgroTonalButton(
            text = stringResource(R.string.boundary_add_point),
            onClick = { if (interactive) map?.crosshairPoint()?.let(viewModel::addVertex) },
            modifier = buttonModifier,
            enabled = interactive && map != null && state.canAddVertex && !state.saving,
            icon = AgroIcons.Add,
        )
    }
    val close: @Composable (Modifier) -> Unit = { buttonModifier ->
        AgroPrimaryButton(
            text = stringResource(R.string.boundary_primary_close),
            onClick = { if (interactive) viewModel.closeShape() },
            modifier = buttonModifier,
            enabled = interactive && state.canClose,
        )
    }
    if (stacked) {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
            addPoint(Modifier.fillMaxWidth())
            close(Modifier.fillMaxWidth())
        }
    } else {
        Row(
            modifier = modifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
        ) {
            addPoint(Modifier.weight(1f))
            close(Modifier.weight(1f))
        }
    }
}

@Suppress("LongParameterList") // Mirrors the primary action variants with an optional interactive flag.
@Composable
private fun BoundaryPrimaryAction(
    state: BoundaryEditorUiState,
    isExisting: Boolean,
    viewModel: FieldBoundaryEditorViewModel,
    onConfirmNew: (FieldBoundary) -> Unit,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
) {
    if (isExisting) {
        AgroPrimaryButton(
            text = stringResource(R.string.boundary_confirm_existing),
            onClick = { if (interactive) viewModel.saveExisting() },
            modifier = modifier,
            enabled = interactive && state.canConfirm,
            loading = state.saving,
        )
    } else {
        AgroPrimaryButton(
            text = stringResource(R.string.boundary_confirm_new),
            onClick = { if (interactive) state.boundary?.let(onConfirmNew) },
            modifier = modifier,
            enabled = interactive && state.canConfirm,
        )
    }
}

@Suppress("LongParameterList") // Overlay stacks contextual notices, map status and attribution.
@Composable
internal fun BoundaryMapOverlay(
    state: BoundaryEditorUiState,
    online: Boolean,
    imageryFailed: Boolean,
    layer: BoundaryBaseLayer,
    importLoading: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(AgroSpacing.xxs),
    ) {
        state.notice?.let { notice -> MapStatusNotice(text = boundaryNoticeText(notice)) }
        if (state.blockedSectors.isNotEmpty() && state.wholeFieldAdjustment == null) {
            MapStatusNotice(text = stringResource(R.string.boundary_sector_conflict_notice), error = true)
        } else if (state.saveFailed) {
            MapStatusNotice(text = stringResource(R.string.boundary_save_error), error = true)
        }
        if (importLoading) {
            MapStatusNotice(text = stringResource(R.string.boundary_import_loading))
        }
        when {
            !online && layer.usesRaster -> {
                MapStatusNotice(text = stringResource(R.string.boundary_offline_notice))
            }

            online && imageryFailed && layer.usesRaster -> {
                MapStatusNotice(text = stringResource(R.string.boundary_imagery_error), error = true)
            }
        }
        MapAttribution(layer = BoundaryMapLayers.effectiveLayer(layer, online))
    }
}

@Composable
private fun boundaryNoticeText(notice: BoundaryNotice): String =
    when (notice) {
        BoundaryNotice.AMBIGUOUS_TARGET -> stringResource(R.string.boundary_notice_ambiguous)
        BoundaryNotice.MAX_VERTICES -> stringResource(R.string.boundary_points_max, FieldBoundary.MAX_VERTICES)
    }

@Composable
private fun boundaryHint(state: BoundaryEditorUiState): String =
    when {
        state.drag != null -> {
            stringResource(R.string.boundary_hint_dragging)
        }

        state.selectedVertex != null -> {
            stringResource(R.string.boundary_hint_vertex_selected, state.selectedVertex + 1)
        }

        state.selectedEdges.isNotEmpty() -> {
            stringResource(R.string.boundary_hint_edge_selected)
        }

        state.invalidShape -> {
            stringResource(R.string.boundary_hint_invalid)
        }

        state.drawing && state.vertices.isEmpty() -> {
            stringResource(R.string.boundary_hint_first_point)
        }

        state.drawing &&
            !state.validating &&
            state.boundary == null &&
            state.openPathValid != false &&
            state.vertices.size >= MIN_CLOSURE_HINT_VERTICES -> {
            stringResource(R.string.boundary_hint_closure_blocked)
        }

        state.drawing -> {
            stringResource(R.string.boundary_hint_drawing)
        }

        else -> {
            stringResource(R.string.boundary_hint_closed)
        }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BoundaryLayerSheet(
    selected: BoundaryBaseLayer,
    onSelect: (BoundaryBaseLayer) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(bottom = AgroSpacing.md),
            verticalArrangement = Arrangement.spacedBy(AgroSpacing.xxs),
        ) {
            Text(
                text = stringResource(R.string.boundary_layer_title),
                modifier = Modifier.padding(horizontal = AgroSpacing.screenPadding).semantics { heading() },
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleLarge,
            )
            for (candidate in BoundaryBaseLayer.entries) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = AgroSpacing.primaryControlHeight)
                            .selectable(
                                selected = selected == candidate,
                                role = Role.RadioButton,
                                onClick = {
                                    onSelect(candidate)
                                    onDismiss()
                                },
                            ).padding(horizontal = AgroSpacing.screenPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
                ) {
                    RadioButton(selected = selected == candidate, onClick = null)
                    Text(
                        text = stringResource(candidate.labelRes),
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        }
    }
}

@Suppress("LongParameterList", "LongMethod") // Menu exposes the secondary tools that no longer sit on the map.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BoundaryMenuSheet(
    state: BoundaryEditorUiState,
    isExisting: Boolean,
    importLoading: Boolean,
    canMoveToCrosshair: Boolean,
    onToggleCrosshair: () -> Unit,
    onGoTo: () -> Unit,
    onShowVertices: () -> Unit,
    onImport: () -> Unit,
    onClearDraft: () -> Unit,
    onDeleteExisting: () -> Unit,
    onEditVertex: (Int) -> Unit,
    onMoveToCrosshair: () -> Unit,
    onDeleteVertex: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(bottom = AgroSpacing.md),
            verticalArrangement = Arrangement.spacedBy(AgroSpacing.xxs),
        ) {
            Text(
                text = stringResource(R.string.boundary_menu_title),
                modifier = Modifier.padding(horizontal = AgroSpacing.screenPadding).semantics { heading() },
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleLarge,
            )
            BoundaryVertexActions(
                state = state,
                canMoveToCrosshair = canMoveToCrosshair,
                onEditVertex = onEditVertex,
                onMoveToCrosshair = onMoveToCrosshair,
                onDeleteVertex = onDeleteVertex,
            )
            if (!state.drawing) {
                BoundaryMenuToggle(
                    icon = AgroIcons.Locate,
                    label = stringResource(R.string.boundary_menu_crosshair),
                    checked = state.crosshair,
                    enabled = !state.saving,
                    onToggle = { onToggleCrosshair() },
                )
            }
            BoundaryMenuRow(
                icon = AgroIcons.Locate,
                label = stringResource(R.string.boundary_goto_coordinates),
                enabled = !state.saving,
                onClick = onGoTo,
            )
            BoundaryMenuRow(
                icon = AgroIcons.Map,
                label = stringResource(R.string.boundary_vertices_list, state.vertices.size),
                enabled = state.vertices.isNotEmpty() && !state.saving,
                onClick = onShowVertices,
            )
            BoundaryMenuRow(
                icon = AgroIcons.Upload,
                label = stringResource(R.string.boundary_import),
                enabled = !state.saving && !importLoading && state.drag == null,
                onClick = onImport,
            )
            if (isExisting && state.hasStoredBoundary) {
                BoundaryMenuRow(
                    icon = AgroIcons.Trash,
                    label = stringResource(R.string.boundary_delete_existing),
                    enabled = !state.saving && state.drag == null,
                    destructive = true,
                    onClick = onDeleteExisting,
                )
            } else if (state.vertices.isNotEmpty()) {
                BoundaryMenuRow(
                    icon = AgroIcons.Trash,
                    label = stringResource(R.string.boundary_clear_draft),
                    enabled = !state.saving && state.drag == null,
                    destructive = true,
                    onClick = onClearDraft,
                )
            }
        }
    }
}

@Composable
internal fun BoundaryVertexActions(
    state: BoundaryEditorUiState,
    canMoveToCrosshair: Boolean,
    onEditVertex: (Int) -> Unit,
    onMoveToCrosshair: () -> Unit,
    onDeleteVertex: () -> Unit,
) {
    val selected = state.selectedVertex ?: return
    val enabled = !state.saving && state.drag == null
    Column(verticalArrangement = Arrangement.spacedBy(AgroSpacing.xxs)) {
        BoundaryMenuRow(
            icon = AgroIcons.Edit,
            label = stringResource(R.string.boundary_edit_vertex_coordinates),
            enabled = enabled,
            onClick = { onEditVertex(selected) },
        )
        if (state.drawing || state.crosshair) {
            BoundaryMenuRow(
                icon = AgroIcons.Locate,
                label = stringResource(R.string.boundary_move_to_crosshair),
                enabled = canMoveToCrosshair && enabled,
                onClick = onMoveToCrosshair,
            )
        }
        BoundaryMenuRow(
            icon = AgroIcons.Trash,
            label = stringResource(R.string.boundary_delete_vertex),
            enabled = enabled,
            destructive = true,
            onClick = onDeleteVertex,
        )
    }
}

@Composable
private fun BoundaryMenuRow(
    icon: Int,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    destructive: Boolean = false,
) {
    val contentColor =
        when {
            !enabled -> MaterialTheme.colorScheme.onSurfaceVariant
            destructive -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.onSurface
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = AgroSpacing.primaryControlHeight)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = AgroSpacing.screenPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = contentColor, modifier = Modifier.size(22.dp))
        Text(label, color = contentColor, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun BoundaryMenuToggle(
    icon: Int,
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = AgroSpacing.primaryControlHeight)
                .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = { onToggle() })
                .padding(horizontal = AgroSpacing.screenPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyLarge,
        )
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
internal fun rememberNetworkAvailable(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(ConnectivityManager::class.java) }

    fun isAvailable(): Boolean {
        val capabilities = manager?.activeNetwork?.let(manager::getNetworkCapabilities) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
    var available by remember(manager) { mutableStateOf(isAvailable()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(manager, lifecycleOwner) {
        if (manager == null) {
            return@DisposableEffect onDispose {}
        }
        val callback =
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    available = isAvailable()
                }

                override fun onLost(network: Network) {
                    available = isAvailable()
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities,
                ) {
                    available = isAvailable()
                }
            }
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) available = isAvailable()
            }
        manager.registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper()))
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            manager.unregisterNetworkCallback(callback)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    return available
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

private const val DEFAULT_BOUNDARY_FILE_NAME = "perimetro"
private const val READ_BUFFER_BYTES = 8_192
private const val CROSSHAIR_ARM_DP = 13
private const val GOTO_MIN_ZOOM = 15.0
private const val GOTO_ANIMATION_MS = 300
private const val NO_VERTEX_EDIT = -1
private const val MIN_CLOSURE_HINT_VERTICES = 3
private const val STACKED_ACTIONS_FONT_SCALE = 1.4f
private val MAP_CONTROLS_RESERVE = 64.dp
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
