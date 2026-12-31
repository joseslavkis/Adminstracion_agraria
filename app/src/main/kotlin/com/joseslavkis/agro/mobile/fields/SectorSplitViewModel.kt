package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSectorDistribution
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPartitionIssue
import com.joseslavkis.agro.mobile.core.domain.fields.SectorProblem
import com.joseslavkis.agro.mobile.core.domain.fields.SectorRepository
import com.joseslavkis.agro.mobile.core.domain.fields.SectorSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.UnclassifiedSurface
import com.joseslavkis.agro.mobile.core.domain.fields.sectorDistribution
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

// Cohesive split draft state machine: line editing, validation, previews and atomic replacement.
@Suppress("TooManyFunctions", "LargeClass", "LongParameterList")
class SectorSplitViewModel(
    private val fieldRepository: FieldRepository,
    private val sectorRepository: SectorRepository,
    private val fieldId: FieldId,
    private val sectorId: SectorId? = null,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    private val clock: Clock = Clock.systemUTC(),
    private val calculationDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private var field: Field? = null
    private var existingSectors: List<FieldSector> = emptyList()
    private var sourceSector: FieldSector? = null
    private var validationJob: Job? = null
    private var validationVersion = 0L
    private var dragSequence = 0L
    private var dragSession: SplitDragSession? = null

    private val _uiState = MutableStateFlow(SectorSplitUiState(vertices = restoredVertices()))
    val uiState: StateFlow<SectorSplitUiState> = _uiState.asStateFlow()

    init {
        observeRepository()
    }

    fun addVertex(point: GeoPoint) {
        val current = _uiState.value
        val ready = current.loadStatus == SectorSplitLoadStatus.READY && current.drag == null && !current.saving
        if (!ready || !point.isValidCoordinate() || current.vertices.lastOrNull() == point) return
        if (current.vertices.size >= FieldBoundary.MAX_VERTICES) {
            _uiState.value = current.copy(notice = BoundaryNotice.MAX_VERTICES)
            return
        }
        applyVertices(
            current.clearedDraft().copy(
                vertices = current.vertices + point,
                selectedVertex = null,
                selectedEdges = emptyList(),
                notice = null,
                saveFailed = false,
                livestockStockBlocked = false,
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

    fun deleteSelectedVertex() {
        val current = _uiState.value
        if (!canEdit(current)) return
        val index = current.selectedVertex?.takeIf { it in current.vertices.indices } ?: return
        val remaining = current.vertices.filterIndexed { candidate, _ -> candidate != index }
        applyVertices(
            current.clearedDraft().copy(
                vertices = remaining,
                selectedVertex = null,
                selectedEdges = emptyList(),
                notice = null,
                saveFailed = false,
                livestockStockBlocked = false,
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
        dragSession = SplitDragSession(current.vertices, target)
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
        applyVertices(
            current.clearedDraft().copy(
                vertices = moved,
                drag = null,
                dragProblem = null,
                selectedVertex = session.target.vertexIndex,
                selectedEdges = session.target.resultingEdges(),
                saveFailed = false,
                livestockStockBlocked = false,
            ),
        )
    }

    fun cancelDrag() {
        if (dragSession == null) return
        dragSession = null
        val current = _uiState.value
        _uiState.value = current.copy(drag = null, dragProblem = null)
    }

    fun selectClassification(
        pieceIndex: Int,
        classification: SectorClassification,
    ) {
        val current = _uiState.value
        val pieceCount = current.preview?.pieces?.size ?: 0
        val allowed =
            !current.saving && pieceIndex in 0 until pieceCount && classification in current.allowedClassifications
        if (!allowed) return
        val updated = current.classifications.toMutableList()
        while (updated.size < pieceCount) updated.add(null)
        if (updated[pieceIndex] != classification) {
            updated[pieceIndex] = classification
            _uiState.value =
                current.copy(classifications = updated, saveFailed = false, livestockStockBlocked = false)
        }
    }

    fun save() {
        val current = _uiState.value
        val pieces = current.preview?.pieces
        val classes = pieces?.let { confirmedClassifications(current.classifications, it.size) }
        if (!current.canConfirm || pieces == null || classes == null) return
        val now = clock.instant()
        val created =
            pieces.mapIndexed { index, piece ->
                FieldSector(
                    id = SectorId.generate(),
                    fieldId = fieldId,
                    classification = classes[index],
                    name = null,
                    geometry = piece.geometry,
                    createdAt = now,
                    modifiedAt = now,
                )
            }
        val expected = existingSectors
        val kept = if (sectorId == null) expected else expected.filterNot { it.id == sectorId }
        _uiState.value = current.copy(saving = true, saveFailed = false, livestockStockBlocked = false)
        viewModelScope.launch {
            val result =
                try {
                    sectorRepository.replace(fieldId, expected, kept + created)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
            val latest = _uiState.value
            val stockBlocked =
                result is SectorSaveResult.Rejected && result.issues.any(::blocksOnLivestockStock)
            _uiState.value =
                when {
                    result is SectorSaveResult.Saved -> {
                        latest.copy(saving = false, saveFailed = false, livestockStockBlocked = false, saved = true)
                    }

                    stockBlocked -> {
                        latest.copy(saving = false, saveFailed = false, livestockStockBlocked = true)
                    }

                    else -> {
                        latest.copy(saving = false, saveFailed = true, livestockStockBlocked = false)
                    }
                }
        }
    }

    private fun blocksOnLivestockStock(issue: SectorPartitionIssue): Boolean =
        issue is SectorPartitionIssue.Invalid &&
            (
                issue.problem == SectorProblem.LIVESTOCK_HEAD_REMAINING ||
                    issue.problem == SectorProblem.LIVESTOCK_HISTORY
            )

    private fun observeRepository() {
        viewModelScope.launch {
            combine(
                fieldRepository.field(fieldId),
                sectorRepository.sectors(fieldId),
            ) { field, sectors -> field to sectors }
                .catch {
                    setLoadFailure(SectorSplitLoadStatus.ERROR)
                }.collect { (newField, newSectors) -> onRepositoryData(newField, newSectors) }
        }
    }

    private suspend fun onRepositoryData(
        newField: Field?,
        newSectors: List<FieldSector>,
    ) {
        val current = _uiState.value
        if (current.saved) return
        field = newField
        existingSectors = newSectors
        sourceSector = sectorId?.let { id -> newSectors.singleOrNull { it.id == id } }
        val boundary = newField?.boundary
        when {
            newField == null -> {
                setLoadFailure(SectorSplitLoadStatus.NOT_FOUND)
            }

            boundary == null -> {
                setLoadFailure(SectorSplitLoadStatus.NO_PERIMETER)
            }

            else -> {
                val source = withContext(calculationDispatcher) { resolveSource(newField, newSectors, sectorId) }
                if (field !== newField || existingSectors !== newSectors) return
                if (source == null) {
                    setLoadFailure(SectorSplitLoadStatus.NO_SOURCE)
                } else {
                    applyRepositoryData(newField, boundary, newSectors, source)
                }
            }
        }
    }

    private fun applyRepositoryData(
        newField: Field,
        boundary: FieldBoundary,
        newSectors: List<FieldSector>,
        source: SectorGeometry,
    ) {
        val latest = _uiState.value
        val allowed = SectorClassification.allowedFor(newField.activities)
        val changed =
            latest.source != source || latest.loadStatus != SectorSplitLoadStatus.READY ||
                latest.allowedClassifications != allowed
        val ready =
            latest.copy(
                loadStatus = SectorSplitLoadStatus.READY,
                fieldBoundary = boundary,
                contextSectors = newSectors,
                source = source,
                allowedClassifications = allowed,
                classifications = latest.classifications.map { it?.takeIf { value -> value in allowed } },
                drag = if (changed) null else latest.drag,
                dragProblem = if (changed) null else latest.dragProblem,
            )
        _uiState.value = ready
        if (changed) {
            if (latest.drag != null) {
                dragSession = null
                validationJob?.cancel()
                validationVersion++
            }
            scheduleValidation(ready.vertices)
        }
    }

    private fun setLoadFailure(status: SectorSplitLoadStatus) {
        validationJob?.cancel()
        dragSession = null
        val current = _uiState.value
        _uiState.value =
            current.copy(
                loadStatus = status,
                fieldBoundary = null,
                contextSectors = emptyList(),
                source = null,
                allowedClassifications = emptyList(),
                drag = null,
                dragProblem = null,
                validating = false,
                startConnected = false,
                endConnected = false,
                openPathValid = null,
                problem = null,
                preview = null,
            )
    }

    private fun resolveSource(
        targetField: Field,
        sectors: List<FieldSector>,
        targetSectorId: SectorId?,
    ): SectorGeometry? =
        if (targetSectorId != null) {
            sectors.singleOrNull { it.id == targetSectorId }?.geometry
        } else {
            val distribution = targetField.sectorDistribution(sectors)
            val remaining =
                (distribution as? FieldSectorDistribution.Measured)?.unclassified as? UnclassifiedSurface.Remaining
            remaining?.let { SectorGeometry.create(it.polygons) }
        }

    private fun applyVertices(state: SectorSplitUiState) {
        _uiState.value = state
        persistDraft(state)
        scheduleValidation(state.vertices)
    }

    private fun scheduleValidation(
        vertices: List<GeoPoint>,
        isDrag: Boolean = false,
        dragVersion: Long = 0L,
    ) {
        validationJob?.cancel()
        val version = ++validationVersion
        val source = _uiState.value.source
        if (!isDrag) {
            _uiState.value =
                _uiState.value.copy(
                    validating = true,
                    openPathValid = null,
                    startConnected = false,
                    endConnected = false,
                    problem = null,
                    preview = null,
                    dragProblem = null,
                )
        }
        validationJob =
            viewModelScope.launch {
                val result =
                    withContext(calculationDispatcher) {
                        validateSplitLine(source, vertices)
                    }
                if (version != validationVersion) return@launch
                val latest = _uiState.value
                if (isDrag) {
                    val drag = latest.drag?.takeIf { it.version == dragVersion } ?: return@launch
                    val valid = result.preview != null
                    _uiState.value = latest.copy(drag = drag.copy(valid = valid), dragProblem = result.problem)
                } else {
                    val pieces = result.preview?.pieces ?: emptyList()
                    _uiState.value =
                        latest.copy(
                            validating = false,
                            openPathValid =
                                if (vertices.size < 2) {
                                    if (result.startConnected) true else null
                                } else {
                                    result.preview != null
                                },
                            startConnected = result.startConnected,
                            endConnected = result.endConnected,
                            problem = result.problem,
                            preview = result.preview,
                            classifications = classificationsFor(latest.classifications, pieces.size),
                        )
                }
            }
    }

    private fun classificationsFor(
        existing: List<SectorClassification?>,
        count: Int,
    ): List<SectorClassification?> {
        val allowed = _uiState.value.allowedClassifications
        val fallback = sourceSector?.classification?.takeIf { it in allowed }
        return List(count) { index ->
            existing.getOrNull(index)?.takeIf { it in allowed } ?: fallback
        }
    }

    private fun confirmedClassifications(
        values: List<SectorClassification?>,
        count: Int,
    ): List<SectorClassification>? =
        values
            .takeIf { list -> list.size == count && list.none { value -> value == null } }
            ?.filterNotNull()

    private fun restoredVertices(): List<GeoPoint> =
        decodePoints(savedStateHandle.get<DoubleArray>(KEY_LINE))
            ?.filter(GeoPoint::isValidCoordinate)
            .orEmpty()

    private fun persistDraft(state: SectorSplitUiState) {
        savedStateHandle[KEY_LINE] = encodePoints(state.vertices)
    }

    private fun SectorSplitUiState.clearedDraft(): SectorSplitUiState =
        copy(
            drag = null,
            dragProblem = null,
            openPathValid = null,
            validating = false,
            startConnected = false,
            endConnected = false,
            problem = null,
            preview = null,
            classifications = emptyList(),
        )

    private fun canEdit(state: SectorSplitUiState): Boolean {
        val ready = state.loadStatus == SectorSplitLoadStatus.READY
        return ready && state.drag == null
    }

    private data class SplitDragSession(
        val original: List<GeoPoint>,
        val target: BoundaryHit.DragTarget,
    )

    private companion object {
        const val KEY_LINE = "sectorSplit.line"
    }
}
