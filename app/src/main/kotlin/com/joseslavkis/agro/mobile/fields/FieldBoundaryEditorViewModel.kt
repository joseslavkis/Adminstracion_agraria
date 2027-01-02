package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveRejection
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldWholeFieldPerimeterRepository
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorRepository
import com.joseslavkis.agro.mobile.core.domain.fields.WholeFieldPerimeterAdjustment
import com.joseslavkis.agro.mobile.core.domain.fields.wholeFieldPerimeterAdjustment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

enum class BoundaryEditorLoadStatus { LOADING, READY, NOT_FOUND, ERROR }

enum class BoundaryNotice { AMBIGUOUS_TARGET, MAX_VERTICES }

private const val MIN_POLYGON_VERTICES = 3

data class BoundaryImportPreview(
    val fileName: String,
    val format: String,
    val boundary: FieldBoundary,
)

/** Geometry shown while dragging. It is provisional and never persisted. */
data class BoundaryDragPreview(
    val target: BoundaryHit.DragTarget,
    val vertices: List<GeoPoint>,
    val area: Hectares?,
    val valid: Boolean,
    val version: Long,
) {
    val vertexIndex: Int
        get() = target.vertexIndex
}

data class BoundaryEditorUiState(
    val loadStatus: BoundaryEditorLoadStatus = BoundaryEditorLoadStatus.LOADING,
    val vertices: List<GeoPoint> = emptyList(),
    val drawing: Boolean = true,
    val boundary: FieldBoundary? = null,
    val estimatedArea: Hectares? = null,
    val openPathValid: Boolean? = null,
    val validating: Boolean = false,
    val validationFailed: Boolean = false,
    val drag: BoundaryDragPreview? = null,
    val selectedVertex: Int? = null,
    val selectedEdges: List<Int> = emptyList(),
    val crosshair: Boolean = false,
    val canUndo: Boolean = false,
    val isDirty: Boolean = false,
    val fitRevision: Int = 0,
    val camera: BoundaryEditorCamera = BoundaryEditorCamera.Default,
    val hasStoredBoundary: Boolean = false,
    val saving: Boolean = false,
    val saveFailed: Boolean = false,
    val blockedSectors: List<FieldSector> = emptyList(),
    val wholeFieldAdjustment: WholeFieldPerimeterAdjustment? = null,
    val saved: Boolean = false,
    val notice: BoundaryNotice? = null,
    val importPreview: BoundaryImportPreview? = null,
    val importError: BoundaryImportProblem? = null,
) {
    val topology: BoundaryTopology
        get() = if (drawing) BoundaryTopology.OPEN else BoundaryTopology.CLOSED

    val displayVertices: List<GeoPoint>
        get() = drag?.vertices ?: vertices

    val canAddVertex: Boolean
        get() =
            loadStatus == BoundaryEditorLoadStatus.READY && !saving && drag == null &&
                vertices.size < FieldBoundary.MAX_VERTICES

    val atMaxVertices: Boolean
        get() = vertices.size >= FieldBoundary.MAX_VERTICES

    val invalidShape: Boolean
        get() =
            when {
                drag != null -> !drag.valid
                topology == BoundaryTopology.OPEN -> openPathValid == false
                else -> validationFailed && vertices.size >= MIN_POLYGON_VERTICES
            }

    val validatingShape: Boolean
        get() = drag == null && validating

    val measuredArea: Hectares?
        get() =
            drag?.area
                ?: if (topology == BoundaryTopology.OPEN) estimatedArea ?: boundary?.area else boundary?.area

    val canClose: Boolean
        get() =
            loadStatus == BoundaryEditorLoadStatus.READY && drawing && boundary != null &&
                vertices.size >= MIN_POLYGON_VERTICES && !validating && drag == null && !saving

    val canConfirm: Boolean
        get() =
            loadStatus == BoundaryEditorLoadStatus.READY && !drawing && boundary != null &&
                !validating && drag == null && !saving
}

