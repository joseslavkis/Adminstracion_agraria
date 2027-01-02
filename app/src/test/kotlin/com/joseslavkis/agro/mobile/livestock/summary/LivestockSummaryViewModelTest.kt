package com.joseslavkis.agro.mobile.livestock.summary

import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory.COW
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory.STEER
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockDensity
import com.joseslavkis.agro.mobile.fields.FakeFieldRepository
import com.joseslavkis.agro.mobile.fields.FakeSectorRepository
import com.joseslavkis.agro.mobile.fields.testField
import com.joseslavkis.agro.mobile.livestock.operation.FakeLivestockRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LivestockSummaryViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val fieldA = testField("field-a", "La Esperanza", "90", agriculture = true, livestock = true)
    private val fieldB = testField("field-b", "El Monte", "40", agriculture = false, livestock = true)
    private val pastureA1 = summarySector("a1", fieldA.id, name = "Potrero 1", size = 0.002)
    private val pastureA2 = summarySector("a2", fieldA.id, name = "Potrero 2", size = 0.004)
    private val cropA = summarySector("crop-a", fieldA.id, SectorClassification.AGRICULTURAL, "Lote 1", 0.01)
    private val pastureB1 = summarySector("b1", fieldB.id, name = "Potrero B", size = 0.006)

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun startsLoadingAndObservesInitialValues() =
        runTest(dispatcher) {
            val livestock = FakeLivestockRepository(mapOf(pastureA1.id to summaryStock(pastureA1, COW to 100L)))
            val viewModel = model(LivestockSummaryScope.Sector(pastureA1.id), livestock)
            assertTrue(viewModel.uiState.value.isLoading)
            assertEquals(LivestockSummaryScope.Sector(pastureA1.id), viewModel.scope)
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()
            val state = viewModel.uiState.value
            assertFalse(state.isLoading)
            assertTrue(state.sectorFound)
            assertEquals(100L, state.summary.head)
            assertEquals(pastureA1.areaSquareMeters, state.summary.areaSquareMeters, 0.001)
            val density = assertIs<LivestockDensity.Available>(state.summary.density)
            assertEquals(100L * 10_000.0 / pastureA1.areaSquareMeters, density.headsPerHectare, 1e-9)
        }

    @Test
    fun stockMovementsUpdateSummaryAndDensityReactively() =
        runTest(dispatcher) {
            val livestock = FakeLivestockRepository(mapOf(pastureA1.id to summaryStock(pastureA1, COW to 100L)))
            val viewModel = model(LivestockSummaryScope.Sector(pastureA1.id), livestock)
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()
            val before = assertIs<LivestockDensity.Available>(viewModel.uiState.value.summary.density)

            livestock.stockFlow.value = mapOf(pastureA1.id to summaryStock(pastureA1, COW to 150L, STEER to 10L))
            runCurrent()
            val after = viewModel.uiState.value
            assertEquals(160L, after.summary.head)
            val afterDensity = assertIs<LivestockDensity.Available>(after.summary.density)
            assertTrue(afterDensity.headsPerHectare > before.headsPerHectare)
            assertEquals(160L * 10_000.0 / pastureA1.areaSquareMeters, afterDensity.headsPerHectare, 1e-9)

            livestock.stockFlow.value = mapOf(pastureA1.id to summaryStock(pastureA1, COW to 80L, STEER to 10L))
            runCurrent()
            assertEquals(90L, viewModel.uiState.value.summary.head)
        }

    @Test
    fun movementTransferBetweenSectorsKeepsFieldTotalAndUpdatesRows() =
        runTest(dispatcher) {
            val livestock =
                FakeLivestockRepository(
                    mapOf(
                        pastureA1.id to summaryStock(pastureA1, COW to 100L),
                        pastureA2.id to summaryStock(pastureA2, COW to 10L),
                    ),
                )
            val viewModel = model(LivestockSummaryScope.Field(fieldA.id), livestock)
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()
            assertEquals(110L, viewModel.uiState.value.summary.head)
            assertEquals(
                listOf(100L, 10L),
                viewModel.uiState.value.sectorRows
                    .map { it.head },
            )

            livestock.stockFlow.value =
                mapOf(
                    pastureA1.id to summaryStock(pastureA1, COW to 60L),
                    pastureA2.id to summaryStock(pastureA2, COW to 50L),
                )
            runCurrent()
            val after = viewModel.uiState.value
            assertEquals(110L, after.summary.head)
            assertEquals(listOf(60L, 50L), after.sectorRows.map { it.head })
            assertEquals(mapOf(COW to 110L), after.summary.byCategory)
        }

    @Test
    fun geometryChangesRecalculateDensityAndNonLivestockAreaNeverEntersDenominator() =
        runTest(dispatcher) {
            val livestock = FakeLivestockRepository(mapOf(pastureA1.id to summaryStock(pastureA1, COW to 100L)))
            val sectors = FakeSectorRepository(listOf(pastureA1, pastureA2, cropA))
            val viewModel = model(LivestockSummaryScope.Field(fieldA.id), livestock, sectors = sectors)
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()
            val initial = viewModel.uiState.value
            assertEquals(
                pastureA1.areaSquareMeters + pastureA2.areaSquareMeters,
                initial.summary.areaSquareMeters,
                0.001,
            )
            val initialDensity = assertIs<LivestockDensity.Available>(initial.summary.density)

            val enlarged = summarySector("a1", fieldA.id, name = "Potrero 1", size = 0.008)
            sectors.replaceStored(listOf(enlarged, pastureA2, cropA))
            runCurrent()
            val resized = viewModel.uiState.value
            assertTrue(resized.summary.areaSquareMeters > initial.summary.areaSquareMeters)
            val resizedDensity = assertIs<LivestockDensity.Available>(resized.summary.density)
            assertTrue(resizedDensity.headsPerHectare < initialDensity.headsPerHectare)

            val hugeCrop = summarySector("crop-big", fieldA.id, SectorClassification.AGRICULTURAL, "Lote grande", 0.05)
            val nonProd = summarySector("np", fieldA.id, SectorClassification.NON_PRODUCTIVE, "Esteros", 0.07)
            sectors.replaceStored(listOf(enlarged, pastureA2, cropA, hugeCrop, nonProd))
            runCurrent()
            val withExtras = viewModel.uiState.value
            assertEquals(resized.summary.areaSquareMeters, withExtras.summary.areaSquareMeters, 0.001)
            assertTrue(withExtras.sectorRows.none { it.sector.id == hugeCrop.id || it.sector.id == nonProd.id })
            val unchangedDensity = assertIs<LivestockDensity.Available>(withExtras.summary.density)
            assertEquals(resizedDensity.headsPerHectare, unchangedDensity.headsPerHectare, 1e-9)
        }

    @Test
    fun removingSectorMarksSectorNotFoundAndStaleScopeIsSafe() =
        runTest(dispatcher) {
            val livestock = FakeLivestockRepository(mapOf(pastureA1.id to summaryStock(pastureA1, COW to 100L)))
            val sectors = FakeSectorRepository(listOf(pastureA1, pastureA2))
            val viewModel = model(LivestockSummaryScope.Sector(pastureA1.id), livestock, sectors = sectors)
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()
            assertTrue(viewModel.uiState.value.sectorFound)
            assertTrue(viewModel.uiState.value.sectorHasKnownStock)

            sectors.replaceStored(listOf(pastureA2))
            runCurrent()
            val state = viewModel.uiState.value
            assertFalse(state.isLoading)
            assertFalse(state.sectorFound)
            assertNull(state.sector)
            assertNull(state.sectorStock)
            assertTrue(state.livestockSectors.isEmpty())
            assertIs<LivestockDensity.Unavailable>(state.summary.density)

            val missing =
                model(
                    LivestockSummaryScope.Sector(summarySectorId("missing")),
                    livestock,
                    sectors = sectors,
                )
            backgroundScope.launch { missing.uiState.collect() }
            runCurrent()
            assertFalse(missing.uiState.value.sectorFound)
            assertFalse(missing.uiState.value.sectorHasKnownStock)
        }

    @Test
    fun fieldActivityChangeRecomputesEligibilityAndGlobalFieldRows() =
        runTest(dispatcher) {
            val fields = FakeFieldRepository(listOf(fieldA, fieldB))
            val sectors = FakeSectorRepository(listOf(pastureA1, pastureA2, cropA, pastureB1))
            val livestock =
                FakeLivestockRepository(
                    mapOf(
                        pastureA1.id to summaryStock(pastureA1, COW to 40L),
                        pastureB1.id to summaryStock(pastureB1, COW to 60L),
                    ),
                )
            val global = model(LivestockSummaryScope.Global, livestock, fields = fields, sectors = sectors)
            backgroundScope.launch { global.uiState.collect() }
            runCurrent()
            assertTrue(global.uiState.value.fieldSupportsLivestock)
            assertEquals(
                listOf(fieldA.id, fieldB.id),
                global.uiState.value.fieldRows
                    .map { it.field.id },
            )
            assertEquals(100L, global.uiState.value.summary.head)
            assertNotEquals(pastureA1.areaSquareMeters, global.uiState.value.summary.areaSquareMeters, 0.001)

            val agriculturalField =
                fieldA.edited(
                    values =
                        FieldValues(
                            name = fieldA.name,
                            area = fieldA.area,
                            activities = requireNotNull(FieldActivities.of(agriculture = true, livestock = false)),
                        ),
                    at = summaryAt,
                )
            fields.replaceStored(agriculturalField)
            runCurrent()
            val after = global.uiState.value
            assertTrue(after.fieldSupportsLivestock)
            assertEquals(listOf(fieldB.id), after.fieldRows.map { it.field.id })
            assertEquals(60L, after.summary.head)
            assertEquals(pastureB1.areaSquareMeters, after.summary.areaSquareMeters, 0.001)
        }

    @Test
    fun fieldWithoutLivestockActivityAndFieldRemovalStaySafe() =
        runTest(dispatcher) {
            val livestock = FakeLivestockRepository()
            val crops = testField("field-crops", "Cultivos", "12", agriculture = true, livestock = false)
            val field =
                model(
                    LivestockSummaryScope.Field(crops.id),
                    livestock,
                    fields = FakeFieldRepository(listOf(crops)),
                    sectors = FakeSectorRepository(emptyList()),
                )
            backgroundScope.launch { field.uiState.collect() }
            runCurrent()
            assertFalse(field.uiState.value.fieldSupportsLivestock)
            assertTrue(
                field.uiState.value.livestockSectors
                    .isEmpty(),
            )
            assertFalse(field.uiState.value.isLoading)

            val missingField =
                model(
                    LivestockSummaryScope.Field(summaryFieldId("gone")),
                    livestock,
                    fields = FakeFieldRepository(listOf(crops)),
                    sectors = FakeSectorRepository(emptyList()),
                )
            backgroundScope.launch { missingField.uiState.collect() }
            runCurrent()
            assertNull(missingField.uiState.value.field)
            assertFalse(missingField.uiState.value.fieldSupportsLivestock)
        }

    @Test
    fun fieldSummaryOffersWholeFieldOnlyForExclusiveLivestockWithPerimeterAndNoActiveSectors() {
        val boundary =
            requireNotNull(
                FieldBoundary.create(
                    listOf(
                        GeoPoint(-37.82, -58.28),
                        GeoPoint(-37.82, -58.27),
                        GeoPoint(-37.81, -58.27),
                        GeoPoint(-37.81, -58.28),
                    ),
                ),
            )
        val whole = summaryField("whole", agriculture = false, livestock = true, boundary = boundary)
        val mixed = summaryField("mixed", agriculture = true, livestock = true, boundary = boundary)
        val noBoundary = summaryField("no-boundary", agriculture = false, livestock = true, boundary = null)
        assertTrue(
            buildLivestockSummaryState(
                LivestockSummaryScope.Field(whole.id),
                emptyMap(),
                listOf(whole),
                emptyList(),
            ).canStartWholeField,
        )
        assertFalse(
            buildLivestockSummaryState(
                LivestockSummaryScope.Field(mixed.id),
                emptyMap(),
                listOf(mixed),
                emptyList(),
            ).canStartWholeField,
        )
        assertFalse(
            buildLivestockSummaryState(
                LivestockSummaryScope.Field(noBoundary.id),
                emptyMap(),
                listOf(noBoundary),
                emptyList(),
            ).canStartWholeField,
        )
        val active = summarySector("s-active", whole.id)
        assertFalse(
            buildLivestockSummaryState(
                LivestockSummaryScope.Field(whole.id),
                emptyMap(),
                listOf(whole),
                listOf(active),
            ).canStartWholeField,
        )
        assertTrue(
            buildLivestockSummaryState(
                LivestockSummaryScope.Field(whole.id),
                emptyMap(),
                listOf(whole),
                listOf(active.copy(archived = true)),
            ).canStartWholeField,
        )
    }

    private fun summaryField(
        id: String,
        agriculture: Boolean,
        livestock: Boolean,
        boundary: FieldBoundary?,
    ): Field =
        Field.create(
            id = summaryFieldId(id),
            values =
                FieldValues(
                    name = requireNotNull(FieldName.parse("Campo")),
                    area = requireNotNull(Hectares.parse("100")),
                    activities = requireNotNull(FieldActivities.of(agriculture, livestock)),
                ),
            at = summaryAt,
            boundary = boundary,
        )

    private fun model(
        scope: LivestockSummaryScope,
        livestock: FakeLivestockRepository,
        fields: FakeFieldRepository = FakeFieldRepository(listOf(fieldA, fieldB)),
        sectors: FakeSectorRepository = FakeSectorRepository(listOf(pastureA1, pastureA2, cropA, pastureB1)),
    ): LivestockSummaryViewModel =
        LivestockSummaryViewModel(
            scope = scope,
            livestockRepository = livestock,
            fieldRepository = fields,
            sectorRepository = sectors,
            computeDispatcher = dispatcher,
        )
}
