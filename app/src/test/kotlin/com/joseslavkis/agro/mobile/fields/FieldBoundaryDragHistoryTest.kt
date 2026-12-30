package com.joseslavkis.agro.mobile.fields

import androidx.lifecycle.SavedStateHandle
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FieldBoundaryDragHistoryTest {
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
    fun selectionChangesKeepGeometryHistoryAndFitRevision() =
        runTest(dispatcher) {
            val initial = boundary(squarePoints)
            val viewModel = editor(initial)
            val fitRevision = viewModel.uiState.value.fitRevision

            viewModel.selectEdges(listOf(0, 2))
            viewModel.selectVertex(1)
            var state = viewModel.uiState.value
            assertEquals(1, state.selectedVertex)
            assertTrue(state.selectedEdges.isEmpty())
            viewModel.clearSelection()
            state = viewModel.uiState.value
            assertNull(state.selectedVertex)
            assertTrue(state.selectedEdges.isEmpty())
            runCurrent()
            state = viewModel.uiState.value
            assertEquals(squarePoints, state.vertices)
            assertEquals(initial, state.boundary)
            assertEquals(fitRevision, state.fitRevision)
            assertNull(state.drag)
            assertFalse(state.canUndo)
            assertFalse(state.isDirty)
            assertTrue(state.canConfirm)
        }

    @Test
    fun repeatedVertexDragReprojectionsCommitOneUndoableMove() =
        runTest(dispatcher) {
            val initial = boundary(squarePoints)
            val viewModel = editor(initial)
            viewModel.selectVertex(2)
            viewModel.startDrag(BoundaryHit.Vertex(1))
            val reprojected = (1..15).map { step -> GeoPoint(-37.82, -58.27 + step * 0.0002) }
            reprojected.forEach(viewModel::updateDrag)
            runCurrent()
            val last = reprojected.last()
            val expected = moveBoundaryPoint(squarePoints, BoundaryHit.Vertex(1), last, BoundaryTopology.CLOSED)
            assertNotNull(expected)
            assertEquals(
                expected,
                viewModel.uiState.value.drag
                    ?.vertices,
            )

            viewModel.finishDrag(last)
            runCurrent()
            var state = viewModel.uiState.value
            assertNull(state.drag)
            assertEquals(expected, state.vertices)
            assertEquals(1, state.selectedVertex)
            assertEquals(boundary(expected), state.boundary)
            assertTrue(state.canUndo)

            viewModel.undo()
            runCurrent()
            state = viewModel.uiState.value
            assertEquals(squarePoints, state.vertices)
            assertEquals(initial, state.boundary)
            assertNull(state.selectedVertex)
            assertFalse(state.canUndo)
            assertFalse(state.isDirty)
        }

    @Test
    fun repeatedMidpointDragReprojectionsInsertOneVertexWithOneHistoryEntry() =
        runTest(dispatcher) {
            val initial = boundary(squarePoints)
            val viewModel = editor(initial)
            viewModel.selectEdges(listOf(0))
            viewModel.startDrag(BoundaryHit.Midpoint(0))
            val reprojected = (1..15).map { step -> GeoPoint(-37.82 + step * 0.0001, -58.275) }
            reprojected.forEach(viewModel::updateDrag)
            runCurrent()
            val last = reprojected.last()
            val expected = moveBoundaryPoint(squarePoints, BoundaryHit.Midpoint(0), last, BoundaryTopology.CLOSED)
            assertNotNull(expected)

            viewModel.finishDrag(last)
            runCurrent()
            var state = viewModel.uiState.value
            assertEquals(expected, state.vertices)
            assertEquals(1, state.selectedVertex)
            assertEquals(listOf(0, 1), state.selectedEdges)
            assertTrue(state.canUndo)

            viewModel.undo()
            runCurrent()
            state = viewModel.uiState.value
            assertEquals(squarePoints, state.vertices)
            assertEquals(initial, state.boundary)
            assertFalse(state.canUndo)
        }

    @Test
    fun openDraftMidpointReprojectionsInsertOneVertexWithOneHistoryEntry() =
        runTest(dispatcher) {
            val viewModel =
                FieldBoundaryEditorViewModel(
                    repository = FakeFieldRepository(),
                    savedStateHandle = SavedStateHandle(),
                    calculationDispatcher = dispatcher,
                )
            val points =
                listOf(
                    GeoPoint(-37.83, -58.29),
                    GeoPoint(-37.84, -58.30),
                    GeoPoint(-37.85, -58.31),
                )
            points.forEach(viewModel::addVertex)
            runCurrent()
            assertEquals(BoundaryTopology.OPEN, viewModel.uiState.value.topology)
            viewModel.selectEdges(listOf(0))
            viewModel.startDrag(BoundaryHit.Midpoint(0))
            val reprojected = (1..12).map { step -> GeoPoint(-37.835 - step * 0.00005, -58.295 - step * 0.00005) }
            reprojected.forEach(viewModel::updateDrag)
            runCurrent()
            val last = reprojected.last()
            val expected = moveBoundaryPoint(points, BoundaryHit.Midpoint(0), last, BoundaryTopology.OPEN)
            assertNotNull(expected)

            viewModel.finishDrag(last)
            runCurrent()
            var state = viewModel.uiState.value
            assertEquals(expected, state.vertices)
            assertEquals(BoundaryTopology.OPEN, state.topology)

            viewModel.undo()
            runCurrent()
            state = viewModel.uiState.value
            assertEquals(points, state.vertices)
            assertEquals(BoundaryTopology.OPEN, state.topology)
        }

    @Test
    fun cameraIdleDuringDragKeepsGeometryHistoryAndPreview() =
        runTest(dispatcher) {
            val initial = boundary(squarePoints)
            val viewModel = editor(initial)
            viewModel.startDrag(BoundaryHit.Vertex(1))
            val moved = GeoPoint(-37.82, -58.265)
            viewModel.updateDrag(moved)
            runCurrent()
            val previewBefore = viewModel.uiState.value.drag
            val fitBefore = viewModel.uiState.value.fitRevision
            val camera = BoundaryEditorCamera(-36.0, -62.0, 13.5)

            viewModel.onCameraIdle(camera)
            val state = viewModel.uiState.value
            assertEquals(camera, state.camera)
            assertEquals(previewBefore, state.drag)
            assertEquals(squarePoints, state.vertices)
            assertEquals(initial, state.boundary)
            assertEquals(fitBefore, state.fitRevision)
            assertFalse(state.canUndo)
            assertFalse(state.isDirty)

            viewModel.finishDrag(moved)
            runCurrent()
            val expected = moveBoundaryPoint(squarePoints, BoundaryHit.Vertex(1), moved, BoundaryTopology.CLOSED)
            assertEquals(expected, viewModel.uiState.value.vertices)
            viewModel.undo()
            runCurrent()
            assertEquals(squarePoints, viewModel.uiState.value.vertices)
            assertEquals(initial, viewModel.uiState.value.boundary)
            assertFalse(viewModel.uiState.value.canUndo)
        }

    @Test
    fun cancelDragAfterReprojectionsRestoresOriginalSelectionWithoutHistory() =
        runTest(dispatcher) {
            val initial = boundary(squarePoints)
            val viewModel = editor(initial)
            viewModel.selectVertex(2)
            val fitRevision = viewModel.uiState.value.fitRevision
            viewModel.startDrag(BoundaryHit.Vertex(1))
            (1..15).forEach { step ->
                viewModel.updateDrag(GeoPoint(-37.82, -58.27 + step * 0.0002))
            }
            runCurrent()
            assertNotNull(viewModel.uiState.value.drag)

            viewModel.cancelDrag()
            val state = viewModel.uiState.value
            assertNull(state.drag)
            assertEquals(squarePoints, state.vertices)
            assertEquals(initial, state.boundary)
            assertEquals(2, state.selectedVertex)
            assertEquals(fitRevision, state.fitRevision)
            assertFalse(state.canUndo)
            assertFalse(state.isDirty)
            assertTrue(state.canConfirm)
        }

    private fun editor(initialBoundary: FieldBoundary): FieldBoundaryEditorViewModel =
        FieldBoundaryEditorViewModel(
            repository = FakeFieldRepository(),
            savedStateHandle = SavedStateHandle(),
            initialBoundary = initialBoundary,
            calculationDispatcher = dispatcher,
        )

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
