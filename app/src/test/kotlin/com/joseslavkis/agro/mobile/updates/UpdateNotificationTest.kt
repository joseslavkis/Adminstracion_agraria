package com.joseslavkis.agro.mobile.updates

import android.app.NotificationManager
import android.content.Intent
import com.joseslavkis.agro.mobile.MainActivity
import com.joseslavkis.agro.mobile.R
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateNotificationTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun applicationCreatesTheUpdatesNotificationChannel() {
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = assertNotNull(manager.getNotificationChannel(UPDATE_NOTIFICATION_CHANNEL_ID))
        assertEquals(context.getString(R.string.updates_notification_channel_name), channel.name.toString())
        assertEquals(
            context.getString(R.string.updates_notification_channel_description),
            channel.description.toString(),
        )
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
    }

    @Test
    fun buildsTheUpdateNotificationWithTheExpectedContentAndUpdatesIntent() {
        val notification = UpdateNotificationFactory(context).create("1.2.3", versionCode = 4)
        assertEquals(4L, notification.revision)

        assertEquals(UPDATE_NOTIFICATION_ID, notification.id)
        assertEquals(UPDATE_NOTIFICATION_CHANNEL_ID, notification.channelId)
        assertEquals("Nueva actualización disponible.", notification.title)
        assertEquals("Ya está disponible Agro 1.2.3.", notification.text)
        assertEquals("Ver actualización", notification.actionLabel)
        assertEquals(R.drawable.ic_update_notification, notification.smallIconRes)
        assertEquals(MainActivity::class.java.name, notification.contentIntent.component?.className)
        assertTrue(OpenUpdatesIntentGate().consume(notification.contentIntent))
        assertEquals(ACTION_OPEN_UPDATES, notification.contentIntent.action)
        assertNotNull(notification.contentIntent.openUpdatesToken())
        assertTrue(notification.contentIntent.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP != 0)
        assertTrue(notification.contentIntent.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
        assertTrue(updateNotificationChannel(context).name.isNotBlank())
    }

    @Test
    fun openUpdatesGateConsumesEachDeliveryOnlyOnceAndSurvivesStateRestore() {
        val gate = OpenUpdatesIntentGate()
        val first = openUpdatesIntent(context)
        val firstToken = assertNotNull(first.openUpdatesToken())
        assertTrue(gate.consume(first))
        assertFalse(gate.consume(first))

        val restored = OpenUpdatesIntentGate().apply { restore(gate.savedToken()) }
        assertFalse(restored.consume(first))
        val second = openUpdatesIntent(context)
        assertNotEquals(firstToken, second.openUpdatesToken())
        assertTrue(restored.consume(second))
        assertFalse(restored.consume(second))
        assertTrue(restored.consume(openUpdatesIntent(context)))

        assertFalse(gate.consume(Intent(context, MainActivity::class.java)))
        val unrelated = Intent(context, MainActivity::class.java).setAction("other")
        assertFalse(gate.consume(unrelated))
        assertEquals("other", unrelated.action)
        val tokenless = Intent(context, MainActivity::class.java).setAction(ACTION_OPEN_UPDATES)
        assertTrue(OpenUpdatesIntentGate().consume(tokenless))
    }
}
