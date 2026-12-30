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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FieldBoundaryOpenEditorViewModelTest {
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
    fun openSingleAndTwoVertexShapesCanSelectMoveAndInsert() =
        runTest(dispatcher) {
            val viewModel = editor()
            val first = GeoPoint(-37.83, -58.29)
            viewModel.addVertex(first)
            runCurrent()
            var state = viewModel.uiState.value
            assertEquals(BoundaryTopology.OPEN, state.topology)
            assertTrue(state.drawing)
            assertFalse(state.canClose)

            viewModel.selectVertex(0)
            assertEquals(0, viewModel.uiState.value.selectedVertex)
            val moved = GeoPoint(-37.84, -58.30)
            viewModel.startDrag(BoundaryHit.Vertex(0))
            viewModel.updateDrag(moved)
            runCurrent()
            assertTrue(
                viewModel.uiState.value.drag
                    ?.valid == true,
            )
            viewModel.finishDrag(moved)
            state = viewModel.uiState.value
            assertEquals(listOf(moved), state.vertices)
            assertEquals(0, state.selectedVertex)
            assertTrue(state.isDirty)
            viewModel.undo()
            runCurrent()
            assertEquals(listOf(first), viewModel.uiState.value.vertices)

            val second = GeoPoint(-37.83, -58.28)
            viewModel.addVertex(second)
            runCurrent()
            viewModel.selectEdges(listOf(0))
            assertEquals(listOf(0), viewModel.uiState.value.selectedEdges)
            viewModel.selectEdges(listOf(1))
            assertTrue(
                viewModel.uiState.value.selectedEdges
                    .isEmpty(),
            )
            viewModel.selectEdges(listOf(0))
            val inserted = GeoPoint(-37.832, -58.285)
            viewModel.startDrag(BoundaryHit.Midpoint(0))
            viewModel.updateDrag(inserted)
            runCurrent()
            assertTrue(
                viewModel.uiState.value.drag
                    ?.valid == true,
            )
            viewModel.finishDrag(inserted)
            state = viewModel.uiState.value
            assertEquals(listOf(first, inserted, second), state.vertices)
            assertEquals(1, state.selectedVertex)
            assertEquals(listOf(0, 1), state.selectedEdges)
            runCurrent()
            assertEquals(BoundaryTopology.OPEN, viewModel.uiState.value.topology)
            assertTrue(viewModel.uiState.value.canClose)
        }

    @Test
    fun openFourVertexShapeExposesOnlyDrawnSegmentsAndDeleteUndo() =
        runTest(dispatcher) {
            val viewModel = editor()
            squarePoints.forEach(viewModel::addVertex)
            runCurrent()
            var state = viewModel.uiState.value
            assertEquals(BoundaryTopology.OPEN, state.topology)
            assertFalse(state.invalidShape)
            assertNotNull(state.boundary)
            assertTrue(state.canClose)

            viewModel.selectEdges(listOf(0, 1, 2, 3))
            state = viewModel.uiState.value
            assertEquals(listOf(0, 1, 2), state.selectedEdges)
            viewModel.startDrag(BoundaryHit.Midpoint(3))
            viewModel.updateDrag(GeoPoint(-37.815, -58.285))
            assertNull(viewModel.uiState.value.drag)

            viewModel.selectEdges(listOf(2))
            val inserted = GeoPoint(-37.815, -58.279)
            viewModel.startDrag(BoundaryHit.Midpoint(2))
            viewModel.updateDrag(inserted)
            runCurrent()
            assertTrue(
                viewModel.uiState.value.drag
                    ?.valid == true,
            )
            viewModel.finishDrag(inserted)
            state = viewModel.uiState.value
            assertEquals(5, state.vertices.size)
            assertEquals(3, state.selectedVertex)
            assertEquals(listOf(2, 3), state.selectedEdges)
            runCurrent()

            viewModel.selectVertex(1)
            viewModel.deleteSelectedVertex()
            state = viewModel.uiState.value
            assertEquals(4, state.vertices.size)
            assertNull(state.selectedVertex)
            assertTrue(state.selectedEdges.isEmpty())
            viewModel.undo()
            runCurrent()
            state = viewModel.uiState.value
            assertEquals(5, state.vertices.size)
            assertEquals(BoundaryTopology.OPEN, state.topology)
            assertTrue(state.drawing)
            viewModel.selectEdges(listOf(4))
            assertTrue(
                viewModel.uiState.value.selectedEdges
                    .isEmpty(),
            )
            viewModel.selectEdges(listOf(0, 3))
            assertEquals(listOf(0, 3), viewModel.uiState.value.selectedEdges)
        }

    @Test
    fun openPathWithInvalidFutureClosureStaysValidAndEditable() =
        runTest(dispatcher) {
            val viewModel = editor()
            val path =
                listOf(
                    GeoPoint(-38.000, -58.000),
                    GeoPoint(-37.996, -58.000),
                    GeoPoint(-37.996, -57.999),
                    GeoPoint(-37.999, -57.999),
                    GeoPoint(-37.999, -57.996),
                    GeoPoint(-37.996, -57.996),
                    GeoPoint(-37.996, -57.997),
                )
            path.forEach(viewModel::addVertex)
            runCurrent()
            var state = viewModel.uiState.value
            assertEquals(BoundaryTopology.OPEN, state.topology)
            assertFalse(state.invalidShape)
            assertNull(state.boundary)
            assertFalse(state.canClose)
            assertFalse(state.canConfirm)
            assertNotNull(state.estimatedArea)
            assertTrue(state.canAddVertex)

            viewModel.addVertex(GeoPoint(-37.995, -58.005))
            runCurrent()
            state = viewModel.uiState.value
            assertEquals(8, state.vertices.size)
            assertTrue(state.drawing)
            viewModel.undo()
            runCurrent()
            assertEquals(7, viewModel.uiState.value.vertices.size)
        }

    @Test
    fun dragValidationUpdatesDuringClosedDrag() =
        runTest(dispatcher) {
            val initial = boundary(squarePoints)
            val viewModel = editor(initialBoundary = initial)
            viewModel.startDrag(BoundaryHit.Vertex(0))
            viewModel.updateDrag(squarePoints[2])
            runCurrent()
            var state = viewModel.uiState.value
            assertFalse(state.drag?.valid ?: true)
            assertTrue(state.invalidShape)

            val corrected = GeoPoint(-37.825, -58.285)
            viewModel.updateDrag(corrected)
            runCurrent()
            state = viewModel.uiState.value
            assertTrue(state.drag?.valid ?: false)
            assertFalse(state.invalidShape)
            viewModel.finishDrag(corrected)
            runCurrent()
            state = viewModel.uiState.value
            assertNull(state.drag)
            assertFalse(state.invalidShape)
            assertNotNull(state.boundary)
            assertEquals(
                moveBoundaryPoint(squarePoints, BoundaryHit.Vertex(0), corrected, BoundaryTopology.CLOSED),
                state.vertices,
            )
        }

    @Test
    fun dragValidationUpdatesDuringOpenDrag() =
        runTest(dispatcher) {
            val viewModel = editor()
            squarePoints.forEach(viewModel::addVertex)
            runCurrent()
            viewModel.startDrag(BoundaryHit.Vertex(3))
            viewModel.updateDrag(GeoPoint(-37.825, -58.282))
            runCurrent()
            var state = viewModel.uiState.value
            assertFalse(state.drag?.valid ?: true)
            assertTrue(state.invalidShape)

            val valid = GeoPoint(-37.815, -58.29)
            viewModel.updateDrag(valid)
            runCurrent()
            state = viewModel.uiState.value
            assertTrue(state.drag?.valid ?: false)
            assertFalse(state.invalidShape)
            viewModel.finishDrag(valid)
            runCurrent()
            state = viewModel.uiState.value
            assertTrue(state.drawing)
            assertEquals(BoundaryTopology.OPEN, state.topology)
            assertNotNull(state.boundary)
        }

    @Test
    fun openSelectionSurvivesRestoreAndRejectsClosingIndex() =
        runTest(dispatcher) {
            val saved = SavedStateHandle()
            val first = editor(savedState = saved)
            squarePoints.forEach(first::addVertex)
            runCurrent()
            val inserted = GeoPoint(-37.815, -58.275)
            first.selectEdges(listOf(1))
            first.startDrag(BoundaryHit.Midpoint(1))
            first.updateDrag(inserted)
            first.finishDrag(inserted)
            runCurrent()
            assertEquals(listOf(1, 2), first.uiState.value.selectedEdges)
            first.selectEdges(listOf(2))

            val restored = editor(savedState = saved.restoredCopy())
            runCurrent()
            var state = restored.uiState.value
            assertEquals(BoundaryTopology.OPEN, state.topology)
            assertEquals(listOf(2), state.selectedEdges)
            assertEquals(5, state.vertices.size)

            val raw = SavedStateHandle()
            raw["boundaryEditor.vertices"] = encodePoints(squarePoints.take(3))
            raw["boundaryEditor.drawing"] = true
            raw["boundaryEditor.selectedEdges"] = intArrayOf(0, 1, 2)
            val filtered = editor(savedState = raw)
            runCurrent()
            state = filtered.uiState.value
            assertEquals(BoundaryTopology.OPEN, state.topology)
            assertEquals(listOf(0, 1), state.selectedEdges)
        }

    @Test
    fun undoAfterCloseReopensEditingAndKeepsSingleHistoryUnits() =
        runTest(dispatcher) {
            val viewModel = editor()
            squarePoints.forEach(viewModel::addVertex)
            runCurrent()
            viewModel.closeShape()
            assertFalse(viewModel.uiState.value.drawing)
            viewModel.undo()
            runCurrent()
            var state = viewModel.uiState.value
            assertTrue(state.drawing)
            assertEquals(BoundaryTopology.OPEN, state.topology)
            assertTrue(state.canClose)

            viewModel.selectEdges(listOf(0))
            assertEquals(listOf(0), viewModel.uiState.value.selectedEdges)
            viewModel.addVertex(GeoPoint(-37.805, -58.285))
            runCurrent()
            state = viewModel.uiState.value
            assertEquals(5, state.vertices.size)
            assertTrue(state.drawing)
            viewModel.undo()
            runCurrent()
            assertEquals(4, viewModel.uiState.value.vertices.size)
            assertTrue(viewModel.uiState.value.drawing)
        }

    @Test
    fun selectionTouchesAndCameraDoNotAddUndoHistory() =
        runTest(dispatcher) {
            val viewModel = editor(initialBoundary = boundary(squarePoints))
            viewModel.selectVertex(1)
            viewModel.selectEdges(listOf(0))
            viewModel.clearSelection()
            viewModel.onCameraIdle(BoundaryEditorCamera(-35.5, -61.25, 12.5))
            viewModel.setCrosshair(true)
            assertFalse(viewModel.uiState.value.canUndo)
            assertFalse(viewModel.uiState.value.isDirty)
            assertEquals(squarePoints, viewModel.uiState.value.vertices)
        }

    @Test
    fun vertexLimitBlocksNewPointsOnOpenDrafts() =
        runTest(dispatcher) {
            val saved = SavedStateHandle()
            saved["boundaryEditor.vertices"] =
                encodePoints(List(FieldBoundary.MAX_VERTICES) { GeoPoint(-37.8, -58.3) })
            saved["boundaryEditor.drawing"] = true
            val viewModel = editor(savedState = saved)
            runCurrent()
            assertTrue(viewModel.uiState.value.atMaxVertices)
            assertFalse(viewModel.uiState.value.canAddVertex)
            viewModel.addVertex(GeoPoint(-37.81, -58.31))
            assertEquals(FieldBoundary.MAX_VERTICES, viewModel.uiState.value.vertices.size)
            assertEquals(BoundaryNotice.MAX_VERTICES, viewModel.uiState.value.notice)
        }

    @Test
    fun rapidDragPreviewUpdatesOnlyApplyTheLatestValidity() =
        runTest(dispatcher) {
            val viewModel = editor(initialBoundary = boundary(squarePoints))
            viewModel.startDrag(BoundaryHit.Vertex(0))
            viewModel.updateDrag(squarePoints[2])
            viewModel.updateDrag(GeoPoint(-37.825, -58.285))
            runCurrent()
            val drag = viewModel.uiState.value.drag
            assertNotNull(drag)
            assertTrue(drag.valid)
            assertFalse(viewModel.uiState.value.invalidShape)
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

    private fun SavedStateHandle.restoredCopy(): SavedStateHandle {
        val entries = keys().associateWith { key -> get<Any>(key) }
        return SavedStateHandle(entries)
    }

    private fun boundary(points: List<GeoPoint>): FieldBoundary =
        requireNotNull(FieldBoundary.create(points)) { "test fixture must be valid" }

    private companion object {
        val squarePoints =
            listOf(
                GeoPoint(-37.82, -58.28),
                GeoPoint(-37.82, -58.27),
                GeoPoint(-37.81, -58.27),
                GeoPoint(-37.81, -58.28),
            )
    }
}
