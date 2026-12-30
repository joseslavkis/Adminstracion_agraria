package com.joseslavkis.agro.mobile.updates

import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFailure
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFeed
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseSource
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateChannel
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheck
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheckPolicy
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheckRecord
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateMonitorTest {
    private val now = Instant.parse("2026-12-28T12:00:00Z")
    private val fixedClock = Clock.fixed(now, ZoneOffset.UTC)

    @Test
    fun newerValidatedOfferSurvivesAnOlderStableResponseAndOfflineRestart() =
        runTest {
            val older = testMetadata(versionName = "1.9.0", versionCode = 3)
            val newer = testMetadata(versionName = "1.10.0", versionCode = 4)
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(older))))
            val store = InMemoryUpdateCheckStore()
            val monitor = monitorFor(source, store, fixedClock)

            assertEquals(UpdateCheck.Available(older), monitor.check(automatic = false))
            source.feed = ReleaseFeed.Published(listOf(testRelease(newer)))
            assertEquals(UpdateCheck.Available(newer), monitor.check(automatic = false))
            source.feed = ReleaseFeed.Published(listOf(testRelease(older)))
            assertEquals(UpdateCheck.Available(newer), monitor.check(automatic = false))
            assertEquals(UpdateStatus.Checked(UpdateCheck.Available(newer)), monitor.status.value)
            assertEquals(newer, monitor.notice.value?.available)
            assertEquals(newer, store.record.availableUpdate)

            source.feed = ReleaseFeed.Failed(ReleaseFailure.OFFLINE)
            val restarted = monitorFor(source, store, fixedClock)
            assertTrue(restarted.restore())
            assertEquals(UpdateCheck.Unavailable(ReleaseFailure.OFFLINE), restarted.check(automatic = false))
            assertEquals(newer, restarted.notice.value?.available)
            assertEquals(newer, store.record.availableUpdate)
        }

    @Test
    fun automaticCheckUsesStableChannelAndBuildsNoticeOnlyForNewerRelease() =
        runTest {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata()))))
            val store = InMemoryUpdateCheckStore()
            val monitor = monitorFor(source, store, fixedClock)

            assertEquals(UpdateStatus.Idle, monitor.status.value)
            assertNull(monitor.notice.value)

            val result = monitor.check(automatic = true)

            assertEquals(UpdateCheck.Available(testMetadata()), result)
            assertEquals(listOf(UpdateChannel.STABLE), source.channels)
            assertEquals(UpdateStatus.Checked(UpdateCheck.Available(testMetadata())), monitor.status.value)
            assertEquals(
                UpdateNotice("0.1.0", 2, testMetadata()),
                monitor.notice.value,
            )
            assertEquals(now, store.record.lastAutomaticCheckAt)
        }

    @Test
    fun failedOfferPersistenceDoesNotExposeItAndRetriesTheWriteWithoutAnotherRequest() =
        runTest {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata()))))
            val store = InMemoryUpdateCheckStore().apply { failWrites = true }
            val monitor = monitorFor(source, store, fixedClock)

            assertEquals(UpdateCheck.Unavailable(ReleaseFailure.UNAVAILABLE), monitor.check(automatic = true))
            assertNull(monitor.notice.value)
            assertNull(store.record.lastAutomaticCheckAt)
            assertEquals(1, source.calls)

            store.failWrites = false
            assertNull(monitor.check(automatic = true))
            assertEquals(testMetadata(), monitor.notice.value?.available)
            assertEquals(testMetadata(), store.record.availableUpdate)
            assertEquals(now, store.record.lastAutomaticCheckAt)
            assertEquals(1, source.calls)
        }

    @Test
    fun automaticCheckRunsAtTwoHoursWhileManualCheckStillRunsAndSharesStatus() =
        runTest {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata()))))
            val store = InMemoryUpdateCheckStore()
            val clock = MutableClock(now)
            val monitor = monitorFor(source, store, clock)

            assertEquals(UpdateCheck.Available(testMetadata()), monitor.check(automatic = true))
            assertEquals(1, source.calls)

            clock.now = now.plus(Duration.ofHours(2)).minusSeconds(1)
            source.feed = ReleaseFeed.Published(emptyList())
            assertNull(monitor.check(automatic = true))
            assertEquals(1, source.calls)
            assertEquals(UpdateStatus.Checked(UpdateCheck.Available(testMetadata())), monitor.status.value)

            assertEquals(UpdateCheck.UpToDate, monitor.check(automatic = false))
            assertEquals(2, source.calls)
            assertEquals(UpdateStatus.Checked(UpdateCheck.UpToDate), monitor.status.value)
            assertNull(monitor.notice.value)
            assertEquals(now, store.record.lastAutomaticCheckAt)

            clock.now = now.plus(Duration.ofHours(2))
            val newer = testMetadata(versionName = "1.2.0", versionCode = 4)
            source.feed = ReleaseFeed.Published(listOf(testRelease(newer)))
            assertEquals(UpdateCheck.Available(newer), monitor.check(automatic = true))
            assertEquals(3, source.calls)
            assertEquals(clock.now, store.record.lastAutomaticCheckAt)
        }

    @Test
    fun transientFailuresScheduleBoundedAutomaticRetryWithoutBlockingManualRetry() =
        runTest {
            val failures =
                listOf(
                    ReleaseFailure.OFFLINE,
                    ReleaseFailure.TIMEOUT,
                    ReleaseFailure.UNAVAILABLE,
                    ReleaseFailure.INVALID_RESPONSE,
                )
            for (failure in failures) {
                val source = SuspendingReleaseSource(ReleaseFeed.Failed(failure))
                val store = InMemoryUpdateCheckStore()
                val clock = MutableClock(now)
                val monitor = monitorFor(source, store, clock)

                assertEquals(UpdateCheck.Unavailable(failure), monitor.check(automatic = true))
                assertNull(store.record.lastAutomaticCheckAt)
                assertEquals(1, store.record.automaticFailureCount)
                assertEquals(now.plus(UpdateCheckPolicy.initialTransientBackoff), store.record.automaticRetryAt)
                assertEquals(UpdateStatus.Checked(UpdateCheck.Unavailable(failure)), monitor.status.value)
                assertNull(monitor.notice.value)

                clock.now = now.plusSeconds(60)
                assertNull(monitor.check(automatic = true))
                assertEquals(1, source.calls)

                source.feed = ReleaseFeed.Published(emptyList())
                assertEquals(UpdateCheck.UpToDate, monitor.check(automatic = false))
                assertEquals(2, source.calls)
                assertNull(store.record.lastAutomaticCheckAt)

                val retryAt = requireNotNull(store.record.automaticRetryAt)
                clock.now = retryAt
                source.feed = ReleaseFeed.Published(listOf(testRelease(testMetadata())))
                assertEquals(UpdateCheck.Available(testMetadata()), monitor.check(automatic = true))
                assertEquals(3, source.calls)
                assertEquals(retryAt, store.record.lastAutomaticCheckAt)
                assertEquals(0, store.record.automaticFailureCount)
                assertNull(store.record.automaticRetryAt)
                assertEquals(UpdateNotice("0.1.0", 2, testMetadata()), monitor.notice.value)
            }
        }

    @Test
    fun transientRetryPersistsAcrossRestartWithoutConsumingDailyCooldown() =
        runTest {
            val source = SuspendingReleaseSource(ReleaseFeed.Failed(ReleaseFailure.OFFLINE))
            val store = InMemoryUpdateCheckStore()
            val clock = MutableClock(now)
            assertEquals(
                UpdateCheck.Unavailable(ReleaseFailure.OFFLINE),
                monitorFor(source, store, clock).check(automatic = true),
            )
            assertEquals(1, source.calls)

            clock.now = now.plusSeconds(60)
            val restarted = monitorFor(source, store, clock)
            assertNull(restarted.check(automatic = true))
            assertEquals(1, source.calls)

            clock.now = now.plus(UpdateCheckPolicy.initialTransientBackoff)
            source.feed = ReleaseFeed.Published(emptyList())
            assertEquals(UpdateCheck.UpToDate, restarted.check(automatic = true))
            assertEquals(2, source.calls)
            assertEquals(clock.now, store.record.lastAutomaticCheckAt)
        }

    @Test
    fun persistedRateLimitBlocksBothCheckKindsAcrossProcessUntilRetryTime() =
        runTest {
            val retryAt = now.plusSeconds(120)
            val source = SuspendingReleaseSource(ReleaseFeed.Failed(ReleaseFailure.RATE_LIMITED, retryAt))
            val store = InMemoryUpdateCheckStore()
            val clock = MutableClock(now)
            val first = monitorFor(source, store, clock)

            assertEquals(
                UpdateCheck.Unavailable(ReleaseFailure.RATE_LIMITED, retryAt),
                first.check(automatic = false),
            )
            assertEquals(retryAt, store.record.rateLimitedUntil)
            assertNull(store.record.lastAutomaticCheckAt)
            assertEquals(1, source.calls)

            val restarted = monitorFor(source, store, clock)
            clock.now = now.plusSeconds(60)
            assertNull(restarted.check(automatic = true))
            assertEquals(
                UpdateCheck.Unavailable(ReleaseFailure.RATE_LIMITED, retryAt),
                restarted.check(automatic = false),
            )
            assertEquals(
                UpdateStatus.Checked(UpdateCheck.Unavailable(ReleaseFailure.RATE_LIMITED, retryAt)),
                restarted.status.value,
            )
            assertNull(restarted.notice.value)
            assertEquals(1, source.calls)

            clock.now = retryAt
            source.feed = ReleaseFeed.Published(emptyList())
            assertEquals(UpdateCheck.UpToDate, restarted.check(automatic = false))
            assertEquals(2, source.calls)
            assertNull(store.record.rateLimitedUntil)
            assertNull(store.record.lastAutomaticCheckAt)

            assertEquals(UpdateCheck.UpToDate, restarted.check(automatic = true))
            assertEquals(3, source.calls)
            assertEquals(retryAt, store.record.lastAutomaticCheckAt)
        }

    @Test
    fun automaticCooldownPersistsAcrossMonitorRestart() =
        runTest {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(emptyList()))
            val store = InMemoryUpdateCheckStore()
            val clock = MutableClock(now)
            assertEquals(UpdateCheck.UpToDate, monitorFor(source, store, clock).check(automatic = true))
            assertEquals(1, source.calls)

            clock.now = now.plus(Duration.ofHours(1))
            val restarted = monitorFor(source, store, clock)
            assertNull(restarted.check(automatic = true))
            assertEquals(1, source.calls)
            assertEquals(UpdateStatus.Idle, restarted.status.value)

            clock.now = now.plus(Duration.ofHours(2))
            assertEquals(UpdateCheck.UpToDate, restarted.check(automatic = true))
            assertEquals(2, source.calls)
        }

    @Test
    fun rateLimitWithoutRetryHeaderUsesTheDefaultBackoff() =
        runTest {
            val source = SuspendingReleaseSource(ReleaseFeed.Failed(ReleaseFailure.RATE_LIMITED))
            val store = InMemoryUpdateCheckStore()
            val clock = MutableClock(now)
            val monitor = monitorFor(source, store, clock)

            assertEquals(UpdateCheck.Unavailable(ReleaseFailure.RATE_LIMITED), monitor.check(automatic = true))
            assertEquals(now.plus(UpdateCheckPolicy.defaultRateLimitBackoff), store.record.rateLimitedUntil)
            assertNull(store.record.lastAutomaticCheckAt)

            clock.now = now.plus(UpdateCheckPolicy.defaultRateLimitBackoff).minusSeconds(1)
            assertEquals(
                UpdateCheck.Unavailable(ReleaseFailure.RATE_LIMITED, store.record.rateLimitedUntil),
                monitor.check(automatic = false),
            )
            assertEquals(1, source.calls)
        }

    @Test
    fun concurrentChecksCoalesceIntoTheInFlightRequestWithoutRecordingAnAttempt() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val source =
                SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata())))).apply {
                    this.gate = gate
                }
            val store = InMemoryUpdateCheckStore()
            val monitor = monitorFor(source, store, fixedClock)

            val first = async { monitor.check(automatic = true) }
            runCurrent()
            assertEquals(1, source.calls)
            assertEquals(UpdateStatus.Checking, monitor.status.value)
            assertNull(store.record.lastAutomaticCheckAt)
            assertTrue(store.writes.isEmpty())

            val manual = async { monitor.check(automatic = false) }
            val duplicateAutomatic = async { monitor.check(automatic = true) }
            runCurrent()
            assertTrue(manual.isCompleted)
            assertNull(manual.await())
            assertTrue(duplicateAutomatic.isCompleted)
            assertNull(duplicateAutomatic.await())
            assertEquals(1, source.calls)

            gate.complete(Unit)
            runCurrent()
            assertEquals(UpdateCheck.Available(testMetadata()), first.await())
            assertEquals(UpdateStatus.Checked(UpdateCheck.Available(testMetadata())), monitor.status.value)
            assertEquals(UpdateNotice("0.1.0", 2, testMetadata()), monitor.notice.value)
            assertEquals(now, store.record.lastAutomaticCheckAt)
            assertEquals(1, source.calls)
        }

    @Test
    fun cancelledCheckRestoresPreviousStatusAndReleasesTheRequestGate() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val source = SuspendingReleaseSource(ReleaseFeed.Published(emptyList())).apply { this.gate = gate }
            val store = InMemoryUpdateCheckStore()
            val monitor = monitorFor(source, store, fixedClock)

            val job = launch { monitor.check(automatic = false) }
            runCurrent()
            assertEquals(UpdateStatus.Checking, monitor.status.value)

            job.cancelAndJoin()
            assertEquals(UpdateStatus.Idle, monitor.status.value)
            assertNull(monitor.notice.value)
            assertTrue(store.writes.isEmpty())

            source.gate = null
            assertEquals(UpdateCheck.UpToDate, monitor.check(automatic = false))
            assertEquals(2, source.calls)
            assertEquals(UpdateStatus.Checked(UpdateCheck.UpToDate), monitor.status.value)
        }

    @Test
    fun unexpectedSourceFailureIsReportedHonestlyWithoutConsumingTheDailySlot() =
        runTest {
            val throwingSource = ReleaseSource { throw IOException("unexpected") }
            val store = InMemoryUpdateCheckStore()
            val monitor = monitorFor(throwingSource, store, fixedClock)
            assertEquals(UpdateCheck.Unavailable(ReleaseFailure.UNAVAILABLE), monitor.check(automatic = true))
            assertEquals(
                UpdateStatus.Checked(UpdateCheck.Unavailable(ReleaseFailure.UNAVAILABLE)),
                monitor.status.value,
            )
            assertNull(store.record.lastAutomaticCheckAt)
            assertEquals(1, store.record.automaticFailureCount)
            assertEquals(now.plus(UpdateCheckPolicy.initialTransientBackoff), store.record.automaticRetryAt)
            assertNull(monitor.notice.value)

            val unconfiguredStore = InMemoryUpdateCheckStore()
            val unconfigured =
                UpdateMonitor(
                    UpdateDependencies(
                        installed = testInstalledVersion(),
                        service = null,
                        downloader = ControlledDownloader(),
                        installer = ControlledInstaller(),
                    ),
                    unconfiguredStore,
                    fixedClock,
                )
            assertNull(unconfigured.check(automatic = true))
            assertNull(unconfigured.check(automatic = false))
            assertEquals(UpdateStatus.Idle, unconfigured.status.value)
            assertNull(unconfigured.notice.value)
            assertTrue(unconfiguredStore.writes.isEmpty())

            val missingInstalledStore = InMemoryUpdateCheckStore()
            val missingInstalled =
                UpdateMonitor(
                    testDependencies(installed = null),
                    missingInstalledStore,
                    fixedClock,
                )
            assertNull(missingInstalled.check(automatic = true))
            assertEquals(UpdateStatus.Idle, missingInstalled.status.value)
            assertTrue(missingInstalledStore.writes.isEmpty())
        }

    @Test
    fun upToDateIncompatibleAndInvalidReleasesDoNotProduceNotice() =
        runTest {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(emptyList()))
            val monitor = monitorFor(source, InMemoryUpdateCheckStore(), fixedClock)
            assertEquals(UpdateCheck.UpToDate, monitor.check(automatic = false))
            assertNull(monitor.notice.value)

            source.feed = ReleaseFeed.Published(listOf(testRelease(testMetadata(minSdk = 35))))
            assertEquals(UpdateCheck.Incompatible(35), monitor.check(automatic = false))
            assertNull(monitor.notice.value)

            source.feed = ReleaseFeed.Published(listOf(testRelease().copy(metadata = null)))
            assertEquals(UpdateCheck.InvalidRelease, monitor.check(automatic = false))
            assertNull(monitor.notice.value)
        }

    @Test
    fun transientFailureKeepsThePersistedOfferAvailableForNotice() =
        runTest {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata()))))
            val store = InMemoryUpdateCheckStore()
            val clock = MutableClock(now)
            val monitor = monitorFor(source, store, clock)
            assertEquals(UpdateCheck.Available(testMetadata()), monitor.check(automatic = true))
            assertEquals(testMetadata(), store.record.availableUpdate)

            clock.now = now.plusSeconds(30)
            source.feed = ReleaseFeed.Failed(ReleaseFailure.OFFLINE)
            assertEquals(UpdateCheck.Unavailable(ReleaseFailure.OFFLINE), monitor.check(automatic = false))
            assertEquals(testMetadata(), store.record.availableUpdate)
            assertEquals(UpdateNotice("0.1.0", 2, testMetadata()), monitor.notice.value)

            source.feed = ReleaseFeed.Published(emptyList())
            assertEquals(UpdateCheck.UpToDate, monitor.check(automatic = false))
            assertNull(store.record.availableUpdate)
            assertNull(monitor.notice.value)
        }

    @Test
    fun persistedAvailableOfferSurvivesRestartInsideCooldownAndHidesWhenInstalled() =
        runTest {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata()))))
            val store = InMemoryUpdateCheckStore()
            val clock = MutableClock(now)
            val first = monitorFor(source, store, clock)
            assertEquals(UpdateCheck.Available(testMetadata()), first.check(automatic = true))
            assertEquals(testMetadata(), store.record.availableUpdate)
            assertEquals(UpdateNotice("0.1.0", 2, testMetadata()), first.notice.value)
            assertEquals(1, source.calls)

            clock.now = now.plusSeconds(60)
            val second = monitorFor(source, store, clock)
            assertNull(second.check(automatic = true))
            assertEquals(1, source.calls)
            assertEquals(UpdateStatus.Checked(UpdateCheck.Available(testMetadata())), second.status.value)
            assertEquals(UpdateNotice("0.1.0", 2, testMetadata()), second.notice.value)

            clock.now = now.plusSeconds(120)
            val installed = InstalledVersion("1.1.0", testInstalledApp().copy(versionCode = 3L))
            val third = monitorFor(source, store, clock, installed = installed)
            assertNull(third.check(automatic = true))
            assertEquals(1, source.calls)
            assertEquals(UpdateStatus.Checked(UpdateCheck.UpToDate), third.status.value)
            assertNull(third.notice.value)
            assertNull(store.record.availableUpdate)
        }

    @Test
    fun persistedOfferThatFailsExistingValidationIsDiscardedWithoutNetwork() =
        runTest {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(emptyList()))
            val store =
                InMemoryUpdateCheckStore(
                    UpdateCheckRecord(
                        lastAutomaticCheckAt = now,
                        availableUpdate = testMetadata().copy(applicationId = "com.joseslavkis.agro.mobile.debug"),
                    ),
                )
            val monitor = monitorFor(source, store, fixedClock)

            assertNull(monitor.check(automatic = true))
            assertEquals(0, source.calls)
            assertEquals(UpdateStatus.Checked(UpdateCheck.UpToDate), monitor.status.value)
            assertNull(monitor.notice.value)
            assertNull(store.record.availableUpdate)
        }

    @Test
    fun monitorDoesNotResolveDependenciesOrStoreBeforeCheckRunsOnItsDispatcher() =
        runTest {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(emptyList()))
            val queued = QueuedDispatcher()
            var dependencyResolutions = 0
            var storeResolutions = 0
            val monitor =
                UpdateMonitor(
                    dependenciesProvider = {
                        dependencyResolutions += 1
                        testDependencies(service = UpdateService(source), ioDispatcher = queued)
                    },
                    storeProvider = {
                        storeResolutions += 1
                        InMemoryUpdateCheckStore()
                    },
                    checkDispatcher = queued,
                    clock = fixedClock,
                )

            assertNull(monitor.notice.value)
            assertEquals(0, dependencyResolutions)
            assertEquals(0, storeResolutions)

            val check = async(start = CoroutineStart.UNDISPATCHED) { monitor.check(automatic = true) }
            assertEquals(0, dependencyResolutions)
            assertEquals(0, storeResolutions)
            queued.drain()
            runCurrent()
            assertEquals(UpdateCheck.UpToDate, check.await())
            assertEquals(1, dependencyResolutions)
            assertEquals(1, storeResolutions)
            assertEquals(1, source.calls)
        }

    @Test
    fun installedVersionEqualOrNewerThanTheReleaseDoesNotOfferAnUpdate() =
        runTest {
            val installed = InstalledVersion("1.1.0", testInstalledApp().copy(versionCode = 3L))
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata()))))
            val monitor = monitorFor(source, InMemoryUpdateCheckStore(), fixedClock, installed = installed)

            assertEquals(UpdateCheck.UpToDate, monitor.check(automatic = false))
            assertNull(monitor.notice.value)
        }

    private fun monitorFor(
        source: ReleaseSource,
        store: InMemoryUpdateCheckStore,
        clock: Clock,
        installed: InstalledVersion? = testInstalledVersion(),
    ): UpdateMonitor =
        UpdateMonitor(
            testDependencies(
                service = UpdateService(source),
                installed = installed,
                ioDispatcher = Dispatchers.Unconfined,
            ),
            store,
            clock,
        )
}
