package com.joseslavkis.agro.mobile.updates

import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFailure
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFeed
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateChannel
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheck
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheckRecord
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateCheckStore
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class UpdatesViewModelMonitorTest {
    private val dispatcher = StandardTestDispatcher()
    private val now = Instant.parse("2026-12-28T12:00:00Z")

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun automaticResultIsSharedWithManualScreenWithoutAnotherRequest() =
        runTest(dispatcher) {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata()))))
            val dependencies = testDependencies(service = UpdateService(source))
            val monitor = UpdateMonitor(dependencies, InMemoryUpdateCheckStore(), MutableClock(now))

            monitor.check(automatic = true)
            val viewModel = UpdatesViewModel(dependencies, monitor)

            assertEquals(UpdatePhase.Available(testMetadata()), viewModel.uiState.value.phase)
            assertEquals(1, source.calls)
            assertNull(viewModel.uiState.value.confirmation)

            viewModel.download()
            runCurrent()
            assertIs<UpdatePhase.Downloaded>(viewModel.uiState.value.phase)
            assertEquals(1, source.calls)
        }

    @Test
    fun manualCheckUsesSharedMonitorAndKeepsWorkingAfterRecentAutomaticCheck() =
        runTest(dispatcher) {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(emptyList()))
            val dependencies = testDependencies(service = UpdateService(source))
            val monitor = UpdateMonitor(dependencies, InMemoryUpdateCheckStore(), MutableClock(now))

            monitor.check(automatic = true)
            source.feed = ReleaseFeed.Published(listOf(testRelease(testMetadata())))
            val viewModel = UpdatesViewModel(dependencies, monitor)
            assertEquals(UpdatePhase.UpToDate, viewModel.uiState.value.phase)

            viewModel.check()
            assertEquals(UpdatePhase.Checking, viewModel.uiState.value.phase)
            runCurrent()

            assertEquals(UpdatePhase.Available(testMetadata()), viewModel.uiState.value.phase)
            assertEquals(UpdateStatus.Checked(UpdateCheck.Available(testMetadata())), monitor.status.value)
            assertEquals(2, source.calls)
        }

    @Test
    fun manualScreenObservesInFlightAutomaticCheckAndDoesNotLaunchAnotherRequest() =
        runTest(dispatcher) {
            val gate = CompletableDeferred<Unit>()
            val source =
                SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata())))).apply {
                    this.gate = gate
                }
            val dependencies = testDependencies(service = UpdateService(source))
            val monitor = UpdateMonitor(dependencies, InMemoryUpdateCheckStore(), MutableClock(now))
            val automatic = launch { monitor.check(automatic = true) }
            runCurrent()
            assertEquals(UpdateStatus.Checking, monitor.status.value)

            val viewModel = UpdatesViewModel(dependencies, monitor)
            assertEquals(UpdatePhase.Checking, viewModel.uiState.value.phase)
            viewModel.check()
            runCurrent()
            assertEquals(1, source.calls)

            gate.complete(Unit)
            runCurrent()
            automatic.join()
            runCurrent()

            assertEquals(UpdatePhase.Available(testMetadata()), viewModel.uiState.value.phase)
            assertEquals(1, source.calls)
        }

    @Test
    fun rateLimitedManualCheckPersistsLimitForNextAutomaticCheck() =
        runTest(dispatcher) {
            val retryAt = now.plusSeconds(120)
            val source = SuspendingReleaseSource(ReleaseFeed.Failed(ReleaseFailure.RATE_LIMITED, retryAt))
            val store = InMemoryUpdateCheckStore()
            val dependencies = testDependencies(service = UpdateService(source))
            val clock = MutableClock(now)
            val monitor = UpdateMonitor(dependencies, store, clock)
            val viewModel = UpdatesViewModel(dependencies, monitor)

            viewModel.check()
            runCurrent()

            assertEquals(UpdatePhase.CheckFailed(ReleaseFailure.RATE_LIMITED), viewModel.uiState.value.phase)
            assertEquals(retryAt, store.record.rateLimitedUntil)
            assertEquals(1, source.calls)

            clock.now = now.plusSeconds(60)
            val restarted = UpdateMonitor(dependencies, store, clock)
            assertNull(restarted.check(automatic = true))
            assertEquals(1, source.calls)
        }

    @Test
    fun manualCheckRunsWhenQueuedAutomaticCheckSkipsCooldown() =
        runTest(dispatcher) {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(emptyList()))
            val queued = QueuedDispatcher()
            val store = InMemoryUpdateCheckStore(UpdateCheckRecord(lastAutomaticCheckAt = now))
            val dependencies = testDependencies(service = UpdateService(source), ioDispatcher = queued)
            val monitor = UpdateMonitor(dependencies, store, MutableClock(now))
            val viewModel = UpdatesViewModel(dependencies, monitor)
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()
            assertEquals(UpdatePhase.Idle, viewModel.uiState.value.phase)

            val automatic = launch(start = CoroutineStart.UNDISPATCHED) { monitor.check(automatic = true) }
            assertEquals(0, source.calls)
            viewModel.check()
            assertEquals(UpdatePhase.Checking, viewModel.uiState.value.phase)
            runCurrent()
            queued.drain()
            runCurrent()
            automatic.join()

            assertEquals(UpdatePhase.UpToDate, viewModel.uiState.value.phase)
            assertEquals(UpdateStatus.Checked(UpdateCheck.UpToDate), monitor.status.value)
            assertEquals(1, source.calls)
            assertEquals(listOf(UpdateChannel.STABLE), source.channels)
        }

    @Test
    fun manualCheckWaitsWhenAutomaticPreflightHoldsLockAndThenSkipsCooldown() =
        runTest(dispatcher) {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(emptyList()))
            val queued = QueuedDispatcher()
            val backing = InMemoryUpdateCheckStore(UpdateCheckRecord(lastAutomaticCheckAt = now))
            var duringFirstRead: (() -> Unit)? = null
            val store =
                object : UpdateCheckStore by backing {
                    override fun read(): UpdateCheckRecord {
                        val hook = duringFirstRead
                        duringFirstRead = null
                        hook?.invoke()
                        return backing.read()
                    }
                }
            val dependencies = testDependencies(service = UpdateService(source), ioDispatcher = queued)
            val monitor = UpdateMonitor(dependencies, store, MutableClock(now))
            val viewModel = UpdatesViewModel(dependencies, monitor)
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()
            duringFirstRead = {
                viewModel.check()
                runCurrent()
                queued.drain()
            }

            val automatic = launch(start = CoroutineStart.UNDISPATCHED) { monitor.check(automatic = true) }
            queued.drain()
            runCurrent()
            automatic.join()

            assertEquals(1, source.calls)
            assertEquals(UpdatePhase.UpToDate, viewModel.uiState.value.phase)
            assertEquals(UpdateStatus.Checked(UpdateCheck.UpToDate), monitor.status.value)
        }

    @Test
    fun failedManualCheckKeepsTheAvailableOfferVisibleAndDownloadable() =
        runTest(dispatcher) {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata()))))
            val dependencies = testDependencies(service = UpdateService(source))
            val monitor = UpdateMonitor(dependencies, InMemoryUpdateCheckStore(), MutableClock(now))
            monitor.check(automatic = true)
            val viewModel = UpdatesViewModel(dependencies, monitor)
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()
            assertEquals(UpdatePhase.Available(testMetadata()), viewModel.uiState.value.phase)

            source.feed = ReleaseFeed.Failed(ReleaseFailure.OFFLINE)
            viewModel.check()
            assertEquals(UpdatePhase.Checking, viewModel.uiState.value.phase)
            runCurrent()

            assertEquals(UpdatePhase.Available(testMetadata()), viewModel.uiState.value.phase)
            assertEquals(UpdateStatus.Checked(UpdateCheck.Unavailable(ReleaseFailure.OFFLINE)), monitor.status.value)
            assertEquals(UpdateNotice("0.1.0", 2, testMetadata()), monitor.notice.value)

            viewModel.download()
            runCurrent()
            assertIs<UpdatePhase.Downloaded>(viewModel.uiState.value.phase)
        }

    @Test
    fun withoutSharedMonitorManualCheckKeepsExistingDirectBehavior() =
        runTest(dispatcher) {
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata()))))
            val viewModel = UpdatesViewModel(testDependencies(service = UpdateService(source)))
            assertEquals(UpdatePhase.Idle, viewModel.uiState.value.phase)

            viewModel.check()
            assertEquals(UpdatePhase.Checking, viewModel.uiState.value.phase)
            runCurrent()

            assertEquals(UpdatePhase.Available(testMetadata()), viewModel.uiState.value.phase)
            assertEquals(1, source.calls)
        }
}
