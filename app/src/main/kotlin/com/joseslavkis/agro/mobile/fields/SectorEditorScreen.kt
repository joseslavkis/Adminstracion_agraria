@file:Suppress("ktlint:standard:function-naming", "TooManyFunctions") // Editor UI pieces share one screen.

package com.joseslavkis.agro.mobile.fields

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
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
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.displayText
import org.maplibre.android.maps.MapLibreMap

@Composable
fun SectorEditorScreen(
    viewModel: SectorEditorViewModel,
    onExit: () -> Unit,
    onSaved: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showDiscard by rememberSaveable { mutableStateOf(false) }
    var savedHandled by rememberSaveable { mutableStateOf(false) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    val requestExit: () -> Unit = {
        when {
            state.saving -> Unit
            fullscreen -> fullscreen = false
            state.isDirty && state.savedSectorId == null -> showDiscard = true
            else -> onExit()
        }
    }
    BackHandler { requestExit() }
    LaunchedEffect(state.savedSectorId) {
        if (state.savedSectorId != null && !savedHandled) {
            savedHandled = true
            onSaved()
        }
    }
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        SectorEditorHeader(state, fullscreen, requestExit)
        EditorContent(state, viewModel, fullscreen) { fullscreen = !fullscreen }
    }
    if (showDiscard) {
        val title = if (state.editing) R.string.sector_edit_discard_title else R.string.sector_editor_discard_title
        val body = if (state.editing) R.string.sector_edit_discard_body else R.string.sector_editor_discard_body
        BoundaryConfirmationDialog(
            title = stringResource(title),
            body = stringResource(body),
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
internal fun SectorEditorHeader(
    state: SectorEditorUiState,
    fullscreen: Boolean,
    onBack: () -> Unit,
) {
    if (!fullscreen || state.loadStatus != SectorEditorLoadStatus.READY) {
        val backLabel = if (fullscreen) R.string.map_exit_fullscreen else R.string.action_back
        AgroScreenHeader(
            title = stringResource(if (state.editing) R.string.sector_edit_title else R.string.sector_editor_title),
            onBack = onBack,
            backLabel = stringResource(backLabel),
            backEnabled = !state.saving,
            modifier = Modifier.padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.xs),
        )
    }
}

@Composable
private fun EditorContent(
    state: SectorEditorUiState,
    viewModel: SectorEditorViewModel,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
) {
    when (state.loadStatus) {
        SectorEditorLoadStatus.LOADING -> {
            Box(Modifier.fillMaxWidth().padding(AgroSpacing.screenPadding)) {
                AgroDelayedLoading(stringResource(R.string.loading)) { AgroFormSkeleton() }
            }
        }

        SectorEditorLoadStatus.NOT_FOUND -> {
            EditorMessageBox {
                AgroEmptyState(
                    title = stringResource(R.string.field_not_found_error),
                    body = stringResource(R.string.field_not_found_body),
                    icon = AgroIcons.LandPlot,
                )
            }
        }

        SectorEditorLoadStatus.NO_PERIMETER -> {
            EditorMessageBox {
                AgroEmptyState(
                    title = stringResource(R.string.sector_editor_no_perimeter),
                    body = stringResource(R.string.sector_editor_no_perimeter_body),
                    icon = AgroIcons.Map,
                )
            }
        }

        SectorEditorLoadStatus.ERROR -> {
            EditorMessageBox {
                AgroErrorState(
                    stringResource(R.string.fields_load_error),
                    stringResource(R.string.load_error_body),
                )
            }
        }

        SectorEditorLoadStatus.STALE -> {
            EditorMessageBox {
                AgroErrorState(
                    stringResource(R.string.sector_edit_stale_title),
                    stringResource(R.string.sector_edit_stale_body),
                )
            }
        }

        SectorEditorLoadStatus.READY -> {
            ReadyEditor(state, viewModel, fullscreen, onToggleFullscreen)
        }
    }
}

@Composable
private fun EditorMessageBox(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(AgroSpacing.screenPadding)) { content() }
}

@Suppress("LongMethod", "CyclomaticComplexMethod") // Editor wires map, gestures, overlays and bottom actions together.
@Composable
private fun ReadyEditor(
    state: SectorEditorUiState,
    viewModel: SectorEditorViewModel,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
) {
    val boundary = state.fieldBoundary ?: return
    val reduceMotion = rememberAgroReduceMotion()
    val online = rememberNetworkAvailable()
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var imageryFailed by remember { mutableStateOf(false) }
    val startCamera = remember(boundary) { cameraForBoundary(boundary) }
    val context =
        remember(state.fieldBoundary, state.contextSectors) {
            FieldMapContext(requireNotNull(state.fieldBoundary), state.contextSectors)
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
                sectorDraft = true,
                draftPolygons = viewModel.displayPolygons(state),
            )
            if (state.drawing && state.creationModes.size <= 1 && !state.creationModesPending) {
                CrosshairOverlay(Modifier.align(Alignment.Center).fillMaxSize())
            }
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
                    icon = AgroIcons.Locate,
                    label = stringResource(R.string.boundary_center_map),
                    onClick = { map?.let { fitBoundaryCamera(it, boundary.vertices, reduceMotion) } },
                    enabled = map != null && state.drag == null,
                )
                MapControlButton(
                    icon = AgroIcons.Undo,
                    label = stringResource(R.string.sector_editor_undo),
                    onClick = viewModel::undo,
                    enabled = state.canUndo && !state.saving && state.drag == null,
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
            EditorStatusOverlay(
                state = state,
                online = online,
                imageryFailed = imageryFailed,
                modifier =
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(AgroSpacing.sm)
                        .padding(end = AgroSpacing.minTouchTarget + AgroSpacing.sm),
            )
            MapAttribution(
                layer = BoundaryMapLayers.effectiveLayer(BoundaryBaseLayer.DEFAULT, online),
                modifier = Modifier.align(Alignment.BottomStart).padding(AgroSpacing.xs),
            )
        }
        EditorActions(state, viewModel, map)
    }
}

