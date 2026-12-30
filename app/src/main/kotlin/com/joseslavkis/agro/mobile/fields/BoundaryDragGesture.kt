package com.joseslavkis.agro.mobile.fields

import android.view.MotionEvent

@Suppress("LongParameterList") // One callback per gesture transition.
internal class BoundaryDragGesture(
    private val touchSlop: Float,
    private val capture: (BoundaryScreenPoint) -> Pair<BoundaryHit.DragTarget, BoundaryScreenPoint>?,
    private val onStart: (BoundaryHit.DragTarget) -> Unit,
    private val onTap: (BoundaryHit.DragTarget) -> Unit,
    private val onPosition: (BoundaryHit.DragTarget, BoundaryScreenPoint, committed: Boolean) -> Unit,
    private val onCancel: () -> Unit,
    private val seedMapGesture: (MotionEvent) -> Unit,
) {
    private var press: Press? = null

    fun onTouch(event: MotionEvent): Boolean =
        if (event.actionMasked == MotionEvent.ACTION_DOWN) start(event) else press?.let { update(it, event) } ?: false

    private fun start(event: MotionEvent): Boolean {
        cancel()
        val touch = event.position(0)
        val (target, anchor) = capture(touch) ?: return false
        press = Press(event.getPointerId(0), touch, target, anchor, touch)
        return true
    }

    private fun update(
        current: Press,
        event: MotionEvent,
    ): Boolean {
        val pointerIndex = event.findPointerIndex(current.pointerId)
        return if (event.actionMasked == MotionEvent.ACTION_CANCEL || pointerIndex < 0) {
            cancel()
            true
        } else {
            handlePressed(current, event, pointerIndex)
        }
    }

    private fun handlePressed(
        current: Press,
        event: MotionEvent,
        pointerIndex: Int,
    ): Boolean {
        val touch = event.position(pointerIndex)
        current.touch = touch
        val position = current.anchor + (touch - current.touchDown)
        when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> {
                cancel()
                // MapLibre did not receive the editor's DOWN. Give it a current one before the real POINTER_DOWN.
                seedMapDown(event, pointerIndex)
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                if (beginDrag(current, touch)) onPosition(current.target, position, false)
            }

            MotionEvent.ACTION_UP -> {
                press = null
                if (beginDrag(current, touch)) {
                    onPosition(current.target, position, true)
                } else {
                    onTap(current.target)
                }
            }
        }
        return true
    }

    private fun beginDrag(
        current: Press,
        touch: BoundaryScreenPoint,
    ): Boolean {
        if (!current.dragging && current.touchDown.distanceTo(touch) > touchSlop) {
            current.dragging = true
            onStart(current.target)
        }
        return current.dragging
    }

    fun currentDragPosition(): BoundaryScreenPoint? {
        val current = press?.takeIf { it.dragging } ?: return null
        return current.anchor + (current.touch - current.touchDown)
    }

    fun cancel() {
        val wasDragging = press?.dragging == true
        press = null
        if (wasDragging) onCancel()
    }

    private fun seedMapDown(
        event: MotionEvent,
        pointerIndex: Int,
    ) {
        val properties = MotionEvent.PointerProperties().also { event.getPointerProperties(pointerIndex, it) }
        val coordinates = MotionEvent.PointerCoords().also { event.getPointerCoords(pointerIndex, it) }
        val down =
            MotionEvent.obtain(
                event.downTime,
                event.eventTime,
                MotionEvent.ACTION_DOWN,
                1,
                arrayOf(properties),
                arrayOf(coordinates),
                event.metaState,
                event.buttonState,
                event.xPrecision,
                event.yPrecision,
                event.deviceId,
                event.edgeFlags,
                event.source,
                event.flags,
            )
        try {
            seedMapGesture(down)
        } finally {
            down.recycle()
        }
    }

    private data class Press(
        val pointerId: Int,
        val touchDown: BoundaryScreenPoint,
        val target: BoundaryHit.DragTarget,
        val anchor: BoundaryScreenPoint,
        var touch: BoundaryScreenPoint,
        var dragging: Boolean = false,
    )

    private fun MotionEvent.position(index: Int) = BoundaryScreenPoint(getX(index), getY(index))
}
