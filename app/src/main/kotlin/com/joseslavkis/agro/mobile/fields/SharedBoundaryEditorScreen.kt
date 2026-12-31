@file:Suppress("ktlint:standard:function-naming", "TooManyFunctions") // Shared-boundary UI pieces share one screen.

package com.joseslavkis.agro.mobile.fields

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import org.maplibre.android.maps.MapLibreMap

@Composable
fun SharedBoundaryEditorScreen(
    viewModel: SharedBoundaryEditorViewModel,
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
            title = stringResource(R.string.shared_boundary_title),
            onBack = requestExit,
            backLabel = stringResource(R.string.action_back),
            backEnabled = !state.saving,
            modifier = Modifier.padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.xs),
        )
        SharedBoundaryContent(state, viewModel)
    }
    if (showDiscard) {
        BoundaryConfirmationDialog(
            title = stringResource(R.string.shared_boundary_discard_title),
            body = stringResource(R.string.shared_boundary_discard_body),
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
private fun SharedBoundaryContent(
    state: SharedBoundaryEditorUiState,
    viewModel: SharedBoundaryEditorViewModel,
) {
    when (state.loadStatus) {
        SharedBoundaryLoadStatus.LOADING -> {
            SharedBoundaryMessageBox {
                AgroDelayedLoading(stringResource(R.string.loading)) { AgroFormSkeleton() }
            }
        }

        SharedBoundaryLoadStatus.NOT_FOUND -> {
            SharedBoundaryMessageBox {
                AgroEmptyState(
                    title = stringResource(R.string.field_not_found_error),
                    body = stringResource(R.string.field_not_found_body),
                    icon = AgroIcons.LandPlot,
                )
            }
        }

        SharedBoundaryLoadStatus.NO_PERIMETER -> {
            SharedBoundaryMessageBox {
                AgroEmptyState(
                    title = stringResource(R.string.sector_editor_no_perimeter),
                    body = stringResource(R.string.sector_editor_no_perimeter_body),
                    icon = AgroIcons.Map,
                )
            }
        }

        SharedBoundaryLoadStatus.NO_NEIGHBOR -> {
            SharedBoundaryMessageBox {
                AgroEmptyState(
                    title = stringResource(R.string.shared_boundary_no_neighbor_title),
                    body = stringResource(R.string.shared_boundary_no_neighbor_body),
                    icon = AgroIcons.Split,
                )
            }
        }

        SharedBoundaryLoadStatus.ERROR -> {
            SharedBoundaryMessageBox {
                AgroErrorState(
                    stringResource(R.string.fields_load_error),
                    stringResource(R.string.load_error_body),
                )
            }
        }

        SharedBoundaryLoadStatus.PICK_NEIGHBOR -> {
            NeighborPicker(state, viewModel)
        }

        SharedBoundaryLoadStatus.READY -> {
            ReadySharedBoundary(state, viewModel)
        }
    }
}

@Composable
private fun SharedBoundaryMessageBox(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(AgroSpacing.screenPadding)) { content() }
}

@Composable
private fun NeighborPicker(
    state: SharedBoundaryEditorUiState,
    viewModel: SharedBoundaryEditorViewModel,
) {
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(AgroSpacing.screenPadding),
        verticalArrangement = Arrangement.spacedBy(AgroSpacing.sm),
    ) {
        Text(
            stringResource(R.string.shared_boundary_pick_title),
            color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            stringResource(R.string.shared_boundary_pick_body),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        state.neighbors.forEach { neighbor ->
            val name = neighbor.sector.name?.value ?: stringResource(R.string.sector_unnamed)
            AgroTonalButton(
                text =
                    stringResource(
                        R.string.shared_boundary_neighbor_option,
                        name,
                        stringResource(categoryLabelRes(neighbor.sector.classification)),
                    ),
                onClick = { viewModel.selectNeighbor(neighbor.sector.id) },
                modifier = Modifier.fillMaxWidth(),
                icon = AgroIcons.Split,
            )
        }
    }
}

@Suppress("LongMethod", "CyclomaticComplexMethod") // Shared-boundary map wires selection, handles and overlays.
@Composable
private fun ReadySharedBoundary(
    state: SharedBoundaryEditorUiState,
    viewModel: SharedBoundaryEditorViewModel,
) {
    val boundary = state.fieldBoundary ?: return
    val reduceMotion = rememberAgroReduceMotion()
    val online = rememberNetworkAvailable()
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var imageryFailed by remember { mutableStateOf(false) }
    val startCamera = remember(boundary) { sharedBoundaryCamera(boundary) }
    val context =
        remember(state.fieldBoundary, state.contextSectors) {
            FieldMapContext(boundary, state.contextSectors)
        }
    LaunchedEffect(map, boundary) {
        map?.let { fitBoundaryCamera(it, boundary.vertices, reduceMotion = true) }
    }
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
                onUpdateDrag = viewModel::updateDrag,
                onFinishDrag = viewModel::finishDrag,
                onCancelDrag = viewModel::cancelDrag,
                onCameraIdle = {},
                onImageryError = { imageryFailed = true },
                modifier = Modifier.fillMaxSize(),
                fieldContext = context,
            )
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
                MapControlButton(
                    icon = AgroIcons.Undo,
                    label = stringResource(R.string.shared_boundary_reset),
                    onClick = viewModel::resetEdit,
                    enabled = state.changed && !state.saving && state.drag == null,
                )
            }
            SharedBoundaryStatusOverlay(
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
        SharedBoundaryActions(state, viewModel)
    }
}

