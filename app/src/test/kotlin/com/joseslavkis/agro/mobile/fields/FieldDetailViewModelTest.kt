package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldClassification
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.sectorDistribution
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.livestock.operation.FakeLivestockRepository
import com.joseslavkis.agro.mobile.livestock.summary.summaryStock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.io.IOException
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

@OptIn(ExperimentalCoroutinesApi::class)
class FieldDetailViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun detailLoadsNameExactAreaAndClassificationForAllThreeKinds() =
        runTest(dispatcher) {
            val fields =
                listOf(
                    testField("field-1", "Lote Agrícola", "12", agriculture = true, livestock = false),
                    testField("field-2", "Lote Ganadero", "3,5", agriculture = false, livestock = true),
                    testField("field-3", "Lote Mixto", "7.25", agriculture = true, livestock = true),
                )
            val expected =
                listOf(
                    FieldListItem(
                        requireNotNull(FieldId.parse("field-1")),
                        "Lote Agrícola",
                        requireNotNull(Hectares.parse("12")),
                        FieldClassification.AGRICULTURAL,
                    ),
                    FieldListItem(
                        requireNotNull(FieldId.parse("field-2")),
                        "Lote Ganadero",
                        requireNotNull(Hectares.parse("3.5")),
                        FieldClassification.LIVESTOCK,
                    ),
                    FieldListItem(
                        requireNotNull(FieldId.parse("field-3")),
                        "Lote Mixto",
                        requireNotNull(Hectares.parse("7.25")),
                        FieldClassification.MIXED,
                    ),
                )
            fields.zip(expected).forEach { (field, expectedItem) ->
                val viewModel =
                    FieldDetailViewModel(
                        FakeFieldRepository(listOf(field)),
                        field.id,
                        FakeSectorRepository(),
                    )
                assertEquals(LoadState.Loading, viewModel.uiState.value)
                val state =
                    assertIs<LoadState.Content<FieldListItem>>(
                        viewModel.uiState.first { it !is LoadState.Loading },
                    )
                assertEquals(expectedItem, state.value)
            }
        }

    @Test
    fun missingFieldShowsEmptyState() =
        runTest(dispatcher) {
            val field = testField("field-1", "Lote Norte", "12,5", agriculture = true, livestock = false)
            val viewModel =
                FieldDetailViewModel(
                    FakeFieldRepository(listOf(field)),
                    requireNotNull(FieldId.parse("missing-field")),
                    FakeSectorRepository(),
                )
            assertEquals(LoadState.Loading, viewModel.uiState.value)
            assertEquals(LoadState.Empty, viewModel.uiState.first { it !is LoadState.Loading })
        }

    @Test
    fun readFailureShowsErrorState() =
        runTest(dispatcher) {
            val repository = FakeFieldRepository().apply { fieldsFailure = IOException("unreadable") }
            val viewModel =
                FieldDetailViewModel(repository, requireNotNull(FieldId.parse("field-1")), FakeSectorRepository())
            assertEquals(LoadState.Error, viewModel.uiState.first { it !is LoadState.Loading })
        }

    @Test
    fun detailRefreshesWhenRepositoryEmitsEditedField() =
        runTest(dispatcher) {
            val id = requireNotNull(FieldId.parse("field-1"))
            val repository =
                FakeFieldRepository(
                    listOf(testField("field-1", "Lote Norte", "12,5", agriculture = true, livestock = false)),
                )
            val viewModel = FieldDetailViewModel(repository, id, FakeSectorRepository())
            val states = mutableListOf<LoadState<FieldListItem>>()
            backgroundScope.launch { viewModel.uiState.collect { states += it } }
            runCurrent()
            assertEquals(
                "Lote Norte",
                assertIs<LoadState.Content<FieldListItem>>(states.last()).value.name,
            )

            val saved =
                repository.edit(
                    id,
                    FieldValues(
                        name = requireNotNull(FieldName.parse("Lote Sur")),
                        area = requireNotNull(Hectares.parse("15,75")),
                        activities = requireNotNull(FieldActivities.of(true, true)),
                    ),
                )
            assertIs<FieldSaveResult.Saved>(saved)
            runCurrent()
            val updated = assertIs<LoadState.Content<FieldListItem>>(states.last()).value
            assertEquals("Lote Sur", updated.name)
            assertEquals(requireNotNull(Hectares.parse("15.75")), updated.area)
            assertEquals(FieldClassification.MIXED, updated.classification)
        }

    @Test
    @Suppress("LongMethod")
    fun editsAndArchivesSectorUpdatingSelectionAndStatus() =
        runTest(dispatcher) {
            val at = Instant.parse("2026-12-26T12:00:00Z")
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
            val field =
                Field.create(
                    id = requireNotNull(FieldId.parse("field-1")),
                    values =
                        FieldValues(
                            name = requireNotNull(FieldName.parse("La Esperanza")),
                            area = requireNotNull(Hectares.parse("90")),
                            activities = requireNotNull(FieldActivities.of(true, true)),
                        ),
                    at = at,
                    boundary = boundary,
                )
            val sector =
                FieldSector(
                    id = requireNotNull(SectorId.parse("s-1")),
                    fieldId = field.id,
                    classification = SectorClassification.AGRICULTURAL,
                    name = null,
                    geometry =
                        requireNotNull(
                            SectorGeometry.create(
                                listOf(
                                    SectorPolygon(
                                        listOf(
                                            GeoPoint(-37.82, -58.28),
                                            GeoPoint(-37.82, -58.275),
                                            GeoPoint(-37.81, -58.275),
                                            GeoPoint(-37.81, -58.28),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    createdAt = at,
                    modifiedAt = at,
                )
            val sectors = FakeSectorRepository(listOf(sector))
            val viewModel =
                FieldDetailViewModel(
                    FakeFieldRepository(listOf(field)),
                    field.id,
                    sectors,
                    dispatcher,
                )
            assertIs<LoadState.Content<FieldListItem>>(
                viewModel.uiState.first { it is LoadState.Content },
            )
            viewModel.select(SectorSelection.Sector(sector.id))
            viewModel.updateSector(sector.id, SectorClassification.LIVESTOCK, "  Potrero  ")
            runCurrent()
            assertEquals(SectorAdminOperation.UPDATED, viewModel.sectorAdminStatus.value.completed)
            val edited = sectors.sectors(field.id).first().single()
            assertEquals(SectorClassification.LIVESTOCK, edited.classification)
            assertEquals("Potrero", edited.name?.value)
            viewModel.archiveSector(sector.id)
            runCurrent()
            assertEquals(SectorAdminOperation.ARCHIVED, viewModel.sectorAdminStatus.value.completed)
            assertEquals(SectorSelection.Field, viewModel.selection.value)
            assertEquals(emptyList(), sectors.sectors(field.id).first())
            assertEquals(listOf(edited.copy(archived = true)), sectors.archivedSectors(field.id).first())
        }

    @Test
    @Suppress("LongMethod")
    fun detailComputesDistributionAndKeepsSectorsInStableOrder() =
        runTest(dispatcher) {
            val at = Instant.parse("2026-12-26T12:00:00Z")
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
            val field =
                Field.create(
                    id = requireNotNull(FieldId.parse("field-1")),
                    values =
                        FieldValues(
                            name = requireNotNull(FieldName.parse("La Esperanza")),
                            area = requireNotNull(Hectares.parse("90")),
                            activities = requireNotNull(FieldActivities.of(true, false)),
                        ),
                    at = at,
                    boundary = boundary,
                )
            val sector =
                FieldSector(
                    id = requireNotNull(SectorId.parse("s-1")),
                    fieldId = field.id,
                    classification = SectorClassification.AGRICULTURAL,
                    name = null,
                    geometry =
                        requireNotNull(
                            SectorGeometry.create(
                                listOf(
                                    SectorPolygon(
                                        listOf(
                                            GeoPoint(-37.82, -58.28),
                                            GeoPoint(-37.82, -58.275),
                                            GeoPoint(-37.81, -58.275),
                                            GeoPoint(-37.81, -58.28),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    createdAt = at,
                    modifiedAt = at,
                )
            val viewModel =
                FieldDetailViewModel(
                    FakeFieldRepository(listOf(field)),
                    field.id,
                    FakeSectorRepository(listOf(sector)),
                    dispatcher,
                )
            val item =
                assertIs<LoadState.Content<FieldListItem>>(
                    viewModel.uiState.first { it is LoadState.Content },
                ).value
            assertEquals(listOf(sector), item.sectors)
            assertEquals(field.sectorDistribution(listOf(sector)), item.distribution)
            viewModel.onMapTap(GeoPoint(-37.815, -58.2775))
            assertEquals(SectorSelection.Sector(sector.id), viewModel.selection.value)
            viewModel.onMapTap(GeoPoint(-37.7, -58.2))
            assertEquals(SectorSelection.Field, viewModel.selection.value)
        }

    @Test
    @Suppress("LongMethod")
    fun sectorStockIsReactiveAndKeepsSelectionAndViewport() =
        runTest(dispatcher) {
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
            val field =
                Field.create(
                    id = requireNotNull(FieldId.parse("field-1")),
                    values =
                        FieldValues(
                            name = requireNotNull(FieldName.parse("La Esperanza")),
                            area = requireNotNull(Hectares.parse("90")),
                            activities = requireNotNull(FieldActivities.of(false, true)),
                        ),
                    at = Instant.parse("2026-12-26T12:00:00Z"),
                    boundary = boundary,
                )
            val sector =
                FieldSector(
                    id = requireNotNull(SectorId.parse("s-1")),
                    fieldId = field.id,
                    classification = SectorClassification.LIVESTOCK,
                    name = null,
                    geometry =
                        requireNotNull(
                            SectorGeometry.create(
                                listOf(
                                    SectorPolygon(
                                        listOf(
                                            GeoPoint(-37.82, -58.28),
                                            GeoPoint(-37.82, -58.275),
                                            GeoPoint(-37.81, -58.275),
                                            GeoPoint(-37.81, -58.28),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    createdAt = Instant.parse("2026-12-26T12:00:00Z"),
                    modifiedAt = Instant.parse("2026-12-26T12:00:00Z"),
                )
            val livestock = FakeLivestockRepository(mapOf(sector.id to summaryStock(sector, CattleCategory.COW to 3L)))
            val viewModel =
                FieldDetailViewModel(
                    FakeFieldRepository(listOf(field)),
                    field.id,
                    FakeSectorRepository(listOf(sector)),
                    dispatcher,
                    livestockRepository = livestock,
                )
            runCurrent()
            viewModel.select(SectorSelection.Sector(sector.id))
            val camera = BoundaryEditorCamera(-37.815, -58.275, 15.0)
            viewModel.mapViewport.camera = camera
            val initialStock = viewModel.sectorStock.first { it.containsKey(sector.id) }
            assertEquals(3L, initialStock.getValue(sector.id).totalHead)
            livestock.stockFlow.value = mapOf(sector.id to summaryStock(sector, CattleCategory.COW to 7L))
            val updatedStock = viewModel.sectorStock.first { it[sector.id]?.totalHead == 7L }
            assertEquals(7L, updatedStock.getValue(sector.id).totalHead)
            assertEquals(SectorSelection.Sector(sector.id), viewModel.selection.value)
            assertEquals(camera, viewModel.mapViewport.camera)
        }
}
