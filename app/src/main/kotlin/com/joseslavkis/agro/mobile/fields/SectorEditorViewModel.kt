package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorName
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPartitionIssue
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.SectorProblem
import com.joseslavkis.agro.mobile.core.domain.fields.SectorRepository
import com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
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

enum class SectorEditorLoadStatus { LOADING, READY, NOT_FOUND, NO_PERIMETER, STALE, ERROR }

data class SectorEditorUiState(
    val loadStatus: SectorEditorLoadStatus = SectorEditorLoadStatus.LOADING,
    val fieldBoundary: FieldBoundary? = null,
    val contextSectors: List<FieldSector> = emptyList(),
    val allowedClassifications: List<SectorClassification> = emptyList(),
    val vertices: List<GeoPoint> = emptyList(),
    val drawing: Boolean = true,
    val drag: BoundaryDragPreview? = null,
    val dragProblem: SectorDraftProblem? = null,
    val selectedVertex: Int? = null,
    val selectedEdges: List<Int> = emptyList(),
    val openPathValid: Boolean? = null,
    val validating: Boolean = false,
    val closedValid: Boolean = false,
    val problem: SectorDraftProblem? = null,
    val exclusion: SectorExclusionPlan? = null,
    val estimatedArea: Hectares? = null,
    val canUndo: Boolean = false,
    val fitRevision: Int = 0,
    val notice: BoundaryNotice? = null,
    val classification: SectorClassification? = null,
    val sectorName: String = "",
    val saving: Boolean = false,
    val saveFailed: Boolean = false,
    val savedSectorId: SectorId? = null,
    val editRingIndex: Int = 0,
    val editRingCount: Int = 0,
    val editChanged: Boolean = false,
) {
    val editing: Boolean get() = editRingCount > 0

    val topology: BoundaryTopology
        get() = if (drawing) BoundaryTopology.OPEN else BoundaryTopology.CLOSED

    val displayVertices: List<GeoPoint>
        get() = drag?.vertices ?: vertices

    val invalidShape: Boolean
        get() =
            when {
                drag != null -> !drag.valid
                topology == BoundaryTopology.OPEN -> openPathValid == false
                else -> vertices.size >= MIN_SECTOR_VERTICES && !closedValid
            }

    val canAddVertex: Boolean
        get() =
            loadStatus == SectorEditorLoadStatus.READY && drawing && drag == null &&
                vertices.size < FieldBoundary.MAX_VERTICES

    val canClose: Boolean
        get() =
            loadStatus == SectorEditorLoadStatus.READY && drawing && drag == null &&
                !validating && openPathValid == true && vertices.size >= MIN_SECTOR_VERTICES

    val canConfirm: Boolean
        get() =
            loadStatus == SectorEditorLoadStatus.READY && !drawing && !saving && drag == null &&
                !validating && closedValid && problem == null && classification != null

    val isDirty: Boolean
        get() =
            savedSectorId == null && if (editing) editChanged else hasCreationDraft

    private val hasCreationDraft: Boolean
        get() = vertices.isNotEmpty() || classification != null || sectorName.isNotEmpty()
}

