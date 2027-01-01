package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.SavedStateHandle
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.time.Instant
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SectorAutomaticDraftTest {
    private val dispatcher = StandardTestDispatcher()
    private val boundary = requireNotNull(FieldBoundary.create(rectangle(-37.82, -58.28, -37.81, -58.27)))
    private val field =
        Field.create(
            id = requireNotNull(FieldId.parse("field-1")),
            values =
                FieldValues(
                    name = requireNotNull(FieldName.parse("La Esperanza")),
                    area = requireNotNull(Hectares.parse("90")),
                    activities = requireNotNull(FieldActivities.of(agriculture = true, livestock = true)),
                ),
            at = Instant.EPOCH,
            boundary = boundary,
        )

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun wholeFieldStartsAnEditableDraftWithoutCreatingASector() =
        runTest(dispatcher) {
            val sectors = FakeSectorRepository()
            val saved = SavedStateHandle()
            val editor = editor(sectors, saved)
            runCurrent()

            assertModes(editor, SectorCreationMode.WHOLE_FIELD, SectorCreationMode.DRAW)
            editor.chooseCreationMode(SectorCreationMode.WHOLE_FIELD)
            runCurrent()
            assertEquals(boundary.vertices, editor.uiState.value.vertices)
            assertFalse(editor.uiState.value.drawing)
            assertFalse(editor.uiState.value.editing)
            assertTrue(editor.uiState.value.closedValid)
            assertTrue(sectors.sectors(field.id).first().isEmpty())
            editor.selectVertex(0)
            editor.deleteSelectedVertex()
            runCurrent()
            assertEquals(boundary.vertices.drop(1), editor.uiState.value.vertices)
            editor.undo()
            runCurrent()
            assertEquals(boundary.vertices, editor.uiState.value.vertices)

            val restored = editor(sectors, saved)
            runCurrent()
            assertEquals(boundary.vertices, restored.uiState.value.vertices)
            assertModes(restored)
            restored.selectClassification(SectorClassification.LIVESTOCK)
            restored.save()
            runCurrent()
            val stored = sectors.sectors(field.id).first().single()
            val polygon = stored.geometry.polygons.single()
            assertEquals(boundary.vertices, polygon.shell)
        }

    @Test
    fun remainingDraftPreservesHolesAndComponentsAcrossRestorationAndSave() =
        runTest(dispatcher) {
            val divider = sector("divider", rectangle(-37.82, -58.276, -37.81, -58.274))
            val island = sector("island", rectangle(-37.818, -58.279, -37.816, -58.278))
            val sectors = FakeSectorRepository(listOf(divider, island))
            val saved = SavedStateHandle()
            val editor = editor(sectors, saved)
            runCurrent()

            assertModes(editor, SectorCreationMode.REMAINING, SectorCreationMode.DRAW)
            editor.chooseCreationMode(SectorCreationMode.REMAINING)
            runCurrent()
            assertEquals(3, editor.uiState.value.editRingCount)
            assertTrue(editor.uiState.value.closedValid)
            assertEquals(listOf(divider, island), sectors.sectors(field.id).first())

            editor.selectRing(1)
            val restored = editor(sectors, saved)
            runCurrent()
            assertEquals(1, restored.uiState.value.editRingIndex)
            assertEquals(3, restored.uiState.value.editRingCount)
            restored.selectClassification(SectorClassification.AGRICULTURAL)
            restored.save()
            runCurrent()
            val stored = sectors.sectors(field.id).first()
            val created = stored.single { it.id == restored.uiState.value.savedSectorId }
            assertEquals(2, created.geometry.polygons.size)
            assertEquals(1, created.geometry.polygons.sumOf { it.holes.size })
            assertEquals(listOf(divider, island), stored.filterNot { it.id == created.id })
        }

    @Test
    fun newlyOccupiedSurfaceInvalidatesTheDraftAndFullCoverageOffersOnlyDrawing() =
        runTest(dispatcher) {
            val sectors = FakeSectorRepository()
            val editor = editor(sectors, SavedStateHandle())
            runCurrent()
            editor.chooseCreationMode(SectorCreationMode.WHOLE_FIELD)
            editor.selectClassification(SectorClassification.LIVESTOCK)
            runCurrent()
            assertTrue(editor.uiState.value.canConfirm)

            val neighbor = sector("neighbor", boundary.vertices)
            sectors.replaceStored(listOf(neighbor))
            runCurrent()
            assertEquals(SectorDraftProblem.OVERLAP, editor.uiState.value.problem)
            assertFalse(editor.uiState.value.canConfirm)
            editor.save()
            runCurrent()
            assertEquals(listOf(neighbor), sectors.sectors(field.id).first())

            val fresh = editor(sectors, SavedStateHandle())
            runCurrent()
            assertModes(fresh, SectorCreationMode.DRAW)
        }

    private fun editor(
        sectors: FakeSectorRepository,
        saved: SavedStateHandle,
    ) = SectorEditorViewModel(
        FakeFieldRepository(listOf(field)),
        sectors,
        field.id,
        savedStateHandle = saved,
        calculationDispatcher = dispatcher,
    )

    @Test
    fun restoresAnOpenHoleAndPersistsItsExactGeometryAfterClosing() =
        runTest(dispatcher) {
            val island = sector("island", rectangle(-37.818, -58.279, -37.816, -58.278))
            val sectors = FakeSectorRepository(listOf(island))
            val handle = SavedStateHandle()
            val original = editor(sectors, handle)
            runCurrent()
            original.chooseCreationMode(SectorCreationMode.REMAINING)
            runCurrent()
            original.selectRing(1)
            val hole = original.uiState.value.vertices
            repeat(2) {
                original.selectVertex(original.uiState.value.vertices.lastIndex)
                original.deleteSelectedVertex()
            }
            runCurrent()

            val restored = editor(sectors, handle)
            runCurrent()
            assertEquals(1, restored.uiState.value.editRingIndex)
            assertEquals(hole.take(2), restored.uiState.value.vertices)
            assertTrue(restored.uiState.value.drawing)
            assertTrue(restored.uiState.value.canAddVertex)
            assertEquals(listOf(island), sectors.sectors(field.id).first())

            hole.drop(2).forEach(restored::addVertex)
            runCurrent()
            restored.closeShape()
            runCurrent()
            restored.selectClassification(SectorClassification.LIVESTOCK)
            val expected = restored.displayPolygons(restored.uiState.value)
            restored.save()
            runCurrent()
            val stored = sectors.sectors(field.id).first()
            assertEquals(expected, stored.single { it.id != island.id }.geometry.polygons)
            assertEquals(island, stored.single { it.id == island.id })
        }

    @Test
    fun doesNotAcceptAnObsoleteWholeFieldChoiceWhileRefreshing() =
        runTest(dispatcher) {
            var hold = false
            val waiting = mutableListOf<Pair<CoroutineContext, Runnable>>()
            val calculations =
                object : CoroutineDispatcher() {
                    override fun dispatch(
                        context: CoroutineContext,
                        block: Runnable,
                    ) {
                        if (hold) waiting += context to block else dispatcher.dispatch(context, block)
                    }
                }
            val fields = FakeFieldRepository(listOf(field))
            val sectors = FakeSectorRepository()
            val editor = SectorEditorViewModel(fields, sectors, field.id, calculationDispatcher = calculations)
            runCurrent()
            assertModes(editor, SectorCreationMode.WHOLE_FIELD, SectorCreationMode.DRAW)

            val expanded = requireNotNull(FieldBoundary.create(rectangle(-37.821, -58.281, -37.809, -58.269)))
            hold = true
            fields.setBoundary(field.id, expanded)
            runCurrent()
            editor.chooseCreationMode(SectorCreationMode.WHOLE_FIELD)
            val selectedObsoleteDraft = editor.uiState.value.automaticDraft
            hold = false
            waiting.forEach { (context, block) -> dispatcher.dispatch(context, block) }
            runCurrent()

            assertFalse(selectedObsoleteDraft)
            assertTrue(sectors.sectors(field.id).first().isEmpty())
            editor.chooseCreationMode(SectorCreationMode.WHOLE_FIELD)
            runCurrent()
            assertEquals(expanded.vertices, editor.uiState.value.vertices)
        }

    @Test
    fun repositoryFailureCannotBeOverwrittenByPendingCreationChoices() =
        runTest(dispatcher) {
            val fail = CompletableDeferred<Unit>()
            val fields =
                object : FieldRepository by FakeFieldRepository(listOf(field)) {
                    override fun field(id: FieldId) =
                        flow<Field?> {
                            emit(this@SectorAutomaticDraftTest.field)
                            fail.await()
                            error("Field observation failed")
                        }
                }
            val waiting = mutableListOf<Pair<CoroutineContext, Runnable>>()
            val calculations =
                object : CoroutineDispatcher() {
                    override fun dispatch(
                        context: CoroutineContext,
                        block: Runnable,
                    ) {
                        waiting += context to block
                    }
                }
            val sectors = FakeSectorRepository()
            val editor = SectorEditorViewModel(fields, sectors, field.id, calculationDispatcher = calculations)
            runCurrent()
            assertTrue(editor.uiState.value.creationModesPending)

            fail.complete(Unit)
            runCurrent()
            waiting.forEach { (context, block) -> dispatcher.dispatch(context, block) }
            runCurrent()

            assertEquals(SectorEditorLoadStatus.ERROR, editor.uiState.value.loadStatus)
            editor.chooseCreationMode(SectorCreationMode.WHOLE_FIELD)
            assertFalse(editor.uiState.value.automaticDraft)
            assertTrue(sectors.sectors(field.id).first().isEmpty())
        }

    @Test
    fun discardingAndReopeningIgnoresArchivedCoverageWithoutWriting() =
        runTest(dispatcher) {
            val archived = sector("archived", boundary.vertices).copy(archived = true)
            val sectors = FakeSectorRepository(listOf(archived))
            val discarded = editor(sectors, SavedStateHandle())
            runCurrent()
            discarded.chooseCreationMode(SectorCreationMode.WHOLE_FIELD)
            runCurrent()
            assertTrue(discarded.uiState.value.isDirty)
            assertTrue(sectors.sectors(field.id).first().isEmpty())

            val reopened = editor(sectors, SavedStateHandle())
            runCurrent()
            assertModes(reopened, SectorCreationMode.WHOLE_FIELD, SectorCreationMode.DRAW)
            assertEquals(emptyList(), reopened.uiState.value.vertices)
            assertEquals(listOf(archived), sectors.archivedSectors(field.id).first())
        }

    private fun sector(
        id: String,
        vertices: List<GeoPoint>,
    ) = FieldSector(
        id = requireNotNull(SectorId.parse(id)),
        fieldId = field.id,
        classification = SectorClassification.AGRICULTURAL,
        name = null,
        geometry = requireNotNull(SectorGeometry.create(listOf(SectorPolygon(vertices)))),
        createdAt = Instant.EPOCH,
        modifiedAt = Instant.EPOCH,
    )

    private fun assertModes(
        editor: SectorEditorViewModel,
        vararg modes: SectorCreationMode,
    ) = assertEquals(modes.toList(), editor.uiState.value.creationModes)

    private fun rectangle(
        south: Double,
        west: Double,
        north: Double,
        east: Double,
    ) = listOf(GeoPoint(south, west), GeoPoint(south, east), GeoPoint(north, east), GeoPoint(north, west))
}
