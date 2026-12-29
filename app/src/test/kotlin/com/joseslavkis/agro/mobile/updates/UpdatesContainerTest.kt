package com.joseslavkis.agro.mobile.updates

import android.Manifest
import android.content.pm.ApplicationInfo
import com.joseslavkis.agro.mobile.AgroContainer
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.notifications.ForegroundTracker
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdatesContainerTest {
    @Test
    fun debugContainerDisablesOfficialFeedAndReleaseContainerEnablesConfiguredRepository() {
        val context = RuntimeEnvironment.getApplication()
        val originalFlags = context.applicationInfo.flags
        try {
            context.applicationInfo.flags = originalFlags or ApplicationInfo.FLAG_DEBUGGABLE
            val debugRuntime = UpdateRuntime(context, ForegroundTracker(context))
            assertNull(AgroContainer(context, debugRuntime).updateDependencies.service)

            context.applicationInfo.flags = originalFlags and ApplicationInfo.FLAG_DEBUGGABLE.inv()
            val container = AgroContainer(context, UpdateRuntime(context, ForegroundTracker(context)))
            assertNotNull(container.updateDependencies.service)
            assertSame(container.updateMonitor, container.updateMonitor)
            assertEquals(UpdateStatus.Idle, container.updateMonitor.status.value)
            assertEquals(UPDATE_REPOSITORY, context.getString(R.string.update_repository))
        } finally {
            context.applicationInfo.flags = originalFlags
        }
    }

    @Test
    fun updateNotificationAvailabilityTracksRuntimePermission() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val container = AgroContainer(context)
        assertFalse(container.areUpdateNotificationsAvailable())

        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertTrue(container.areUpdateNotificationsAvailable())
    }
}
