package com.joseslavkis.agro.mobile.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import com.joseslavkis.agro.mobile.MainActivity
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidNotificationPublisherTest {
    private val application = RuntimeEnvironment.getApplication()
    private val manager = application.getSystemService(NotificationManager::class.java)
    private val publisher = AndroidNotificationPublisher(application)

    @BeforeTest
    fun resetState() {
        manager.cancelAll()
        manager.deleteNotificationChannel(TEST_CHANNEL)
        manager.deleteNotificationChannel(BLOCKED_CHANNEL)
        shadowOf(manager).setNotificationsEnabled(true)
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test
    fun createsChannelsWithTheirConfiguredMetadata() {
        publisher.createChannel(
            NotificationChannelSpec(
                id = TEST_CHANNEL,
                name = "Pruebas",
                description = "Canal de prueba",
                importance = NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )

        val channel = assertNotNull(manager.getNotificationChannel(TEST_CHANNEL))
        assertEquals("Pruebas", channel.name.toString())
        assertEquals("Canal de prueba", channel.description.toString())
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
    }

    @Test
    fun publishesReplaceableNotificationWithActionAndExplicitIntent() {
        publisher.createChannel(NotificationChannelSpec(TEST_CHANNEL, "Pruebas", "Canal de prueba"))
        val intent =
            Intent(application, MainActivity::class.java)
                .setAction(ACTION_TEST)
        val notification =
            AppNotification(
                id = NOTIFICATION_ID,
                channelId = TEST_CHANNEL,
                title = "Título",
                text = "Texto",
                actionLabel = "Abrir",
                contentIntent = intent,
                smallIconRes = android.R.drawable.ic_dialog_info,
                revision = 3,
            )

        assertTrue(publisher.canPost(TEST_CHANNEL))
        assertFalse(publisher.isActive(notification))
        assertTrue(publisher.publish(notification))
        assertTrue(publisher.isActive(notification))
        assertFalse(publisher.isActive(notification.copy(revision = 4)))
        val published = assertNotNull(shadowOf(manager).getNotification(NOTIFICATION_ID))
        assertEquals("Título", published.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Texto", published.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(listOf("Abrir"), published.actions?.map { it.title.toString() })
        assertEquals(ACTION_TEST, shadowOf(published.contentIntent).savedIntent.action)
        assertEquals(MainActivity::class.java.name, shadowOf(published.contentIntent).savedIntent.component?.className)
        assertTrue(published.flags and Notification.FLAG_AUTO_CANCEL != 0)

        val next = notification.copy(text = "Texto actualizado", revision = 4)
        assertTrue(publisher.publish(next))
        assertFalse(publisher.isActive(notification))
        assertTrue(publisher.isActive(next))
        val updated = assertNotNull(shadowOf(manager).getNotification(NOTIFICATION_ID))
        assertEquals("Texto actualizado", updated.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(1, shadowOf(manager).size())
    }

    @Test
    fun deniesPublishingWithoutPermissionChannelOrWhenCancelled() {
        publisher.createChannel(NotificationChannelSpec(TEST_CHANNEL, "Pruebas", "Canal de prueba"))
        val notification =
            AppNotification(
                id = NOTIFICATION_ID,
                channelId = TEST_CHANNEL,
                title = "Título",
                text = "Texto",
                contentIntent = Intent(application, MainActivity::class.java).setAction(ACTION_TEST),
                smallIconRes = android.R.drawable.ic_dialog_info,
            )

        assertFalse(publisher.canPost("missing-channel"))
        assertFalse(publisher.publish(notification.copy(channelId = "missing-channel")))

        shadowOf(application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(publisher.canPost(TEST_CHANNEL))
        assertFalse(publisher.publish(notification))
        assertNull(shadowOf(manager).getNotification(NOTIFICATION_ID))

        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertTrue(publisher.publish(notification))
        publisher.cancel(NOTIFICATION_ID)
        assertNull(shadowOf(manager).getNotification(NOTIFICATION_ID))
    }

    @Test
    fun refusesPublishingWhenNotificationsAreDisabledOrTheChannelIsBlocked() {
        publisher.createChannel(NotificationChannelSpec(TEST_CHANNEL, "Pruebas", "Canal de prueba"))
        val notification =
            AppNotification(
                id = NOTIFICATION_ID,
                channelId = TEST_CHANNEL,
                title = "Título",
                text = "Texto",
                contentIntent = Intent(application, MainActivity::class.java).setAction(ACTION_TEST),
                smallIconRes = android.R.drawable.ic_dialog_info,
            )

        shadowOf(manager).setNotificationsEnabled(false)
        assertFalse(publisher.canPost(TEST_CHANNEL))
        assertFalse(publisher.publish(notification))
        assertNull(shadowOf(manager).getNotification(NOTIFICATION_ID))

        shadowOf(manager).setNotificationsEnabled(true)
        publisher.createChannel(
            NotificationChannelSpec(
                id = BLOCKED_CHANNEL,
                name = "Bloqueado",
                description = "Canal desactivado",
                importance = NotificationManager.IMPORTANCE_NONE,
            ),
        )
        assertFalse(publisher.canPost(BLOCKED_CHANNEL))
        assertFalse(publisher.publish(notification.copy(channelId = BLOCKED_CHANNEL)))
        assertNull(shadowOf(manager).getNotification(NOTIFICATION_ID))
    }

    private companion object {
        const val TEST_CHANNEL = "test-channel"
        const val BLOCKED_CHANNEL = "blocked-channel"
        const val NOTIFICATION_ID = 4242
        const val ACTION_TEST = "com.joseslavkis.agro.mobile.action.TEST"
    }
}
