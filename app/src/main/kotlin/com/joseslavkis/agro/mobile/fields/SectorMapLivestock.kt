package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.FieldClassification
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockDensity
import com.joseslavkis.agro.mobile.core.domain.livestock.SectorLivestockStock
import com.joseslavkis.agro.mobile.core.domain.livestock.summarizeLivestockScope

/** Navigation and selection callbacks for the compact livestock readout over the field map. */
data class MapLivestockActions(
    val registerSector: ((FieldSector) -> Unit)? = null,
    val openSectorHistory: ((FieldSector) -> Unit)? = null,
    val openSectorSummary: ((FieldSector) -> Unit)? = null,
    val registerField: (() -> Unit)? = null,
    val openFieldHistory: (() -> Unit)? = null,
    val openFieldSummary: (() -> Unit)? = null,
)

internal data class MapLivestockFacts(
    val hasRecorded: Boolean,
    val head: Long,
    val density: LivestockDensity,
    val partial: Boolean,
)

/** Active livestock sectors of a livestock-capable field; archived rows and other activities are excluded. */
internal fun FieldListItem.livestockMapSectors(): List<FieldSector> =
    if (classification == FieldClassification.AGRICULTURAL) {
        emptyList()
    } else {
        sectors.filter { it.fieldId == id && !it.archived && it.classification == SectorClassification.LIVESTOCK }
    }

internal fun FieldListItem.isMapLivestockSector(sector: FieldSector): Boolean =
    classification != FieldClassification.AGRICULTURAL &&
        sector.fieldId == id &&
        !sector.archived &&
        sector.classification == SectorClassification.LIVESTOCK

/** Whole-field registration requires an exclusive livestock perimeter without active sectors. */
internal fun FieldListItem.canStartWholeFieldLivestock(): Boolean =
    classification == FieldClassification.LIVESTOCK &&
        boundary != null &&
        sectors.none { it.fieldId == id && !it.archived }

internal fun mapSectorFacts(
    sector: FieldSector,
    stockBySector: Map<SectorId, SectorLivestockStock>,
): MapLivestockFacts {
    val stock = stockBySector[sector.id]
    val summary = summarizeLivestockScope(listOf(sector), stockBySector)
    val hasRecorded = stock?.hasHistory == true
    return MapLivestockFacts(
        hasRecorded = hasRecorded,
        head = summary.head,
        density = if (hasRecorded) summary.density else LivestockDensity.Unavailable,
        partial = stock?.isPartial == true,
    )
}

internal fun mapFieldFacts(
    sectors: List<FieldSector>,
    stockBySector: Map<SectorId, SectorLivestockStock>,
): MapLivestockFacts {
    val summary = summarizeLivestockScope(sectors, stockBySector)
    val hasRecorded = sectors.any { stockBySector[it.id]?.hasHistory == true }
    return MapLivestockFacts(
        hasRecorded = hasRecorded,
        head = summary.head,
        density = if (hasRecorded) summary.density else LivestockDensity.Unavailable,
        partial = summary.isPartial,
    )
}