// Cohesive sector draft state machine: geometry, validation, history and drag previews.
@Suppress("TooManyFunctions", "LargeClass", "LongParameterList") // Injectable clock/dispatcher and optional edit ID.
class SectorEditorViewModel(
    private val fieldRepository: FieldRepository,
    private val sectorRepository: SectorRepository,
    private val fieldId: FieldId,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    private val clock: Clock = Clock.systemUTC(),
    private val calculationDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val sectorId: SectorId? = null,
) : ViewModel() {
    private var field: Field? = null
    private var existingSectors: List<FieldSector> = emptyList()
    private var previousBoundary: FieldBoundary? = null
    private var validationJob: Job? = null
    private var validationVersion = 0L
    private var dragSequence = 0L
    private var dragSession: DragSession? = null
    private var editDraft: SectorEditDraft? = null
    private val undoStack = ArrayDeque<SectorDraftSnapshot>()

    private val _uiState = MutableStateFlow(restoredState())
    val uiState: StateFlow<SectorEditorUiState> = _uiState.asStateFlow()

    init {
        observeRepository()
    }

    fun selectRing(index: Int) {
        val current = _uiState.value
        val draft = editDraft ?: return
        val idle = dragSession == null && !current.drawing
        val validRing = index in 0 until draft.ringCount && index != current.editRingIndex
        if (!canEdit(current) || !idle || !validRing) return
        undoStack.clear()
        applyDraft(
            current.copy(
                vertices = draft.vertices(index),
                editRingIndex = index,
                selectedVertex = null,
                selectedEdges = emptyList(),
                canUndo = false,
                notice = null,
            ),
        )
    }

    fun addVertex(point: GeoPoint) {
        val current = _uiState.value
        val ready =
            current.loadStatus == SectorEditorLoadStatus.READY && current.drawing && current.drag == null
        if (!ready || !point.isValidCoordinate() || current.vertices.lastOrNull() == point) return
        if (current.vertices.size >= FieldBoundary.MAX_VERTICES) {
            _uiState.value = current.copy(notice = BoundaryNotice.MAX_VERTICES)
            return
        }
        pushUndo(current)
        applyDraft(
            current.copy(
                vertices = current.vertices + point,
                drag = null,
                dragProblem = null,
                selectedVertex = null,
                selectedEdges = emptyList(),
                openPathValid = null,
                closedValid = false,
                validating = false,
                problem = null,
                exclusion = null,
                estimatedArea = null,
                canUndo = true,
                notice = null,
                saveFailed = false,
            ),
        )
    }

    fun closeShape() {
        val current = _uiState.value
        if (!current.canClose) return
        pushUndo(current)
        applyDraft(
            current.copy(
                drawing = false,
                selectedVertex = null,
                selectedEdges = emptyList(),
                openPathValid = null,
                closedValid = false,
                validating = true,
                problem = null,
                exclusion = null,
                estimatedArea = null,
                canUndo = true,
                notice = null,
                saveFailed = false,
            ),
        )
    }

    fun undo() {
        val current = _uiState.value
        if (!canEdit(current)) return
        val previous = undoStack.removeLastOrNull() ?: return
        validationJob?.cancel()
        validationVersion++
        applyDraft(
            current.copy(
                vertices = previous.vertices,
                drawing = previous.drawing,
                drag = null,
                dragProblem = null,
                selectedVertex = null,
                selectedEdges = emptyList(),
                openPathValid = null,
                closedValid = false,
                validating = false,
                problem = null,
                exclusion = null,
                estimatedArea = null,
                canUndo = undoStack.isNotEmpty(),
                notice = null,
                saveFailed = false,
            ),
        )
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
        val selected =
            edges.distinct().filter { current.topology.isValidSegment(it, current.vertices.size) }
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

    fun deleteSelectedVertex() {
        val current = _uiState.value
        if (!canEdit(current)) return
        val index = current.selectedVertex?.takeIf { it in current.vertices.indices } ?: return
        pushUndo(current)
        val remaining = current.vertices.filterIndexed { candidate, _ -> candidate != index }
        applyDraft(
            current.copy(
                vertices = remaining,
                drawing = current.drawing || remaining.size < MIN_SECTOR_VERTICES,
                selectedVertex = null,
                selectedEdges = emptyList(),
                openPathValid = null,
                closedValid = false,
                validating = false,
                problem = null,
                exclusion = null,
                estimatedArea = null,
                canUndo = true,
                notice = null,
                saveFailed = false,
            ),
        )
    }

    fun startDrag(target: BoundaryHit.DragTarget) {
        val current = _uiState.value
        if (!canEdit(current) || dragSession != null) return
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
        if (!valid) return
        dragSession = DragSession(current.vertices, target, current.topology)
        if (current.notice != null) _uiState.value = current.copy(notice = null)
    }

    fun updateDrag(point: GeoPoint) {
        val session = dragSession ?: return
        val moved =
            point.takeIf(GeoPoint::isValidCoordinate)?.let {
                moveBoundaryPoint(session.original, session.target, it, session.topology)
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
            scheduleValidation(moved, current.drawing, isDrag = true, dragVersion = version)
        }
    }

    fun finishDrag(point: GeoPoint) {
        val session = dragSession ?: return
        dragSession = null
        val current = _uiState.value
        val moved =
            point.takeIf(GeoPoint::isValidCoordinate)?.let {
                moveBoundaryPoint(session.original, session.target, it, session.topology)
            }
        if (moved == null || moved == session.original) {
            _uiState.value = current.copy(drag = null, dragProblem = null)
            return
        }
        pushUndo(current)
        applyDraft(
            current.copy(
                vertices = moved,
                drag = null,
                dragProblem = null,
                selectedVertex = session.target.vertexIndex,
                selectedEdges = session.target.resultingEdges(),
                openPathValid = null,
                closedValid = false,
                validating = false,
                problem = null,
                exclusion = null,
                estimatedArea = null,
                canUndo = true,
                notice = null,
                saveFailed = false,
            ),
        )
    }

    fun cancelDrag() {
        val session = dragSession ?: return
        dragSession = null
        val current = _uiState.value
        _uiState.value = current.copy(drag = null, dragProblem = null)
        if (session.original != current.vertices || current.validating) {
            scheduleValidation(current.vertices, current.drawing)
        }
    }

    fun selectClassification(classification: SectorClassification) {
        val current = _uiState.value
        if (current.loadStatus != SectorEditorLoadStatus.READY || current.saving || current.drag != null) return
        if (classification !in current.allowedClassifications || current.classification == classification) return
        updateDraft(
            current.copy(
                classification = classification,
                saveFailed = false,
                problem = current.clearedLivestockRejection(),
            ),
        )
    }

    fun updateName(raw: String) {
        val current = _uiState.value
        if (current.saving) return
        val limited = raw.take(MAX_NAME_LENGTH)
        if (current.sectorName == limited) return
        updateDraft(
            current.copy(
                sectorName = limited,
                saveFailed = false,
                problem = current.clearedLivestockRejection(),
            ),
        )
    }

    private fun SectorEditorUiState.clearedLivestockRejection(): SectorDraftProblem? =
        problem?.takeUnless {
            it == SectorDraftProblem.LIVESTOCK_HEAD_REMAINING || it == SectorDraftProblem.LIVESTOCK_HISTORY
        }

    fun save() {
        val current = _uiState.value
        val classification = current.classification
        if (!current.canConfirm || classification == null) return
        val draft = editDraft
        val polygons =
            draft?.polygons(current.editRingIndex, current.vertices) ?: listOf(SectorPolygon(current.vertices))
        val geometry = SectorGeometry.create(polygons) ?: return failSave(SectorDraftProblem.INVALID_GEOMETRY)
        val name =
            current.sectorName
                .trim()
                .takeIf(String::isNotEmpty)
                ?.let { SectorName.parse(it) }
        val now = clock.instant()
        val sector =
            draft?.original?.edited(classification, name, geometry, now) ?: FieldSector(
                id = SectorId.generate(),
                fieldId = fieldId,
                classification = classification,
                name = name,
                geometry = geometry,
                createdAt = now,
                modifiedAt = now,
            )
        val replacement =
            if (draft != null) {
                val neighbors = existingSectors.filterNot { it.id == sector.id }
                (neighbors + draft.original) to (neighbors + sector)
            } else {
                current.exclusion?.let { exclusionReplacement(it, sector, now) }
            }
        _uiState.value = current.copy(saving = true, saveFailed = false)
        viewModelScope.launch {
            val result =
                try {
                    if (replacement != null) {
                        sectorRepository.replace(fieldId, replacement.first, replacement.second)
                    } else {
                        sectorRepository.create(fieldId, sector)
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
            showSaveResult(result, sector.id, draft?.original)
        }
    }

    private fun showSaveResult(
        result: SectorSaveResult?,
        id: SectorId,
        original: FieldSector?,
    ) {
        val latest = _uiState.value.copy(saving = false)
        val stale = original != null && (result == SectorSaveResult.Stale || original !in existingSectors)
        _uiState.value =
            when {
                result is SectorSaveResult.Saved -> {
                    latest.copy(saveFailed = false, savedSectorId = id)
                }

                stale -> {
                    latest.copy(loadStatus = SectorEditorLoadStatus.STALE)
                }

                result is SectorSaveResult.Rejected -> {
                    latest.copy(saveFailed = true, problem = problemFrom(result.issues))
                }

                else -> {
                    latest.copy(saveFailed = true)
                }
            }
    }

    private fun exclusionReplacement(
        exclusion: SectorExclusionPlan,
        sector: FieldSector,
        at: Instant,
    ): Pair<List<FieldSector>, List<FieldSector>> {
        val affected = exclusion.affected
        val remainder = affected.edited(affected.classification, affected.name, exclusion.remainder, at)
        val expected = existingSectors
        return expected to expected.map { if (it.id == affected.id) remainder else it } + sector
    }

    private fun observeRepository() {
        viewModelScope.launch {
            combine(
                fieldRepository.field(fieldId),
                sectorRepository.sectors(fieldId),
            ) { field, sectors -> field to sectors }
                .catch {
                    _uiState.value = _uiState.value.copy(loadStatus = SectorEditorLoadStatus.ERROR)
                }.collect { (field, sectors) -> onRepositoryData(field, sectors) }
        }
    }

    private fun onRepositoryData(
        newField: Field?,
        newSectors: List<FieldSector>,
    ) {
        val current = _uiState.value
        if (current.savedSectorId != null || current.loadStatus == SectorEditorLoadStatus.STALE) return
        val boundaryChanged = previousBoundary != newField?.boundary || existingSectors != newSectors
        field = newField
        existingSectors = newSectors
        previousBoundary = newField?.boundary
        when {
            newField == null -> {
                validationJob?.cancel()
                _uiState.value =
                    current.copy(
                        loadStatus = SectorEditorLoadStatus.NOT_FOUND,
                        fieldBoundary = null,
                        contextSectors = emptyList(),
                        allowedClassifications = emptyList(),
                        validating = false,
                        exclusion = null,
                        drag = null,
                        dragProblem = null,
                    )
            }

            newField.boundary == null -> {
                validationJob?.cancel()
                _uiState.value =
                    current.copy(
                        loadStatus = SectorEditorLoadStatus.NO_PERIMETER,
                        fieldBoundary = null,
                        contextSectors = emptyList(),
                        allowedClassifications = emptyList(),
                        validating = false,
                        exclusion = null,
                        drag = null,
                        dragProblem = null,
                    )
            }

            else -> {
                val initial = prepareEdit(current, newSectors) ?: return
                val allowed = SectorClassification.allowedFor(newField.activities)
                val ready =
                    initial.copy(
                        loadStatus = SectorEditorLoadStatus.READY,
                        fieldBoundary = newField.boundary,
                        contextSectors = newSectors.filterNot { it.id == sectorId },
                        allowedClassifications = allowed,
                        classification = initial.classification?.takeIf { it in allowed },
                        drag = if (boundaryChanged) null else current.drag,
                        dragProblem = if (boundaryChanged) null else current.dragProblem,
                    )
                if (boundaryChanged && current.drag != null) {
                    dragSession = null
                    validationJob?.cancel()
                    validationVersion++
                }
                _uiState.value = ready
                if (boundaryChanged) scheduleValidation(ready.vertices, ready.drawing)
            }
        }
    }

    private fun prepareEdit(
        state: SectorEditorUiState,
        sectors: List<FieldSector>,
    ): SectorEditorUiState? {
        val id = sectorId ?: return state
        val target = sectors.firstOrNull { it.id == id }
        val previous = editDraft
        val changed = previous != null && target != previous.original && !state.saving
        return when {
            target == null || changed -> staleEdit(state)
            previous != null -> state
            else -> seedEdit(state, SectorEditDraft(target, savedStateHandle))
        }
    }

    private fun staleEdit(state: SectorEditorUiState): SectorEditorUiState? {
        validationJob?.cancel()
        _uiState.value = state.copy(loadStatus = SectorEditorLoadStatus.STALE)
        return null
    }

    private fun seedEdit(
        state: SectorEditorUiState,
        draft: SectorEditDraft,
    ): SectorEditorUiState? {
        if (!draft.matchesBase) return staleEdit(state)
        editDraft = draft
        return state
            .copy(
                vertices = draft.vertices(draft.activeRing),
                drawing = draft.isRestored && state.drawing,
                classification = if (draft.isRestored) state.classification else draft.original.classification,
                sectorName =
                    if (draft.isRestored) {
                        state.sectorName
                    } else {
                        draft.original.name
                            ?.value
                            .orEmpty()
                    },
                editRingIndex = draft.activeRing,
                editRingCount = draft.ringCount,
            ).let { it.copy(editChanged = draft.hasChanges(it)) }
    }

    private fun applyDraft(state: SectorEditorUiState) {
        updateDraft(state)
        scheduleValidation(state.vertices, state.drawing)
    }

    private fun updateDraft(state: SectorEditorUiState) {
        _uiState.value = state.copy(editChanged = editDraft?.hasChanges(state) == true)
        persistDraft(state)
    }

    private fun failSave(problem: SectorDraftProblem) {
        _uiState.value = _uiState.value.copy(saveFailed = true, problem = problem)
    }

    private fun restoredState(): SectorEditorUiState {
        val vertices =
            decodePoints(savedStateHandle.get<DoubleArray>(KEY_VERTICES))
                ?.filter(GeoPoint::isValidCoordinate)
                .orEmpty()
        val classification =
            savedStateHandle
                .get<String>(KEY_CLASSIFICATION)
                ?.let { stored -> SectorClassification.entries.firstOrNull { it.name == stored } }
        return SectorEditorUiState(
            vertices = vertices,
            drawing = savedStateHandle.get<Boolean>(KEY_DRAWING) ?: true,
            classification = classification,
            sectorName = savedStateHandle.get<String>(KEY_NAME).orEmpty(),
        )
    }

    private fun persistDraft(state: SectorEditorUiState) {
        val draft = editDraft
        if (draft != null) draft.persist(state) else savedStateHandle[KEY_VERTICES] = encodePoints(state.vertices)
        savedStateHandle[KEY_DRAWING] = state.drawing
        savedStateHandle[KEY_CLASSIFICATION] = state.classification?.name
        savedStateHandle[KEY_NAME] = state.sectorName
    }

    private fun problemFrom(issues: List<SectorPartitionIssue>): SectorDraftProblem =
        when {
            issues.any {
                it is SectorPartitionIssue.Invalid && it.problem == SectorProblem.LIVESTOCK_HEAD_REMAINING
            } -> SectorDraftProblem.LIVESTOCK_HEAD_REMAINING

            issues.any {
                it is SectorPartitionIssue.Invalid && it.problem == SectorProblem.LIVESTOCK_HISTORY
            } -> SectorDraftProblem.LIVESTOCK_HISTORY

            issues.any { it is SectorPartitionIssue.Overlap } -> SectorDraftProblem.OVERLAP

            issues.any {
                it is SectorPartitionIssue.Invalid && it.problem == SectorProblem.OUTSIDE_PERIMETER
            } -> SectorDraftProblem.OUTSIDE_PERIMETER

            issues.any {
                it is SectorPartitionIssue.Invalid && it.problem == SectorProblem.MISSING_PERIMETER
            } -> SectorDraftProblem.MISSING_PERIMETER

            issues.any {
                it is SectorPartitionIssue.Invalid && it.problem == SectorProblem.INCOMPATIBLE_CLASSIFICATION
            } -> SectorDraftProblem.INCOMPATIBLE_CLASSIFICATION

            else -> SectorDraftProblem.INVALID_GEOMETRY
        }

    private fun scheduleValidation(
        vertices: List<GeoPoint>,
        drawing: Boolean,
        isDrag: Boolean = false,
        dragVersion: Long = 0L,
    ) {
        validationJob?.cancel()
        val version = ++validationVersion
        val snapshotField = field
        val snapshotSectors = existingSectors.filterNot { it.id == sectorId }
        val polygons = editDraft?.polygons(_uiState.value.editRingIndex, vertices)
        if (!isDrag) {
            _uiState.value =
                _uiState.value.copy(
                    validating = true,
                    openPathValid = null,
                    closedValid = false,
                    problem = null,
                    exclusion = null,
                    estimatedArea = null,
                    dragProblem = null,
                )
        }
        validationJob =
            viewModelScope.launch {
                val result =
                    withContext(calculationDispatcher) {
                        validateSectorDraft(
                            snapshotField,
                            snapshotSectors,
                            vertices,
                            closed = !drawing,
                            polygons = polygons,
                        )
                    }
                if (version != validationVersion) return@launch
                val latest = _uiState.value
                if (isDrag) {
                    val drag = latest.drag?.takeIf { it.version == dragVersion } ?: return@launch
                    _uiState.value =
                        latest.copy(
                            drag = drag.copy(valid = result.valid, area = result.area),
                            dragProblem = result.problem,
                        )
                } else {
                    _uiState.value =
                        latest.copy(
                            validating = false,
                            openPathValid = if (drawing) result.valid else null,
                            closedValid = if (drawing) false else result.valid,
                            problem = result.problem,
                            exclusion = if (drawing) null else result.exclusion,
                            estimatedArea = if (drawing) null else result.area,
                        )
                }
            }
    }

    private fun pushUndo(state: SectorEditorUiState) {
        undoStack.addLast(SectorDraftSnapshot(state.vertices, state.drawing))
        while (undoStack.size > MAX_UNDO_STEPS) undoStack.removeFirst()
    }

    private fun canEdit(state: SectorEditorUiState): Boolean =
        state.loadStatus == SectorEditorLoadStatus.READY && state.drag == null && !state.saving

    private data class DragSession(
        val original: List<GeoPoint>,
        val target: BoundaryHit.DragTarget,
        val topology: BoundaryTopology,
    )

    private data class SectorDraftSnapshot(
        val vertices: List<GeoPoint>,
        val drawing: Boolean,
    )

    private companion object {
        const val KEY_VERTICES = "sectorEditor.vertices"
        const val KEY_DRAWING = "sectorEditor.drawing"
        const val KEY_CLASSIFICATION = "sectorEditor.classification"
        const val KEY_NAME = "sectorEditor.name"
        const val MAX_UNDO_STEPS = 64
        const val MAX_NAME_LENGTH = 120
    }
}