@Composable
private fun EditorStatusOverlay(
    state: SectorEditorUiState,
    online: Boolean,
    imageryFailed: Boolean,
    modifier: Modifier = Modifier,
) {
    val problem = if (state.drag != null) state.dragProblem else state.problem
    val message = editorStatusMessage(state, online, imageryFailed, problem) ?: return
    MapStatusNotice(message, modifier, error = problem != null || state.saveFailed)
}

@Suppress("CyclomaticComplexMethod") // One status region prioritizes geometry, network and progress messages.
@Composable
private fun editorStatusMessage(
    state: SectorEditorUiState,
    online: Boolean,
    imageryFailed: Boolean,
    problem: SectorDraftProblem?,
): String? =
    when {
        state.notice == BoundaryNotice.MAX_VERTICES -> {
            stringResource(R.string.boundary_points_max, FieldBoundary.MAX_VERTICES)
        }

        state.drag != null -> {
            problem?.let { draftProblemText(it) } ?: stringResource(R.string.boundary_hint_dragging)
        }

        state.validating -> {
            stringResource(R.string.sector_editor_validating)
        }

        problem != null -> {
            draftProblemText(problem)
        }

        state.saveFailed -> {
            stringResource(R.string.sector_editor_save_error)
        }

        !online && BoundaryBaseLayer.DEFAULT.usesRaster -> {
            stringResource(R.string.boundary_offline_notice)
        }

        online && imageryFailed && BoundaryBaseLayer.DEFAULT.usesRaster -> {
            stringResource(R.string.boundary_imagery_error)
        }

        state.drawing && state.creationModes.size <= 1 && !state.creationModesPending -> {
            stringResource(R.string.sector_editor_hint_draw)
        }

        else -> {
            null
        }
    }

