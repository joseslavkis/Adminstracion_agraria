@file:Suppress("ktlint:standard:function-naming", "TooManyFunctions") // Split UI pieces share one screen.

package com.joseslavkis.agro.mobile.fields

import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroDelayedLoading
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
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.displayText
import org.maplibre.android.maps.MapLibreMap

@Composable
fun SectorSplitScreen(
    viewModel: SectorSplitViewModel,
    splitsSector: Boolean,
    onExit: () -> Unit,
    onSaved: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showDiscard by rememberSaveable { mutableStateOf(false) }
    var savedHandled by rememberSaveable { mutableStateOf(false) }
    val requestExit: () -> Unit = {
        when {
            state.saving -> Unit
            state.isDirty && !state.saved -> showDiscard = true
            else -> onExit()
        }
    }
    BackHandler { requestExit() }
    LaunchedEffect(state.saved) {
        if (state.saved && !savedHandled) {
            savedHandled = true
            onSaved()
        }
    }
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AgroScreenHeader(
            title =
                stringResource(
                    if (splitsSector) R.string.sector_split_sector_title else R.string.sector_split_surface_title,
                ),
            onBack = requestExit,
            backLabel = stringResource(R.string.action_back),
            backEnabled = !state.saving,
            modifier = Modifier.padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.xs),
        )
        SplitContent(state, viewModel, splitsSector)
    }
    if (showDiscard) {
        BoundaryConfirmationDialog(
            title = stringResource(R.string.sector_split_discard_title),
            body = stringResource(R.string.sector_split_discard_body),
            confirmLabel = stringResource(R.string.action_discard),
            dismissLabel = stringResource(R.string.action_keep_editing),
            onConfirm = {
                showDiscard = false
                onExit()
            },
            onDismiss = { showDiscard = false },
        )
    }
}

@Composable
private fun SplitContent(
    state: SectorSplitUiState,
    viewModel: SectorSplitViewModel,
    splitsSector: Boolean,
) {
    when (state.loadStatus) {
        SectorSplitLoadStatus.LOADING -> {
            Box(Modifier.fillMaxWidth().padding(AgroSpacing.screenPadding)) {
                AgroDelayedLoading(stringResource(R.string.loading)) { AgroFormSkeleton() }
            }
        }

        SectorSplitLoadStatus.NOT_FOUND -> {
            SplitMessageBox {
                AgroEmptyState(
                    title = stringResource(R.string.field_not_found_error),
                    body = stringResource(R.string.field_not_found_body),
                    icon = AgroIcons.LandPlot,
                )
            }
        }

        SectorSplitLoadStatus.NO_PERIMETER -> {
            SplitMessageBox {
                AgroEmptyState(
                    title = stringResource(R.string.sector_editor_no_perimeter),
                    body = stringResource(R.string.sector_editor_no_perimeter_body),
                    icon = AgroIcons.Map,
                )
            }
        }

        SectorSplitLoadStatus.NO_SOURCE -> {
            SplitMessageBox {
                AgroEmptyState(
                    title =
                        stringResource(
                            if (splitsSector) {
                                R.string.sector_split_no_sector_title
                            } else {
                                R.string.sector_split_no_source_title
                            },
                        ),
                    body = stringResource(R.string.sector_split_no_source_body),
                    icon = AgroIcons.LandPlot,
                )
            }
        }

        SectorSplitLoadStatus.ERROR -> {
            SplitMessageBox {
                AgroErrorState(
                    stringResource(R.string.fields_load_error),
                    stringResource(R.string.load_error_body),
                )
            }
        }

        SectorSplitLoadStatus.READY -> {
            ReadySplit(state, viewModel)
        }
    }
}

@Composable
private fun SplitMessageBox(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(AgroSpacing.screenPadding)) { content() }
}

