package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlin.math.abs

enum class BoundaryEditorLoadStatus { LOADING, READY, NOT_FOUND, ERROR }

private const val MIN_POLYGON_VERTICES = 3

data class BoundaryImportPreview(
    val fileName: String,
    val format: String,
    val boundary: FieldBoundary,
)

data class BoundaryEditorUiState(
    val loadStatus: BoundaryEditorLoadStatus = BoundaryEditorLoadStatus.LOADING,
    val mode: BoundaryEditorMode = BoundaryEditorMode.EXPLORE,
    val vertices: List<GeoPoint> = emptyList(),
    val boundary: FieldBoundary? = null,
    val selectedVertex: Int? = null,
    val canUndo: Boolean = false,
    val isDirty: Boolean = false,
    val showBaseMap: Boolean = true,
    val fitRevision: Int = 0,
    val camera: BoundaryEditorCamera = BoundaryEditorCamera.Default,
    val hasStoredBoundary: Boolean = false,
    val saving: Boolean = false,
    val saveFailed: Boolean = false,
    val saved: Boolean = false,
    val importPreview: BoundaryImportPreview? = null,
    val importError: BoundaryImportProblem? = null,
) {
    val canAddVertex: Boolean
        get() = loadStatus == BoundaryEditorLoadStatus.READY && vertices.size < FieldBoundary.MAX_VERTICES

    val atMaxVertices: Boolean
        get() = vertices.size >= FieldBoundary.MAX_VERTICES

    val invalidShape: Boolean
        get() = vertices.size >= MIN_POLYGON_VERTICES && boundary == null

    val canConfirm: Boolean
        get() = loadStatus == BoundaryEditorLoadStatus.READY && boundary != null && !saving
}

