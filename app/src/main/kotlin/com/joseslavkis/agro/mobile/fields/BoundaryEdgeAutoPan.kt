package com.joseslavkis.agro.mobile.fields

import kotlin.math.hypot

internal data class BoundaryEdgePan(
    val x: Float,
    val y: Float,
) {
    val isActive: Boolean
        get() = x != 0f || y != 0f
}

/**
 * Pure edge auto-pan velocity: a linear ramp inside a DP-sized activation zone with the diagonal magnitude
 * capped to the same maximum. The ramp is continuous at the zone boundary and keeps no state, so no hysteresis
 * is needed to avoid oscillation.
 */
internal class BoundaryEdgeAutoPan(
    private val density: Float,
    private val zoneDp: Float = DEFAULT_ZONE_DP,
    private val maxSpeedDpPerSecond: Float = DEFAULT_MAX_SPEED_DP_PER_SECOND,
) {
    fun velocity(
        pointer: BoundaryScreenPoint,
        width: Float,
        height: Float,
    ): BoundaryEdgePan {
        val zone = minOf(zoneDp * density, minOf(width, height) * MAX_ZONE_FRACTION)
        if (width <= 0f || height <= 0f || zone <= 0f) return BoundaryEdgePan(0f, 0f)
        val left = ((zone - pointer.x) / zone).coerceIn(0f, 1f)
        val right = ((zone - (width - pointer.x)) / zone).coerceIn(0f, 1f)
        val top = ((zone - pointer.y) / zone).coerceIn(0f, 1f)
        val bottom = ((zone - (height - pointer.y)) / zone).coerceIn(0f, 1f)
        val maxPx = maxSpeedDpPerSecond * density
        var vx = (left - right) * maxPx
        var vy = (top - bottom) * maxPx
        val magnitude = hypot(vx, vy)
        if (magnitude > maxPx) {
            val scale = maxPx / magnitude
            vx *= scale
            vy *= scale
        }
        return BoundaryEdgePan(vx, vy)
    }

    private companion object {
        const val DEFAULT_ZONE_DP = 48f
        const val DEFAULT_MAX_SPEED_DP_PER_SECOND = 300f
        const val MAX_ZONE_FRACTION = 0.25f
    }
}
