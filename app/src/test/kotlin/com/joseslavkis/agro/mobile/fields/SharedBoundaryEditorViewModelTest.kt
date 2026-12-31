package com.joseslavkis.agro.mobile.fields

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
import com.joseslavkis.agro.mobile.core.domain.fields.SectorName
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
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SharedBoundaryEditorViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val at = Instant.parse("2026-12-30T12:00:00Z")
    private val clock = Clock.fixed(at, ZoneOffset.UTC)
    private val boundary =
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
    private val westRing =
        listOf(
            GeoPoint(-37.82, -58.28),
            GeoPoint(-37.82, -58.275),
            GeoPoint(-37.81, -58.275),
            GeoPoint(-37.81, -58.28),
        )
    private val eastRing =
        listOf(
            GeoPoint(-37.82, -58.275),
            GeoPoint(-37.82, -58.27),
            GeoPoint(-37.81, -58.27),
            GeoPoint(-37.81, -58.275),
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
    fun editsSharedBoundaryCoordinatedAndPersistsAtomically() =
        runTest(dispatcher) {
            val field = field()
            val first = sector("first", westRing, SectorClassification.AGRICULTURAL, "Lote Oeste")
            val second = sector("second", eastRing, SectorClassification.LIVESTOCK, null)
            val sectors = FakeSectorRepository(listOf(first, second))
            val editor =
                SharedBoundaryEditorViewModel(
                    FakeFieldRepository(listOf(field)),
                    sectors,
                    field.id,
                    first.id,
                    dispatcher,
                    clock,
                )
            runCurrent()
            val ready = editor.uiState.value
            assertEquals(SharedBoundaryLoadStatus.READY, ready.loadStatus)
            assertEquals(second.id, ready.secondSector?.id)
            assertEquals(
                setOf(GeoPoint(-37.82, -58.275), GeoPoint(-37.81, -58.275)),
                ready.selectedBoundary.toSet(),
            )
            assertNotNull(ready.preview)
            assertFalse(ready.canConfirm)
            editor.selectEdges(listOf(0))
            editor.startDrag(BoundaryHit.Midpoint(0))
            editor.updateDrag(GeoPoint(-37.815, -58.273))
            runCurrent()
            assertTrue(
                editor.uiState.value.drag
                    ?.valid == true,
            )
            editor.finishDrag(GeoPoint(-37.815, -58.273))
            runCurrent()
            val edited = editor.uiState.value
            assertEquals(3, edited.vertices.size)
            assertTrue(edited.canConfirm)
            val preview = assertNotNull(edited.preview)
            assertEquals(first.id, preview.first.id)
            assertEquals(second.id, preview.second.id)
            assertTrue(preview.first.areaSquareMeters > first.areaSquareMeters)
            assertTrue(preview.second.areaSquareMeters < second.areaSquareMeters)
            editor.save()
            runCurrent()
            assertTrue(editor.uiState.value.saved)
            val stored = sectors.sectors(field.id).first()
            val updatedFirst = stored.single { it.id == first.id }
            val updatedSecond = stored.single { it.id == second.id }
            assertEquals(preview.first.geometry, updatedFirst.geometry)
            assertEquals(preview.second.geometry, updatedSecond.geometry)
            assertEquals(first.createdAt, updatedFirst.createdAt)
            assertEquals(first.name, updatedFirst.name)
            assertEquals(first.classification, updatedFirst.classification)
            assertEquals(second.classification, updatedSecond.classification)
            assertTrue(validateFieldSectors(field, stored).isEmpty())
        }

    @Test
    fun locksEndpointsAndRejectsInvalidBoundaryThenRecovers() =
        runTest(dispatcher) {
            val field = field()
            val first = sector("first", westRing, SectorClassification.AGRICULTURAL, null)
            val second = sector("second", eastRing, SectorClassification.LIVESTOCK, null)
            val editor =
                SharedBoundaryEditorViewModel(
                    FakeFieldRepository(listOf(field)),
                    FakeSectorRepository(listOf(first, second)),
                    field.id,
                    first.id,
                    dispatcher,
                    clock,
                )
            runCurrent()
            editor.startDrag(BoundaryHit.Vertex(0))
            editor.updateDrag(GeoPoint(-37.815, -58.279))
            assertNull(editor.uiState.value.drag)
            editor.startDrag(BoundaryHit.Vertex(1))
            editor.updateDrag(GeoPoint(-37.815, -58.271))
            assertNull(editor.uiState.value.drag)
            editor.selectEdges(listOf(0))
            editor.startDrag(BoundaryHit.Midpoint(0))
            editor.updateDrag(GeoPoint(-37.805, -58.273))
            runCurrent()
            assertFalse(
                editor.uiState.value.drag
                    ?.valid == true,
            )
            assertEquals(SharedBoundaryProblem.INVALID_EDIT, editor.uiState.value.dragProblem)
            editor.finishDrag(GeoPoint(-37.805, -58.273))
            runCurrent()
            assertNull(editor.uiState.value.preview)
            assertEquals(SharedBoundaryProblem.INVALID_EDIT, editor.uiState.value.problem)
            assertFalse(editor.uiState.value.canConfirm)
            editor.startDrag(BoundaryHit.Vertex(1))
            editor.updateDrag(GeoPoint(-37.815, -58.273))
            runCurrent()
            assertTrue(
                editor.uiState.value.drag
                    ?.valid == true,
            )
            editor.finishDrag(GeoPoint(-37.815, -58.273))
            runCurrent()
            assertNotNull(editor.uiState.value.preview)
            assertNull(editor.uiState.value.problem)
        }

    @Test
    fun insertsVertexOnSelectedEdgeForShortBoundaries() =
        runTest(dispatcher) {
            val field = field()
            val first = sector("first", westRing, SectorClassification.AGRICULTURAL, null)
            val second = sector("second", eastRing, SectorClassification.LIVESTOCK, null)
            val editor =
                SharedBoundaryEditorViewModel(
                    FakeFieldRepository(listOf(field)),
                    FakeSectorRepository(listOf(first, second)),
                    field.id,
                    first.id,
                    dispatcher,
                    clock,
                )
            runCurrent()
            editor.selectEdges(listOf(0))
            editor.insertMidpointOnSelectedEdge()
            runCurrent()
            val inserted = editor.uiState.value
            assertEquals(3, inserted.vertices.size)
            assertEquals(1, inserted.selectedVertex)
            assertEquals(GeoPoint(-37.815, -58.275), inserted.vertices[1])
            assertTrue(inserted.changed)
            assertNotNull(inserted.preview)
            assertTrue(inserted.canConfirm)
        }

    @Test
    @Suppress("LongMethod")
    fun asksNeighborWhenMultipleContiguousSectorsExist() =
        runTest(dispatcher) {
            val field = field()
            val west =
                sector(
                    "west",
                    listOf(
                        GeoPoint(-37.82, -58.28),
                        GeoPoint(-37.82, -58.277),
                        GeoPoint(-37.81, -58.277),
                        GeoPoint(-37.81, -58.28),
                    ),
                    SectorClassification.AGRICULTURAL,
                    null,
                )
            val middle =
                sector(
                    "middle",
                    listOf(
                        GeoPoint(-37.82, -58.277),
                        GeoPoint(-37.82, -58.273),
                        GeoPoint(-37.81, -58.273),
                        GeoPoint(-37.81, -58.277),
                    ),
                    SectorClassification.LIVESTOCK,
                    null,
                )
            val east =
                sector(
                    "east",
                    listOf(
                        GeoPoint(-37.82, -58.273),
                        GeoPoint(-37.82, -58.27),
                        GeoPoint(-37.81, -58.27),
                        GeoPoint(-37.81, -58.273),
                    ),
                    SectorClassification.AGRICULTURAL,
                    null,
                )
            val editor =
                SharedBoundaryEditorViewModel(
                    FakeFieldRepository(listOf(field)),
                    FakeSectorRepository(listOf(west, middle, east)),
                    field.id,
                    middle.id,
                    dispatcher,
                    clock,
                )
            runCurrent()
            val pick = editor.uiState.value
            assertEquals(SharedBoundaryLoadStatus.PICK_NEIGHBOR, pick.loadStatus)
            assertEquals(setOf(west.id, east.id), pick.neighbors.map { it.sector.id }.toSet())
            editor.selectNeighbor(west.id)
            runCurrent()
            val editing = editor.uiState.value
            assertEquals(SharedBoundaryLoadStatus.READY, editing.loadStatus)
            assertEquals(west.id, editing.secondSector?.id)
            assertEquals(
                setOf(GeoPoint(-37.82, -58.277), GeoPoint(-37.81, -58.277)),
                editing.selectedBoundary.toSet(),
            )
        }

    @Test
    fun reportsMissingFieldPerimeterNeighborOrMatchingOrigin() =
        runTest(dispatcher) {
            val field = field()
            val single = sector("all", boundaryRingOf(field) ?: emptyList(), SectorClassification.AGRICULTURAL, null)
            val noNeighbor =
                SharedBoundaryEditorViewModel(
                    FakeFieldRepository(listOf(field)),
                    FakeSectorRepository(listOf(single)),
                    field.id,
                    single.id,
                    dispatcher,
                    clock,
                )
            runCurrent()
            assertEquals(SharedBoundaryLoadStatus.NO_NEIGHBOR, noNeighbor.uiState.value.loadStatus)

            val noPerimeterField = field(boundaryValue = null)
            val noPerimeter =
                SharedBoundaryEditorViewModel(
                    FakeFieldRepository(listOf(noPerimeterField)),
                    FakeSectorRepository(),
                    field.id,
                    single.id,
                    dispatcher,
                    clock,
                )
            runCurrent()
            assertEquals(SharedBoundaryLoadStatus.NO_PERIMETER, noPerimeter.uiState.value.loadStatus)

            val missingField =
                SharedBoundaryEditorViewModel(
                    FakeFieldRepository(emptyList()),
                    FakeSectorRepository(),
                    field.id,
                    single.id,
                    dispatcher,
                    clock,
                )
            runCurrent()
            assertEquals(SharedBoundaryLoadStatus.NOT_FOUND, missingField.uiState.value.loadStatus)
        }

    private fun boundaryRingOf(field: Field): List<GeoPoint>? = field.boundary?.vertices

    private fun fieldId(): FieldId = requireNotNull(FieldId.parse("field-1"))

    private fun field(boundaryValue: FieldBoundary? = boundary): Field =
        Field.create(
            id = fieldId(),
            values =
                FieldValues(
                    name = requireNotNull(FieldName.parse("La Esperanza")),
                    area = requireNotNull(Hectares.parse("90")),
                    activities = requireNotNull(FieldActivities.of(true, true)),
                ),
            at = at,
            boundary = boundaryValue,
        )

    private fun sector(
        id: String,
        ring: List<GeoPoint>,
        classification: SectorClassification,
        name: String?,
    ): FieldSector =
        FieldSector(
            id = requireNotNull(SectorId.parse(id)),
            fieldId = fieldId(),
            classification = classification,
            name = name?.let { SectorName.parse(it) },
            geometry = requireNotNull(SectorGeometry.create(listOf(SectorPolygon(ring)))),
            createdAt = at,
            modifiedAt = at,
        )
}
