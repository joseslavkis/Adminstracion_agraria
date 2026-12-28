package com.joseslavkis.agro.mobile.updates

import android.content.pm.ApplicationInfo
import com.joseslavkis.agro.mobile.AgroContainer
import com.joseslavkis.agro.mobile.R
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdatesContainerTest {
    @Test
    fun debugContainerDisablesOfficialFeedAndReleaseContainerEnablesConfiguredRepository() {
        val context = RuntimeEnvironment.getApplication()
        val originalFlags = context.applicationInfo.flags
        try {
            context.applicationInfo.flags = originalFlags or ApplicationInfo.FLAG_DEBUGGABLE
            assertNull(AgroContainer(context).updateDependencies.service)

            context.applicationInfo.flags = originalFlags and ApplicationInfo.FLAG_DEBUGGABLE.inv()
            val container = AgroContainer(context)
            assertNotNull(container.updateDependencies.service)
            assertSame(container.updateMonitor, container.updateMonitor)
            assertEquals(UpdateStatus.Idle, container.updateMonitor.status.value)
            assertEquals(UPDATE_REPOSITORY, context.getString(R.string.update_repository))
        } finally {
            context.applicationInfo.flags = originalFlags
        }
    }
}
