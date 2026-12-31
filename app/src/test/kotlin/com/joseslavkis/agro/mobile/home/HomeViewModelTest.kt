package com.joseslavkis.agro.mobile.home

import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.fields.FakeFieldRepository
import com.joseslavkis.agro.mobile.fields.FakeSectorRepository
import com.joseslavkis.agro.mobile.fields.testField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.io.IOException
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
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
    fun emptyDatabaseShowsEmptyStateAfterLoading() =
        runTest(dispatcher) {
            val viewModel = HomeViewModel(FakeFieldRepository())
            assertEquals(LoadState.Loading, viewModel.uiState.value)
            assertEquals(LoadState.Empty, viewModel.uiState.first { it !is LoadState.Loading })
        }

    @Test
    fun populatedDatabaseShowsRealCountAndExactTotalArea() =
        runTest(dispatcher) {
            val repository =
                FakeFieldRepository(
                    listOf(
                        testField("field-1", "Lote Sur", "10.5", agriculture = true, livestock = false),
                        testField("field-2", "Lote Norte", "0,25", agriculture = false, livestock = true),
                    ),
                )
            val viewModel = HomeViewModel(repository)
            val state = assertIs<LoadState.Content<HomeSummary>>(viewModel.uiState.first { it is LoadState.Content })
            assertEquals(2, state.value.fieldCount)
            assertEquals(requireNotNull(Hectares.parse("10.75")), state.value.totalArea)
            assertEquals(107_500L, state.value.totalArea.squareMeters)
        }

    @Test
    fun repositoryFailureShowsErrorState() =
        runTest(dispatcher) {
            val repository = FakeFieldRepository().apply { fieldsFailure = IOException("unreadable") }
            val viewModel = HomeViewModel(repository)
            assertEquals(LoadState.Error, viewModel.uiState.first { it !is LoadState.Loading })
        }

    @Test
    fun boundaryDiscoveryOnlyQualifiesWhenAtLeastOneFieldHasNoBoundary() =
        runTest(dispatcher) {
            val field = testField("field-1", "Lote Sur", "10.5", agriculture = true, livestock = false)
            val corners = listOf(GeoPoint(-35.0, -61.0), GeoPoint(-35.0, -60.99), GeoPoint(-34.99, -61.0))
            val boundary = requireNotNull(FieldBoundary.create(corners))
            val delimited = field.withBoundary(boundary, Instant.parse("2026-12-29T00:00:00Z"))

            suspend fun summary(fields: FakeFieldRepository): HomeSummary =
                assertIs<LoadState.Content<HomeSummary>>(
                    HomeViewModel(fields).uiState.first { it is LoadState.Content },
                ).value
            assertTrue(summary(FakeFieldRepository(listOf(field))).containsUndelimitedFields)
            assertFalse(summary(FakeFieldRepository(listOf(delimited))).containsUndelimitedFields)
        }

    @Test
    @Suppress("LongMethod")
    fun sectorDiscoveryQualifiesForDelimitedFieldsWithoutSectors() =
        runTest(dispatcher) {
            val field = testField("field-1", "Lote Sur", "10.5", agriculture = true, livestock = false)
            val corners = listOf(GeoPoint(-35.0, -61.0), GeoPoint(-35.0, -60.99), GeoPoint(-34.99, -61.0))
            val boundary = requireNotNull(FieldBoundary.create(corners))
            val delimited = field.withBoundary(boundary, Instant.parse("2026-12-29T00:00:00Z"))

            suspend fun summary(sectors: FakeSectorRepository): HomeSummary =
                assertIs<LoadState.Content<HomeSummary>>(
                    HomeViewModel(FakeFieldRepository(listOf(delimited)), sectors)
                        .uiState
                        .first { it is LoadState.Content },
                ).value
            assertTrue(summary(FakeSectorRepository()).containsFieldsReadyForSectors)
            val sector =
                FieldSector(
                    id = requireNotNull(SectorId.parse("sector-1")),
                    fieldId = delimited.id,
                    classification = SectorClassification.AGRICULTURAL,
                    name = null,
                    geometry =
                        requireNotNull(
                            SectorGeometry.create(
                                listOf(
                                    SectorPolygon(
                                        listOf(
                                            GeoPoint(-35.0, -61.0),
                                            GeoPoint(-35.0, -60.995),
                                            GeoPoint(-34.995, -60.995),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    createdAt = Instant.parse("2026-12-29T00:00:00Z"),
                    modifiedAt = Instant.parse("2026-12-29T00:00:00Z"),
                )
            assertFalse(summary(FakeSectorRepository(listOf(sector))).containsFieldsReadyForSectors)
        }
}
