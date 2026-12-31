package com.joseslavkis.agro.mobile.livestock.summary

import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory.BULL
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory.COW
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory.STEER
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockDensity
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockScopeSummary
import com.joseslavkis.agro.mobile.core.domain.livestock.livestockDensity
import com.joseslavkis.agro.mobile.fields.testField
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LivestockSummaryStateTest {
    private val fieldA = testField("field-a", "La Esperanza", "90", agriculture = true, livestock = true)
    private val fieldB = testField("field-b", "El Monte", "40", agriculture = false, livestock = true)
    private val fieldCrops = testField("field-crops", "Cultivos", "120", agriculture = true, livestock = false)
    private val pastureA1 = summarySector("a1", fieldA.id, name = "Potrero 1", size = 0.002)
    private val pastureA2 = summarySector("a2", fieldA.id, name = "Potrero 2", size = 0.004)
    private val cropA = summarySector("crop-a", fieldA.id, SectorClassification.AGRICULTURAL, "Lote 1", 0.01)
    private val nonProdA = summarySector("np-a", fieldA.id, SectorClassification.NON_PRODUCTIVE, "Esteros", 0.02)
    private val pastureB1 = summarySector("b1", fieldB.id, name = "Potrero B", size = 0.006)
    private val cropB = summarySector("crop-b", fieldB.id, SectorClassification.AGRICULTURAL, "Lote B", 0.01)
    private val pastureInCropField = summarySector("ag", fieldCrops.id, name = "Sector agrícola", size = 0.005)
    private val fields = listOf(fieldA, fieldB, fieldCrops)
    private val allSectors = listOf(pastureA1, pastureA2, cropA, nonProdA, pastureB1, cropB, pastureInCropField)

    @Test
    fun sectorScopeUsesOnlyEligibleSectorGeometryAndStock() {
        val stock =
            mapOf(
                pastureA1.id to summaryStock(pastureA1, COW to 100L, STEER to 20L),
                pastureA2.id to summaryStock(pastureA2, COW to 50L),
                cropA.id to summaryStock(cropA, COW to 999L),
            )
        val state = buildLivestockSummaryState(LivestockSummaryScope.Sector(pastureA1.id), stock, fields, allSectors)

        assertFalse(state.isLoading)
        assertTrue(state.sectorFound)
        assertEquals(pastureA1, state.sector)
        assertEquals(fieldA, state.field)
        assertTrue(state.fieldSupportsLivestock)
        assertEquals(listOf(pastureA1), state.livestockSectors)
        assertEquals(120L, state.summary.head)
        assertEquals(mapOf(COW to 100L, STEER to 20L), state.summary.byCategory)
        assertEquals(pastureA1.areaSquareMeters, state.summary.areaSquareMeters, 0.001)
        assertTrue(state.summary.areaSquareMeters < 900_000.0, "declared field hectares must not be the denominator")
        val density = assertIs<LivestockDensity.Available>(state.summary.density)
        assertEquals(120L * 10_000.0 / pastureA1.areaSquareMeters, density.headsPerHectare, 1e-9)
        assertEquals(stock[pastureA1.id], state.sectorStock)
        assertTrue(state.sectorHasKnownStock)
        assertTrue(state.hasRecordedStock)
        assertFalse(state.summary.isPartial)
        assertTrue(state.sectorRows.isEmpty())
        assertTrue(state.fieldRows.isEmpty())
    }

    @Test
    fun fieldScopeExcludesNonLivestockAreasAndStocks() {
        val stock =
            mapOf(
                pastureA1.id to summaryStock(pastureA1, COW to 100L, STEER to 20L),
                pastureA2.id to summaryStock(pastureA2, COW to 50L),
                cropA.id to summaryStock(cropA, COW to 999L),
                pastureB1.id to summaryStock(pastureB1, COW to 500L),
            )
        val state = buildLivestockSummaryState(LivestockSummaryScope.Field(fieldA.id), stock, fields, allSectors)

        assertEquals(fieldA, state.field)
        assertTrue(state.fieldSupportsLivestock)
        assertEquals(listOf(pastureA1, pastureA2), state.livestockSectors)
        val expectedArea = pastureA1.areaSquareMeters + pastureA2.areaSquareMeters
        assertEquals(expectedArea, state.summary.areaSquareMeters, 0.001)
        assertNotEquals(900_000.0, state.summary.areaSquareMeters, 0.001)
        assertEquals(170L, state.summary.head)
        assertEquals(mapOf(COW to 150L, STEER to 20L), state.summary.byCategory)
        val density = assertIs<LivestockDensity.Available>(state.summary.density)
        assertEquals(170L * 10_000.0 / expectedArea, density.headsPerHectare, 1e-9)
        assertEquals(listOf(pastureA1.id, pastureA2.id), state.sectorRows.map { it.sector.id })
        assertEquals(listOf(120L, 50L), state.sectorRows.map { it.head })
        assertTrue(state.sectorRows.none { it.sector.id == cropA.id || it.sector.id == pastureB1.id })
        assertFalse(state.summary.isPartial)
        assertFalse(state.summary.hasUnrecordedSectors)
    }

    @Test
    fun fieldWithoutLivestockActivityHasNoEligibleSectors() {
        val stock = mapOf(pastureInCropField.id to summaryStock(pastureInCropField, COW to 75L))
        val fieldState =
            buildLivestockSummaryState(LivestockSummaryScope.Field(fieldCrops.id), stock, fields, allSectors)
        assertFalse(fieldState.fieldSupportsLivestock)
        assertTrue(fieldState.livestockSectors.isEmpty())
        assertTrue(fieldState.sectorRows.isEmpty())
        assertEquals(0L, fieldState.summary.head)
        assertEquals(0.0, fieldState.summary.areaSquareMeters, 0.0)
        assertIs<LivestockDensity.Unavailable>(fieldState.summary.density)
        assertFalse(fieldState.hasRecordedStock)

        val sectorState =
            buildLivestockSummaryState(
                LivestockSummaryScope.Sector(pastureInCropField.id),
                stock,
                fields,
                allSectors,
            )
        assertTrue(sectorState.sectorFound)
        assertFalse(sectorState.fieldSupportsLivestock)
        assertTrue(sectorState.livestockSectors.isEmpty())
        assertNull(sectorState.sectorStock)
        assertIs<LivestockDensity.Unavailable>(sectorState.summary.density)
    }

    @Test
    fun globalDividesTotalHeadsByTotalLivestockAreaNotAverageDensities() {
        val stock =
            mapOf(
                pastureA1.id to summaryStock(pastureA1, COW to 10L),
                pastureA2.id to summaryStock(pastureA2, COW to 20L),
                cropA.id to summaryStock(cropA, COW to 999L),
                nonProdA.id to summaryStock(nonProdA, COW to 888L),
                pastureB1.id to summaryStock(pastureB1, COW to 100L),
                pastureInCropField.id to summaryStock(pastureInCropField, COW to 777L),
            )
        val state = buildLivestockSummaryState(LivestockSummaryScope.Global, stock, fields, allSectors)

        assertTrue(state.fieldSupportsLivestock)
        assertEquals(listOf(pastureA1.id, pastureA2.id, pastureB1.id), state.livestockSectors.map { it.id })
        val expectedArea = pastureA1.areaSquareMeters + pastureA2.areaSquareMeters + pastureB1.areaSquareMeters
        assertEquals(expectedArea, state.summary.areaSquareMeters, 0.001)
        assertEquals(130L, state.summary.head)
        assertEquals(mapOf(COW to 130L), state.summary.byCategory)
        val totalDensity = assertIs<LivestockDensity.Available>(state.summary.density)
        assertEquals(130L * 10_000.0 / expectedArea, totalDensity.headsPerHectare, 1e-9)

        assertEquals(listOf(fieldA.id, fieldB.id), state.fieldRows.map { it.field.id })
        val fieldADensity =
            assertIs<LivestockDensity.Available>(state.fieldRows[0].summary.density).headsPerHectare
        val fieldBDensity =
            assertIs<LivestockDensity.Available>(state.fieldRows[1].summary.density).headsPerHectare
        val averageOfFieldDensities = (fieldADensity + fieldBDensity) / 2.0
        assertNotEquals(averageOfFieldDensities, totalDensity.headsPerHectare, 1e-6)
        assertEquals(30L, state.fieldRows[0].summary.head)
        assertEquals(100L, state.fieldRows[1].summary.head)
        assertTrue(
            state.fieldRows.none { it.field.id == fieldCrops.id },
            "fields without livestock sectors are omitted",
        )
        assertFalse(state.summary.isPartial)
        assertFalse(state.summary.hasUnrecordedSectors)
    }

    @Test
    fun unrecordedSectorIsPartialAndKnownZeroStaysKnown() {
        val unrecorded =
            buildLivestockSummaryState(LivestockSummaryScope.Sector(pastureA1.id), emptyMap(), fields, allSectors)
        assertNull(unrecorded.sectorStock)
        assertFalse(unrecorded.sectorHasKnownStock)
        assertFalse(unrecorded.hasRecordedStock)
        assertTrue(unrecorded.summary.hasUnrecordedSectors)
        assertTrue(unrecorded.summary.isPartial)
        assertEquals(0L, unrecorded.summary.head)
        assertEquals(pastureA1.areaSquareMeters, unrecorded.summary.areaSquareMeters, 0.001)

        val knownZeroStock = mapOf(pastureA1.id to summaryStock(pastureA1, COW to 0L, baseline = true))
        val knownZero =
            buildLivestockSummaryState(LivestockSummaryScope.Sector(pastureA1.id), knownZeroStock, fields, allSectors)
        assertTrue(knownZero.sectorHasKnownStock)
        assertTrue(knownZero.hasRecordedStock)
        assertEquals(0L, knownZero.summary.head)
        assertEquals(mapOf(COW to 0L), knownZero.summary.byCategory)
        assertEquals(0L, knownZero.sectorStock?.totals?.get(COW))
        val zeroDensity = assertIs<LivestockDensity.Available>(knownZero.summary.density)
        assertEquals(0.0, zeroDensity.headsPerHectare, 0.0)
        assertFalse(knownZero.summary.hasUnrecordedSectors)
        assertFalse(knownZero.summary.isPartial)

        val partialFieldStock = mapOf(pastureA1.id to summaryStock(pastureA1, COW to 30L, baseline = false))
        val partialField =
            buildLivestockSummaryState(LivestockSummaryScope.Field(fieldA.id), partialFieldStock, fields, allSectors)
        assertTrue(partialField.hasRecordedStock)
        assertTrue(partialField.summary.hasUnrecordedSectors)
        assertTrue(partialField.summary.isPartial)
        assertEquals(30L, partialField.summary.head)
        assertEquals(listOf(30L, null), partialField.sectorRows.map { it.head })
        assertNotEquals(900_000.0, partialField.summary.areaSquareMeters, 0.001)

        val emptyField =
            buildLivestockSummaryState(LivestockSummaryScope.Field(fieldA.id), emptyMap(), fields, allSectors)
        assertFalse(emptyField.hasRecordedStock)
        assertTrue(emptyField.summary.hasUnrecordedSectors)
        assertTrue(emptyField.summary.isPartial)
        assertEquals(listOf(null, null), emptyField.sectorRows.map { it.head })
    }

    @Test
    fun densityFormattingUsesSpanishDecimalAndNeverShowsInvalidValues() {
        assertEquals("2,00", formatDensityNumber(livestockDensity(200L, 1_000_000.0)))
        assertEquals("1,25", formatDensityNumber(livestockDensity(50L, 400_000.0)))
        assertEquals("0,00", formatDensityNumber(livestockDensity(0L, 1_000_000.0)))
        assertEquals("2,00", formatDensityNumber(livestockDensity(200L, 1_000_000.0), Locale.forLanguageTag("es-AR")))
        assertNull(formatDensityNumber(livestockDensity(100L, 0.0)))
        assertNull(formatDensityNumber(livestockDensity(100L, Double.NaN)))
        assertNull(formatDensityNumber(livestockDensity(100L, Double.POSITIVE_INFINITY)))
        assertNull(formatDensityNumber(LivestockDensity.Unavailable))
        assertNull(formatDensityNumber(LivestockDensity.Available(Double.NaN)))
        assertNull(formatDensityNumber(LivestockDensity.Available(Double.POSITIVE_INFINITY)))
        assertNull(formatDensityNumber(LivestockDensity.Available(Double.NEGATIVE_INFINITY)))
        assertNull(formatDensityNumber(livestockDensity(Long.MAX_VALUE, Double.MIN_VALUE)))

        val finite = formatDensityNumber(livestockDensity(Long.MAX_VALUE, 1.0))
        assertTrue(finite != null)
        for (value in listOfNotNull(finite, formatDensityNumber(LivestockDensity.Unavailable))) {
            assertFalse(value.contains("NaN"), value)
            assertFalse(value.contains("Infinity"), value)
            assertFalse(value.contains("∞"), value)
        }
    }

    @Test
    fun missingSectorAndMissingFieldProduceSafeEmptyStates() {
        val missingSector =
            buildLivestockSummaryState(
                LivestockSummaryScope.Sector(summarySectorId("missing")),
                emptyMap(),
                fields,
                allSectors,
            )
        assertFalse(missingSector.sectorFound)
        assertNull(missingSector.sector)
        assertNull(missingSector.field)
        assertFalse(missingSector.fieldSupportsLivestock)
        assertTrue(missingSector.livestockSectors.isEmpty())
        assertNull(missingSector.sectorStock)
        assertEquals(
            LivestockScopeSummary(0L, 0.0, emptyMap(), LivestockDensity.Unavailable, false, false),
            missingSector.summary,
        )

        val missingField =
            buildLivestockSummaryState(
                LivestockSummaryScope.Field(summaryFieldId("missing")),
                emptyMap(),
                fields,
                allSectors,
            )
        assertNull(missingField.field)
        assertFalse(missingField.fieldSupportsLivestock)
        assertTrue(missingField.livestockSectors.isEmpty())
        assertTrue(missingField.sectorRows.isEmpty())
        assertIs<LivestockDensity.Unavailable>(missingField.summary.density)
    }

    @Test
    fun globalWithNoLivestockSectorsHasEmptyFieldRows() {
        val global =
            buildLivestockSummaryState(
                LivestockSummaryScope.Global,
                emptyMap(),
                listOf(fieldCrops),
                listOf(pastureInCropField),
            )
        assertFalse(global.fieldSupportsLivestock)
        assertTrue(global.livestockSectors.isEmpty())
        assertTrue(global.fieldRows.isEmpty())
        assertIs<LivestockDensity.Unavailable>(global.summary.density)

        val fieldNoSectors =
            buildLivestockSummaryState(LivestockSummaryScope.Global, emptyMap(), listOf(fieldB), emptyList())
        assertTrue(fieldNoSectors.fieldSupportsLivestock)
        assertTrue(fieldNoSectors.livestockSectors.isEmpty())
        assertTrue(fieldNoSectors.fieldRows.isEmpty())
    }

    @Test
    fun loadingStateKeepsScopeAndDoesNotExposeFakeValues() {
        val loading = LivestockSummaryUiState.loading(LivestockSummaryScope.Global)
        assertTrue(loading.isLoading)
        assertEquals(LivestockSummaryScope.Global, loading.scope)
        assertNull(loading.sector)
        assertNull(loading.field)
        assertFalse(loading.hasRecordedStock)
        assertFalse(loading.sectorHasKnownStock)
        assertIs<LivestockDensity.Unavailable>(loading.summary.density)
        assertTrue(loading.summary.byCategory.isEmpty())
        assertTrue(loading.livestockSectors.isEmpty())
    }
}
