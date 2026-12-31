package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.SavedStateHandle
import com.joseslavkis.agro.mobile.core.domain.fields.Field
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveRejection
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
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
@Suppress("LargeClass")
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
    fun newDraftStartsFromInitialBoundaryAndSupportsAddMoveDeleteUndo() =
        runTest(dispatcher) {
            val initial = boundary(squarePoints)
            val viewModel = editor(initialBoundary = initial)
            var state = viewModel.uiState.value
            assertEquals(BoundaryEditorLoadStatus.READY, state.loadStatus)
            assertEquals(squarePoints, state.vertices)
            assertEquals(initial, state.boundary)
            assertFalse(state.drawing)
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
            assertFalse(state.canConfirm)
            runCurrent()
            assertNotNull(viewModel.uiState.value.boundary)

            viewModel.selectVertex(1)
            assertEquals(1, viewModel.uiState.value.selectedVertex)
            viewModel.moveSelectedVertex(GeoPoint(-37.815, -58.27))
            assertEquals(GeoPoint(-37.815, -58.27), viewModel.uiState.value.vertices[1])
            viewModel.deleteSelectedVertex()
            state = viewModel.uiState.value
            assertEquals(4, state.vertices.size)
            assertNull(state.selectedVertex)
            viewModel.undo()
            runCurrent()
            assertEquals(5, viewModel.uiState.value.vertices.size)
            viewModel.undo()
            runCurrent()
            assertEquals(5, viewModel.uiState.value.vertices.size)
            viewModel.undo()
            runCurrent()
            state = viewModel.uiState.value
            assertEquals(squarePoints, state.vertices)
            assertEquals(initial, state.boundary)
            assertFalse(state.isDirty)
            assertTrue(state.canConfirm)
        }

    @Test
    fun cameraChangeKeepsGeometrySelectionHistoryAndAreaIntact() =
        runTest(dispatcher) {
            val initial = boundary(squarePoints)
            val viewModel = editor(initialBoundary = initial)
            viewModel.selectEdges(listOf(1))
            val camera = BoundaryEditorCamera(-35.5, -61.25, 12.5)
            viewModel.onCameraIdle(camera)
            runCurrent()
            val state = viewModel.uiState.value
            assertEquals(camera, state.camera)
            assertEquals(squarePoints, state.vertices)
            assertEquals(initial, state.boundary)
            assertEquals(listOf(1), state.selectedEdges)
            assertFalse(state.isDirty)
            assertFalse(state.canUndo)
            assertTrue(state.canConfirm)
        }

    @Test
    fun invalidPolygonDisablesConfirmAndReportsInvalidShape() =
        runTest(dispatcher) {
            val bowtie =
                listOf(
                    GeoPoint(-37.82, -58.28),
                    GeoPoint(-37.81, -58.27),
                    GeoPoint(-37.82, -58.27),
                    GeoPoint(-37.81, -58.28),
                )
            val viewModel = editor()
            viewModel.addVertex(bowtie[0])
            viewModel.addVertex(bowtie[1])
            viewModel.addVertex(bowtie[2])
            runCurrent()
            assertFalse(viewModel.uiState.value.invalidShape)
            assertTrue(viewModel.uiState.value.canClose)
            viewModel.addVertex(bowtie[3])
            runCurrent()
            assertNull(viewModel.uiState.value.boundary)
            assertTrue(viewModel.uiState.value.invalidShape)
            assertFalse(viewModel.uiState.value.canConfirm)
            assertFalse(viewModel.uiState.value.canClose)
            viewModel.undo()
            runCurrent()
            assertFalse(viewModel.uiState.value.invalidShape)
            assertEquals(3, viewModel.uiState.value.vertices.size)
            assertTrue(viewModel.uiState.value.canClose)
        }

    @Test
    fun closeShapeAllowsConfirmingOnlyAfterValidationAndUndoReopensTheDraft() =
        runTest(dispatcher) {
            val viewModel = editor()
            squarePoints.forEach(viewModel::addVertex)
            runCurrent()
            assertTrue(viewModel.uiState.value.canClose)
            assertFalse(viewModel.uiState.value.canConfirm)
            viewModel.closeShape()
            val closed = viewModel.uiState.value
            assertFalse(closed.drawing)
            assertTrue(closed.canConfirm)
            assertEquals(boundary(squarePoints), closed.boundary)
            viewModel.undo()
            runCurrent()
            assertTrue(viewModel.uiState.value.drawing)
            assertTrue(viewModel.uiState.value.canClose)
        }

    @Test
    fun importPreviewRequiresConfirmationAndReplacesDraft() {
        val viewModel = editor(initialBoundary = boundary(convexPoints))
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
        assertFalse(state.drawing)
        assertEquals(fitBefore + 1, state.fitRevision)
        assertNull(state.importPreview)
        assertTrue(state.canUndo)
        assertTrue(state.canConfirm)

        viewModel.previewImport("roto.geojson", "{".toByteArray())
        assertEquals(BoundaryImportProblem.INVALID_SYNTAX, viewModel.uiState.value.importError)
        viewModel.dismissImportError()
        assertNull(viewModel.uiState.value.importError)
        viewModel.reportImportProblem(BoundaryImportProblem.READ_FAILED)
        assertEquals(BoundaryImportProblem.READ_FAILED, viewModel.uiState.value.importError)
    }

    @Test
    fun draftModeCameraSelectionAndHistorySurviveRecreation() =
        runTest(dispatcher) {
            val saved = SavedStateHandle()
            val first = editor(savedState = saved)
            squarePoints.forEach(first::addVertex)
            runCurrent()
            first.closeShape()
            first.selectVertex(2)
            first.setCrosshair(true)
            first.onCameraIdle(BoundaryEditorCamera(-35.5, -61.25, 12.5))

            val restored = editor(savedState = saved.restoredCopy())
            runCurrent()
            val state = restored.uiState.value
            assertEquals(4, state.vertices.size)
            assertFalse(state.drawing)
            assertEquals(2, state.selectedVertex)
            assertTrue(state.crosshair)
            assertEquals(BoundaryEditorCamera(-35.5, -61.25, 12.5), state.camera)
            assertTrue(state.isDirty)
            assertNotNull(state.boundary)
            assertTrue(state.canUndo)
            restored.undo()
            runCurrent()
            assertEquals(4, restored.uiState.value.vertices.size)
            assertTrue(restored.uiState.value.drawing)
            restored.undo()
            runCurrent()
            assertEquals(3, restored.uiState.value.vertices.size)
        }

    @Test
    fun draggingVertexShowsProvisionalAreaAndCommitsOneUndoableChange() =
        runTest(dispatcher) {
            val initial = boundary(squarePoints)
            val viewModel = editor(initialBoundary = initial)
            val movedPoint = GeoPoint(-37.82, -58.265)
            val expectedPreview =
                moveBoundaryPoint(squarePoints, BoundaryHit.Vertex(1), movedPoint, BoundaryTopology.CLOSED)
            assertNotNull(expectedPreview)

            viewModel.startDrag(BoundaryHit.Vertex(1))
            viewModel.updateDrag(movedPoint)
            var state = viewModel.uiState.value
            assertEquals(squarePoints, state.vertices)
            assertEquals(expectedPreview, state.drag?.vertices)
            assertFalse(state.canConfirm)
            assertFalse(state.isDirty)
            runCurrent()
            assertEquals(
                FieldBoundary.estimateArea(expectedPreview),
                viewModel.uiState.value.drag
                    ?.area,
            )

            viewModel.finishDrag(movedPoint)
            state = viewModel.uiState.value
            assertNull(state.drag)
            assertEquals(expectedPreview, state.vertices)
            assertEquals(1, state.selectedVertex)
            assertNull(state.boundary)
            assertTrue(state.validating)
            assertFalse(state.canConfirm)
            assertTrue(state.isDirty)
            runCurrent()
            state = viewModel.uiState.value
            assertEquals(boundary(expectedPreview), state.boundary)
            assertTrue(state.canConfirm)

            viewModel.undo()
            runCurrent()
            state = viewModel.uiState.value
            assertEquals(squarePoints, state.vertices)
            assertEquals(initial, state.boundary)
            assertFalse(state.canUndo)
            assertFalse(state.isDirty)
        }

    @Test
    fun draggingMidpointOnClosingEdgeInsertsOneRealVertexAndUnlocksTwoEdges() =
        runTest(dispatcher) {
            val viewModel = editor(initialBoundary = boundary(squarePoints))
            val inserted = GeoPoint(-37.815, -58.285)
            val expected = squarePoints + inserted
            viewModel.startDrag(BoundaryHit.Midpoint(3))
            viewModel.updateDrag(inserted)
            assertEquals(
                expected,
                viewModel.uiState.value.drag
                    ?.vertices,
            )
            viewModel.finishDrag(inserted)
            val state = viewModel.uiState.value
            assertEquals(expected, state.vertices)
            assertEquals(4, state.selectedVertex)
            assertEquals(listOf(3, 4), state.selectedEdges)
            runCurrent()
            assertEquals(boundary(expected), viewModel.uiState.value.boundary)
            assertTrue(viewModel.uiState.value.canConfirm)
            viewModel.undo()
            runCurrent()
            assertEquals(squarePoints, viewModel.uiState.value.vertices)
            assertTrue(
                viewModel.uiState.value.selectedEdges
                    .isEmpty(),
            )
        }

    @Test
    fun cancelDragRestoresGeometryWithoutTouchingHistory() =
        runTest(dispatcher) {
            val initial = boundary(squarePoints)
            val viewModel = editor(initialBoundary = initial)
            viewModel.startDrag(BoundaryHit.Vertex(0))
            viewModel.updateDrag(GeoPoint(-37.825, -58.285))
            runCurrent()
            assertNotNull(viewModel.uiState.value.drag)
            viewModel.cancelDrag()
            val state = viewModel.uiState.value
            assertNull(state.drag)
            assertEquals(squarePoints, state.vertices)
            assertEquals(initial, state.boundary)
            assertFalse(state.canUndo)
            assertFalse(state.isDirty)
            assertTrue(state.canConfirm)
        }

    @Test
    fun invalidInsertionRemainsEditableButBlocksConfirmationUntilUndo() =
        runTest(dispatcher) {
            val viewModel = editor(initialBoundary = boundary(squarePoints))
            viewModel.startDrag(BoundaryHit.Midpoint(0))
            viewModel.updateDrag(squarePoints[2])
            viewModel.finishDrag(squarePoints[2])
            runCurrent()
            val invalid = viewModel.uiState.value
            assertEquals(5, invalid.vertices.size)
            assertTrue(invalid.invalidShape)
            assertNull(invalid.boundary)
            assertFalse(invalid.canConfirm)
            assertTrue(invalid.canUndo)
            viewModel.undo()
            runCurrent()
            assertFalse(viewModel.uiState.value.invalidShape)
            assertTrue(viewModel.uiState.value.canConfirm)
        }

    @Test
    fun latestPreviewMeasurementWinsAcrossRapidDragUpdates() =
        runTest(dispatcher) {
            val viewModel = editor(initialBoundary = boundary(squarePoints))
            val first = GeoPoint(-37.82, -58.265)
            val second = GeoPoint(-37.82, -58.26)
            viewModel.startDrag(BoundaryHit.Vertex(1))
            viewModel.updateDrag(first)
            viewModel.updateDrag(second)
            runCurrent()
            val drag = viewModel.uiState.value.drag
            assertNotNull(drag)
            assertEquals(
                moveBoundaryPoint(squarePoints, BoundaryHit.Vertex(1), second, BoundaryTopology.CLOSED),
                drag.vertices,
            )
            assertEquals(FieldBoundary.estimateArea(drag.vertices), drag.area)
        }

    @Test
    fun clearingDraftIsUndoableAndOpenEdgesAreSelectable() =
        runTest(dispatcher) {
            val viewModel = editor()
            squarePoints.forEach(viewModel::addVertex)
            runCurrent()
            viewModel.selectEdges(listOf(0, 1))
            assertEquals(listOf(0, 1), viewModel.uiState.value.selectedEdges)
            viewModel.selectEdges(listOf(0, 2, 3))
            assertEquals(listOf(0, 2), viewModel.uiState.value.selectedEdges)
            viewModel.selectVertex(2)
            assertTrue(
                viewModel.uiState.value.selectedEdges
                    .isEmpty(),
            )
            assertEquals(2, viewModel.uiState.value.selectedVertex)
            viewModel.closeShape()
            viewModel.selectEdges(listOf(0, 2, 3))
            assertEquals(listOf(0, 2, 3), viewModel.uiState.value.selectedEdges)
            assertNull(viewModel.uiState.value.selectedVertex)
            viewModel.clearVertices()
            assertTrue(
                viewModel.uiState.value.vertices
                    .isEmpty(),
            )
            assertTrue(viewModel.uiState.value.drawing)
            assertTrue(viewModel.uiState.value.canUndo)
            viewModel.undo()
            runCurrent()
            assertEquals(4, viewModel.uiState.value.vertices.size)
            assertNotNull(viewModel.uiState.value.boundary)
        }

    @Test
    @Suppress("LongMethod")
    fun existingFieldLoadsBoundaryAndSaveAndClearPersistWithRepository() =
        runTest(dispatcher) {
            val stored = fieldWithBoundary(boundary(squarePoints))
            val repository = FakeFieldRepository(listOf(stored))
            val viewModel =
                FieldBoundaryEditorViewModel(
                    repository,
                    SavedStateHandle(),
                    stored.id,
                    calculationDispatcher = dispatcher,
                )
            assertTrue(viewModel.isExisting)
            assertEquals(BoundaryEditorLoadStatus.LOADING, viewModel.uiState.value.loadStatus)
            runCurrent()
            var state = viewModel.uiState.value
            assertEquals(BoundaryEditorLoadStatus.READY, state.loadStatus)
            assertEquals(squarePoints, state.vertices)
            assertTrue(state.hasStoredBoundary)
            assertFalse(state.isDirty)
            assertTrue(state.canConfirm)

            viewModel.addVertex(GeoPoint(-37.805, -58.285))
            runCurrent()
            state = viewModel.uiState.value
            assertTrue(state.isDirty)
            assertTrue(state.canConfirm)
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
            val viewModel =
                FieldBoundaryEditorViewModel(
                    repository,
                    SavedStateHandle(),
                    stored.id,
                    calculationDispatcher = dispatcher,
                )
            runCurrent()
            viewModel.addVertex(GeoPoint(-37.805, -58.285))
            runCurrent()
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
    @Suppress("LongMethod")
    fun existingFieldRestoresUnsavedDraftAndHandlesMissingOrError() =
        runTest(dispatcher) {
            val stored = fieldWithBoundary(boundary(squarePoints))
            val repository = FakeFieldRepository(listOf(stored))
            val saved = SavedStateHandle()
            val first =
                FieldBoundaryEditorViewModel(
                    repository,
                    saved,
                    stored.id,
                    calculationDispatcher = dispatcher,
                )
            runCurrent()
            first.moveVertex(0, GeoPoint(-37.825, -58.285))
            val draft = first.uiState.value.vertices

            val restored =
                FieldBoundaryEditorViewModel(
                    repository,
                    saved.restoredCopy(),
                    stored.id,
                    calculationDispatcher = dispatcher,
                )
            runCurrent()
            val state = restored.uiState.value
            assertEquals(BoundaryEditorLoadStatus.READY, state.loadStatus)
            assertEquals(draft, state.vertices)
            assertTrue(state.isDirty)
            assertTrue(state.hasStoredBoundary)
            assertNotNull(state.boundary)

            val missing =
                FieldBoundaryEditorViewModel(
                    FakeFieldRepository(),
                    SavedStateHandle(),
                    stored.id,
                    calculationDispatcher = dispatcher,
                )
            runCurrent()
            assertEquals(BoundaryEditorLoadStatus.NOT_FOUND, missing.uiState.value.loadStatus)

            val failingRepository = FakeFieldRepository().apply { fieldsFailure = IOException("unreadable") }
            val failing =
                FieldBoundaryEditorViewModel(
                    failingRepository,
                    SavedStateHandle(),
                    stored.id,
                    calculationDispatcher = dispatcher,
                )
            runCurrent()
            assertEquals(BoundaryEditorLoadStatus.ERROR, failing.uiState.value.loadStatus)
        }

    @Test
    fun existingFieldWithoutBoundaryCanSaveFirstBoundary() =
        runTest(dispatcher) {
            val stored = fieldWithBoundary(null)
            val repository = FakeFieldRepository(listOf(stored))
            val viewModel =
                FieldBoundaryEditorViewModel(
                    repository,
                    SavedStateHandle(),
                    stored.id,
                    calculationDispatcher = dispatcher,
                )
            runCurrent()
            squarePoints.forEach(viewModel::addVertex)
            runCurrent()
            viewModel.closeShape()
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
                FieldBoundaryEditorViewModel(
                    FakeFieldRepository(listOf(stored)),
                    SavedStateHandle(),
                    stored.id,
                    calculationDispatcher = dispatcher,
                )
            runCurrent()
            val state = viewModel.uiState.value
            assertEquals(BoundaryEditorLoadStatus.READY, state.loadStatus)
            assertTrue(state.vertices.isEmpty())
            assertTrue(state.drawing)
            assertFalse(state.hasStoredBoundary)
            assertFalse(state.canConfirm)
        }

    private fun editor(
        savedState: SavedStateHandle = SavedStateHandle(),
        initialBoundary: FieldBoundary? = null,
    ): FieldBoundaryEditorViewModel =
        FieldBoundaryEditorViewModel(
            repository = FakeFieldRepository(),
            savedStateHandle = savedState,
            initialBoundary = initialBoundary,
            calculationDispatcher = dispatcher,
        )

    @Test
    @Suppress("LongMethod")
    fun incompatibleBoundarySaveListsOutsideSectorsAndAllowsExplicitResolution() =
        runTest(dispatcher) {
            val stored = fieldWithBoundary(boundary(squarePoints))
            val repository =
                FakeFieldRepository(listOf(stored)).apply {
                    boundaryRejection = FieldSaveRejection.INCOMPATIBLE_SECTORS
                }
            val sector = fieldSector(stored.id, "s1")
            val sectors = FakeSectorRepository(listOf(sector))
            val viewModel =
                FieldBoundaryEditorViewModel(
                    repository,
                    SavedStateHandle(),
                    stored.id,
                    calculationDispatcher = dispatcher,
                    sectorRepository = sectors,
                )
            runCurrent()
            viewModel.moveVertex(0, GeoPoint(-37.815, -58.275))
            runCurrent()
            assertNotNull(viewModel.uiState.value.boundary)
            viewModel.saveExisting()
            runCurrent()
            val blockedState = viewModel.uiState.value
            assertFalse(blockedState.saved)
            assertFalse(blockedState.saveFailed)
            assertEquals(listOf(sector), blockedState.blockedSectors)
            viewModel.dismissBlockedSectors()
            assertTrue(
                viewModel.uiState.value.blockedSectors
                    .isEmpty(),
            )
            repository.boundaryRejection = null
            viewModel.saveExisting()
            runCurrent()
            assertTrue(viewModel.uiState.value.saved)
            assertTrue(
                viewModel.uiState.value.blockedSectors
                    .isEmpty(),
            )

            repository.boundaryRejection = FieldSaveRejection.INCOMPATIBLE_SECTORS
            val clearViewModel =
                FieldBoundaryEditorViewModel(
                    repository,
                    SavedStateHandle(),
                    stored.id,
                    calculationDispatcher = dispatcher,
                    sectorRepository = sectors,
                )
            runCurrent()
            clearViewModel.clearExisting()
            runCurrent()
            assertEquals(listOf(sector), clearViewModel.uiState.value.blockedSectors)
            assertFalse(clearViewModel.uiState.value.saved)
        }

    private fun fieldSector(
        fieldId: FieldId,
        id: String,
    ): FieldSector =
        FieldSector(
            id = requireNotNull(SectorId.parse(id)),
            fieldId = fieldId,
            classification = SectorClassification.AGRICULTURAL,
            name = null,
            geometry =
                requireNotNull(
                    SectorGeometry.create(
                        listOf(
                            SectorPolygon(squarePoints),
                        ),
                    ),
                ),
            createdAt = Instant.parse("2026-12-30T12:00:00Z"),
            modifiedAt = Instant.parse("2026-12-30T12:00:00Z"),
        )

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
