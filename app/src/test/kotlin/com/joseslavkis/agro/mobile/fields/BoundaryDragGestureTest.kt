package com.joseslavkis.agro.mobile.fields

import android.view.MotionEvent
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BoundaryDragGestureTest {
    private val vertex: BoundaryHit.DragTarget = BoundaryHit.Vertex(1)
    private val otherVertex: BoundaryHit.DragTarget = BoundaryHit.Vertex(2)
    private val anchor = BoundaryScreenPoint(10f, 20f)
    private val events = mutableListOf<String>()
    private val starts = mutableListOf<BoundaryHit.DragTarget>()
    private val calls = mutableListOf<Pair<BoundaryHit.DragTarget, BoundaryScreenPoint>>()
    private val commits = mutableListOf<Pair<BoundaryHit.DragTarget, BoundaryScreenPoint>>()
    private val taps = mutableListOf<BoundaryHit.DragTarget>()
    private val seededIds = mutableListOf<Int>()
    private var cancellations = 0
    private var target = vertex
    private val gesture =
        BoundaryDragGesture(
            touchSlop = 8f,
            capture = { target to anchor },
            onStart = {
                events.add("start")
                starts.add(it)
            },
            onTap = taps::add,
            onPosition = { hit, point, committed ->
                events.add(if (committed) "commit" else "move")
                if (committed) commits.add(hit to point) else calls.add(hit to point)
            },
            onCancel = {
                events.add("cancel")
                cancellations++
            },
            seedMapGesture = { seededIds.add(it.getPointerId(0)) },
        )

    @Test
    fun movementWithinSlopSelectsButNeverEdits() {
        assertTrue(send(MotionEvent.ACTION_DOWN, 14f))
        assertTrue(send(MotionEvent.ACTION_MOVE, 20f))
        assertTrue(send(MotionEvent.ACTION_UP, 20f))
        assertEquals(listOf(vertex), taps)
        assertTrue(starts.isEmpty())
        assertTrue(calls.isEmpty())
        assertTrue(commits.isEmpty())
        assertEquals(0, cancellations)
    }

    @Test
    fun dragRetainsOriginalVertexAndGripOffsetForOneCommit() {
        send(MotionEvent.ACTION_DOWN, 14f)
        target = otherVertex
        send(MotionEvent.ACTION_MOVE, 34f)
        send(MotionEvent.ACTION_UP, 36f)
        assertEquals(listOf(vertex), starts)
        assertEquals(listOf(vertex to BoundaryScreenPoint(30f, 20f)), calls)
        assertEquals(listOf(vertex to BoundaryScreenPoint(32f, 20f)), commits)
        assertEquals(listOf("start", "move", "commit"), events)
        assertTrue(taps.isEmpty())
    }

    @Test
    fun tapOnHandleSelectsWithoutStartingDrag() {
        target = BoundaryHit.Midpoint(0)
        send(MotionEvent.ACTION_DOWN, 14f)
        send(MotionEvent.ACTION_MOVE, 19f)
        send(MotionEvent.ACTION_UP, 19f)
        assertEquals(listOf<BoundaryHit.DragTarget>(BoundaryHit.Midpoint(0)), taps)
        assertTrue(starts.isEmpty())
        assertEquals(0, cancellations)
    }

    @Test
    fun secondFingerBeforeSlopNeverStartsOrCancelsAndNextDragUsesNewTarget() {
        send(MotionEvent.ACTION_DOWN, 14f)
        val secondDown = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        assertFalse(send(secondDown, 14f, pointers = 2))
        assertEquals(listOf(7), seededIds)
        assertTrue(starts.isEmpty())
        assertEquals(0, cancellations)
        assertTrue(taps.isEmpty())

        target = otherVertex
        send(MotionEvent.ACTION_DOWN, 14f)
        send(MotionEvent.ACTION_MOVE, 34f)
        send(MotionEvent.ACTION_UP, 36f)
        assertEquals(listOf(otherVertex), starts)
        assertEquals(listOf(otherVertex to BoundaryScreenPoint(32f, 20f)), commits)
        assertEquals(0, cancellations)
    }

    @Test
    fun secondFingerDuringDragCancelsAndLetsTheMapContinueTheSameGesture() {
        send(MotionEvent.ACTION_DOWN, 14f)
        send(MotionEvent.ACTION_MOVE, 34f)
        val secondDown = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        assertFalse(send(secondDown, 34f, pointers = 2))
        assertFalse(send(MotionEvent.ACTION_UP, 34f))
        assertEquals(listOf(vertex), starts)
        assertEquals(1, cancellations)
        assertEquals(listOf(7), seededIds)
        assertTrue(commits.isEmpty())
    }

    @Test
    fun systemCancellationDiscardsThePreviewWithoutCommitting() {
        send(MotionEvent.ACTION_DOWN, 14f)
        send(MotionEvent.ACTION_MOVE, 34f)
        assertTrue(send(MotionEvent.ACTION_CANCEL, 34f))
        assertFalse(send(MotionEvent.ACTION_UP, 34f))
        assertEquals(1, cancellations)
        assertEquals(listOf(vertex), starts)
        assertTrue(commits.isEmpty())
    }

    @Test
    fun pendingCancellationDoesNotStartOrCancelAndNextDragWorks() {
        send(MotionEvent.ACTION_DOWN, 14f)
        send(MotionEvent.ACTION_MOVE, 18f)
        assertTrue(send(MotionEvent.ACTION_CANCEL, 18f))
        assertTrue(starts.isEmpty())
        assertEquals(0, cancellations)
        assertTrue(taps.isEmpty())

        target = otherVertex
        send(MotionEvent.ACTION_DOWN, 14f)
        send(MotionEvent.ACTION_MOVE, 34f)
        send(MotionEvent.ACTION_UP, 36f)
        assertEquals(listOf(otherVertex), starts)
        assertEquals(listOf(otherVertex to BoundaryScreenPoint(32f, 20f)), commits)
    }

    @Test
    fun activePointerLossCancelsAndDoesNotReuseTheTarget() {
        send(MotionEvent.ACTION_DOWN, 14f)
        send(MotionEvent.ACTION_MOVE, 34f)
        assertTrue(send(MotionEvent.ACTION_MOVE, 40f, pointerIds = intArrayOf(9)))
        assertFalse(send(MotionEvent.ACTION_MOVE, 42f))
        assertEquals(1, cancellations)
        assertEquals(listOf(vertex), starts)
        assertTrue(commits.isEmpty())

        target = otherVertex
        send(MotionEvent.ACTION_DOWN, 14f)
        send(MotionEvent.ACTION_MOVE, 34f)
        send(MotionEvent.ACTION_UP, 36f)
        assertEquals(listOf(vertex, otherVertex), starts)
        assertTrue(commits.any { it.first == otherVertex })
    }

    @Test
    fun cancellationFollowedByAnotherVertexKeepsOnlyTheNewCommit() {
        send(MotionEvent.ACTION_DOWN, 14f)
        send(MotionEvent.ACTION_MOVE, 34f)
        send(MotionEvent.ACTION_CANCEL, 34f)
        target = otherVertex
        send(MotionEvent.ACTION_DOWN, 14f)
        send(MotionEvent.ACTION_MOVE, 30f)
        send(MotionEvent.ACTION_UP, 30f)
        assertEquals(listOf(vertex, otherVertex), starts)
        assertEquals(1, cancellations)
        assertEquals(listOf(otherVertex to BoundaryScreenPoint(26f, 20f)), commits)
    }

    @Test
    fun releaseBeyondSlopWithoutPriorMoveStillStartsAndCommitsOneDrag() {
        send(MotionEvent.ACTION_DOWN, 14f)
        send(MotionEvent.ACTION_UP, 40f)
        assertEquals(listOf(vertex), starts)
        assertEquals(listOf(vertex to BoundaryScreenPoint(36f, 20f)), commits)
        assertTrue(taps.isEmpty())
    }

    @Test
    fun currentDragPositionIsNullUntilSlopIsExceededAndTracksTheLatestTouch() {
        assertNull(gesture.currentDragPosition())
        send(MotionEvent.ACTION_DOWN, 14f)
        assertNull(gesture.currentDragPosition())
        send(MotionEvent.ACTION_MOVE, 20f)
        assertNull(gesture.currentDragPosition())
        send(MotionEvent.ACTION_MOVE, 30f)
        assertEquals(BoundaryScreenPoint(26f, 20f), gesture.currentDragPosition())
        send(MotionEvent.ACTION_MOVE, 50f)
        assertEquals(BoundaryScreenPoint(46f, 20f), gesture.currentDragPosition())
        send(MotionEvent.ACTION_UP, 50f)
        assertNull(gesture.currentDragPosition())
    }

    @Test
    fun currentDragPositionClearsOnCancelSecondFingerAndActivePointerLoss() {
        send(MotionEvent.ACTION_DOWN, 14f)
        send(MotionEvent.ACTION_MOVE, 34f)
        assertEquals(BoundaryScreenPoint(30f, 20f), gesture.currentDragPosition())
        send(MotionEvent.ACTION_CANCEL, 34f)
        assertNull(gesture.currentDragPosition())

        send(MotionEvent.ACTION_DOWN, 14f)
        send(MotionEvent.ACTION_MOVE, 34f)
        assertEquals(BoundaryScreenPoint(30f, 20f), gesture.currentDragPosition())
        val secondDown = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        send(secondDown, 34f, pointers = 2)
        assertNull(gesture.currentDragPosition())

        send(MotionEvent.ACTION_DOWN, 14f)
        send(MotionEvent.ACTION_MOVE, 34f)
        assertEquals(BoundaryScreenPoint(30f, 20f), gesture.currentDragPosition())
        send(MotionEvent.ACTION_MOVE, 40f, pointerIds = intArrayOf(9))
        assertNull(gesture.currentDragPosition())
    }

    @Test
    fun currentDragPositionAfterCancellationUsesTheNewGrabPoint() {
        send(MotionEvent.ACTION_DOWN, 14f)
        send(MotionEvent.ACTION_MOVE, 34f)
        send(MotionEvent.ACTION_CANCEL, 34f)
        target = otherVertex
        send(MotionEvent.ACTION_DOWN, 60f)
        assertNull(gesture.currentDragPosition())
        send(MotionEvent.ACTION_MOVE, 70f)
        assertEquals(BoundaryScreenPoint(20f, 20f), gesture.currentDragPosition())
        send(MotionEvent.ACTION_UP, 70f)
        assertNull(gesture.currentDragPosition())
    }

    private fun send(
        action: Int,
        x: Float,
        pointers: Int = 1,
        pointerIds: IntArray = IntArray(pointers) { index -> 7 + index },
    ): Boolean {
        val properties = Array(pointers) { i -> MotionEvent.PointerProperties().apply { id = pointerIds[i] } }
        val coordinates =
            Array(pointers) { i ->
                MotionEvent.PointerCoords().apply {
                    this.x = if (i == 0) x else x + 122f
                    y = 24f
                }
            }
        val event = MotionEvent.obtain(1L, 2L, action, pointers, properties, coordinates, 0, 0, 1f, 1f, 0, 0, 0, 0)
        return try {
            gesture.onTouch(event)
        } finally {
            event.recycle()
        }
    }
}
