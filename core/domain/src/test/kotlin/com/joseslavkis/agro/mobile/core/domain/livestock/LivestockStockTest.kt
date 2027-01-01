package com.joseslavkis.agro.mobile.core.domain.livestock

import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LivestockStockTest {
    @Test
    fun `unknown sector differs from known zero and partial baseline is explicit`() {
        val sums =
            listOf(
                SectorCategorySum(sectorId(1), fieldId(1), CattleCategory.COW, 0L),
                SectorCategorySum(sectorId(1), fieldId(1), CattleCategory.BULL, 5L),
                SectorCategorySum(sectorId(2), fieldId(1), CattleCategory.COW, 40L),
            )
        val stock = summarizeSectorStock(sums, baselineSectorIds = setOf(sectorId(2)))
        assertFalse(sectorId(3) in stock.keys)

        val knownZeroSector = stock.getValue(sectorId(1))
        assertEquals(5L, knownZeroSector.totalHead)
        assertEquals(0L, knownZeroSector.totals.getValue(CattleCategory.COW))
        assertTrue(knownZeroSector.knownCategories.contains(CattleCategory.COW))
        assertFalse(knownZeroSector.knownCategories.contains(CattleCategory.HEIFER))
        assertTrue(knownZeroSector.isPartial)

        val complete = stock.getValue(sectorId(2))
        assertFalse(complete.isPartial)
        assertTrue(complete.hasBaseline)
    }

    @Test
    fun `density uses ratio of totals and excludes non-livestock area with unavailable guard`() {
        val pastureA = sector("p1", SectorClassification.LIVESTOCK)
        val pastureB = sector("p2", SectorClassification.LIVESTOCK)
        val crop = sector("crop", SectorClassification.AGRICULTURAL)
        val nonProd = sector("np", SectorClassification.NON_PRODUCTIVE)
        val expectedLivestockArea = pastureA.areaSquareMeters + pastureB.areaSquareMeters

        val stock =
            summarizeSectorStock(
                listOf(
                    SectorCategorySum(pastureA.id, pastureA.fieldId, CattleCategory.COW, 20L),
                    SectorCategorySum(pastureB.id, pastureB.fieldId, CattleCategory.COW, 30L),
                ),
                baselineSectorIds = setOf(pastureA.id, pastureB.id),
            )
        val fieldSummary = summarizeLivestockScope(listOf(pastureA, pastureB, crop, nonProd), stock)
        assertEquals(50L, fieldSummary.head)
        assertEquals(50L, fieldSummary.byCategory.getValue(CattleCategory.COW))
        assertEquals(expectedLivestockArea, fieldSummary.areaSquareMeters, 0.001)
        // Global is ratio of totals (50 heads over total livestock area), never mean of individual densities.
        val density = assertIs<LivestockDensity.Available>(fieldSummary.density)
        assertEquals(50L * 10_000.0 / expectedLivestockArea, density.headsPerHectare, 1e-9)
        assertFalse(fieldSummary.isPartial)

        assertEquals(
            1.25,
            (assertIs<LivestockDensity.Available>(livestockDensity(50L, 400_000.0))).headsPerHectare,
            1e-9,
        )
        assertIs<LivestockDensity.Unavailable>(livestockDensity(50L, 0.0))
        assertIs<LivestockDensity.Unavailable>(livestockDensity(50L, Double.NaN))

        val partialStock = summarizeSectorStock(emptyList(), baselineSectorIds = emptySet())
        val partial = summarizeLivestockScope(listOf(pastureA, pastureB), partialStock)
        assertTrue(partial.hasUnrecordedSectors)
        assertTrue(partial.isPartial)
        assertEquals(0L, partial.head)
    }

    private fun fieldId(n: Int): FieldId = requireNotNull(FieldId.parse("field-$n"))

    private fun sectorId(n: Int): SectorId = requireNotNull(SectorId.parse("sector-$n"))

    private fun sector(
        id: String,
        classification: SectorClassification,
    ): FieldSector {
        val now = Instant.parse("2026-12-01T00:00:00Z")
        val side = 0.003 // ~300 m side -> ~9 ha; actual geometric area is what summarize uses.
        val shell = listOf(GeoPoint(-34.0, -58.0), GeoPoint(-34.0, -58.0 + side), GeoPoint(-33.997, -58.0 + side))
        val geometry = requireNotNull(SectorGeometry.create(listOf(SectorPolygon(shell))))
        return FieldSector(
            requireNotNull(SectorId.parse(id)),
            fieldId(1),
            classification,
            null,
            geometry,
            now,
            now,
        )
    }
}