@Suppress("LongMethod", "CyclomaticComplexMethod") // Split wires map, snapping, gestures and overlays together.
@Composable
private fun ReadySplit(
    state: SectorSplitUiState,
    viewModel: SectorSplitViewModel,
) {
    val boundary = state.fieldBoundary ?: return
    val reduceMotion = rememberAgroReduceMotion()
    val online = rememberNetworkAvailable()
    val density = LocalDensity.current.density
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var imageryFailed by remember { mutableStateOf(false) }
    val startCamera = remember(boundary) { splitCameraForBoundary(boundary) }
    val context =
        remember(state.fieldBoundary, state.contextSectors) {
            FieldMapContext(boundary, state.contextSectors)
        }
    LaunchedEffect(map, boundary) {
        map?.let { fitBoundaryCamera(it, boundary.vertices, reduceMotion = true) }
    }
    val snapPoint = remember(state.source, map, density) { snapFunction(state.source, map, density) }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            FieldBoundaryMap(
                state = state.mapState(),
                baseLayer = BoundaryBaseLayer.DEFAULT,
                online = online,
                startCamera = startCamera,
                reduceMotion = reduceMotion,
                onMapReady = { map = it },
                onSelectVertex = viewModel::selectVertex,
                onSelectEdges = viewModel::selectEdges,
                onClearSelection = viewModel::clearSelection,
                onReportNotice = viewModel::reportNotice,
                onStartDrag = viewModel::startDrag,
                onUpdateDrag = { point -> viewModel.updateDrag(snapDragPoint(state.drag, point, snapPoint)) },
                onFinishDrag = { point -> viewModel.finishDrag(snapDragPoint(state.drag, point, snapPoint)) },
                onCancelDrag = viewModel::cancelDrag,
                onCameraIdle = {},
                onImageryError = { imageryFailed = true },
                modifier = Modifier.fillMaxSize(),
                fieldContext = context,
            )
            CrosshairOverlay(Modifier.align(Alignment.Center).fillMaxSize())
            Column(
                modifier = Modifier.align(Alignment.TopEnd).padding(AgroSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
            ) {
                MapControlButton(
                    icon = AgroIcons.Locate,
                    label = stringResource(R.string.boundary_center_map),
                    onClick = { map?.let { fitBoundaryCamera(it, boundary.vertices, reduceMotion) } },
                    enabled = map != null && state.drag == null,
                )
                if (state.selectedVertex != null) {
                    MapControlButton(
                        icon = AgroIcons.Trash,
                        label = stringResource(R.string.sector_editor_delete_vertex),
                        onClick = viewModel::deleteSelectedVertex,
                        enabled = !state.saving && state.drag == null,
                    )
                }
            }
            SplitStatusOverlay(
                state = state,
                online = online,
                imageryFailed = imageryFailed,
                modifier = Modifier.align(Alignment.TopStart).padding(AgroSpacing.sm),
            )
            MapAttribution(
                layer = BoundaryMapLayers.effectiveLayer(BoundaryBaseLayer.DEFAULT, online),
                modifier = Modifier.align(Alignment.BottomStart).padding(AgroSpacing.xs),
            )
        }
        SplitActions(state, viewModel, map, snapPoint)
    }
}

private fun snapFunction(
    source: SectorGeometry?,
    map: MapLibreMap?,
    density: Float,
): (GeoPoint) -> GeoPoint =
    { point ->
        val geometry = source
        val scale =
            map
                ?.projection
                ?.getMetersPerPixelAtLatitude(point.latitude)
                ?.takeIf { value -> value.isFinite() && value > 0.0 }
        if (geometry == null || scale == null) {
            point
        } else {
            snapToSurfaceBoundary(point, geometry, scale * SNAP_RADIUS_DP * density) ?: point
        }
    }

private fun snapDragPoint(
    drag: BoundaryDragPreview?,
    point: GeoPoint,
    snap: (GeoPoint) -> GeoPoint,
): GeoPoint {
    val active = drag ?: return point
    val target =
        (active.target as? BoundaryHit.Vertex)?.takeIf { vertex ->
            vertex.index == 0 || vertex.index == active.vertices.lastIndex
        }
    return if (target != null) snap(point) else point
}

@Composable
private fun SplitStatusOverlay(
    state: SectorSplitUiState,
    online: Boolean,
    imageryFailed: Boolean,
    modifier: Modifier = Modifier,
) {
    val problem = if (state.drag != null) state.dragProblem else state.problem
    val message = splitStatusMessage(state, online, imageryFailed, problem) ?: return
    MapStatusNotice(message, modifier, error = problem != null || state.saveFailed)
}

