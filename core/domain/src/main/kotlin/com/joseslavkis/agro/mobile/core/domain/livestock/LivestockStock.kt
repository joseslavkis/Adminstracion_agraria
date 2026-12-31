package com.joseslavkis.agro.mobile.core.domain.livestock

import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId

data class SectorCategorySum(
    val sectorId: SectorId,
    val fieldId: FieldId,
    val category: CattleCategory,
    val head: Long,
)

data class SectorLivestockStock(
    val sectorId: SectorId,
    val fieldId: FieldId,
    val totals: Map<CattleCategory, Long>,
    val knownCategories: Set<CattleCategory>,
    val hasBaseline: Boolean,
) {
    val totalHead: Long get() = totals.values.fold(0L) { acc, value -> acc + value }
    val hasHistory: Boolean get() = knownCategories.isNotEmpty()
    val isPartial: Boolean get() = hasHistory && !hasBaseline
}

sealed interface LivestockDensity {
    data class Available(
        val headsPerHectare: Double,
    ) : LivestockDensity

    data object Unavailable : LivestockDensity
}

data class LivestockScopeSummary(
    val head: Long,
    val areaSquareMeters: Double,
    val byCategory: Map<CattleCategory, Long>,
    val density: LivestockDensity,
    val hasUnrecordedSectors: Boolean,
    val isPartial: Boolean,
)

fun summarizeSectorStock(
    sums: List<SectorCategorySum>,
    baselineSectorIds: Set<SectorId>,
): Map<SectorId, SectorLivestockStock> =
    sums.groupBy { it.sectorId }.mapValues { (sectorId, rows) ->
        val totals = rows.associate { it.category to it.head }
        SectorLivestockStock(
            sectorId = sectorId,
            fieldId = rows.first().fieldId,
            totals = totals,
            knownCategories = rows.mapTo(mutableSetOf()) { it.category },
            hasBaseline = sectorId in baselineSectorIds,
        )
    }

fun livestockDensity(
    totalHead: Long,
    areaSquareMeters: Double,
): LivestockDensity {
    if (areaSquareMeters <= 0.0 || !areaSquareMeters.isFinite()) return LivestockDensity.Unavailable
    val density = totalHead * SQUARE_METERS_PER_HECTARE / areaSquareMeters
    return if (density.isFinite()) LivestockDensity.Available(density) else LivestockDensity.Unavailable
}

/**
 * Only active `LIVESTOCK` sectors enter the head/ha denominator and totals; current geometry areas only.
 * Archived sectors are historical records and contribute no heads, area, density or pending-record flags.
 */
fun summarizeLivestockScope(
    livestockSectors: Collection<FieldSector>,
    stockBySector: Map<SectorId, SectorLivestockStock>,
): LivestockScopeSummary {
    val sectors = livestockSectors.filter { it.classification == SectorClassification.LIVESTOCK && !it.archived }
    var totalHead = 0L
    val byCategory = mutableMapOf<CattleCategory, Long>()
    var anyBaselineMissing = false
    var unrecordedCount = 0
    for (sector in sectors) {
        val stock = stockBySector[sector.id]
        if (stock == null || !stock.hasHistory) {
            unrecordedCount++
        } else {
            totalHead += stock.totalHead
            stock.totals.forEach { (category, value) ->
                byCategory[category] = (byCategory[category] ?: 0L) + value
            }
            if (!stock.hasBaseline) anyBaselineMissing = true
        }
    }
    val areaSquareMeters = sectors.sumOf { it.areaSquareMeters }
    val partial = unrecordedCount > 0 || anyBaselineMissing
    return LivestockScopeSummary(
        head = totalHead,
        areaSquareMeters = areaSquareMeters,
        byCategory = byCategory.toMap(),
        density = livestockDensity(totalHead, areaSquareMeters),
        hasUnrecordedSectors = unrecordedCount > 0,
        isPartial = partial,
    )
}

private const val SQUARE_METERS_PER_HECTARE = 10_000.0
