package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.SavedStateHandle
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon

internal class SectorEditDraft(
    val original: FieldSector?,
    private val originalPolygons: List<SectorPolygon>,
    private val savedState: SavedStateHandle,
) {
    private val originalRings = originalPolygons.flatMap { listOf(it.shell) + it.holes }

    val ringCount: Int get() = originalRings.size
    val activeRing: Int get() = savedState.get<Int>(ACTIVE_RING)?.takeIf { it in originalRings.indices } ?: 0

    // Compare the exact edited record on restoration, including same-timestamp changes.
    private val revision =
        original?.let {
            listOf(
                it.id.value,
                it.createdAt,
                it.modifiedAt,
                it.classification,
                it.name?.value.orEmpty(),
                it.geometry.polygons,
            ).joinToString("\n")
        }

    val isRestored: Boolean get() = original == null || savedState.get<String>(BASE) != null
    val matchesBase: Boolean get() = !isRestored || savedState.get<String>(BASE) == revision

    fun vertices(index: Int): List<GeoPoint> = decodePoints(savedState.get<DoubleArray>("sectorEditor.ring.$index")) ?: originalRings[index]

    fun persist(state: SectorEditorUiState) {
        savedState[BASE] = revision
        savedState[ACTIVE_RING] = state.editRingIndex
        savedState["sectorEditor.ring.${state.editRingIndex}"] =
            state.vertices.takeUnless { it == originalRings[state.editRingIndex] }?.let(::encodePoints)
    }

    fun clearRingEdits() {
        for (index in originalRings.indices) savedState.remove<DoubleArray>("sectorEditor.ring.$index")
        savedState.remove<Int>(ACTIVE_RING)
    }

    fun polygons(
        activeIndex: Int,
        activeVertices: List<GeoPoint>,
    ): List<SectorPolygon> {
        var index = 0

        fun nextRing(): List<GeoPoint> {
            val ring = if (index == activeIndex) activeVertices else vertices(index)
            index++
            return ring
        }
        return originalPolygons.map { polygon -> SectorPolygon(nextRing(), polygon.holes.map { nextRing() }) }
    }

    fun hasChanges(state: SectorEditorUiState): Boolean =
        original == null || state.drawing || state.classification != original.classification ||
            state.sectorName != original.name?.value.orEmpty() ||
            polygons(state.editRingIndex, state.vertices) != original.geometry.polygons

    private companion object {
        const val BASE = "sectorEditor.editBase"
        const val ACTIVE_RING = "sectorEditor.activeRing"
    }
}