@Suppress("TooManyFunctions") // One action per editor gesture keeps the draft state cohesive.
class FieldBoundaryEditorViewModel(
    private val repository: FieldRepository,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    private val fieldId: FieldId? = null,
    initialBoundary: FieldBoundary? = null,
) : ViewModel() {
    val isExisting: Boolean = fieldId != null

    private val originalVertices =
        if (fieldId == null) {
            initialBoundary?.vertices.orEmpty()
        } else {
            emptyList()
        }
    private var currentOriginalVertices: List<GeoPoint> = originalVertices
    private val undoStack = ArrayDeque<List<GeoPoint>>()
    private val _uiState: MutableStateFlow<BoundaryEditorUiState>
    val uiState: StateFlow<BoundaryEditorUiState>

    init {
        val persisted = readPersistedState()
        val initial =
            if (fieldId == null) {
                val vertices = persisted.vertices ?: originalVertices
                BoundaryEditorUiState(
                    loadStatus = BoundaryEditorLoadStatus.READY,
                    mode = persisted.mode,
                    showBaseMap = persisted.showBaseMap,
                    camera = persisted.camera,
                    selectedVertex = persisted.selected,
                    fitRevision = if (vertices.isNotEmpty()) 1 else 0,
                    hasStoredBoundary = false,
                ).withVertices(vertices, persisted.selected)
            } else {
                BoundaryEditorUiState(
                    loadStatus = BoundaryEditorLoadStatus.LOADING,
                    mode = persisted.mode,
                    showBaseMap = persisted.showBaseMap,
                    camera = persisted.camera,
                    selectedVertex = persisted.selected,
                )
            }
        _uiState = MutableStateFlow(initial)
        uiState = _uiState.asStateFlow()
        if (fieldId != null) {
            observeField(fieldId, persisted.vertices)
        } else {
            persistState()
        }
    }

    fun addVertex(point: GeoPoint) {
        val current = _uiState.value
        if (!current.canAddVertex || current.saving || !point.isValidCoordinate()) return
        pushHistory(current.vertices)
        applyVertices(current.vertices + point, selected = null)
    }

    fun selectVertex(index: Int?) {
        val current = _uiState.value
        if (current.loadStatus != BoundaryEditorLoadStatus.READY) return
        val selected = index?.takeIf { it in current.vertices.indices }
        if (selected == current.selectedVertex) return
        updateState(current.copy(selectedVertex = selected))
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
        if (current.saving || index !in current.vertices.indices || !point.isValidCoordinate()) return
        if (current.vertices[index] == point) return
        pushHistory(current.vertices)
        val next = current.vertices.toMutableList()
        next[index] = point
        applyVertices(next, selected = index)
    }

    fun deleteSelectedVertex() {
        val current = _uiState.value
        val index = current.selectedVertex ?: return
        if (current.saving || index !in current.vertices.indices) return
        pushHistory(current.vertices)
        val next = current.vertices.toMutableList()
        next.removeAt(index)
        applyVertices(next, selected = null)
    }

    fun clearVertices() {
        val current = _uiState.value
        if (current.saving || current.vertices.isEmpty()) return
        pushHistory(current.vertices)
        applyVertices(emptyList(), selected = null)
    }

    fun undo() {
        val current = _uiState.value
        if (current.saving) return
        val previous = undoStack.removeLastOrNull() ?: return
        applyVertices(previous, selected = null)
    }

    fun changeMode(mode: BoundaryEditorMode) {
        val current = _uiState.value
        if (current.saving || mode == current.mode) return
        updateState(
            current.copy(
                mode = mode,
                selectedVertex = if (mode == BoundaryEditorMode.VERTEX) current.selectedVertex else null,
            ),
        )
    }

    fun toggleBaseMap() {
        val current = _uiState.value
        updateState(current.copy(showBaseMap = !current.showBaseMap))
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
        if (current.saving) return
        pushHistory(current.vertices)
        val next =
            applyVerticesState(
                current.copy(
                    importPreview = null,
                    importError = null,
                    mode = BoundaryEditorMode.VERTEX,
                ),
                preview.boundary.vertices,
                selected = null,
                fitIncrement = 1,
            )
        updateState(next)
    }

    fun saveExisting() {
        val id = fieldId
        val current = _uiState.value
        if (id == null || current.loadStatus != BoundaryEditorLoadStatus.READY || current.saving) return
        val boundary = current.boundary ?: return
        updateState(current.copy(saving = true, saveFailed = false, saved = false))
        viewModelScope.launch {
            val saved = persistBoundary { repository.setBoundary(id, boundary) }
            val latest = _uiState.value
            if (saved) {
                currentOriginalVertices = boundary.vertices
                updateState(latest.copy(saving = false, saved = true, isDirty = false, hasStoredBoundary = true))
            } else {
                updateState(latest.copy(saving = false, saveFailed = true))
            }
        }
    }

    fun clearExisting() {
        val id = fieldId ?: return
        val current = _uiState.value
        if (current.loadStatus != BoundaryEditorLoadStatus.READY || current.saving || !current.hasStoredBoundary) return
        updateState(current.copy(saving = true, saveFailed = false, saved = false))
        viewModelScope.launch {
            val cleared = persistBoundary { repository.clearBoundary(id) }
            val latest = _uiState.value
            if (cleared) {
                currentOriginalVertices = emptyList()
                undoStack.clear()
                val cleared =
                    applyVerticesState(
                        latest.copy(saving = false, hasStoredBoundary = false),
                        emptyList(),
                        selected = null,
                    ).copy(saved = true)
                updateState(cleared)
            } else {
                updateState(latest.copy(saving = false, saveFailed = true))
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

    private fun observeField(
        id: FieldId,
        restoredDraft: List<GeoPoint>?,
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
                    currentOriginalVertices = field.boundary?.vertices.orEmpty()
                    val vertices = restoredDraft ?: field.boundary?.vertices.orEmpty()
                    val ready =
                        current
                            .copy(
                                loadStatus = BoundaryEditorLoadStatus.READY,
                                fitRevision = if (vertices.isNotEmpty()) 1 else 0,
                                hasStoredBoundary = field.boundary != null,
                            ).withVertices(vertices, current.selectedVertex)
                    updateState(ready)
                }
        }
    }

    private fun applyVertices(
        vertices: List<GeoPoint>,
        selected: Int?,
    ) {
        val next = applyVerticesState(_uiState.value, vertices, selected)
        updateState(next)
    }

    private fun BoundaryEditorUiState.withVertices(
        vertices: List<GeoPoint>,
        selected: Int?,
    ): BoundaryEditorUiState =
        copy(
            vertices = vertices,
            boundary = FieldBoundary.create(vertices),
            selectedVertex = selected?.takeIf { it in vertices.indices },
            canUndo = undoStack.isNotEmpty(),
            isDirty = vertices != currentOriginalVertices,
        )

    private fun applyVerticesState(
        state: BoundaryEditorUiState,
        vertices: List<GeoPoint>,
        selected: Int?,
        fitIncrement: Int = 0,
    ): BoundaryEditorUiState =
        state.withVertices(vertices, selected).copy(
            fitRevision = state.fitRevision + fitIncrement,
            saveFailed = false,
            saved = false,
        )

    private fun pushHistory(vertices: List<GeoPoint>) {
        undoStack.addLast(vertices)
        while (undoStack.size > MAX_UNDO_STEPS) {
            undoStack.removeFirst()
        }
    }

    private fun updateState(state: BoundaryEditorUiState) {
        _uiState.value = state
        persistState()
    }

    private fun persistState() {
        val state = _uiState.value
        savedStateHandle[KEY_MODE] = state.mode.name
        savedStateHandle[KEY_SELECTED] = state.selectedVertex ?: NO_SELECTION
        savedStateHandle[KEY_SHOW_BASE] = state.showBaseMap
        savedStateHandle[KEY_CAMERA_LATITUDE] = state.camera.latitude
        savedStateHandle[KEY_CAMERA_LONGITUDE] = state.camera.longitude
        savedStateHandle[KEY_CAMERA_ZOOM] = state.camera.zoom
        if (state.loadStatus == BoundaryEditorLoadStatus.READY) {
            savedStateHandle[KEY_VERTICES] = encodePoints(state.vertices)
        }
    }

    private fun readPersistedState(): PersistedEditor {
        val mode =
            savedStateHandle.get<String>(KEY_MODE)?.let { raw ->
                BoundaryEditorMode.entries.firstOrNull { it.name == raw }
            } ?: BoundaryEditorMode.EXPLORE
        val selected = savedStateHandle.get<Int>(KEY_SELECTED)?.takeIf { it >= 0 }
        val showBaseMap = savedStateHandle.get<Boolean>(KEY_SHOW_BASE) ?: true
        val camera =
            restoredCamera(
                savedStateHandle.get<Double>(KEY_CAMERA_LATITUDE),
                savedStateHandle.get<Double>(KEY_CAMERA_LONGITUDE),
                savedStateHandle.get<Double>(KEY_CAMERA_ZOOM),
            )
        val vertices =
            if (savedStateHandle.contains(KEY_VERTICES)) {
                decodePoints(savedStateHandle.get<DoubleArray>(KEY_VERTICES))
            } else {
                null
            }
        return PersistedEditor(vertices, mode, selected, showBaseMap, camera)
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

    private suspend fun persistBoundary(operation: suspend () -> FieldSaveResult): Boolean =
        try {
            operation() is FieldSaveResult.Saved
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            false
        }

    private data class PersistedEditor(
        val vertices: List<GeoPoint>?,
        val mode: BoundaryEditorMode,
        val selected: Int?,
        val showBaseMap: Boolean,
        val camera: BoundaryEditorCamera,
    )

    private companion object {
        const val MAX_UNDO_STEPS = 20
        const val NO_SELECTION = -1
        const val CAMERA_EPSILON = 1e-7
        const val ZOOM_EPSILON = 1e-4
        const val KEY_VERTICES = "boundaryEditor.vertices"
        const val KEY_MODE = "boundaryEditor.mode"
        const val KEY_SELECTED = "boundaryEditor.selected"
        const val KEY_SHOW_BASE = "boundaryEditor.showBaseMap"
        const val KEY_CAMERA_LATITUDE = "boundaryEditor.camera.latitude"
        const val KEY_CAMERA_LONGITUDE = "boundaryEditor.camera.longitude"
        const val KEY_CAMERA_ZOOM = "boundaryEditor.camera.zoom"
    }
}
