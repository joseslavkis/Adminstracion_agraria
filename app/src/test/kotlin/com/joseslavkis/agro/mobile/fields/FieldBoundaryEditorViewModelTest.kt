package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.SavedStateHandle
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FieldBoundaryEditorViewModelTest {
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
    fun newDraftStartsFromInitialBoundaryAndSupportsAddMoveDeleteUndo() {
        val initial = boundary(squarePoints)
        val viewModel =
            FieldBoundaryEditorViewModel(
                repository = FakeFieldRepository(),
                savedStateHandle = SavedStateHandle(),
                initialBoundary = initial,
            )
        var state = viewModel.uiState.value
        assertEquals(BoundaryEditorLoadStatus.READY, state.loadStatus)
        assertEquals(squarePoints, state.vertices)
        assertEquals(initial, state.boundary)
        assertFalse(state.isDirty)
        assertFalse(state.canUndo)
        assertTrue(state.canConfirm)

        val extra = GeoPoint(-37.805, -58.285)
        viewModel.addVertex(extra)
        state = viewModel.uiState.value
        assertEquals(5, state.vertices.size)
        assertEquals(extra, state.vertices.last())
        assertTrue(state.isDirty)
        assertTrue(state.canUndo)
        assertNotNull(state.boundary)

        viewModel.changeMode(BoundaryEditorMode.VERTEX)
        viewModel.selectVertex(1)
        assertEquals(1, viewModel.uiState.value.selectedVertex)
        viewModel.moveSelectedVertex(GeoPoint(-37.815, -58.27))
        assertEquals(GeoPoint(-37.815, -58.27), viewModel.uiState.value.vertices[1])
        viewModel.deleteSelectedVertex()
        state = viewModel.uiState.value
        assertEquals(4, state.vertices.size)
        assertNull(state.selectedVertex)
        viewModel.undo()
        assertEquals(5, viewModel.uiState.value.vertices.size)
        viewModel.undo()
        assertEquals(5, viewModel.uiState.value.vertices.size)
        viewModel.undo()
        state = viewModel.uiState.value
        assertEquals(squarePoints, state.vertices)
        assertEquals(initial, state.boundary)
        assertFalse(state.isDirty)
    }

    @Test
    fun invalidPolygonDisablesConfirmAndReportsInvalidShape() {
        val bowtie =
            listOf(
                GeoPoint(-37.82, -58.28),
                GeoPoint(-37.81, -58.27),
                GeoPoint(-37.82, -58.27),
                GeoPoint(-37.81, -58.28),
            )
        val viewModel = FieldBoundaryEditorViewModel(FakeFieldRepository(), SavedStateHandle())
        viewModel.addVertex(bowtie[0])
        viewModel.addVertex(bowtie[1])
        viewModel.addVertex(bowtie[2])
        assertFalse(viewModel.uiState.value.invalidShape)
        assertTrue(viewModel.uiState.value.canConfirm)
        viewModel.addVertex(bowtie[3])
        assertNull(viewModel.uiState.value.boundary)
        assertTrue(viewModel.uiState.value.invalidShape)
        assertFalse(viewModel.uiState.value.canConfirm)
        viewModel.undo()
        assertFalse(viewModel.uiState.value.invalidShape)
        assertEquals(3, viewModel.uiState.value.vertices.size)
    }

    @Test
    fun importPreviewRequiresConfirmationAndReplacesDraft() {
        val viewModel =
            FieldBoundaryEditorViewModel(
                FakeFieldRepository(),
                SavedStateHandle(),
                initialBoundary = boundary(convexPoints),
            )
        val imported =
            "{\"type\":\"Polygon\",\"coordinates\":[[[-58.28,-37.82],[-58.27,-37.82]," +
                "[-58.27,-37.81],[-58.28,-37.81],[-58.28,-37.82]]]}"
        viewModel.previewImport("campo.geojson", imported.toByteArray())
        assertEquals(
            "campo.geojson",
            viewModel.uiState.value.importPreview
                ?.fileName,
        )
        assertEquals(convexPoints, viewModel.uiState.value.vertices)
        val fitBefore = viewModel.uiState.value.fitRevision
        viewModel.confirmImport()
        val state = viewModel.uiState.value
        assertEquals(4, state.vertices.size)
        assertEquals(BoundaryEditorMode.VERTEX, state.mode)
        assertEquals(fitBefore + 1, state.fitRevision)
        assertNull(state.importPreview)
        assertTrue(state.canUndo)

        viewModel.previewImport("roto.geojson", "{".toByteArray())
        assertEquals(BoundaryImportProblem.INVALID_SYNTAX, viewModel.uiState.value.importError)
        viewModel.dismissImportError()
        assertNull(viewModel.uiState.value.importError)
        viewModel.reportImportProblem(BoundaryImportProblem.READ_FAILED)
        assertEquals(BoundaryImportProblem.READ_FAILED, viewModel.uiState.value.importError)
    }

    @Test
    fun draftModeCameraAndSelectionSurviveRecreation() {
        val saved = SavedStateHandle()
        val first = FieldBoundaryEditorViewModel(FakeFieldRepository(), saved)
        first.addVertex(GeoPoint(-37.82, -58.28))
        first.addVertex(GeoPoint(-37.82, -58.27))
        first.addVertex(GeoPoint(-37.81, -58.27))
        first.addVertex(GeoPoint(-37.81, -58.28))
        first.changeMode(BoundaryEditorMode.VERTEX)
        first.selectVertex(2)
        first.toggleBaseMap()
        first.onCameraIdle(BoundaryEditorCamera(-35.5, -61.25, 12.5))

        val restored = FieldBoundaryEditorViewModel(FakeFieldRepository(), saved.restoredCopy())
        val state = restored.uiState.value
        assertEquals(4, state.vertices.size)
        assertEquals(BoundaryEditorMode.VERTEX, state.mode)
        assertEquals(2, state.selectedVertex)
        assertFalse(state.showBaseMap)
        assertEquals(BoundaryEditorCamera(-35.5, -61.25, 12.5), state.camera)
        assertTrue(state.isDirty)
        assertNotNull(state.boundary)
    }

    @Test
    fun existingFieldLoadsBoundaryAndSaveAndClearPersistWithRepository() =
        runTest(dispatcher) {
            val stored = fieldWithBoundary(boundary(squarePoints))
            val repository = FakeFieldRepository(listOf(stored))
            val viewModel = FieldBoundaryEditorViewModel(repository, SavedStateHandle(), stored.id)
            assertTrue(viewModel.isExisting)
            assertEquals(BoundaryEditorLoadStatus.LOADING, viewModel.uiState.value.loadStatus)
            runCurrent()
            var state = viewModel.uiState.value
            assertEquals(BoundaryEditorLoadStatus.READY, state.loadStatus)
            assertEquals(squarePoints, state.vertices)
            assertTrue(state.hasStoredBoundary)
            assertFalse(state.isDirty)

            viewModel.addVertex(GeoPoint(-37.805, -58.285))
            state = viewModel.uiState.value
            assertTrue(state.isDirty)
            viewModel.saveExisting()
            assertTrue(viewModel.uiState.value.saving)
            runCurrent()
            state = viewModel.uiState.value
            assertTrue(state.saved)
            assertFalse(state.saving)
            assertFalse(state.saveFailed)
            val savedField = repository.field(stored.id).first()
            assertEquals(5, savedField?.boundary?.vertices?.size)
            assertEquals(stored.area, savedField?.area)
            viewModel.consumeSaved()
            assertFalse(viewModel.uiState.value.saved)

            viewModel.clearExisting()
            runCurrent()
            state = viewModel.uiState.value
            assertTrue(state.saved)
            assertFalse(state.hasStoredBoundary)
            assertTrue(state.vertices.isEmpty())
            assertNull(repository.field(stored.id).first()?.boundary)
            assertEquals(stored.area, repository.field(stored.id).first()?.area)
        }

    @Test
    fun existingSaveFailureKeepsDraftAndAllowsRetry() =
        runTest(dispatcher) {
            val stored = fieldWithBoundary(boundary(squarePoints))
            val repository = FakeFieldRepository(listOf(stored))
            val viewModel = FieldBoundaryEditorViewModel(repository, SavedStateHandle(), stored.id)
            runCurrent()
            viewModel.addVertex(GeoPoint(-37.805, -58.285))
            repository.boundaryFailure = IOException("disk full")
            viewModel.saveExisting()
            runCurrent()
            var state = viewModel.uiState.value
            assertTrue(state.saveFailed)
            assertFalse(state.saved)
            assertEquals(5, state.vertices.size)
            repository.boundaryFailure = null
            viewModel.saveExisting()
            runCurrent()
            state = viewModel.uiState.value
            assertTrue(state.saved)
            assertFalse(state.saveFailed)
            assertEquals(
                5,
                repository
                    .field(stored.id)
                    .first()
                    ?.boundary
                    ?.vertices
                    ?.size,
            )
        }

    @Test
    fun existingFieldRestoresUnsavedDraftAndHandlesMissingOrError() =
        runTest(dispatcher) {
            val stored = fieldWithBoundary(boundary(squarePoints))
            val repository = FakeFieldRepository(listOf(stored))
            val saved = SavedStateHandle()
            val first = FieldBoundaryEditorViewModel(repository, saved, stored.id)
            runCurrent()
            first.moveVertex(0, GeoPoint(-37.825, -58.285))
            val draft = first.uiState.value.vertices

            val restored = FieldBoundaryEditorViewModel(repository, saved.restoredCopy(), stored.id)
            runCurrent()
            val state = restored.uiState.value
            assertEquals(BoundaryEditorLoadStatus.READY, state.loadStatus)
            assertEquals(draft, state.vertices)
            assertTrue(state.isDirty)
            assertTrue(state.hasStoredBoundary)

            val missing =
                FieldBoundaryEditorViewModel(
                    FakeFieldRepository(),
                    SavedStateHandle(),
                    stored.id,
                )
            runCurrent()
            assertEquals(BoundaryEditorLoadStatus.NOT_FOUND, missing.uiState.value.loadStatus)

            val failingRepository = FakeFieldRepository().apply { fieldsFailure = IOException("unreadable") }
            val failing = FieldBoundaryEditorViewModel(failingRepository, SavedStateHandle(), stored.id)
            runCurrent()
            assertEquals(BoundaryEditorLoadStatus.ERROR, failing.uiState.value.loadStatus)
        }

    @Test
    fun existingFieldWithoutBoundaryCanSaveFirstBoundary() =
        runTest(dispatcher) {
            val stored = fieldWithBoundary(null)
            val repository = FakeFieldRepository(listOf(stored))
            val viewModel = FieldBoundaryEditorViewModel(repository, SavedStateHandle(), stored.id)
            runCurrent()
            squarePoints.forEach(viewModel::addVertex)
            assertTrue(viewModel.uiState.value.canConfirm)
            viewModel.saveExisting()
            runCurrent()
            val state = viewModel.uiState.value
            assertTrue(state.saved)
            assertTrue(state.hasStoredBoundary)
            assertEquals(boundary(squarePoints), repository.field(stored.id).first()?.boundary)
        }

    @Test
    fun existingFieldWithoutBoundaryStartsEmpty() =
        runTest(dispatcher) {
            val stored = fieldWithBoundary(null)
            val viewModel =
                FieldBoundaryEditorViewModel(FakeFieldRepository(listOf(stored)), SavedStateHandle(), stored.id)
            runCurrent()
            val state = viewModel.uiState.value
            assertEquals(BoundaryEditorLoadStatus.READY, state.loadStatus)
            assertTrue(state.vertices.isEmpty())
            assertFalse(state.hasStoredBoundary)
            assertFalse(state.canConfirm)
        }

    private fun SavedStateHandle.restoredCopy(): SavedStateHandle {
        val entries = keys().associateWith { key -> get<Any>(key) }
        return SavedStateHandle(entries)
    }

    private fun boundary(points: List<GeoPoint>): FieldBoundary =
        requireNotNull(FieldBoundary.create(points)) { "test fixture must be valid" }

    private fun fieldWithBoundary(boundary: FieldBoundary?): Field =
        Field.create(
            id = requireNotNull(FieldId.parse("field-1")),
            values =
                FieldValues(
                    name = requireNotNull(FieldName.parse("Lote Norte")),
                    area = requireNotNull(Hectares.parse("12,5")),
                    activities = requireNotNull(FieldActivities.of(agriculture = true, livestock = false)),
                ),
            at = Instant.parse("2026-12-26T12:00:00Z"),
            boundary = boundary,
        )

    private companion object {
        val squarePoints =
            listOf(
                GeoPoint(-37.82, -58.28),
                GeoPoint(-37.82, -58.27),
                GeoPoint(-37.81, -58.27),
                GeoPoint(-37.81, -58.28),
            )
        val convexPoints =
            listOf(
                GeoPoint(-37.83, -58.29),
                GeoPoint(-37.83, -58.28),
                GeoPoint(-37.82, -58.28),
                GeoPoint(-37.82, -58.29),
            )
    }
}
