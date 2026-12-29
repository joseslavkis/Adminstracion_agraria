package com.joseslavkis.agro.mobile.fields

import android.view.MotionEvent
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BoundaryDragGestureTest {
    private val vertex: BoundaryHit.DragTarget = BoundaryHit.Vertex(1)
    private val anchor = BoundaryScreenPoint(10f, 20f)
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
            onTap = taps::add,
            onPosition = { hit, point, committed ->
                if (committed) commits.add(hit to point) else calls.add(hit to point)
            },
            onCancel = { cancellations++ },
            seedMapGesture = { seededIds.add(it.getPointerId(0)) },
        )

    @Test
    fun movementWithinSlopSelectsButNeverEdits() {
        assertTrue(send(MotionEvent.ACTION_DOWN, 14f))
        assertTrue(send(MotionEvent.ACTION_MOVE, 20f))
        assertTrue(send(MotionEvent.ACTION_UP, 20f))
        assertEquals(listOf(vertex), taps)
        assertTrue(calls.isEmpty())
        assertTrue(commits.isEmpty())
    }

    @Test
    fun dragRetainsOriginalVertexAndGripOffsetForOneCommit() {
        send(MotionEvent.ACTION_DOWN, 14f)
        target = BoundaryHit.Vertex(2)
        send(MotionEvent.ACTION_MOVE, 34f)
        send(MotionEvent.ACTION_UP, 36f)
        assertEquals(listOf(vertex to BoundaryScreenPoint(30f, 20f)), calls)
        assertEquals(listOf(vertex to BoundaryScreenPoint(32f, 20f)), commits)
        assertTrue(taps.isEmpty())
    }

    @Test
    fun secondFingerCancelsDragAndLetsTheMapContinueTheSameGesture() {
        send(MotionEvent.ACTION_DOWN, 14f)
        send(MotionEvent.ACTION_MOVE, 34f)
        val secondDown = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        assertFalse(send(secondDown, 34f, pointers = 2))
        assertFalse(send(MotionEvent.ACTION_UP, 34f))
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
        assertTrue(commits.isEmpty())
    }

    private fun send(
        action: Int,
        x: Float,
        pointers: Int = 1,
    ): Boolean {
        val properties = Array(pointers) { i -> MotionEvent.PointerProperties().apply { id = 7 + i } }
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
