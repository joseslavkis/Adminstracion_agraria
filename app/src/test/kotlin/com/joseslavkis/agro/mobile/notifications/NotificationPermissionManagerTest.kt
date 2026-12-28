package com.joseslavkis.agro.mobile.notifications

import android.Manifest
import android.content.Context
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationPermissionManagerTest {
    private val application = RuntimeEnvironment.getApplication()

    @BeforeTest
    fun clearPreferences() {
        application
            .getSharedPreferences(NOTIFICATION_PERMISSION_PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun readsAndPersistsTheOneTimePermissionRequestDurably() {
        val manager = NotificationPermissionManager(application)
        assertFalse(manager.requested.value)

        manager.markRequested()
        assertTrue(manager.requested.value)
        assertTrue(
            application
                .getSharedPreferences(NOTIFICATION_PERMISSION_PREFERENCES, Context.MODE_PRIVATE)
                .getBoolean("permissionRequested", false),
        )

        val restarted = NotificationPermissionManager(application)
        assertTrue(restarted.requested.value)
    }

    @Test
    fun reportsRuntimePermissionState() {
        shadowOf(application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val manager = NotificationPermissionManager(application)
        assertFalse(manager.isGranted())

        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertTrue(manager.isGranted())
    }
}
