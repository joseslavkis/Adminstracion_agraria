package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SharedBoundaryEditPreview
import com.joseslavkis.agro.mobile.core.domain.fields.sharedBoundaryBetween

enum class SharedBoundaryLoadStatus { LOADING, READY, PICK_NEIGHBOR, NOT_FOUND, NO_PERIMETER, NO_NEIGHBOR, ERROR }

enum class SharedBoundaryProblem { INVALID_EDIT }

data class SharedBoundaryNeighbor(
    val sector: FieldSector,
    val boundary: List<GeoPoint>,
)

data class SharedBoundaryEditorUiState(
    val loadStatus: SharedBoundaryLoadStatus = SharedBoundaryLoadStatus.LOADING,
    val fieldBoundary: FieldBoundary? = null,
    val contextSectors: List<FieldSector> = emptyList(),
    val sourceSector: FieldSector? = null,
    val neighbors: List<SharedBoundaryNeighbor> = emptyList(),
    val firstSector: FieldSector? = null,
    val secondSector: FieldSector? = null,
    val selectedBoundary: List<GeoPoint> = emptyList(),
    val vertices: List<GeoPoint> = emptyList(),
    val drag: BoundaryDragPreview? = null,
    val dragProblem: SharedBoundaryProblem? = null,
    val selectedVertex: Int? = null,
    val selectedEdges: List<Int> = emptyList(),
    val openPathValid: Boolean? = null,
    val validating: Boolean = false,
    val problem: SharedBoundaryProblem? = null,
    val preview: SharedBoundaryEditPreview? = null,
    val notice: BoundaryNotice? = null,
    val saving: Boolean = false,
    val saveFailed: Boolean = false,
    val saved: Boolean = false,
) {
    val topology: BoundaryTopology
        get() = BoundaryTopology.OPEN

    val displayVertices: List<GeoPoint>
        get() = drag?.vertices ?: vertices

    val changed: Boolean
        get() = selectedBoundary.isNotEmpty() && vertices != selectedBoundary

    val canConfirm: Boolean
        get() =
            loadStatus == SharedBoundaryLoadStatus.READY && drag == null && !validating && !saving &&
                preview != null && changed

    val isDirty: Boolean
        get() = !saved && changed
}

internal fun sharedBoundaryNeighbors(
    source: FieldSector,
    sectors: List<FieldSector>,
): List<SharedBoundaryNeighbor> =
    sectors
        .filter { it.id != source.id }
        .mapNotNull { other ->
            sharedBoundaryBetween(source, other)?.let { boundary -> SharedBoundaryNeighbor(other, boundary) }
        }

internal fun sameSharedBoundaryLine(
    derived: List<GeoPoint>,
    selected: List<GeoPoint>,
): Boolean = derived == selected || derived == selected.reversed()
