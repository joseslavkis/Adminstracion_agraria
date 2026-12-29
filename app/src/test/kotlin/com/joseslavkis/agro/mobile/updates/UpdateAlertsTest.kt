package com.joseslavkis.agro.mobile.updates

import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFailure
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFeed
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseSource
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateAlertState
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateAlertStore
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheck
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheckRecord
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateService
import com.joseslavkis.agro.mobile.notifications.AppNotification
import com.joseslavkis.agro.mobile.notifications.NotificationChannelSpec
import com.joseslavkis.agro.mobile.notifications.NotificationPublisher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateAlertsTest {
    private val context = RuntimeEnvironment.getApplication()
    private val dispatcher = StandardTestDispatcher()
    private val now = Instant.parse("2026-12-28T12:00:00Z")
    private val fixedClock = Clock.fixed(now, ZoneOffset.UTC)
    private var offerChanged: (UpdateNotice?) -> Unit = {}

    @Test
    fun coldForegroundCancelsAnActiveNotificationBeforeTheRefreshCompletes() =
        runTest(dispatcher) {
            val source = SuspendingReleaseSource().apply { gate = CompletableDeferred() }
            val store = InMemoryUpdateCheckStore(UpdateCheckRecord(availableUpdate = testMetadata()))
            val state = InMemoryUpdateAlertStore(UpdateAlertState(notifiedVersionCode = 3))
            val publisher = RecordingNotificationPublisher()
            publisher.publish(UpdateNotificationFactory(context).create("1.1.0", 3L))
            val monitor = monitorFor(source, store)
            alertsFor(monitor, state, MutableStateFlow(true), publisher, backgroundScope)
            val refresh = launch { monitor.check(automatic = true) }
            runCurrent()
            assertEquals(1, source.calls)
            refresh.cancel()
            runCurrent()
            assertTrue(UPDATE_NOTIFICATION_ID in publisher.cancelled)
        }

    @Test
    fun recoveredInvalidationClearsOfferBeforeTheNextManualRefresh() =
        runTest(dispatcher) {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease())))
            val store = InMemoryUpdateCheckStore()
            val publisher = RecordingNotificationPublisher()
            val foreground = MutableStateFlow(true)
            val monitor = monitorFor(source, store)
            val alerts = alertsFor(monitor, InMemoryUpdateAlertStore(), foreground, publisher, backgroundScope)
            monitor.check(automatic = true)
            runCurrent()
            source.feed = ReleaseFeed.Published(emptyList())
            store.failWrites = true
            monitor.check(automatic = false)
            runCurrent()
            store.failWrites = false
            source.gate = CompletableDeferred()
            val next = launch { monitor.check(automatic = false) }
            runCurrent()
            assertEquals(3, source.calls)
            assertNull(store.record.availableUpdate)
            next.cancel()
            runCurrent()
            foreground.value = false
            runCurrent()
            assertNull(alerts.notice.value)
            assertTrue(publisher.published.isEmpty())
        }

    @Test
    fun failedInvalidationNeverLeavesAnObsoleteNotification() =
        runTest(dispatcher) {
            val obsoleteFeeds =
                listOf(
                    ReleaseFeed.Published(emptyList()),
                    ReleaseFeed.Published(listOf(testRelease().copy(metadata = null))),
                    ReleaseFeed.Published(listOf(testRelease(testMetadata(minSdk = 35)))),
                )
            for (feed in obsoleteFeeds) {
                for (initiallyForeground in listOf(true, false)) {
                    val store = InMemoryUpdateCheckStore()
                    val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease())))
                    val publisher = RecordingNotificationPublisher()
                    val foreground = MutableStateFlow(initiallyForeground)
                    val monitor = monitorFor(source, store)
                    val alerts = alertsFor(monitor, InMemoryUpdateAlertStore(), foreground, publisher, backgroundScope)
                    monitor.check(automatic = true)
                    runCurrent()
                    source.feed = feed
                    store.failWrites = true
                    monitor.check(automatic = false)
                    runCurrent()

                    foreground.value = false
                    runCurrent()
                    assertNull(alerts.notice.value)
                    assertEquals(0, publisher.published.size - publisher.cancelled.size)
                    assertEquals(testMetadata(), store.record.availableUpdate)
                }
            }
        }

    @Test
    fun backgroundDetectionPostsOncePerVersionAndAllowsANewerVersion() =
        runTest(dispatcher) {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata()))))
            val checkStore = InMemoryUpdateCheckStore()
            val alertStore = InMemoryUpdateAlertStore()
            val foreground = MutableStateFlow(false)
            val publisher = RecordingNotificationPublisher()
            val monitor = monitorFor(source, checkStore)
            val alerts = alertsFor(monitor, alertStore, foreground, publisher, backgroundScope)
            runCurrent()

            assertEquals(UpdateCheck.Available(testMetadata()), monitor.check(automatic = true))

            assertEquals(1, publisher.published.size)
            assertEquals("Ya está disponible Agro 1.1.0.", publisher.published.single().text)
            assertEquals(3L, alertStore.state.notifiedVersionCode)
            assertEquals(UpdateNotice("0.1.0", 2, testMetadata()), alerts.notice.value)

            source.feed =
                ReleaseFeed.Published(
                    listOf(testRelease(testMetadata(versionName = "1.2.0", versionCode = 4))),
                )
            assertEquals(
                UpdateCheck.Available(testMetadata(versionName = "1.2.0", versionCode = 4)),
                monitor.check(automatic = false),
            )
            runCurrent()

            assertEquals(2, publisher.published.size)
            assertEquals("Ya está disponible Agro 1.2.0.", publisher.published.last().text)
            assertEquals(4L, alertStore.state.notifiedVersionCode)
        }

    @Test
    fun persistedNotifiedVersionPreventsRepeatedNotificationAfterProcessRestart() =
        runTest(dispatcher) {
            val alertStore = InMemoryUpdateAlertStore(UpdateAlertState(notifiedVersionCode = 3))
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata()))))
            val foreground = MutableStateFlow(false)
            val publisher = RecordingNotificationPublisher()
            val monitor = monitorFor(source, InMemoryUpdateCheckStore())
            alertsFor(monitor, alertStore, foreground, publisher, backgroundScope)
            runCurrent()

            assertEquals(UpdateCheck.Available(testMetadata()), monitor.check(automatic = true))
            runCurrent()

            assertTrue(publisher.published.isEmpty())
            assertEquals(3L, alertStore.state.notifiedVersionCode)
        }

    @Test
    fun activeNotificationIsRecordedWithoutPostingAgainAfterAnInterruptedWrite() =
        runTest(dispatcher) {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata()))))
            val checkStore = InMemoryUpdateCheckStore()
            val failedStore = InMemoryUpdateAlertStore().apply { failWrites = true }
            val publisher = RecordingNotificationPublisher()
            val monitor = monitorFor(source, checkStore)
            alertsFor(monitor, failedStore, MutableStateFlow(false), publisher, backgroundScope)
            runCurrent()

            assertEquals(UpdateCheck.Available(testMetadata()), monitor.check(automatic = true))
            assertEquals(1, publisher.published.size)
            assertNull(failedStore.state.notifiedVersionCode)

            val restartedStore = InMemoryUpdateAlertStore()
            val restartedMonitor = monitorFor(source, checkStore)
            alertsFor(restartedMonitor, restartedStore, MutableStateFlow(false), publisher, backgroundScope)
            runCurrent()

            assertNull(restartedMonitor.check(automatic = true))
            assertEquals(1, source.calls)
            assertEquals(1, publisher.published.size)
            assertEquals(3L, restartedStore.state.notifiedVersionCode)
        }

    @Test
    fun freshTransientFailureProducesNoNoticeOrNotification() =
        runTest(dispatcher) {
            val source = SuspendingReleaseSource(ReleaseFeed.Failed(ReleaseFailure.OFFLINE))
            val alertStore = InMemoryUpdateAlertStore()
            val foreground = MutableStateFlow(true)
            val publisher = RecordingNotificationPublisher()
            val monitor = monitorFor(source, InMemoryUpdateCheckStore())
            val alerts = alertsFor(monitor, alertStore, foreground, publisher, backgroundScope)
            runCurrent()

            assertEquals(UpdateCheck.Unavailable(ReleaseFailure.OFFLINE), monitor.check(automatic = true))
            runCurrent()

            assertNull(alerts.notice.value)
            assertTrue(publisher.published.isEmpty())
            assertNull(alertStore.state.notifiedVersionCode)
        }

    @Test
    fun foregroundDetectionShowsNoticeWithoutPostingANativeNotification() =
        runTest(dispatcher) {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata()))))
            val alertStore = InMemoryUpdateAlertStore()
            val foreground = MutableStateFlow(true)
            val publisher = RecordingNotificationPublisher()
            val monitor = monitorFor(source, InMemoryUpdateCheckStore())
            val alerts = alertsFor(monitor, alertStore, foreground, publisher, backgroundScope)
            runCurrent()

            assertEquals(UpdateCheck.Available(testMetadata()), monitor.check(automatic = true))
            runCurrent()
            assertTrue(publisher.published.isEmpty())
            assertNull(alertStore.state.notifiedVersionCode)
            assertEquals(UpdateNotice("0.1.0", 2, testMetadata()), alerts.notice.value)

            foreground.value = false
            runCurrent()
            assertEquals(1, publisher.published.size)
            assertEquals(3L, alertStore.state.notifiedVersionCode)
            foreground.value = true
            runCurrent()
            foreground.value = false
            runCurrent()
            assertEquals(1, publisher.published.size)
        }

    @Test
    fun restoredOfferPostsWithoutAnotherRequestWhenTheProcessStartsInBackground() =
        runTest(dispatcher) {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(emptyList()))
            val checkStore =
                InMemoryUpdateCheckStore(
                    UpdateCheckRecord(lastAutomaticCheckAt = now, availableUpdate = testMetadata()),
                )
            val alertStore = InMemoryUpdateAlertStore()
            val publisher = RecordingNotificationPublisher()
            val monitor = monitorFor(source, checkStore)
            val alerts = alertsFor(monitor, alertStore, MutableStateFlow(false), publisher, backgroundScope)
            runCurrent()

            assertNull(monitor.check(automatic = true))
            assertEquals(0, source.calls)
            assertEquals(testMetadata(), alerts.notice.value?.available)
            assertEquals(1, publisher.published.size)
            assertEquals(3L, alertStore.state.notifiedVersionCode)
        }

    @Test
    fun checkFinishingAfterMovingToBackgroundPostsNativeNotification() =
        runTest(dispatcher) {
            val gate = CompletableDeferred<Unit>()
            val source =
                SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata())))).apply {
                    this.gate = gate
                }
            val alertStore = InMemoryUpdateAlertStore()
            val foreground = MutableStateFlow(true)
            val publisher = RecordingNotificationPublisher()
            val monitor = monitorFor(source, InMemoryUpdateCheckStore())
            val alerts = alertsFor(monitor, alertStore, foreground, publisher, backgroundScope)
            runCurrent()

            val check = launch { monitor.check(automatic = true) }
            runCurrent()
            assertEquals(UpdateStatus.Checking, monitor.status.value)
            foreground.value = false
            runCurrent()
            gate.complete(Unit)
            runCurrent()
            check.join()

            assertEquals(1, publisher.published.size)
            assertEquals("Ya está disponible Agro 1.1.0.", publisher.published.single().text)
            assertEquals(3L, alertStore.state.notifiedVersionCode)
            assertEquals(UpdateNotice("0.1.0", 2, testMetadata()), alerts.notice.value)
        }

    @Test
    fun returningToForegroundCancelsTheNativeNotificationWhileKeepingNotice() =
        runTest(dispatcher) {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata()))))
            val alertStore = InMemoryUpdateAlertStore()
            val foreground = MutableStateFlow(false)
            val publisher = RecordingNotificationPublisher()
            val monitor = monitorFor(source, InMemoryUpdateCheckStore())
            val alerts = alertsFor(monitor, alertStore, foreground, publisher, backgroundScope)
            runCurrent()

            monitor.check(automatic = true)
            runCurrent()
            assertEquals(1, publisher.published.size)
            assertTrue(publisher.cancelled.isEmpty())

            foreground.value = true
            runCurrent()

            assertEquals(listOf(UPDATE_NOTIFICATION_ID), publisher.cancelled)
            assertEquals(UpdateNotice("0.1.0", 2, testMetadata()), alerts.notice.value)
            assertEquals(1, publisher.published.size)
        }

    @Test
    fun transientFailureKeepsOfferAndActiveNotificationUntilTheOfferBecomesInvalid() =
        runTest(dispatcher) {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata()))))
            val alertStore = InMemoryUpdateAlertStore()
            val foreground = MutableStateFlow(false)
            val publisher = RecordingNotificationPublisher()
            val monitor = monitorFor(source, InMemoryUpdateCheckStore())
            val alerts = alertsFor(monitor, alertStore, foreground, publisher, backgroundScope)
            runCurrent()

            monitor.check(automatic = true)
            runCurrent()
            assertEquals(1, publisher.published.size)
            assertTrue(publisher.cancelled.isEmpty())

            source.feed = ReleaseFeed.Failed(ReleaseFailure.OFFLINE)
            monitor.check(automatic = false)
            runCurrent()
            assertEquals(1, publisher.published.size)
            assertTrue(publisher.cancelled.isEmpty())
            assertEquals(UpdateNotice("0.1.0", 2, testMetadata()), alerts.notice.value)
            assertEquals(3L, alertStore.state.notifiedVersionCode)

            source.feed = ReleaseFeed.Published(emptyList())
            monitor.check(automatic = false)
            runCurrent()
            assertEquals(listOf(UPDATE_NOTIFICATION_ID), publisher.cancelled)
            assertNull(alerts.notice.value)
            assertEquals(3L, alertStore.state.notifiedVersionCode)
        }

    @Test
    fun upToDateInvalidAndIncompatibleResultsCancelTheObsoleteNotification() =
        runTest(dispatcher) {
            val obsoleteFeeds =
                listOf(
                    ReleaseFeed.Published(emptyList()),
                    ReleaseFeed.Published(listOf(testRelease().copy(metadata = null))),
                    ReleaseFeed.Published(listOf(testRelease(testMetadata(minSdk = 35)))),
                )
            for (feed in obsoleteFeeds) {
                val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata()))))
                val alertStore = InMemoryUpdateAlertStore()
                val foreground = MutableStateFlow(false)
                val publisher = RecordingNotificationPublisher()
                val monitor = monitorFor(source, InMemoryUpdateCheckStore())
                val alerts = alertsFor(monitor, alertStore, foreground, publisher, backgroundScope)
                runCurrent()
                monitor.check(automatic = true)
                runCurrent()
                assertEquals(1, publisher.published.size)

                source.feed = feed
                monitor.check(automatic = false)
                runCurrent()

                assertTrue(publisher.cancelled.contains(UPDATE_NOTIFICATION_ID))
                assertNull(alerts.notice.value)
                assertEquals(3L, alertStore.state.notifiedVersionCode)
            }
        }

    @Test
    fun dismissedNoticePersistsPerVersionWithoutRemovingTheAvailableOffer() =
        runTest(dispatcher) {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata()))))
            val checkStore = InMemoryUpdateCheckStore()
            val alertStore = InMemoryUpdateAlertStore()
            val foreground = MutableStateFlow(true)
            val publisher = RecordingNotificationPublisher()
            val monitor = monitorFor(source, checkStore)
            val alerts = alertsFor(monitor, alertStore, foreground, publisher, backgroundScope)
            runCurrent()
            monitor.check(automatic = true)
            runCurrent()
            assertNotNull(alerts.notice.value)

            alerts.dismiss()
            assertNull(alerts.notice.value)
            assertEquals(3L, alertStore.state.dismissedNoticeVersionCode)
            runCurrent()
            assertEquals(UpdateStatus.Checked(UpdateCheck.Available(testMetadata())), monitor.status.value)
            assertEquals(UpdateNotice("0.1.0", 2, testMetadata()), monitor.notice.value)

            val restartedAlerts = alertsFor(monitor, alertStore, foreground, publisher, backgroundScope)
            runCurrent()
            assertNull(restartedAlerts.notice.value)

            foreground.value = false
            runCurrent()
            source.feed = ReleaseFeed.Published(listOf(testRelease(testMetadata())))
            monitor.check(automatic = false)
            runCurrent()
            assertTrue(publisher.published.isEmpty())

            val newer = testMetadata(versionName = "1.2.0", versionCode = 4)
            source.feed = ReleaseFeed.Published(listOf(testRelease(newer)))
            monitor.check(automatic = false)
            runCurrent()
            assertEquals(1, publisher.published.size)
            assertEquals("Ya está disponible Agro 1.2.0.", publisher.published.single().text)
            assertEquals(UpdateNotice("0.1.0", 2, newer), restartedAlerts.notice.value)
            assertEquals(4L, alertStore.state.notifiedVersionCode)
        }

    @Test
    fun deniedPermissionKeepsInAppNoticeAndAllowsLaterDelivery() =
        runTest(dispatcher) {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata()))))
            val alertStore = InMemoryUpdateAlertStore()
            val foreground = MutableStateFlow(false)
            val publisher = RecordingNotificationPublisher(canPost = false)
            val monitor = monitorFor(source, InMemoryUpdateCheckStore())
            val alerts = alertsFor(monitor, alertStore, foreground, publisher, backgroundScope)
            runCurrent()

            monitor.check(automatic = true)
            runCurrent()

            assertTrue(publisher.published.isEmpty())
            assertNull(alertStore.state.notifiedVersionCode)
            assertEquals(UpdateNotice("0.1.0", 2, testMetadata()), alerts.notice.value)
            assertEquals(UpdateStatus.Checked(UpdateCheck.Available(testMetadata())), monitor.status.value)

            foreground.value = true
            runCurrent()
            publisher.canPost = true
            foreground.value = false
            runCurrent()
            assertEquals(1, publisher.published.size)
            assertEquals(3L, alertStore.state.notifiedVersionCode)
            assertEquals(1, source.calls)
        }

    @Test
    fun revokedPermissionOrDisabledChannelCancelsTheNotificationWithoutMarkingTheNewerVersion() =
        runTest(dispatcher) {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata()))))
            val alertStore = InMemoryUpdateAlertStore()
            val foreground = MutableStateFlow(false)
            val publisher = RecordingNotificationPublisher()
            val monitor = monitorFor(source, InMemoryUpdateCheckStore())
            alertsFor(monitor, alertStore, foreground, publisher, backgroundScope)
            runCurrent()
            monitor.check(automatic = true)
            runCurrent()
            assertEquals(1, publisher.published.size)
            assertEquals(3L, alertStore.state.notifiedVersionCode)

            publisher.canPost = false
            assertNull(monitor.check(automatic = true))
            assertEquals(1, source.calls)
            assertTrue(publisher.cancelled.contains(UPDATE_NOTIFICATION_ID))

            val newer = testMetadata(versionName = "1.2.0", versionCode = 4)
            source.feed = ReleaseFeed.Published(listOf(testRelease(newer)))
            monitor.check(automatic = false)
            runCurrent()

            assertEquals(1, publisher.published.size)
            assertTrue(publisher.cancelled.contains(UPDATE_NOTIFICATION_ID))
            assertEquals(3L, alertStore.state.notifiedVersionCode)

            publisher.canPost = true
            monitor.check(automatic = false)
            runCurrent()
            assertEquals(2, publisher.published.size)
            assertEquals("Ya está disponible Agro 1.2.0.", publisher.published.last().text)
            assertEquals(4L, alertStore.state.notifiedVersionCode)
        }

    @Test
    fun installedVersionClearsRestoredOfferAndCancelsNotificationInForeground() =
        runTest(dispatcher) {
            val checkStore =
                InMemoryUpdateCheckStore(
                    UpdateCheckRecord(lastAutomaticCheckAt = now, availableUpdate = testMetadata()),
                )
            val installed = InstalledVersion("1.1.0", testInstalledApp().copy(versionCode = 3L))
            val source = SuspendingReleaseSource(ReleaseFeed.Published(emptyList()))
            val alertStore = InMemoryUpdateAlertStore(UpdateAlertState(notifiedVersionCode = 3))
            val foreground = MutableStateFlow(true)
            val existing = UpdateNotificationFactory(context).create("1.1.0", 3L)
            val publisher = RecordingNotificationPublisher(initialNotification = existing)
            val monitor = monitorFor(source, checkStore, installed)
            val alerts = alertsFor(monitor, alertStore, foreground, publisher, backgroundScope)
            runCurrent()

            assertNull(monitor.check(automatic = true))
            runCurrent()

            assertEquals(UpdateStatus.Checked(UpdateCheck.UpToDate), monitor.status.value)
            assertNull(checkStore.record.availableUpdate)
            assertNull(alerts.notice.value)
            assertTrue(publisher.cancelled.contains(UPDATE_NOTIFICATION_ID))
            assertTrue(publisher.published.isEmpty())
        }

    private fun TestScope.alertsFor(
        monitor: UpdateMonitor,
        alertStore: UpdateAlertStore,
        foreground: MutableStateFlow<Boolean>,
        publisher: NotificationPublisher,
        scope: CoroutineScope,
    ): UpdateAlerts =
        UpdateAlerts(
            storeProvider = { alertStore },
            notifications = publisher,
            foreground = foreground,
            notificationFactory = UpdateNotificationFactory(context),
            scope = scope,
        ).also {
            offerChanged = it::onOfferChanged
            monitor.notice.value?.let(it::onOfferChanged)
        }

    private fun monitorFor(
        source: ReleaseSource,
        store: InMemoryUpdateCheckStore,
        installed: InstalledVersion? = testInstalledVersion(),
    ): UpdateMonitor =
        UpdateMonitor(
            dependenciesProvider = { testDependencies(service = UpdateService(source), installed = installed) },
            storeProvider = { store },
            checkDispatcher = dispatcher,
            clock = fixedClock,
            onOfferChanged = { offerChanged(it) },
        )

    private class InMemoryUpdateAlertStore(
        var state: UpdateAlertState = UpdateAlertState(),
    ) : UpdateAlertStore {
        val writes = mutableListOf<UpdateAlertState>()
        var failWrites = false

        override fun readAlertState(): UpdateAlertState = state

        override fun writeAlertState(state: UpdateAlertState) {
            if (failWrites) throw java.io.IOException("Test preference write failed")
            this.state = state
            writes += state
        }
    }

    private class RecordingNotificationPublisher(
        var canPost: Boolean = true,
        initialNotification: AppNotification? = null,
    ) : NotificationPublisher {
        val published = mutableListOf<AppNotification>()
        val cancelled = mutableListOf<Int>()
        private var active: AppNotification? = initialNotification

        override fun createChannel(spec: NotificationChannelSpec): Unit = Unit

        override fun canPost(channelId: String): Boolean = canPost

        override fun isActive(notification: AppNotification): Boolean =
            active?.let { it.id == notification.id && it.revision == notification.revision } == true

        override fun publish(notification: AppNotification): Boolean {
            if (!canPost) return false
            published += notification
            active = notification
            return true
        }

        override fun cancel(notificationId: Int) {
            if (active?.id == notificationId) {
                cancelled += notificationId
                active = null
            }
        }
    }
}
