package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.SavedStateHandle
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSectorDistribution.Measured
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.UnclassifiedSurface
import com.joseslavkis.agro.mobile.core.domain.fields.sectorDistribution

enum class SectorCreationMode { WHOLE_FIELD, REMAINING, DRAW }

internal data class AutomaticSectorDraft(
    val mode: SectorCreationMode,
    val geometry: SectorGeometry,
)

internal data class SectorCreationChoices(
    val automatic: AutomaticSectorDraft? = null,
    val unavailable: Boolean = false,
) {
    val modes: List<SectorCreationMode>
        get() = listOfNotNull(automatic?.mode, SectorCreationMode.DRAW)
}

internal fun Field.creationChoices(sectors: List<FieldSector>): SectorCreationChoices {
    val perimeter = boundary ?: return SectorCreationChoices()
    val active = sectors.filterNot(FieldSector::archived)
    return if (active.isEmpty()) {
        automaticChoices(SectorCreationMode.WHOLE_FIELD, listOf(SectorPolygon(perimeter.vertices)))
    } else {
        when (val surface = (sectorDistribution(active) as? Measured)?.unclassified) {
            is UnclassifiedSurface.Remaining -> automaticChoices(SectorCreationMode.REMAINING, surface.polygons)
            UnclassifiedSurface.None -> SectorCreationChoices()
            else -> SectorCreationChoices(unavailable = true)
        }
    }
}

private fun automaticChoices(
    mode: SectorCreationMode,
    polygons: List<SectorPolygon>,
): SectorCreationChoices {
    val geometry = SectorGeometry.create(polygons) ?: return SectorCreationChoices(unavailable = true)
    return SectorCreationChoices(AutomaticSectorDraft(mode, geometry))
}

internal fun SavedStateHandle.storeDraftPolygons(polygons: List<SectorPolygon>) {
    val rings = polygons.flatMap { listOf(it.shell) + it.holes }
    this[AUTOMATIC_RING_POINTS] = encodePoints(rings.flatten())
    this[AUTOMATIC_RING_SIZES] = rings.map { it.size }.toIntArray()
    this[AUTOMATIC_POLYGON_SIZES] = polygons.map { it.holes.size + 1 }.toIntArray()
}

internal fun SavedStateHandle.clearDraftPolygons() {
    remove<DoubleArray>(AUTOMATIC_RING_POINTS)
    remove<IntArray>(AUTOMATIC_RING_SIZES)
    remove<IntArray>(AUTOMATIC_POLYGON_SIZES)
}

internal fun SavedStateHandle.storedDraftPolygons(): List<SectorPolygon>? {
    val polygonSizes = get<IntArray>(AUTOMATIC_POLYGON_SIZES)
    val ringSizes = get<IntArray>(AUTOMATIC_RING_SIZES)
    val points = decodePoints(get<DoubleArray>(AUTOMATIC_RING_POINTS))
    if (polygonSizes == null || ringSizes == null || points == null) return null
    val validPolygons = polygonSizes.isNotEmpty() && polygonSizes.all { it > 0 } && polygonSizes.sum() == ringSizes.size
    val validRings = ringSizes.all { it >= MIN_SECTOR_VERTICES } && ringSizes.sum() == points.size
    return if (validPolygons && validRings) restorePolygons(polygonSizes, ringSizes, points) else null
}

private fun restorePolygons(
    polygonSizes: IntArray,
    ringSizes: IntArray,
    points: List<GeoPoint>,
): List<SectorPolygon> {
    var pointIndex = 0
    var ringIndex = 0
    return polygonSizes.map { ringCount ->
        val rings =
            List(ringCount) {
                val end = pointIndex + ringSizes[ringIndex++]
                points.subList(pointIndex, end).also { pointIndex = end }
            }
        SectorPolygon(rings.first(), rings.drop(1))
    }
}

private const val AUTOMATIC_RING_POINTS = "sectorEditor.automaticRingPoints"
private const val AUTOMATIC_RING_SIZES = "sectorEditor.automaticRingSizes"
private const val AUTOMATIC_POLYGON_SIZES = "sectorEditor.automaticPolygonSizes"
