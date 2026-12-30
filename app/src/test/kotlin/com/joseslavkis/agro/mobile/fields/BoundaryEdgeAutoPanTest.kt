package com.joseslavkis.agro.mobile.fields

import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BoundaryEdgeAutoPanTest {
    private val density = 2f
    private val autoPan = BoundaryEdgeAutoPan(density = density)
    private val width = 1000f
    private val height = 1000f

    @Test
    fun interiorOutsideTheZoneNeverPans() {
        val velocity = velocityAt(width / 2f, height / 2f)
        assertEquals(0f, velocity.x, 0f)
        assertEquals(0f, velocity.y, 0f)
        assertFalse(velocity.isActive)
    }

    @Test
    fun speedRampsLinearlyFromZeroAtTheZoneBoundaryWithoutHysteresis() {
        // Pure function of pointer and viewport: the same position yields the same velocity regardless of approach.
        assertEquals(0f, velocityAt(96f, height / 2f).x, 0f)
        assertClose(BoundaryEdgePan(150f, 0f), velocityAt(72f, height / 2f))
        assertClose(BoundaryEdgePan(300f, 0f), velocityAt(48f, height / 2f))
        assertClose(BoundaryEdgePan(450f, 0f), velocityAt(24f, height / 2f))
        assertTrue(velocityAt(24f, height / 2f).x > velocityAt(48f, height / 2f).x)
        assertTrue(velocityAt(48f, height / 2f).x > velocityAt(72f, height / 2f).x)
    }

    @Test
    fun eachEdgeReachesFullSpeedAtOrPastTheEdgeAndPointsInward() {
        assertClose(BoundaryEdgePan(600f, 0f), velocityAt(0f, height / 2f))
        assertClose(BoundaryEdgePan(600f, 0f), velocityAt(-20f, height / 2f))
        assertClose(BoundaryEdgePan(-600f, 0f), velocityAt(width, height / 2f))
        assertClose(BoundaryEdgePan(-600f, 0f), velocityAt(width + 20f, height / 2f))
        assertClose(BoundaryEdgePan(0f, 600f), velocityAt(width / 2f, 0f))
        assertClose(BoundaryEdgePan(0f, 600f), velocityAt(width / 2f, -20f))
        assertClose(BoundaryEdgePan(0f, -600f), velocityAt(width / 2f, height))
        assertClose(BoundaryEdgePan(0f, -600f), velocityAt(width / 2f, height + 20f))
    }

    @Test
    fun cornersAllowDiagonalPanCappedAtTheMaximumSpeed() {
        val topLeft = velocityAt(10f, 10f)
        assertTrue(topLeft.x > 0f && topLeft.y > 0f)
        assertEquals(topLeft.x, topLeft.y, 0.01f)
        assertEquals(600f, hypot(topLeft.x, topLeft.y), 0.1f)

        val topRight = velocityAt(width - 10f, 10f)
        assertTrue(topRight.x < 0f && topRight.y > 0f)
        assertEquals(600f, hypot(topRight.x, topRight.y), 0.1f)

        val bottomLeft = velocityAt(10f, height - 10f)
        assertTrue(bottomLeft.x > 0f && bottomLeft.y < 0f)
        assertEquals(600f, hypot(bottomLeft.x, bottomLeft.y), 0.1f)

        val bottomRight = velocityAt(width - 10f, height - 10f)
        assertTrue(bottomRight.x < 0f && bottomRight.y < 0f)
        assertEquals(600f, hypot(bottomRight.x, bottomRight.y), 0.1f)
    }

    @Test
    fun asymmetricCornerKeepsDirectionButCapsTheDiagonalMagnitude() {
        // Raw components would be (600, 300); the cap scales both down to keep the speed bounded.
        val velocity = velocityAt(0f, 48f)
        assertTrue(velocity.x > 0f && velocity.y > 0f)
        assertEquals(600f, hypot(velocity.x, velocity.y), 0.1f)
        assertTrue(velocity.x > velocity.y)
    }

    @Test
    fun densityScalesZoneAndMaximumSpeedTogether() {
        val expectations = listOf(1f to 150f, 2f to 300f, 3f to 450f)
        expectations.forEach { (displayDensity, expectedX) ->
            val pan = BoundaryEdgeAutoPan(density = displayDensity)
            val viewport = 1000f * displayDensity
            val pointer = BoundaryScreenPoint(24f * displayDensity, 500f * displayDensity)
            assertEquals(expectedX, pan.velocity(pointer, viewport, viewport).x, 0.01f)
            val boundary = BoundaryScreenPoint(48f * displayDensity, 500f * displayDensity)
            assertEquals(0f, pan.velocity(boundary, viewport, viewport).x, 0f)
        }
    }

    @Test
    fun smallViewportClampsTheZoneToAQuarterOfItsShortestSide() {
        val dense = BoundaryEdgeAutoPan(density = 3f)
        assertEquals(0f, dense.velocity(BoundaryScreenPoint(50f, 50f), 100f, 100f).x, 0f)
        assertEquals(0f, dense.velocity(BoundaryScreenPoint(25f, 50f), 100f, 100f).x, 0f)
        assertEquals(36f, dense.velocity(BoundaryScreenPoint(24f, 50f), 100f, 100f).x, 0.001f)

        // On a wide viewport the height is the shortest side, so the clamped zone is 25 px on y.
        assertEquals(0f, dense.velocity(BoundaryScreenPoint(100f, 50f), 200f, 100f).y, 0f)
        assertEquals(0f, dense.velocity(BoundaryScreenPoint(100f, 25f), 200f, 100f).y, 0f)
        assertEquals(180f, dense.velocity(BoundaryScreenPoint(100f, 20f), 200f, 100f).y, 0.001f)
    }

    @Test
    fun invalidViewportProducesNoVelocity() {
        val pointer = BoundaryScreenPoint(0f, 0f)
        assertFalse(autoPan.velocity(pointer, 0f, 100f).isActive)
        assertFalse(autoPan.velocity(pointer, 100f, 0f).isActive)
        assertFalse(autoPan.velocity(pointer, -100f, -100f).isActive)
        assertFalse(BoundaryEdgeAutoPan(density = 0f).velocity(pointer, width, height).isActive)
    }

    @Test
    fun frameRateDoesNotChangeDisplacementOverTheSameElapsedTime() {
        val pointer = BoundaryScreenPoint(10f, 10f)
        val at60Hz = integrate(pointer, hz = 60, seconds = 0.5f)
        val at120Hz = integrate(pointer, hz = 120, seconds = 0.5f)
        assertTrue(at60Hz.x > 0f && at60Hz.y > 0f)
        assertEquals(at60Hz.x, at120Hz.x, 0.05f)
        assertEquals(at60Hz.y, at120Hz.y, 0.05f)
    }

    @Test
    fun stationaryPointerKeepsProducingTheSameVelocityEveryFrame() {
        val pointer = BoundaryScreenPoint(4f, height / 2f)
        val first = autoPan.velocity(pointer, width, height)
        assertTrue(first.isActive)
        var displacement = 0f
        val dt = 1f / 60f
        repeat(120) {
            val velocity = autoPan.velocity(pointer, width, height)
            assertEquals(first, velocity)
            displacement += velocity.x * dt
        }
        assertEquals(first.x * 2f, displacement, 0.01f)
    }

    private fun velocityAt(
        x: Float,
        y: Float,
    ): BoundaryEdgePan = autoPan.velocity(BoundaryScreenPoint(x, y), width, height)

    private fun integrate(
        pointer: BoundaryScreenPoint,
        hz: Int,
        seconds: Float,
    ): BoundaryEdgePan {
        val dt = 1f / hz
        var x = 0f
        var y = 0f
        repeat((seconds * hz).toInt()) {
            val velocity = autoPan.velocity(pointer, width, height)
            x += velocity.x * dt
            y += velocity.y * dt
        }
        return BoundaryEdgePan(x, y)
    }

    private fun assertClose(
        expected: BoundaryEdgePan,
        actual: BoundaryEdgePan,
    ) {
        assertEquals(expected.x, actual.x, 0.01f)
        assertEquals(expected.y, actual.y, 0.01f)
    }
}