@Suppress("CyclomaticComplexMethod") // One status region prioritizes validation, progress and offline notices.
@Composable
private fun splitStatusMessage(
    state: SectorSplitUiState,
    online: Boolean,
    imageryFailed: Boolean,
    problem: SectorSplitProblem?,
): String? {
    val preview = state.preview
    return when {
        state.notice == BoundaryNotice.MAX_VERTICES -> {
            stringResource(R.string.boundary_points_max, FieldBoundary.MAX_VERTICES)
        }

        state.drag != null -> {
            problem?.let { splitProblemText(it) } ?: stringResource(R.string.boundary_hint_dragging)
        }

        state.validating -> {
            stringResource(R.string.sector_split_validating)
        }

        problem != null -> {
            splitProblemText(problem)
        }

        state.saveFailed -> {
            stringResource(
                if (state.livestockBlocked) {
                    R.string.sector_livestock_history_guard
                } else {
                    R.string.sector_split_save_error
                },
            )
        }

        !online && BoundaryBaseLayer.DEFAULT.usesRaster -> {
            stringResource(R.string.boundary_offline_notice)
        }

        online && imageryFailed && BoundaryBaseLayer.DEFAULT.usesRaster -> {
            stringResource(R.string.boundary_imagery_error)
        }

        preview != null -> {
            stringResource(R.string.sector_split_valid, preview.pieces.size)
        }

        state.vertices.size == 1 && state.startConnected -> {
            stringResource(R.string.sector_split_start_connected)
        }

        else -> {
            stringResource(R.string.sector_split_hint)
        }
    }
}

@Composable
private fun splitProblemText(problem: SectorSplitProblem): String =
    stringResource(
        when (problem) {
            SectorSplitProblem.INVALID_LINE -> R.string.sector_split_problem_line
            SectorSplitProblem.DISCONNECTED_ENDPOINTS -> R.string.sector_split_problem_endpoints
            SectorSplitProblem.INVALID_DIVISION -> R.string.sector_split_problem_division
        },
    )

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SplitActions(
    state: SectorSplitUiState,
    viewModel: SectorSplitViewModel,
    map: MapLibreMap?,
    snapPoint: (GeoPoint) -> GeoPoint,
) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = SPLIT_ACTIONS_MAX_HEIGHT)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
            ) {
                AgroTonalButton(
                    text = stringResource(R.string.sector_split_add_point),
                    onClick = { map?.crosshairPoint()?.let { viewModel.addVertex(snapPoint(it)) } },
                    enabled = state.canAddVertex && map != null,
                    icon = AgroIcons.Add,
                )
            }
            state.preview?.let { preview -> SplitPreview(preview, state, viewModel) }
            Text(
                stringResource(R.string.boundary_disclaimer),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun SplitPreview(
    preview: SectorSplitPreview,
    state: SectorSplitUiState,
    viewModel: SectorSplitViewModel,
) {
    Text(
        stringResource(R.string.sector_split_preview_title),
        color = MaterialTheme.colorScheme.onBackground,
        style = MaterialTheme.typography.titleSmall,
    )
    preview.pieces.forEachIndexed { index, piece ->
        Column(verticalArrangement = Arrangement.spacedBy(AgroSpacing.xxs)) {
            val area = piece.area
            Text(
                text =
                    if (area == null) {
                        stringResource(R.string.sector_split_piece_unmeasured, index + 1)
                    } else {
                        stringResource(R.string.sector_split_piece, index + 1, area.displayText())
                    },
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyMedium,
            )
            state.allowedClassifications.forEach { classification ->
                ClassificationOption(
                    classification = classification,
                    selected = state.classifications.getOrNull(index) == classification,
                    enabled = !state.saving,
                    onSelect = { viewModel.selectClassification(index, classification) },
                )
            }
        }
    }
    AgroPrimaryButton(
        text = stringResource(R.string.sector_split_confirm),
        onClick = viewModel::save,
        enabled = state.canConfirm,
        loading = state.saving,
    )
}

private fun splitCameraForBoundary(boundary: FieldBoundary): BoundaryEditorCamera =
    BoundaryEditorCamera(
        latitude = boundary.vertices.sumOf { it.latitude } / boundary.vertices.size,
        longitude = boundary.vertices.sumOf { it.longitude } / boundary.vertices.size,
        zoom = DEFAULT_SPLIT_CAMERA_ZOOM,
    )

private fun SectorSplitUiState.mapState(): BoundaryEditorUiState =
    BoundaryEditorUiState(
        loadStatus = BoundaryEditorLoadStatus.READY,
        vertices = vertices,
        drawing = true,
        drag = drag,
        selectedVertex = selectedVertex,
        selectedEdges = selectedEdges,
        openPathValid = openPathValid,
        validating = validating,
        validationFailed = problem != null,
        canUndo = false,
        fitRevision = if (fieldBoundary != null) 1 else 0,
        notice = notice,
    )

private const val DEFAULT_SPLIT_CAMERA_ZOOM = 16.0
private const val SNAP_RADIUS_DP = 24f
private val SPLIT_ACTIONS_MAX_HEIGHT = 320.dp
