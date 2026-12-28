package com.joseslavkis.agro.mobile.notifications

import androidx.activity.ComponentActivity
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ForegroundTrackerTest {
    @Test
    fun tracksStartedActivitiesAndReportsBackgroundAfterStop() {
        val tracker = ForegroundTracker(RuntimeEnvironment.getApplication())
        assertFalse(tracker.isForeground.value)

        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        assertTrue(tracker.isForeground.value)

        controller.pause().stop()
        assertFalse(tracker.isForeground.value)

        controller.start().resume()
        assertTrue(tracker.isForeground.value)

        controller.pause().stop().destroy()
        assertFalse(tracker.isForeground.value)
    }

    @Test
    fun configurationRecreationDoesNotReportBackground() {
        val tracker = ForegroundTracker(RuntimeEnvironment.getApplication())
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        assertTrue(tracker.isForeground.value)

        controller.recreate()

        assertTrue(tracker.isForeground.value)
    }
}
