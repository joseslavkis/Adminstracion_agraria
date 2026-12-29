package com.joseslavkis.agro.mobile.updates

import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFailure
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFeed
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheck
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheckPolicy
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheckRecord
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AutomaticUpdateRunnerTest {
    private val now = Instant.parse("2026-12-28T12:00:00Z")

    @Test
    fun schedulerKeepsOnePeriodicRequestAndUsesTwoHourPolicyInterval() =
        runTest {
            val gateway = RecordingGateway()
            val scheduler = UpdateScheduler(gateway, Clock.fixed(now, ZoneOffset.UTC))

            scheduler.ensurePeriodic()
            scheduler.ensurePeriodic()
            scheduler.checkOnOpen()
            scheduler.checkOnOpen()

            assertEquals(2, gateway.periodic.size)
            gateway.periodic.forEach {
                assertEquals(UPDATE_PERIODIC_WORK_NAME, it.name)
                assertEquals(ExistingPeriodicWorkPolicy.KEEP, it.policy)
                assertEquals(Duration.ofHours(2), it.interval)
                assertEquals(Duration.ofHours(2), it.initialDelay)
            }
            assertEquals(2, gateway.unique.size)
            assertTrue(
                gateway.unique.all {
                    it.policy == ExistingWorkPolicy.KEEP && it.initialDelay == Duration.ZERO
                },
            )
        }

    @Test
    fun schedulerUsesPolicyRetryInstantAndDeduplicatesItsUniqueName() =
        runTest {
            val gateway = RecordingGateway()
            val clock = MutableClock(now)
            val scheduler = UpdateScheduler(gateway, clock)

            val first = now.plusSeconds(300)
            scheduler.scheduleRetry(first)
            scheduler.scheduleRetry(first)

            assertEquals(2, gateway.unique.size)
            val firstCall = gateway.unique.first()
            assertEquals(updateRetryWorkName(first), firstCall.name)
            assertEquals(ExistingWorkPolicy.KEEP, firstCall.policy)
            assertEquals(Duration.ofSeconds(300), firstCall.initialDelay)

            scheduler.scheduleRetry(now.plus(Duration.ofDays(2)))
            assertEquals(Duration.ofHours(6), gateway.unique.last().initialDelay)

            scheduler.scheduleRetry(now.minusSeconds(10))
            assertEquals(Duration.ZERO, gateway.unique.last().initialDelay)
            assertEquals(updateRetryWorkName(now.minusSeconds(10)), gateway.unique.last().name)
        }

    @Test
    fun activeCooldownSkipsWithoutNetworkOrRewritingTheSuccessTime() =
        runTest {
            val lastAutomatic = now.minus(Duration.ofHours(1))
            val initial = UpdateCheckRecord(lastAutomaticCheckAt = lastAutomatic, availableUpdate = testMetadata())
            val store = InMemoryUpdateCheckStore(initial)
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease())))
            val gateway = RecordingGateway()
            val fixture = runnerFixture(source, store, MutableClock(now), FakeNetwork(), gateway)

            assertEquals(AutomaticUpdateOutcome.Done, fixture.runner.run())
            assertEquals(0, source.calls)
            assertEquals(initial, store.record)
            assertTrue(store.writes.isEmpty())
            assertTrue(gateway.unique.isEmpty())
            assertEquals(
                testMetadata(),
                fixture.monitor.notice.value
                    ?.available,
            )
        }

    @Test
    fun offlineRunSkipsNetworkAndCooldownThenUsesCachedOfferOnReconnect() =
        runTest {
            val initial =
                UpdateCheckRecord(
                    lastAutomaticCheckAt = now.minus(Duration.ofHours(3)),
                    availableUpdate = testMetadata(),
                )
            val store = InMemoryUpdateCheckStore(initial)
            val source = SuspendingReleaseSource(ReleaseFeed.Published(emptyList()))
            val clock = MutableClock(now)
            val network = FakeNetwork(connected = false)
            val gateway = RecordingGateway()
            val fixture = runnerFixture(source, store, clock, network, gateway)

            assertEquals(AutomaticUpdateOutcome.NeedsConnectivity, fixture.runner.run())
            assertEquals(0, source.calls)
            assertEquals(initial, store.record)
            assertTrue(store.writes.isEmpty())
            assertEquals(
                testMetadata(),
                fixture.monitor.notice.value
                    ?.available,
            )
            assertTrue(gateway.unique.isEmpty())

            network.connected = true
            assertEquals(AutomaticUpdateOutcome.Done, fixture.runner.run())
            assertEquals(1, source.calls)
            assertEquals(now, store.record.lastAutomaticCheckAt)
            assertNull(store.record.availableUpdate)
            assertNull(fixture.monitor.notice.value)
        }

    @Test
    fun transientFailureSchedulesExactlyThePersistedExponentialBackoff() =
        runTest {
            val store = InMemoryUpdateCheckStore()
            val source = SuspendingReleaseSource(ReleaseFeed.Failed(ReleaseFailure.UNAVAILABLE))
            val clock = MutableClock(now)
            val gateway = RecordingGateway()
            val fixture = runnerFixture(source, store, clock, FakeNetwork(), gateway)

            assertEquals(AutomaticUpdateOutcome.Done, fixture.runner.run())
            val retryAt = requireNotNull(store.record.automaticRetryAt)
            assertEquals(now.plus(UpdateCheckPolicy.initialTransientBackoff), retryAt)
            assertEquals(1, store.record.automaticFailureCount)
            assertNull(store.record.lastAutomaticCheckAt)
            assertEquals(updateRetryWorkName(retryAt), gateway.unique.single().name)
            assertEquals(UpdateCheckPolicy.initialTransientBackoff, gateway.unique.single().initialDelay)

            clock.now = now.plusSeconds(60)
            assertEquals(AutomaticUpdateOutcome.Done, fixture.runner.run())
            assertEquals(1, source.calls)
            assertEquals(updateRetryWorkName(retryAt), gateway.unique.last().name)

            clock.now = retryAt
            source.feed = ReleaseFeed.Published(emptyList())
            assertEquals(AutomaticUpdateOutcome.Done, fixture.runner.run())
            assertEquals(2, source.calls)
            assertEquals(retryAt, store.record.lastAutomaticCheckAt)
            assertNull(store.record.automaticRetryAt)
            assertEquals(0, store.record.automaticFailureCount)
            assertEquals(2, gateway.unique.size)
        }

    @Test
    fun rateLimitBlocksAutomaticRequestUntilTheGitHubInstant() =
        runTest {
            val store = InMemoryUpdateCheckStore()
            val retryAt = now.plusSeconds(120)
            val source = SuspendingReleaseSource(ReleaseFeed.Failed(ReleaseFailure.RATE_LIMITED, retryAt))
            val clock = MutableClock(now)
            val gateway = RecordingGateway()
            val fixture = runnerFixture(source, store, clock, FakeNetwork(), gateway)

            assertEquals(AutomaticUpdateOutcome.Done, fixture.runner.run())
            assertEquals(retryAt, store.record.rateLimitedUntil)
            assertEquals(1, source.calls)
            assertEquals(Duration.ofSeconds(120), gateway.unique.single().initialDelay)

            clock.now = now.plusSeconds(60)
            source.feed = ReleaseFeed.Published(emptyList())
            assertEquals(AutomaticUpdateOutcome.Done, fixture.runner.run())
            assertEquals(1, source.calls)
            assertEquals(updateRetryWorkName(retryAt), gateway.unique.last().name)

            clock.now = retryAt
            assertEquals(AutomaticUpdateOutcome.Done, fixture.runner.run())
            assertEquals(2, source.calls)
            assertEquals(retryAt, store.record.lastAutomaticCheckAt)
            assertNull(store.record.rateLimitedUntil)
        }

    @Test
    fun concurrentRunnerWaitsForTheActiveRequestWithoutAnotherSourceCall() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val source = SuspendingReleaseSource(ReleaseFeed.Published(emptyList())).apply { this.gate = gate }
            val store = InMemoryUpdateCheckStore()
            val clock = MutableClock(now)
            val gateway = RecordingGateway()
            val fixture = runnerFixture(source, store, clock, FakeNetwork(), gateway)

            val first = async { fixture.runner.run() }
            val second = async { fixture.runner.run() }
            runCurrent()
            assertEquals(1, source.calls)
            gate.complete(Unit)
            runCurrent()

            assertEquals(AutomaticUpdateOutcome.Done, first.await())
            assertEquals(AutomaticUpdateOutcome.Done, second.await())
            assertEquals(1, source.calls)
            assertEquals(now, store.record.lastAutomaticCheckAt)
            assertEquals(1, store.writes.size)
        }

    @Test
    fun failedPersistenceIsReportedWithoutConsumingCooldownOrRequestingAgain() =
        runTest {
            val store = InMemoryUpdateCheckStore().apply { failWrites = true }
            val source = SuspendingReleaseSource(ReleaseFeed.Published(emptyList()))
            val clock = MutableClock(now)
            val fixture = runnerFixture(source, store, clock, FakeNetwork(), RecordingGateway())

            assertEquals(AutomaticUpdateOutcome.PersistenceFailed, fixture.runner.run())
            assertEquals(1, source.calls)
            assertNull(store.record.lastAutomaticCheckAt)
            assertEquals(AutomaticUpdateOutcome.PersistenceFailed, fixture.runner.run())
            assertEquals(1, source.calls)

            store.failWrites = false
            assertEquals(AutomaticUpdateOutcome.Done, fixture.runner.run())
            assertEquals(1, source.calls)
            assertEquals(now, store.record.lastAutomaticCheckAt)
        }

    private fun runnerFixture(
        source: SuspendingReleaseSource,
        store: InMemoryUpdateCheckStore,
        clock: MutableClock,
        network: FakeNetwork,
        gateway: RecordingGateway,
    ): Fixture {
        val monitor =
            UpdateMonitor(
                dependenciesProvider = {
                    testDependencies(service = UpdateService(source), ioDispatcher = Dispatchers.Unconfined)
                },
                storeProvider = { store },
                checkDispatcher = Dispatchers.Unconfined,
                clock = clock,
            )
        val runner =
            AutomaticUpdateRunner(
                monitor = monitor,
                store = store,
                network = network,
                scheduler = UpdateScheduler(gateway, clock),
                clock = clock,
            )
        return Fixture(monitor, runner)
    }

    private data class Fixture(
        val monitor: UpdateMonitor,
        val runner: AutomaticUpdateRunner,
    )

    private class FakeNetwork(
        var connected: Boolean = true,
    ) : UpdateNetworkAvailability {
        override fun hasValidatedInternet(): Boolean = connected
    }

    private data class PeriodicCall(
        val name: String,
        val policy: ExistingPeriodicWorkPolicy,
        val interval: Duration,
        val initialDelay: Duration,
    )

    private data class UniqueCall(
        val name: String,
        val policy: ExistingWorkPolicy,
        val initialDelay: Duration,
    )

    private class RecordingGateway : UpdateWorkGateway {
        val periodic = mutableListOf<PeriodicCall>()
        val unique = mutableListOf<UniqueCall>()

        override suspend fun enqueuePeriodic(
            name: String,
            policy: ExistingPeriodicWorkPolicy,
            interval: Duration,
            initialDelay: Duration,
        ) {
            periodic += PeriodicCall(name, policy, interval, initialDelay)
        }

        override suspend fun enqueueUnique(
            name: String,
            policy: ExistingWorkPolicy,
            initialDelay: Duration,
        ) {
            unique += UniqueCall(name, policy, initialDelay)
        }
    }
}