// One cohesive draft state machine: gestures, validation, persistence and history.
@Suppress("TooManyFunctions", "LargeClass")
class FieldBoundaryEditorViewModel(
    private val repository: FieldRepository,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    private val fieldId: FieldId? = null,
    initialBoundary: FieldBoundary? = null,
    private val calculationDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val sectorRepository: SectorRepository? = null,
) : ViewModel() {
    val isExisting: Boolean = fieldId != null

    private var currentOriginalVertices: List<GeoPoint> =
        if (fieldId == null) initialBoundary?.vertices.orEmpty() else emptyList()
    private val undoStack = ArrayDeque<BoundarySnapshot>()
    private var dragSession: DragSession? = null
    private var geometryRevision = 0L
    private var previewSequence = 0L
    private var persistedHistoryCount = 0
    private var validationJob: Job? = null
    private val previewRequests = Channel<PreviewRequest>(Channel.CONFLATED)
    private val _uiState: MutableStateFlow<BoundaryEditorUiState>
    val uiState: StateFlow<BoundaryEditorUiState>

    init {
        val persisted = readPersistedState()
        undoStack.addAll(persisted.history)
        persistedHistoryCount = persisted.history.size
        val initial = initialState(persisted, initialBoundary)
        _uiState = MutableStateFlow(initial)
        uiState = _uiState.asStateFlow()
        observePreviewRequests()
        if (initial.validating) scheduleValidation(initial.vertices, initial.topology)
        if (fieldId == null) persistState() else observeField(fieldId, persisted)
    }

    fun addVertex(point: GeoPoint) {
        val current = _uiState.value
        val ready = current.loadStatus == BoundaryEditorLoadStatus.READY && !current.saving && current.drag == null
        val appends = ready && point.isValidCoordinate() && current.vertices.lastOrNull() != point
        when {
            !appends -> {
                // Not ready, invalid coordinate or a repeated tap on the last point.
            }

            current.vertices.size >= FieldBoundary.MAX_VERTICES -> {
                updateState(current.copy(notice = BoundaryNotice.MAX_VERTICES))
            }

            else -> {
                commitGeometry(GeometryChange(vertices = current.vertices + point, drawing = current.drawing))
            }
        }
    }

    fun closeShape() {
        val current = _uiState.value
        if (!current.canClose) return
        pushHistory(current.snapshot())
        updateState(
            current.copy(
                drawing = false,
                selectedVertex = null,
                selectedEdges = emptyList(),
                notice = null,
            ),
        )
    }

    fun undo() {
        val current = _uiState.value
        if (current.loadStatus != BoundaryEditorLoadStatus.READY || current.saving || current.drag != null) return
        val previous = undoStack.removeLastOrNull() ?: return
        validationJob?.cancel()
        geometryRevision++
        val closed = !previous.drawing && previous.vertices.size >= MIN_POLYGON_VERTICES
        val validates = previous.vertices.size >= MIN_POLYGON_VERTICES
        val topology = if (closed) BoundaryTopology.CLOSED else BoundaryTopology.OPEN
        updateState(
            current.copy(
                vertices = previous.vertices,
                drawing = !closed,
                boundary = null,
                estimatedArea = null,
                openPathValid = null,
                validating = validates,
                validationFailed = false,
                drag = null,
                selectedVertex = null,
                selectedEdges = emptyList(),
                canUndo = undoStack.isNotEmpty(),
                isDirty = previous.vertices != currentOriginalVertices,
                saveFailed = false,
                saved = false,
                wholeFieldAdjustment = null,
                notice = null,
                importPreview = null,
                importError = null,
            ),
        )
        persistHistory()
        if (validates) scheduleValidation(previous.vertices, topology)
    }

    fun clearVertices() {
        val current = _uiState.value
        if (current.loadStatus != BoundaryEditorLoadStatus.READY || current.saving || current.drag != null) return
        if (current.vertices.isEmpty() && current.drawing) return
        commitGeometry(GeometryChange(vertices = emptyList(), drawing = true))
    }

    fun selectVertex(index: Int?) {
        val current = _uiState.value
        if (current.loadStatus != BoundaryEditorLoadStatus.READY || current.saving || current.drag != null) return
        val selected = index?.takeIf { it in current.vertices.indices }
        val edges = if (selected == null) current.selectedEdges else emptyList()
        if (selected == current.selectedVertex && edges == current.selectedEdges && current.notice == null) return
        updateState(current.copy(selectedVertex = selected, selectedEdges = edges, notice = null))
    }

    fun selectEdges(edges: List<Int>) {
        val current = _uiState.value
        if (current.loadStatus != BoundaryEditorLoadStatus.READY || current.saving || current.drag != null) return
        val selected =
            edges
                .distinct()
                .filter { current.topology.isValidSegment(it, current.vertices.size) }
        if (selected == current.selectedEdges && current.selectedVertex == null && current.notice == null) return
        updateState(current.copy(selectedVertex = null, selectedEdges = selected, notice = null))
    }

    fun clearSelection() {
        val current = _uiState.value
        if (current.loadStatus != BoundaryEditorLoadStatus.READY || current.saving || current.drag != null) return
        if (current.selectedVertex == null && current.selectedEdges.isEmpty() && current.notice == null) return
        updateState(current.copy(selectedVertex = null, selectedEdges = emptyList(), notice = null))
    }

    fun reportNotice(notice: BoundaryNotice?) {
        val current = _uiState.value
        if (current.loadStatus != BoundaryEditorLoadStatus.READY || current.saving || current.drag != null) return
        if (current.notice == notice) return
        updateState(current.copy(notice = notice))
    }

    fun setCrosshair(active: Boolean) {
        val current = _uiState.value
        if (current.saving || current.crosshair == active) return
        updateState(current.copy(crosshair = active, notice = null))
    }

    fun moveSelectedVertex(point: GeoPoint) {
        val index = _uiState.value.selectedVertex ?: return
        moveVertex(index, point)
    }

    fun moveVertex(
        index: Int,
        point: GeoPoint,
    ) {
        val current = _uiState.value
        val editable =
            current.loadStatus == BoundaryEditorLoadStatus.READY && !current.saving && current.drag == null
        if (!editable || index !in current.vertices.indices || !point.isValidCoordinate()) return
        if (current.vertices[index] == point) return
        val next = current.vertices.toMutableList().apply { set(index, point) }
        commitGeometry(GeometryChange(vertices = next, drawing = current.drawing, selectedVertex = index))
    }

    fun deleteSelectedVertex() {
        val current = _uiState.value
        val editable =
            current.loadStatus == BoundaryEditorLoadStatus.READY && !current.saving && current.drag == null
        val index = current.selectedVertex?.takeIf { editable && it in current.vertices.indices } ?: return
        val remaining = current.vertices.toMutableList().apply { removeAt(index) }
        commitGeometry(GeometryChange(vertices = remaining, drawing = current.drawing))
    }

    fun startDrag(target: BoundaryHit.DragTarget) {
        val current = _uiState.value
        val editable = current.loadStatus == BoundaryEditorLoadStatus.READY && !current.saving && current.drag == null
        if (!editable) return
        val valid =
            when (target) {
                is BoundaryHit.Vertex -> {
                    target.index in current.vertices.indices
                }

                is BoundaryHit.Midpoint -> {
                    current.topology.isValidSegment(target.edge, current.vertices.size) &&
                        current.vertices.size < FieldBoundary.MAX_VERTICES
                }
            }
        if (!valid || dragSession != null) return
        dragSession = DragSession(current.vertices, target, current.topology)
        if (current.notice != null) _uiState.value = current.copy(notice = null)
    }

    fun updateDrag(point: GeoPoint) {
        val session = dragSession
        val moved =
            if (session != null && point.isValidCoordinate()) {
                moveBoundaryPoint(session.original, session.target, point, session.topology)
            } else {
                null
            }
        if (session == null || moved == null) return
        val current = _uiState.value
        val preview =
            current.drag
                ?: BoundaryDragPreview(
                    target = session.target,
                    vertices = session.original,
                    area = current.measuredArea,
                    valid =
                        if (session.topology == BoundaryTopology.OPEN) {
                            current.openPathValid != false
                        } else {
                            !current.invalidShape
                        },
                    version = 0L,
                )
        if (moved == preview.vertices) return
        val next = preview.copy(vertices = moved, version = ++previewSequence)
        _uiState.value = current.copy(drag = next)
        previewRequests.trySend(PreviewRequest(next.version, moved, session.topology))
    }

    fun finishDrag(point: GeoPoint) {
        val session = dragSession ?: return
        dragSession = null
        val current = _uiState.value
        val preview = current.drag
        val moved =
            point.takeIf(GeoPoint::isValidCoordinate)?.let {
                moveBoundaryPoint(session.original, session.target, it, session.topology)
            }
        if (moved == null || moved == session.original) {
            if (preview != null) _uiState.value = current.copy(drag = null)
            return
        }
        if (preview != null) _uiState.value = current.copy(drag = null)
        commitGeometry(
            GeometryChange(
                vertices = moved,
                drawing = current.drawing,
                selectedVertex = session.target.vertexIndex,
                selectedEdges = session.target.resultingEdges(),
            ),
        )
    }

    fun cancelDrag() {
        dragSession = null
        val current = _uiState.value
        if (current.drag != null) _uiState.value = current.copy(drag = null)
    }

    fun previewImport(
        fileName: String,
        bytes: ByteArray,
    ) {
        when (val result = parseBoundaryFile(fileName, bytes)) {
            is BoundaryImportResult.Accepted -> {
                updateState(
                    _uiState.value.copy(
                        importPreview = BoundaryImportPreview(fileName, result.format, result.boundary),
                        importError = null,
                    ),
                )
            }

            is BoundaryImportResult.Rejected -> {
                updateState(_uiState.value.copy(importPreview = null, importError = result.problem))
            }
        }
    }

    fun reportImportProblem(problem: BoundaryImportProblem) {
        updateState(_uiState.value.copy(importPreview = null, importError = problem))
    }

    fun dismissImportPreview() {
        if (_uiState.value.importPreview != null) {
            updateState(_uiState.value.copy(importPreview = null))
        }
    }

    fun dismissImportError() {
        if (_uiState.value.importError != null) {
            updateState(_uiState.value.copy(importError = null))
        }
    }

    fun confirmImport() {
        val current = _uiState.value
        val preview = current.importPreview ?: return
        if (current.loadStatus != BoundaryEditorLoadStatus.READY || current.saving || current.drag != null) return
        dragSession = null
        commitGeometry(
            GeometryChange(
                vertices = preview.boundary.vertices,
                drawing = false,
                knownBoundary = preview.boundary,
                fitIncrement = 1,
            ),
        )
    }

    fun saveExisting() {
        val id = fieldId
        val current = _uiState.value
        if (id == null || current.loadStatus != BoundaryEditorLoadStatus.READY || !current.canConfirm) return
        val boundary = current.boundary ?: return
        updateState(current.savingState())
        viewModelScope.launch {
            val result = persistBoundaryResult { repository.setBoundary(id, boundary) }
            val latest = _uiState.value
            when {
                result is FieldSaveResult.Saved -> {
                    currentOriginalVertices = boundary.vertices
                    updateState(
                        latest.copy(
                            saving = false,
                            saved = true,
                            isDirty = false,
                            hasStoredBoundary = true,
                            blockedSectors = emptyList(),
                        ),
                    )
                }

                result is FieldSaveResult.Rejected && result.reason == FieldSaveRejection.INCOMPATIBLE_SECTORS -> {
                    val blocked = blockedSectorsFor(boundary)
                    updateState(latest.failedState(blocked, wholeFieldAdjustmentFor(boundary)))
                }

                else -> {
                    updateState(latest.copy(saving = false, saveFailed = true, blockedSectors = emptyList()))
                }
            }
        }
    }

    fun dismissBlockedSectors() {
        if (_uiState.value.blockedSectors.isNotEmpty()) {
            updateState(_uiState.value.copy(blockedSectors = emptyList(), wholeFieldAdjustment = null))
        }
    }

    fun cancelWholeFieldAdjustment() {
        val current = _uiState.value
        if (current.saving || current.wholeFieldAdjustment == null) return
        updateState(current.copy(wholeFieldAdjustment = null))
    }

    fun confirmWholeFieldAdjustment() {
        val current = _uiState.value
        val adjustment = current.wholeFieldAdjustment
        if (current.saving || adjustment == null) return
        val capability = repository as? FieldWholeFieldPerimeterRepository
        val id = fieldId
        if (capability == null || id == null) return
        updateState(current.savingState())
        viewModelScope.launch {
            val result = persistBoundaryResult { capability.setBoundaryWithWholeField(id, adjustment) }
            val latest = _uiState.value
            when {
                result is FieldSaveResult.Saved -> {
                    currentOriginalVertices = adjustment.boundary.vertices
                    updateState(
                        latest.copy(
                            saving = false,
                            saved = true,
                            isDirty = false,
                            hasStoredBoundary = true,
                            blockedSectors = emptyList(),
                        ),
                    )
                }

                result is FieldSaveResult.Rejected && result.reason == FieldSaveRejection.INCOMPATIBLE_SECTORS -> {
                    updateState(latest.failedState(blockedSectorsFor(adjustment.boundary)))
                }

                else -> {
                    updateState(latest.failedState())
                }
            }
        }
    }

    private fun BoundaryEditorUiState.savingState(): BoundaryEditorUiState =
        copy(
            saving = true,
            saveFailed = false,
            saved = false,
            blockedSectors = emptyList(),
            wholeFieldAdjustment = null,
        )

    private fun BoundaryEditorUiState.failedState(
        blocked: List<FieldSector> = emptyList(),
        adjustment: WholeFieldPerimeterAdjustment? = null,
    ): BoundaryEditorUiState =
        copy(
            saving = false,
            saveFailed = blocked.isEmpty(),
            blockedSectors = blocked,
            wholeFieldAdjustment = adjustment,
        )

    private suspend fun blockedSectorsFor(proposed: FieldBoundary?): List<FieldSector> {
        val repository = sectorRepository
        val id = fieldId
        if (repository == null || id == null) return emptyList()
        val sectors =
            try {
                repository.sectors(id).first()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                emptyList()
            }
        return if (proposed == null) sectors else sectors.filter { !it.geometry.isWithin(proposed) }
    }

    private suspend fun wholeFieldAdjustmentFor(proposed: FieldBoundary): WholeFieldPerimeterAdjustment? {
        val id = fieldId
        val sectorStore = sectorRepository
        if (id == null || sectorStore == null || repository !is FieldWholeFieldPerimeterRepository) return null
        return try {
            val sectors = sectorStore.sectors(id).first()
            val current = repository.field(id).first()
            if (current == null) {
                null
            } else {
                wholeFieldPerimeterAdjustment(current, current.copy(boundary = proposed), sectors)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            null
        }
    }

    fun clearExisting() {
        val id = fieldId ?: return
        val current = _uiState.value
        val allowed =
            current.loadStatus == BoundaryEditorLoadStatus.READY && !current.saving && current.drag == null &&
                current.hasStoredBoundary
        if (!allowed) return
        updateState(current.savingState())
        viewModelScope.launch {
            val result = persistBoundaryResult { repository.clearBoundary(id) }
            val latest = _uiState.value
            if (result is FieldSaveResult.Rejected && result.reason == FieldSaveRejection.INCOMPATIBLE_SECTORS) {
                val blocked = blockedSectorsFor(null)
                updateState(latest.copy(saving = false, saveFailed = blocked.isEmpty(), blockedSectors = blocked))
            } else if (result is FieldSaveResult.Saved) {
                validationJob?.cancel()
                geometryRevision++
                currentOriginalVertices = emptyList()
                undoStack.clear()
                persistHistory()
                updateState(
                    latest.copy(
                        saving = false,
                        saved = true,
                        hasStoredBoundary = false,
                        vertices = emptyList(),
                        drawing = true,
                        boundary = null,
                        estimatedArea = null,
                        openPathValid = null,
                        validating = false,
                        validationFailed = false,
                        drag = null,
                        selectedVertex = null,
                        selectedEdges = emptyList(),
                        notice = null,
                        isDirty = false,
                        canUndo = false,
                        importPreview = null,
                        importError = null,
                        blockedSectors = emptyList(),
                    ),
                )
            } else {
                updateState(latest.copy(saving = false, saveFailed = true, blockedSectors = emptyList()))
            }
        }
    }

    fun consumeSaved() {
        if (_uiState.value.saved) {
            updateState(_uiState.value.copy(saved = false))
        }
    }

    fun onCameraIdle(camera: BoundaryEditorCamera) {
        if (!camera.latitude.isFinite() || !camera.longitude.isFinite() || !camera.zoom.isFinite()) return
        val current = _uiState.value.camera
        if (abs(current.latitude - camera.latitude) < CAMERA_EPSILON &&
            abs(current.longitude - camera.longitude) < CAMERA_EPSILON &&
            abs(current.zoom - camera.zoom) < ZOOM_EPSILON
        ) {
            return
        }
        _uiState.value = _uiState.value.copy(camera = camera)
        savedStateHandle[KEY_CAMERA_LATITUDE] = camera.latitude
        savedStateHandle[KEY_CAMERA_LONGITUDE] = camera.longitude
        savedStateHandle[KEY_CAMERA_ZOOM] = camera.zoom
    }

    private fun initialState(
        persisted: PersistedEditor,
        initialBoundary: FieldBoundary?,
    ): BoundaryEditorUiState {
        if (fieldId != null) {
            return BoundaryEditorUiState(
                loadStatus = BoundaryEditorLoadStatus.LOADING,
                drawing = persisted.drawing ?: true,
                camera = persisted.camera,
                crosshair = persisted.crosshair,
            )
        }
        val vertices = persisted.vertices ?: initialBoundary?.vertices.orEmpty()
        val known = initialBoundary?.takeIf { it.vertices == vertices }
        val drawing = vertices.size < MIN_POLYGON_VERTICES || (persisted.drawing ?: (initialBoundary == null))
        val topology = if (drawing) BoundaryTopology.OPEN else BoundaryTopology.CLOSED
        return BoundaryEditorUiState(
            loadStatus = BoundaryEditorLoadStatus.READY,
            vertices = vertices,
            drawing = drawing,
            boundary = known,
            validating = vertices.size >= MIN_POLYGON_VERTICES && known == null,
            selectedVertex = persisted.selected?.takeIf { it in vertices.indices },
            selectedEdges = persisted.selectedEdges.distinct().filter { topology.isValidSegment(it, vertices.size) },
            crosshair = persisted.crosshair,
            canUndo = undoStack.isNotEmpty(),
            isDirty = vertices != currentOriginalVertices,
            fitRevision = if (vertices.isNotEmpty()) 1 else 0,
            camera = persisted.camera,
        )
    }

    private fun observePreviewRequests() {
        viewModelScope.launch(calculationDispatcher) {
            for (request in previewRequests) {
                val area = runCatching { FieldBoundary.estimateArea(request.vertices) }.getOrNull()
                val valid =
                    if (request.topology == BoundaryTopology.OPEN) {
                        runCatching { FieldBoundary.isValidOpenPath(request.vertices) }.getOrDefault(false)
                    } else {
                        runCatching { FieldBoundary.create(request.vertices) }.getOrNull() != null
                    }
                withContext(Dispatchers.Main.immediate) {
                    val current = _uiState.value
                    val drag = current.drag
                    if (drag != null && drag.version == request.version) {
                        _uiState.value = current.copy(drag = drag.copy(area = area, valid = valid))
                    }
                }
            }
        }
    }

    private fun observeField(
        id: FieldId,
        persisted: PersistedEditor,
    ) {
        viewModelScope.launch {
            repository
                .field(id)
                .catch {
                    if (_uiState.value.loadStatus == BoundaryEditorLoadStatus.LOADING) {
                        _uiState.value = _uiState.value.copy(loadStatus = BoundaryEditorLoadStatus.ERROR)
                    }
                }.collect { field ->
                    val current = _uiState.value
                    if (current.loadStatus != BoundaryEditorLoadStatus.LOADING) return@collect
                    if (field == null) {
                        _uiState.value = current.copy(loadStatus = BoundaryEditorLoadStatus.NOT_FOUND)
                        return@collect
                    }
                    applyLoadedField(field, persisted, current)
                }
        }
    }

    @Suppress("LongMethod") // A loaded field derives every draft flag from the same repository snapshot.
    private fun applyLoadedField(
        field: Field,
        persisted: PersistedEditor,
        current: BoundaryEditorUiState,
    ) {
        currentOriginalVertices = field.boundary?.vertices.orEmpty()
        val vertices = persisted.vertices ?: field.boundary?.vertices.orEmpty()
        val known = field.boundary?.takeIf { it.vertices == vertices }
        val storedDrawing = field.boundary == null
        val drawing = if (vertices.size < MIN_POLYGON_VERTICES) true else (persisted.drawing ?: storedDrawing)
        val topology = if (drawing) BoundaryTopology.OPEN else BoundaryTopology.CLOSED
        val ready =
            current.copy(
                loadStatus = BoundaryEditorLoadStatus.READY,
                vertices = vertices,
                drawing = drawing,
                boundary = known,
                estimatedArea = null,
                openPathValid = null,
                validating = vertices.size >= MIN_POLYGON_VERTICES && known == null,
                validationFailed = false,
                drag = null,
                selectedVertex = persisted.selected?.takeIf { it in vertices.indices },
                selectedEdges =
                    persisted.selectedEdges.distinct().filter {
                        topology.isValidSegment(it, vertices.size)
                    },
                canUndo = undoStack.isNotEmpty(),
                isDirty = vertices != currentOriginalVertices,
                fitRevision = if (vertices.isNotEmpty()) 1 else 0,
                hasStoredBoundary = field.boundary != null,
                wholeFieldAdjustment = null,
                notice = null,
                importPreview = null,
                importError = null,
            )
        updateState(ready)
        if (ready.validating) scheduleValidation(vertices, topology)
    }

    private fun commitGeometry(change: GeometryChange) {
        val vertices = change.vertices
        val current = _uiState.value
        validationJob?.cancel()
        geometryRevision++
        pushHistory(current.snapshot())
        val closed = !(change.drawing || vertices.size < MIN_POLYGON_VERTICES)
        val topology = if (closed) BoundaryTopology.CLOSED else BoundaryTopology.OPEN
        val known = change.knownBoundary?.takeIf { it.vertices == vertices }
        val validates = vertices.size >= MIN_POLYGON_VERTICES && known == null
        updateState(
            current.copy(
                vertices = vertices,
                drawing = !closed,
                boundary = known,
                estimatedArea = null,
                openPathValid = null,
                validating = validates,
                validationFailed = false,
                drag = null,
                selectedVertex = change.selectedVertex?.takeIf { it in vertices.indices },
                selectedEdges =
                    change.selectedEdges
                        .distinct()
                        .filter { topology.isValidSegment(it, vertices.size) },
                canUndo = undoStack.isNotEmpty(),
                isDirty = vertices != currentOriginalVertices,
                fitRevision = current.fitRevision + change.fitIncrement,
                saveFailed = false,
                blockedSectors = emptyList(),
                wholeFieldAdjustment = null,
                saved = false,
                notice = null,
                importPreview = null,
                importError = null,
            ),
        )
        if (_uiState.value.validating) scheduleValidation(vertices, topology)
    }

    private fun scheduleValidation(
        vertices: List<GeoPoint>,
        topology: BoundaryTopology,
    ) {
        validationJob?.cancel()
        val revision = ++geometryRevision
        _uiState.value =
            _uiState.value.copy(
                boundary = null,
                estimatedArea = null,
                openPathValid = null,
                validating = true,
                validationFailed = false,
            )
        validationJob =
            viewModelScope.launch(calculationDispatcher) {
                val openPathValid =
                    if (topology == BoundaryTopology.OPEN) {
                        runCatching { FieldBoundary.isValidOpenPath(vertices) }.getOrDefault(false)
                    } else {
                        null
                    }
                val result =
                    if (openPathValid == false) {
                        null
                    } else {
                        runCatching { FieldBoundary.create(vertices) }.getOrNull()
                    }
                val estimate = runCatching { FieldBoundary.estimateArea(vertices) }.getOrNull()
                withContext(Dispatchers.Main.immediate) {
                    if (revision != geometryRevision) return@withContext
                    val current = _uiState.value
                    updateState(
                        current.copy(
                            boundary = result,
                            estimatedArea = estimate,
                            openPathValid = openPathValid,
                            validating = false,
                            validationFailed = result == null && current.vertices.size >= MIN_POLYGON_VERTICES,
                        ),
                    )
                }
            }
    }

    private fun pushHistory(snapshot: BoundarySnapshot) {
        undoStack.addLast(snapshot)
        while (undoStack.size > MAX_UNDO_STEPS) {
            undoStack.removeFirst()
        }
        persistHistory()
    }

    private fun BoundaryEditorUiState.snapshot(): BoundarySnapshot = BoundarySnapshot(vertices, drawing)

    private fun updateState(state: BoundaryEditorUiState) {
        _uiState.value = state
        persistState()
    }

    private fun persistState() {
        val state = _uiState.value
        savedStateHandle[KEY_SELECTED] = state.selectedVertex ?: NO_SELECTION
        savedStateHandle[KEY_SELECTED_EDGES] = state.selectedEdges.toIntArray()
        savedStateHandle[KEY_CROSSHAIR] = state.crosshair
        if (state.loadStatus != BoundaryEditorLoadStatus.READY) return
        savedStateHandle[KEY_VERTICES] = encodePoints(state.vertices)
        savedStateHandle[KEY_DRAWING] = state.drawing
    }

    private fun persistHistory() {
        val kept = boundedHistory(undoStack.toList())
        kept.forEachIndexed { index, snapshot ->
            savedStateHandle[historyVerticesKey(index)] = encodePoints(snapshot.vertices)
            savedStateHandle[historyDrawingKey(index)] = snapshot.drawing
        }
        for (index in kept.size until persistedHistoryCount) {
            savedStateHandle.remove<DoubleArray>(historyVerticesKey(index))
            savedStateHandle.remove<Boolean>(historyDrawingKey(index))
        }
        savedStateHandle[KEY_HISTORY_COUNT] = kept.size
        persistedHistoryCount = kept.size
    }

    private fun boundedHistory(snapshots: List<BoundarySnapshot>): List<BoundarySnapshot> {
        val kept = mutableListOf<BoundarySnapshot>()
        var total = 0
        for (snapshot in snapshots.asReversed()) {
            if (kept.isNotEmpty() && total + snapshot.vertices.size > MAX_RESTORED_HISTORY_VERTICES) break
            kept.add(snapshot)
            total += snapshot.vertices.size
        }
        return kept.asReversed()
    }

    private fun readPersistedState(): PersistedEditor {
        val selected = savedStateHandle.get<Int>(KEY_SELECTED)?.takeIf { it >= 0 }
        val selectedEdges = savedStateHandle.get<IntArray>(KEY_SELECTED_EDGES)?.toList().orEmpty()
        val drawing = savedStateHandle.get<Boolean>(KEY_DRAWING)
        val vertices =
            if (savedStateHandle.contains(KEY_VERTICES)) {
                decodePoints(savedStateHandle.get<DoubleArray>(KEY_VERTICES))
            } else {
                null
            }
        return PersistedEditor(
            vertices = vertices,
            drawing = drawing,
            selected = selected,
            selectedEdges = selectedEdges,
            crosshair = savedStateHandle.get<Boolean>(KEY_CROSSHAIR) ?: false,
            camera =
                restoredCamera(
                    savedStateHandle.get<Double>(KEY_CAMERA_LATITUDE),
                    savedStateHandle.get<Double>(KEY_CAMERA_LONGITUDE),
                    savedStateHandle.get<Double>(KEY_CAMERA_ZOOM),
                ),
            history = readHistory(),
        )
    }

    private fun readHistory(): List<BoundarySnapshot> {
        val count = savedStateHandle.get<Int>(KEY_HISTORY_COUNT) ?: 0
        val candidates =
            (0 until count).mapNotNull { index ->
                val decoded = decodePoints(savedStateHandle.get<DoubleArray>(historyVerticesKey(index)))
                val vertices = decoded?.takeIf { points -> points.all { it.isValidCoordinate() } }
                vertices?.let { points ->
                    val drawing = savedStateHandle.get<Boolean>(historyDrawingKey(index)) ?: false
                    BoundarySnapshot(points, drawing) to points.size
                }
            }
        val restored = mutableListOf<BoundarySnapshot>()
        var total = 0
        var withinBudget = true
        candidates.forEach { (snapshot, size) ->
            if (withinBudget && (restored.isEmpty() || total + size <= MAX_RESTORED_HISTORY_VERTICES)) {
                restored.add(snapshot)
                total += size
            } else {
                withinBudget = false
            }
        }
        return restored
    }

    private fun restoredCamera(
        latitude: Double?,
        longitude: Double?,
        zoom: Double?,
    ): BoundaryEditorCamera {
        if (latitude == null || longitude == null || zoom == null) return BoundaryEditorCamera.Default
        return if (GeoPoint(latitude, longitude).isValidCoordinate()) {
            BoundaryEditorCamera(latitude, longitude, zoom)
        } else {
            BoundaryEditorCamera.Default
        }
    }

    private suspend fun persistBoundaryResult(operation: suspend () -> FieldSaveResult): FieldSaveResult? =
        try {
            operation()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            null
        }

    private data class PersistedEditor(
        val vertices: List<GeoPoint>?,
        val drawing: Boolean?,
        val selected: Int?,
        val selectedEdges: List<Int>,
        val crosshair: Boolean,
        val camera: BoundaryEditorCamera,
        val history: List<BoundarySnapshot>,
    )

    private data class BoundarySnapshot(
        val vertices: List<GeoPoint>,
        val drawing: Boolean,
    )

    private data class GeometryChange(
        val vertices: List<GeoPoint>,
        val drawing: Boolean,
        val selectedVertex: Int? = null,
        val selectedEdges: List<Int> = emptyList(),
        val knownBoundary: FieldBoundary? = null,
        val fitIncrement: Int = 0,
    )

    private data class DragSession(
        val original: List<GeoPoint>,
        val target: BoundaryHit.DragTarget,
        val topology: BoundaryTopology,
    )

    private data class PreviewRequest(
        val version: Long,
        val vertices: List<GeoPoint>,
        val topology: BoundaryTopology,
    )

    private companion object {
        const val MAX_UNDO_STEPS = 20
        const val MAX_RESTORED_HISTORY_VERTICES = 12_000
        const val NO_SELECTION = -1
        const val CAMERA_EPSILON = 1e-7
        const val ZOOM_EPSILON = 1e-4
        const val KEY_VERTICES = "boundaryEditor.vertices"
        const val KEY_DRAWING = "boundaryEditor.drawing"
        const val KEY_SELECTED = "boundaryEditor.selected"
        const val KEY_SELECTED_EDGES = "boundaryEditor.selectedEdges"
        const val KEY_CROSSHAIR = "boundaryEditor.crosshair"
        const val KEY_HISTORY_COUNT = "boundaryEditor.history.count"
        const val KEY_CAMERA_LATITUDE = "boundaryEditor.camera.latitude"
        const val KEY_CAMERA_LONGITUDE = "boundaryEditor.camera.longitude"
        const val KEY_CAMERA_ZOOM = "boundaryEditor.camera.zoom"
        const val HISTORY_PREFIX = "boundaryEditor.history."

        fun historyVerticesKey(index: Int): String = "$HISTORY_PREFIX$index.vertices"

        fun historyDrawingKey(index: Int): String = "$HISTORY_PREFIX$index.drawing"
    }
}
