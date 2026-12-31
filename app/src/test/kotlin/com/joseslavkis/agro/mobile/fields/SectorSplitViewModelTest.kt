package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.SavedStateHandle
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.validateFieldSectors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SectorSplitViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val at = Instant.parse("2026-12-30T12:00:00Z")
    private val boundaryRing =
        listOf(
            GeoPoint(-37.82, -58.28),
            GeoPoint(-37.82, -58.27),
            GeoPoint(-37.81, -58.27),
            GeoPoint(-37.81, -58.28),
        )
    private val boundary = requireNotNull(FieldBoundary.create(boundaryRing))
    private val westRing =
        listOf(
            GeoPoint(-37.82, -58.28),
            GeoPoint(-37.82, -58.275),
            GeoPoint(-37.81, -58.275),
            GeoPoint(-37.81, -58.28),
        )

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun splitsSectorReplacingIdentityAndPersistsAtomically() =
        runTest(dispatcher) {
            val field = field()
            val existing = sector("existing", westRing, SectorClassification.AGRICULTURAL)
            val sectors = FakeSectorRepository(listOf(existing))
            val split =
                SectorSplitViewModel(
                    FakeFieldRepository(listOf(field)),
                    sectors,
                    field.id,
                    existing.id,
                    calculationDispatcher = dispatcher,
                )
            runCurrent()
            assertEquals(SectorSplitLoadStatus.READY, split.uiState.value.loadStatus)
            split.addVertex(GeoPoint(-37.82, -58.2775))
            split.addVertex(GeoPoint(-37.81, -58.2775))
            runCurrent()
            val validated = split.uiState.value
            assertNull(validated.problem)
            assertTrue(validated.startConnected)
            assertTrue(validated.endConnected)
            val preview = assertNotNull(validated.preview)
            assertEquals(2, preview.pieces.size)
            assertTrue(preview.pieces.all { it.area != null })
            assertEquals(
                listOf(SectorClassification.AGRICULTURAL, SectorClassification.AGRICULTURAL),
                validated.classifications,
            )
            assertTrue(validated.canConfirm)
            split.selectClassification(1, SectorClassification.NON_PRODUCTIVE)
            split.save()
            runCurrent()
            assertTrue(split.uiState.value.saved)
            val stored = sectors.sectors(field.id).first()
            assertEquals(2, stored.size)
            assertTrue(stored.none { it.id == existing.id })
            assertEquals(
                setOf(SectorClassification.AGRICULTURAL, SectorClassification.NON_PRODUCTIVE),
                stored.map { it.classification }.toSet(),
            )
            assertTrue(validateFieldSectors(field, stored).isEmpty())
        }

    @Test
    fun splitsUnclassifiedSurfaceWithExistingSectorUntouched() =
        runTest(dispatcher) {
            val field = field()
            val existing = sector("existing", westRing, SectorClassification.AGRICULTURAL)
            val sectors = FakeSectorRepository(listOf(existing))
            val split =
                SectorSplitViewModel(
                    FakeFieldRepository(listOf(field)),
                    sectors,
                    field.id,
                    calculationDispatcher = dispatcher,
                )
            runCurrent()
            split.addVertex(GeoPoint(-37.815, -58.275))
            split.addVertex(GeoPoint(-37.815, -58.27))
            runCurrent()
            val validated = split.uiState.value
            val preview = assertNotNull(validated.preview)
            assertEquals(2, preview.pieces.size)
            assertEquals(listOf(null, null), validated.classifications)
            assertFalse(validated.canConfirm)
            split.selectClassification(0, SectorClassification.AGRICULTURAL)
            split.selectClassification(1, SectorClassification.NON_PRODUCTIVE)
            assertTrue(split.uiState.value.canConfirm)
            split.save()
            runCurrent()
            assertTrue(split.uiState.value.saved)
            val stored = sectors.sectors(field.id).first()
            assertEquals(3, stored.size)
            val preserved = stored.single { it.id == existing.id }
            assertEquals(existing.geometry, preserved.geometry)
            assertEquals(existing.createdAt, preserved.createdAt)
            assertTrue(validateFieldSectors(field, stored).isEmpty())
            assertNotEquals(0, stored.count { it.id != existing.id })
        }

    @Test
    fun rejectsDisconnectedEndpointsAndIncompleteLines() =
        runTest(dispatcher) {
            val field = field()
            val split =
                SectorSplitViewModel(
                    FakeFieldRepository(listOf(field)),
                    FakeSectorRepository(),
                    field.id,
                    calculationDispatcher = dispatcher,
                )
            runCurrent()
            assertEquals(SectorSplitLoadStatus.READY, split.uiState.value.loadStatus)
            split.addVertex(GeoPoint(-37.82, -58.275))
            runCurrent()
            val single = split.uiState.value
            assertNull(single.preview)
            assertNull(single.problem)
            assertTrue(single.startConnected)
            assertTrue(single.canAddVertex)
            split.addVertex(GeoPoint(-37.815, -58.272))
            runCurrent()
            val open = split.uiState.value
            assertNull(open.preview)
            assertEquals(SectorSplitProblem.DISCONNECTED_ENDPOINTS, open.problem)
            assertFalse(open.canConfirm)
            split.addVertex(GeoPoint(-37.81, -58.27))
            runCurrent()
            val closed = split.uiState.value
            assertNull(closed.problem)
            assertNotNull(closed.preview)
        }

    @Test
    fun restoresLineDraftAndRevalidatesPreview() =
        runTest(dispatcher) {
            val saved = SavedStateHandle()
            saved["sectorSplit.line"] =
                encodePoints(listOf(GeoPoint(-37.82, -58.2775), GeoPoint(-37.81, -58.2775)))
            val existing = sector("existing", westRing, SectorClassification.AGRICULTURAL)
            val split =
                SectorSplitViewModel(
                    FakeFieldRepository(listOf(field())),
                    FakeSectorRepository(listOf(existing)),
                    fieldId(),
                    existing.id,
                    savedStateHandle = saved,
                    calculationDispatcher = dispatcher,
                )
            runCurrent()
            val state = split.uiState.value
            assertEquals(2, state.vertices.size)
            assertNotNull(state.preview)
            assertTrue(state.canConfirm)
        }

    @Test
    fun reportsMissingSectorOrSurfaceAsNoSource() =
        runTest(dispatcher) {
            val field = field()
            val missingSector =
                SectorSplitViewModel(
                    FakeFieldRepository(listOf(field)),
                    FakeSectorRepository(),
                    field.id,
                    requireNotNull(SectorId.parse("missing")),
                    calculationDispatcher = dispatcher,
                )
            runCurrent()
            assertEquals(SectorSplitLoadStatus.NO_SOURCE, missingSector.uiState.value.loadStatus)

            val fullBoundary =
                sector(
                    "all",
                    boundaryRing,
                    SectorClassification.AGRICULTURAL,
                )
            val noSurface =
                SectorSplitViewModel(
                    FakeFieldRepository(listOf(field)),
                    FakeSectorRepository(listOf(fullBoundary)),
                    field.id,
                    calculationDispatcher = dispatcher,
                )
            runCurrent()
            assertEquals(SectorSplitLoadStatus.NO_SOURCE, noSurface.uiState.value.loadStatus)
        }

    private fun fieldId(): FieldId = requireNotNull(FieldId.parse("field-1"))

    private fun field(): Field =
        Field.create(
            id = fieldId(),
            values =
                FieldValues(
                    name = requireNotNull(FieldName.parse("La Esperanza")),
                    area = requireNotNull(Hectares.parse("90")),
                    activities = requireNotNull(FieldActivities.of(true, false)),
                ),
            at = at,
            boundary = boundary,
        )

    private fun sector(
        id: String,
        ring: List<GeoPoint>,
        classification: SectorClassification,
    ): FieldSector =
        FieldSector(
            id = requireNotNull(SectorId.parse(id)),
            fieldId = fieldId(),
            classification = classification,
            name = null,
            geometry = requireNotNull(SectorGeometry.create(listOf(SectorPolygon(ring)))),
            createdAt = at,
            modifiedAt = at,
        )
}
