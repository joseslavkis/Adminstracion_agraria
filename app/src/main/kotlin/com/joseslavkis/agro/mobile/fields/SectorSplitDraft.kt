package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.dividedBy
import kotlin.math.roundToLong

enum class SectorSplitLoadStatus { LOADING, READY, NOT_FOUND, NO_PERIMETER, NO_SOURCE, ERROR }

enum class SectorSplitProblem { INVALID_LINE, DISCONNECTED_ENDPOINTS, INVALID_DIVISION }

data class SplitPieceDraft(
    val geometry: SectorGeometry,
    val area: Hectares?,
)

data class SectorSplitPreview(
    val pieces: List<SplitPieceDraft>,
)

data class SectorSplitUiState(
    val loadStatus: SectorSplitLoadStatus = SectorSplitLoadStatus.LOADING,
    val fieldBoundary: FieldBoundary? = null,
    val contextSectors: List<FieldSector> = emptyList(),
    val source: SectorGeometry? = null,
    val allowedClassifications: List<SectorClassification> = emptyList(),
    val vertices: List<GeoPoint> = emptyList(),
    val drag: BoundaryDragPreview? = null,
    val dragProblem: SectorSplitProblem? = null,
    val selectedVertex: Int? = null,
    val selectedEdges: List<Int> = emptyList(),
    val openPathValid: Boolean? = null,
    val validating: Boolean = false,
    val startConnected: Boolean = false,
    val endConnected: Boolean = false,
    val problem: SectorSplitProblem? = null,
    val preview: SectorSplitPreview? = null,
    val classifications: List<SectorClassification?> = emptyList(),
    val notice: BoundaryNotice? = null,
    val saving: Boolean = false,
    val saveFailed: Boolean = false,
    val saved: Boolean = false,
    val livestockStockBlocked: Boolean = false,
) {
    val topology: BoundaryTopology
        get() = BoundaryTopology.OPEN

    val displayVertices: List<GeoPoint>
        get() = drag?.vertices ?: vertices

    val canAddVertex: Boolean
        get() =
            loadStatus == SectorSplitLoadStatus.READY && drag == null && !saving &&
                vertices.size < FieldBoundary.MAX_VERTICES

    val canConfirm: Boolean
        get() {
            val current = preview ?: return false
            return loadStatus == SectorSplitLoadStatus.READY && drag == null && !validating && !saving &&
                classifications.size == current.pieces.size && classifications.none { it == null }
        }

    val isDirty: Boolean
        get() = !saved && vertices.isNotEmpty()
}

internal data class SectorSplitValidation(
    val preview: SectorSplitPreview?,
    val startConnected: Boolean,
    val endConnected: Boolean,
    val problem: SectorSplitProblem?,
)

/** Pure draft validation for a separation line; never modifies the field or stored sectors. */
internal fun validateSplitLine(
    source: SectorGeometry?,
    vertices: List<GeoPoint>,
): SectorSplitValidation {
    if (source == null || vertices.isEmpty()) return SectorSplitValidation(null, false, false, null)
    val startConnected = source.touchesBoundary(vertices.first())
    val endConnected = vertices.size >= 2 && source.touchesBoundary(vertices.last())
    return when {
        !FieldBoundary.isValidOpenPath(vertices) -> {
            SectorSplitValidation(null, startConnected, endConnected, SectorSplitProblem.INVALID_LINE)
        }

        vertices.size < 2 -> {
            SectorSplitValidation(null, startConnected, false, null)
        }

        !startConnected || !endConnected -> {
            SectorSplitValidation(null, startConnected, endConnected, SectorSplitProblem.DISCONNECTED_ENDPOINTS)
        }

        else -> {
            divisionValidation(source, vertices, startConnected, endConnected)
        }
    }
}

private fun divisionValidation(
    source: SectorGeometry,
    vertices: List<GeoPoint>,
    startConnected: Boolean,
    endConnected: Boolean,
): SectorSplitValidation {
    val pieces = source.dividedBy(vertices)
    return if (pieces.isNullOrEmpty()) {
        SectorSplitValidation(null, startConnected, endConnected, SectorSplitProblem.INVALID_DIVISION)
    } else {
        val drafts =
            pieces.map { piece ->
                SplitPieceDraft(piece, Hectares.fromSquareMeters(piece.areaSquareMeters.roundToLong()))
            }
        SectorSplitValidation(SectorSplitPreview(drafts), startConnected, endConnected, null)
    }
}
