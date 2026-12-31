package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldClassification
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.contains

/** Read-only map selection; it never mutates geometry or persistence. */
sealed interface SectorSelection {
    data object Field : SectorSelection

    data class Sector(
        val id: SectorId,
    ) : SectorSelection

    data class Category(
        val classification: SectorClassification,
    ) : SectorSelection

    data object Unclassified : SectorSelection

    data object Ambiguous : SectorSelection
}

internal fun allowedSectorClassifications(classification: FieldClassification): List<SectorClassification> =
    when (classification) {
        FieldClassification.AGRICULTURAL -> {
            listOf(SectorClassification.AGRICULTURAL, SectorClassification.NON_PRODUCTIVE)
        }

        FieldClassification.LIVESTOCK -> {
            listOf(SectorClassification.LIVESTOCK, SectorClassification.NON_PRODUCTIVE)
        }

        FieldClassification.MIXED -> {
            SectorClassification.entries
        }
    }

internal fun resolveSectorTap(
    boundary: FieldBoundary,
    sectors: List<FieldSector>,
    point: GeoPoint,
): SectorSelection {
    if (!boundary.contains(point)) return SectorSelection.Field
    val hits = sectors.filter { it.geometry.contains(point) }
    return when (hits.size) {
        0 -> SectorSelection.Unclassified
        1 -> SectorSelection.Sector(hits.single().id)
        else -> SectorSelection.Ambiguous
    }
}