@Composable
private fun SharedBoundaryStatusOverlay(
    state: SharedBoundaryEditorUiState,
    online: Boolean,
    imageryFailed: Boolean,
    modifier: Modifier = Modifier,
) {
    val problem = if (state.drag != null) state.dragProblem else state.problem
    val message = sharedBoundaryStatusMessage(state, online, imageryFailed, problem) ?: return
    MapStatusNotice(message, modifier, error = problem != null || state.saveFailed)
}

@Suppress("CyclomaticComplexMethod") // One status region prioritizes validation, progress and offline notices.
@Composable
private fun sharedBoundaryStatusMessage(
    state: SharedBoundaryEditorUiState,
    online: Boolean,
    imageryFailed: Boolean,
    problem: SharedBoundaryProblem?,
): String? =
    when {
        state.notice == BoundaryNotice.MAX_VERTICES -> {
            stringResource(R.string.boundary_points_max, FieldBoundary.MAX_VERTICES)
        }

        state.notice == BoundaryNotice.AMBIGUOUS_TARGET -> {
            stringResource(R.string.boundary_notice_ambiguous)
        }

        state.drag != null -> {
            problem?.let { sharedBoundaryProblemText(it) } ?: stringResource(R.string.boundary_hint_dragging)
        }

        state.validating -> {
            stringResource(R.string.shared_boundary_validating)
        }

        problem != null -> {
            sharedBoundaryProblemText(problem)
        }

        state.saveFailed -> {
            stringResource(R.string.shared_boundary_save_error)
        }

        !online && BoundaryBaseLayer.DEFAULT.usesRaster -> {
            stringResource(R.string.boundary_offline_notice)
        }

        online && imageryFailed && BoundaryBaseLayer.DEFAULT.usesRaster -> {
            stringResource(R.string.boundary_imagery_error)
        }

        state.preview != null && state.changed -> {
            stringResource(R.string.shared_boundary_valid)
        }

        else -> {
            stringResource(R.string.shared_boundary_hint)
        }
    }

@Composable
private fun sharedBoundaryProblemText(problem: SharedBoundaryProblem): String =
    stringResource(
        when (problem) {
            SharedBoundaryProblem.INVALID_EDIT -> R.string.shared_boundary_problem
        },
    )

@Composable
private fun SharedBoundaryActions(
    state: SharedBoundaryEditorUiState,
    viewModel: SharedBoundaryEditorViewModel,
) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = SHARED_ACTIONS_MAX_HEIGHT)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
        ) {
            if (state.vertices.size >= 2 && state.vertices.size < FieldBoundary.MAX_VERTICES && !state.saving) {
                AgroTonalButton(
                    text = stringResource(R.string.shared_boundary_add_vertex),
                    onClick = viewModel::insertMidpointOnSelectedEdge,
                    enabled = !state.saving && state.drag == null,
                    icon = AgroIcons.Add,
                )
            }
            if (state.changed) {
                SharedBoundaryPreview(state, viewModel)
            }
            Text(
                stringResource(R.string.boundary_disclaimer),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun SharedBoundaryPreview(
    state: SharedBoundaryEditorUiState,
    viewModel: SharedBoundaryEditorViewModel,
) {
    val preview = state.preview
    val first = state.firstSector
    val second = state.secondSector
    if (preview == null || first == null || second == null) return
    Text(
        stringResource(R.string.shared_boundary_preview_title),
        color = MaterialTheme.colorScheme.onBackground,
        style = MaterialTheme.typography.titleSmall,
    )
    listOf(preview.first to first, preview.second to second).forEach { (updated, original) ->
        Text(
            stringResource(
                R.string.shared_boundary_affected,
                original.name?.value ?: stringResource(R.string.sector_unnamed),
                formatSectorArea(original.areaSquareMeters),
                formatSectorArea(updated.areaSquareMeters),
            ),
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    AgroPrimaryButton(
        text = stringResource(R.string.shared_boundary_confirm),
        onClick = viewModel::save,
        enabled = state.canConfirm,
        loading = state.saving,
    )
}

private fun sharedBoundaryCamera(boundary: FieldBoundary): BoundaryEditorCamera =
    BoundaryEditorCamera(
        latitude = boundary.vertices.sumOf { it.latitude } / boundary.vertices.size,
        longitude = boundary.vertices.sumOf { it.longitude } / boundary.vertices.size,
        zoom = DEFAULT_SHARED_BOUNDARY_CAMERA_ZOOM,
    )

private fun SharedBoundaryEditorUiState.mapState(): BoundaryEditorUiState =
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

private const val DEFAULT_SHARED_BOUNDARY_CAMERA_ZOOM = 16.0
private val SHARED_ACTIONS_MAX_HEIGHT = 280.dp
