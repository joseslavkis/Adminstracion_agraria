package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorRepository
import com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.SharedBoundaryEditRequest
import com.joseslavkis.agro.mobile.core.domain.fields.previewSharedBoundaryEdit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Instant

// Cohesive shared-boundary draft: neighbor discovery, coordinated drag validation and atomic replace.
@Suppress("TooManyFunctions", "LargeClass")
class SharedBoundaryEditorViewModel(
    private val fieldRepository: FieldRepository,
    private val sectorRepository: SectorRepository,
    private val fieldId: FieldId,
    private val sourceSectorId: SectorId,
    private val calculationDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clock: Clock = Clock.systemUTC(),
) : ViewModel() {
    private var field: Field? = null
    private var existingSectors: List<FieldSector> = emptyList()
    private var firstSector: FieldSector? = null
    private var secondSector: FieldSector? = null
    private var selectedBoundary: List<GeoPoint> = emptyList()
    private var validationJob: Job? = null
    private var validationVersion = 0L
    private var dragSequence = 0L
    private var dragSession: SharedBoundaryDragSession? = null

    private val _uiState = MutableStateFlow(SharedBoundaryEditorUiState())
    val uiState: StateFlow<SharedBoundaryEditorUiState> = _uiState.asStateFlow()

    init {
        observeRepository()
    }

    fun selectNeighbor(neighborId: SectorId) {
        val current = _uiState.value
        val neighbor = current.neighbors.firstOrNull { it.sector.id == neighborId }
        val source = current.sourceSector
        if (neighbor == null || source == null) return
        if (current.saving || current.drag != null) return
        firstSector = source
        secondSector = neighbor.sector
        selectedBoundary = neighbor.boundary
        _uiState.value =
            current.copy(
                loadStatus = SharedBoundaryLoadStatus.READY,
                firstSector = source,
                secondSector = neighbor.sector,
                selectedBoundary = neighbor.boundary,
                vertices = neighbor.boundary,
                drag = null,
                dragProblem = null,
                selectedVertex = null,
                selectedEdges = emptyList(),
                openPathValid = null,
                validating = false,
                problem = null,
                preview = null,
                notice = null,
                saveFailed = false,
            )
        scheduleValidation(neighbor.boundary)
    }

    fun selectVertex(index: Int?) {
        val current = _uiState.value
        if (!canEdit(current)) return
        val selected = index?.takeIf { it in current.vertices.indices }
        val edges = if (selected == null) current.selectedEdges else emptyList()
        if (selected == current.selectedVertex && edges == current.selectedEdges && current.notice == null) return
        _uiState.value = current.copy(selectedVertex = selected, selectedEdges = edges, notice = null)
    }

    fun selectEdges(edges: List<Int>) {
        val current = _uiState.value
        if (!canEdit(current)) return
        val selected = edges.distinct().filter { current.topology.isValidSegment(it, current.vertices.size) }
        if (selected == current.selectedEdges && current.selectedVertex == null && current.notice == null) return
        _uiState.value = current.copy(selectedVertex = null, selectedEdges = selected, notice = null)
    }

    fun clearSelection() {
        val current = _uiState.value
        if (!canEdit(current)) return
        if (current.selectedVertex == null && current.selectedEdges.isEmpty() && current.notice == null) return
        _uiState.value = current.copy(selectedVertex = null, selectedEdges = emptyList(), notice = null)
    }

    fun reportNotice(notice: BoundaryNotice?) {
        val current = _uiState.value
        if (!canEdit(current) || current.notice == notice) return
        _uiState.value = current.copy(notice = notice)
    }

    fun startDrag(target: BoundaryHit.DragTarget) {
        val current = _uiState.value
        if (!canEdit(current) || dragSession != null) return
        val valid =
            when (target) {
                is BoundaryHit.Vertex -> {
                    target.index in 1 until current.vertices.lastIndex
                }

                is BoundaryHit.Midpoint -> {
                    current.topology.isValidSegment(target.edge, current.vertices.size) &&
                        current.vertices.size < FieldBoundary.MAX_VERTICES
                }
            }
        if (!valid) return
        dragSession = SharedBoundaryDragSession(current.vertices, target)
        if (current.notice != null) _uiState.value = current.copy(notice = null)
    }

    fun updateDrag(point: GeoPoint) {
        val session = dragSession ?: return
        val moved =
            point.takeIf(GeoPoint::isValidCoordinate)?.let {
                moveBoundaryPoint(session.original, session.target, it, BoundaryTopology.OPEN)
            } ?: return
        val current = _uiState.value
        if (moved != current.drag?.vertices) {
            val version = ++dragSequence
            _uiState.value =
                current.copy(
                    drag = BoundaryDragPreview(session.target, moved, area = null, valid = false, version = version),
                    dragProblem = null,
                    notice = null,
                )
            scheduleValidation(moved, isDrag = true, dragVersion = version)
        }
    }

    fun finishDrag(point: GeoPoint) {
        val session = dragSession ?: return
        dragSession = null
        val current = _uiState.value
        val moved =
            point.takeIf(GeoPoint::isValidCoordinate)?.let {
                moveBoundaryPoint(session.original, session.target, it, BoundaryTopology.OPEN)
            }
        if (moved == null || moved == session.original) {
            _uiState.value = current.copy(drag = null, dragProblem = null)
            return
        }
        _uiState.value =
            current.copy(
                vertices = moved,
                drag = null,
                dragProblem = null,
                selectedVertex = session.target.vertexIndex,
                selectedEdges = session.target.resultingEdges(),
                openPathValid = null,
                validating = false,
                problem = null,
                preview = null,
                notice = null,
                saveFailed = false,
            )
        scheduleValidation(moved)
    }

    fun cancelDrag() {
        if (dragSession == null) return
        dragSession = null
        val current = _uiState.value
        _uiState.value = current.copy(drag = null, dragProblem = null)
    }

    fun insertMidpointOnSelectedEdge() {
        val current = _uiState.value
        val ready = canEdit(current) && !current.saving && current.vertices.size >= 2
        val edge =
            if (ready) {
                current.selectedEdges.singleOrNull()?.takeIf {
                    current.topology.isValidSegment(it, current.vertices.size)
                } ?: longestEdge(current.vertices)
            } else {
                null
            }
        val endpoints = edge?.let { current.topology.segmentEndpoints(current.vertices, it) }
        val midpoint =
            endpoints?.let { (start, end) ->
                GeoPoint((start.latitude + end.latitude) / 2.0, (start.longitude + end.longitude) / 2.0)
            }
        val moved =
            if (edge == null || midpoint == null) {
                null
            } else {
                moveBoundaryPoint(current.vertices, BoundaryHit.Midpoint(edge), midpoint, current.topology)
            }
        if (edge == null || moved == null) return
        _uiState.value =
            current.copy(
                vertices = moved,
                selectedVertex = edge + 1,
                selectedEdges = emptyList(),
                openPathValid = null,
                validating = false,
                problem = null,
                preview = null,
                notice = null,
                saveFailed = false,
            )
        scheduleValidation(moved)
    }

    fun resetEdit() {
        val current = _uiState.value
        if (!canEdit(current) || !current.changed || current.saving) return
        dragSession = null
        _uiState.value =
            current.copy(
                vertices = current.selectedBoundary,
                drag = null,
                dragProblem = null,
                selectedVertex = null,
                selectedEdges = emptyList(),
                openPathValid = null,
                validating = false,
                problem = null,
                preview = null,
                notice = null,
                saveFailed = false,
            )
        scheduleValidation(current.selectedBoundary)
    }

    fun save() {
        val current = _uiState.value
        val preview = current.preview
        if (!current.canConfirm || preview == null) return
        val expected = existingSectors
        _uiState.value = current.copy(saving = true, saveFailed = false)
        viewModelScope.launch {
            val result =
                try {
                    sectorRepository.replace(fieldId, expected, preview.sectors)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
            val latest = _uiState.value
            _uiState.value =
                if (result is SectorSaveResult.Saved) {
                    latest.copy(saving = false, saveFailed = false, saved = true)
                } else {
                    latest.copy(saving = false, saveFailed = true)
                }
        }
    }

    private fun observeRepository() {
        viewModelScope.launch {
            combine(
                fieldRepository.field(fieldId),
                sectorRepository.sectors(fieldId),
            ) { field, sectors -> field to sectors }
                .catch {
                    setLoadFailure(SharedBoundaryLoadStatus.ERROR)
                }.collect { (newField, newSectors) -> onRepositoryData(newField, newSectors) }
        }
    }

    private suspend fun onRepositoryData(
        newField: Field?,
        newSectors: List<FieldSector>,
    ) {
        if (_uiState.value.saved) return
        val current = _uiState.value
        field = newField
        existingSectors = newSectors
        val boundary = newField?.boundary
        val source = newSectors.singleOrNull { it.id == sourceSectorId }
        when {
            newField == null -> {
                setLoadFailure(SharedBoundaryLoadStatus.NOT_FOUND)
            }

            boundary == null -> {
                setLoadFailure(SharedBoundaryLoadStatus.NO_PERIMETER)
            }

            source == null -> {
                setLoadFailure(SharedBoundaryLoadStatus.NO_NEIGHBOR)
            }

            else -> {
                val neighbors = withContext(calculationDispatcher) { sharedBoundaryNeighbors(source, newSectors) }
                if (field === newField && existingSectors === newSectors) {
                    applyNeighbors(current, boundary, newSectors, source, neighbors)
                }
            }
        }
    }

    private fun applyNeighbors(
        current: SharedBoundaryEditorUiState,
        boundary: FieldBoundary,
        newSectors: List<FieldSector>,
        source: FieldSector,
        neighbors: List<SharedBoundaryNeighbor>,
    ) {
        val previous = current.secondSector?.id?.let { id -> neighbors.firstOrNull { it.sector.id == id } }
        val base = baseState(current, boundary, newSectors, source, neighbors)
        when {
            neighbors.isEmpty() -> {
                setLoadFailure(SharedBoundaryLoadStatus.NO_NEIGHBOR)
            }

            previous != null &&
                current.loadStatus == SharedBoundaryLoadStatus.READY &&
                sameSharedBoundaryLine(previous.boundary, current.selectedBoundary) -> {
                continueEditing(base, previous)
            }

            neighbors.size == 1 -> {
                beginEditing(base, neighbors.single())
            }

            else -> {
                showNeighborPicker(base)
            }
        }
    }

    private fun continueEditing(
        base: SharedBoundaryEditorUiState,
        neighbor: SharedBoundaryNeighbor,
    ) {
        val source = base.sourceSector ?: return
        firstSector = source
        secondSector = neighbor.sector
        selectedBoundary = neighbor.boundary
        val draft = base.vertices.ifEmpty { neighbor.boundary }
        _uiState.value =
            base.copy(
                loadStatus = SharedBoundaryLoadStatus.READY,
                firstSector = source,
                secondSector = neighbor.sector,
                selectedBoundary = neighbor.boundary,
                vertices = draft,
                drag = null,
                dragProblem = null,
            )
        scheduleValidation(draft)
    }

    private fun showNeighborPicker(base: SharedBoundaryEditorUiState) {
        validationJob?.cancel()
        dragSession = null
        firstSector = null
        secondSector = null
        selectedBoundary = emptyList()
        _uiState.value =
            base.copy(
                loadStatus = SharedBoundaryLoadStatus.PICK_NEIGHBOR,
                firstSector = null,
                secondSector = null,
                selectedBoundary = emptyList(),
                vertices = emptyList(),
                drag = null,
                dragProblem = null,
                selectedVertex = null,
                selectedEdges = emptyList(),
                openPathValid = null,
                validating = false,
                problem = null,
                preview = null,
            )
    }

    private fun baseState(
        current: SharedBoundaryEditorUiState,
        boundary: FieldBoundary,
        newSectors: List<FieldSector>,
        source: FieldSector,
        neighbors: List<SharedBoundaryNeighbor>,
    ): SharedBoundaryEditorUiState =
        current.copy(
            fieldBoundary = boundary,
            contextSectors = newSectors,
            sourceSector = source,
            neighbors = neighbors,
        )

    private fun beginEditing(
        base: SharedBoundaryEditorUiState,
        neighbor: SharedBoundaryNeighbor,
    ) {
        val source = base.sourceSector ?: return
        firstSector = source
        secondSector = neighbor.sector
        selectedBoundary = neighbor.boundary
        _uiState.value =
            base.copy(
                loadStatus = SharedBoundaryLoadStatus.READY,
                firstSector = source,
                secondSector = neighbor.sector,
                selectedBoundary = neighbor.boundary,
                vertices = neighbor.boundary,
                drag = null,
                dragProblem = null,
                selectedVertex = null,
                selectedEdges = emptyList(),
                openPathValid = null,
                validating = false,
                problem = null,
                preview = null,
                notice = null,
                saveFailed = false,
            )
        scheduleValidation(neighbor.boundary)
    }

    private fun setLoadFailure(status: SharedBoundaryLoadStatus) {
        validationJob?.cancel()
        dragSession = null
        val current = _uiState.value
        _uiState.value =
            current.copy(
                loadStatus = status,
                fieldBoundary = null,
                contextSectors = emptyList(),
                sourceSector = null,
                neighbors = emptyList(),
                firstSector = null,
                secondSector = null,
                selectedBoundary = emptyList(),
                vertices = emptyList(),
                drag = null,
                dragProblem = null,
                selectedVertex = null,
                selectedEdges = emptyList(),
                openPathValid = null,
                validating = false,
                problem = null,
                preview = null,
            )
    }

    private fun scheduleValidation(
        vertices: List<GeoPoint>,
        isDrag: Boolean = false,
        dragVersion: Long = 0L,
    ) {
        validationJob?.cancel()
        val version = ++validationVersion
        val request = previewRequest(vertices)
        if (!isDrag) {
            _uiState.value =
                _uiState.value.copy(
                    validating = true,
                    problem = null,
                    preview = null,
                    openPathValid = null,
                    dragProblem = null,
                )
        }
        validationJob =
            viewModelScope.launch {
                val preview =
                    withContext(calculationDispatcher) {
                        request?.let(::previewSharedBoundaryEdit)
                    }
                if (version != validationVersion) return@launch
                val latest = _uiState.value
                if (isDrag) {
                    val drag = latest.drag?.takeIf { it.version == dragVersion } ?: return@launch
                    _uiState.value =
                        latest.copy(
                            drag = drag.copy(valid = preview != null, area = null),
                            dragProblem = if (preview == null) SharedBoundaryProblem.INVALID_EDIT else null,
                        )
                } else {
                    _uiState.value =
                        latest.copy(
                            validating = false,
                            openPathValid = preview != null,
                            problem = if (preview == null) SharedBoundaryProblem.INVALID_EDIT else null,
                            preview = preview,
                        )
                }
            }
    }

    private fun previewRequest(vertices: List<GeoPoint>): SharedBoundaryEditRequest? {
        val targetField = field
        val first = firstSector
        val second = secondSector
        val selected = selectedBoundary
        return when {
            targetField == null || first == null || second == null -> {
                null
            }

            selected.size < 2 -> {
                null
            }

            else -> {
                SharedBoundaryEditRequest(
                    targetField,
                    existingSectors,
                    first.id,
                    second.id,
                    selected,
                    vertices,
                    clock.instant(),
                )
            }
        }
    }

    private fun longestEdge(vertices: List<GeoPoint>): Int? {
        val count = BoundaryTopology.OPEN.segmentCount(vertices.size)
        if (count == 0) return null
        return (0 until count).maxByOrNull { edge ->
            val (start, end) = BoundaryTopology.OPEN.segmentEndpoints(vertices, edge) ?: return@maxByOrNull 0.0
            val dx = end.longitude - start.longitude
            val dy = end.latitude - start.latitude
            dx * dx + dy * dy
        }
    }

    private fun canEdit(state: SharedBoundaryEditorUiState): Boolean {
        val ready = state.loadStatus == SharedBoundaryLoadStatus.READY
        return ready && state.drag == null
    }

    private data class SharedBoundaryDragSession(
        val original: List<GeoPoint>,
        val target: BoundaryHit.DragTarget,
    )
}