@Composable
internal fun EditorActions(
    state: SectorEditorUiState,
    viewModel: SectorEditorViewModel,
    map: MapLibreMap?,
) {
    val panelHeight = (LocalConfiguration.current.screenHeightDp * ACTION_PANEL_HEIGHT_FRACTION).dp
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.heightIn(max = panelHeight)) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = AgroSpacing.screenPadding, vertical = AgroSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
        ) {
            SectorMeasuredArea(state)
            SectorClipActions(state, viewModel::adjustToAvailableLand)
            if (state.editRingCount > 1) {
                AgroTonalButton(
                    text = stringResource(R.string.sector_edit_next_ring, state.editRingIndex + 1, state.editRingCount),
                    onClick = { viewModel.selectRing((state.editRingIndex + 1) % state.editRingCount) },
                    enabled = !state.drawing && !state.saving && state.drag == null,
                )
            }
            when {
                state.creationModesPending -> Text(stringResource(R.string.sector_editor_validating))
                state.creationModes.size > 1 -> CreationModeActions(state.creationModes, viewModel::chooseCreationMode)
                state.drawing -> DrawingActions(state, viewModel, map)
                else -> ClosedActions(state, viewModel)
            }
            if (state.automaticGeometryUnavailable) {
                Text(
                    stringResource(R.string.sector_editor_automatic_unavailable),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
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
private fun SectorClipActions(
    state: SectorEditorUiState,
    onClip: () -> Unit,
) {
    val label =
        when (state.clipStatus) {
            SectorClipStatus.IDLE -> null
            SectorClipStatus.CALCULATING -> R.string.sector_editor_validating
            SectorClipStatus.APPLIED -> R.string.sector_clip_applied
            SectorClipStatus.UNAVAILABLE -> R.string.sector_clip_unavailable
        }
    if (label != null) {
        Text(
            stringResource(label),
            color =
                if (state.clipStatus == SectorClipStatus.UNAVAILABLE) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    if (state.canClip) {
        AgroTonalButton(text = stringResource(R.string.sector_clip_action), onClick = onClip)
    }
}

@Composable
private fun SectorMeasuredArea(state: SectorEditorUiState) {
    val area = if (state.drag != null) state.drag.area else state.estimatedArea
    if (!state.drawing && area != null) {
        Text(
            stringResource(R.string.sector_editor_area, area.displayText()),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CreationModeActions(
    modes: List<SectorCreationMode>,
    choose: (SectorCreationMode) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
    ) {
        modes.forEach { mode ->
            val label =
                stringResource(
                    when (mode) {
                        SectorCreationMode.WHOLE_FIELD -> R.string.sector_editor_use_whole_field
                        SectorCreationMode.REMAINING -> R.string.sector_editor_use_remaining
                        SectorCreationMode.DRAW -> R.string.sector_editor_draw
                    },
                )
            if (mode == SectorCreationMode.DRAW) {
                AgroTonalButton(text = label, onClick = { choose(mode) })
            } else {
                AgroPrimaryButton(text = label, onClick = { choose(mode) })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DrawingActions(
    state: SectorEditorUiState,
    viewModel: SectorEditorViewModel,
    map: MapLibreMap?,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
    ) {
        AgroTonalButton(
            text = stringResource(R.string.sector_editor_add_point),
            onClick = { map?.crosshairPoint()?.let(viewModel::addVertex) },
            enabled = state.canAddVertex && map != null,
            icon = AgroIcons.Add,
        )
        AgroPrimaryButton(
            text = stringResource(R.string.sector_editor_close),
            onClick = viewModel::closeShape,
            enabled = state.canClose,
            icon = AgroIcons.LandPlot,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClosedActions(
    state: SectorEditorUiState,
    viewModel: SectorEditorViewModel,
) {
    state.exclusion?.let { ExclusionPreview(it) }
    SectorMetadataFields(state, viewModel)
    AgroPrimaryButton(
        text =
            stringResource(
                when {
                    state.exclusion != null -> R.string.sector_exclusion_confirm
                    state.editing -> R.string.sector_edit_save
                    else -> R.string.sector_editor_confirm
                },
            ),
        onClick = viewModel::save,
        enabled = state.canConfirm,
        loading = state.saving,
    )
}

@Composable
private fun SectorMetadataFields(
    state: SectorEditorUiState,
    viewModel: SectorEditorViewModel,
) {
    Text(
        stringResource(R.string.sector_editor_classification_title),
        color = MaterialTheme.colorScheme.onBackground,
        style = MaterialTheme.typography.titleSmall,
    )
    Column(verticalArrangement = Arrangement.spacedBy(AgroSpacing.xxs)) {
        state.allowedClassifications.forEach { classification ->
            ClassificationOption(
                classification = classification,
                selected = state.classification == classification,
                enabled = !state.saving,
                onSelect = { viewModel.selectClassification(classification) },
            )
        }
    }
    OutlinedTextField(
        value = state.sectorName,
        onValueChange = viewModel::updateName,
        modifier = Modifier.fillMaxWidth(),
        enabled = !state.saving,
        singleLine = true,
        label = { Text(stringResource(R.string.sector_editor_name_label)) },
    )
}

@Composable
private fun ExclusionPreview(plan: SectorExclusionPlan) {
    val name = plan.affected.name?.value ?: stringResource(R.string.sector_unnamed)
    Column(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(AgroSpacing.xxs),
    ) {
        Text(
            stringResource(R.string.sector_exclusion_title),
            color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            stringResource(R.string.sector_exclusion_body, name),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            stringResource(
                R.string.sector_exclusion_affected,
                name,
                plan.affectedArea?.displayText() ?: stringResource(R.string.sector_unclassified_unavailable),
                plan.remainingArea?.displayText() ?: stringResource(R.string.sector_unclassified_unavailable),
            ),
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            stringResource(
                R.string.sector_exclusion_new,
                plan.newArea?.displayText() ?: stringResource(R.string.sector_unclassified_unavailable),
            ),
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
internal fun ClassificationOption(
    classification: SectorClassification,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = AgroSpacing.minTouchTarget)
                .clip(MaterialTheme.shapes.small)
                .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
                .padding(horizontal = AgroSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
    ) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(sectorFillColor(classification)))
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Text(
            stringResource(categoryLabelRes(classification)),
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun draftProblemText(problem: SectorDraftProblem): String = stringResource(draftProblemRes(problem))

internal fun draftProblemRes(problem: SectorDraftProblem): Int =
    when (problem) {
        SectorDraftProblem.INVALID_GEOMETRY -> R.string.sector_problem_invalid
        SectorDraftProblem.OUTSIDE_PERIMETER -> R.string.sector_problem_outside
        SectorDraftProblem.OVERLAP -> R.string.sector_problem_overlap
        SectorDraftProblem.MISSING_PERIMETER -> R.string.sector_problem_missing_perimeter
        SectorDraftProblem.INCOMPATIBLE_CLASSIFICATION -> R.string.sector_problem_incompatible
        SectorDraftProblem.LIVESTOCK_HEAD_REMAINING -> R.string.sector_problem_livestock_head_remaining
        SectorDraftProblem.LIVESTOCK_HISTORY -> R.string.sector_problem_livestock_history
    }

private fun cameraForBoundary(boundary: FieldBoundary): BoundaryEditorCamera =
    BoundaryEditorCamera(
        latitude = boundary.vertices.sumOf { it.latitude } / boundary.vertices.size,
        longitude = boundary.vertices.sumOf { it.longitude } / boundary.vertices.size,
        zoom = DEFAULT_SECTOR_CAMERA_ZOOM,
    )

private fun SectorEditorUiState.mapState(): BoundaryEditorUiState =
    BoundaryEditorUiState(
        loadStatus = BoundaryEditorLoadStatus.READY,
        vertices = vertices,
        drawing = drawing,
        drag = drag,
        selectedVertex = selectedVertex,
        selectedEdges = selectedEdges,
        openPathValid = openPathValid,
        validating = validating,
        validationFailed = !closedValid,
        canUndo = canUndo,
        fitRevision = if (fieldBoundary != null) 1 else 0,
        notice = notice,
    )

private const val DEFAULT_SECTOR_CAMERA_ZOOM = 16.0
private const val ACTION_PANEL_HEIGHT_FRACTION = 0.48f
