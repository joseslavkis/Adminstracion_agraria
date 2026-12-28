package com.joseslavkis.agro.mobile.home

import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFailure
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFeed
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateService
import com.joseslavkis.agro.mobile.fields.FakeFieldRepository
import com.joseslavkis.agro.mobile.fields.testField
import com.joseslavkis.agro.mobile.updates.InMemoryUpdateCheckStore
import com.joseslavkis.agro.mobile.updates.MutableClock
import com.joseslavkis.agro.mobile.updates.SuspendingReleaseSource
import com.joseslavkis.agro.mobile.updates.UpdateMonitor
import com.joseslavkis.agro.mobile.updates.UpdateNotice
import com.joseslavkis.agro.mobile.updates.testDependencies
import com.joseslavkis.agro.mobile.updates.testMetadata
import com.joseslavkis.agro.mobile.updates.testRelease
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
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
class HomeUpdatesNoticeTest {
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
    fun availableUpdateIsOfferedAsNoticeAndClearedByALaterCheck() =
        runTest(dispatcher) {
            val repository = FakeFieldRepository()
            val source = SuspendingReleaseSource(ReleaseFeed.Published(listOf(testRelease(testMetadata()))))
            val monitor =
                UpdateMonitor(
                    testDependencies(service = UpdateService(source)),
                    InMemoryUpdateCheckStore(),
                    MutableClock(now),
                )
            val viewModel = HomeViewModel(repository, monitor)
            backgroundScope.launch { viewModel.updateNotice.collect() }
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()
            assertNull(viewModel.updateNotice.value)

            monitor.check(automatic = true)
            runCurrent()

            assertEquals(UpdateNotice("0.1.0", 2, testMetadata()), viewModel.updateNotice.value)
            assertEquals(LoadState.Empty, viewModel.uiState.value)

            source.feed = ReleaseFeed.Published(emptyList())
            monitor.check(automatic = false)
            runCurrent()

            assertNull(viewModel.updateNotice.value)
            assertEquals(LoadState.Empty, viewModel.uiState.value)
        }

    @Test
    fun offlineAndMissingReleaseChecksNeverShowAnErrorNoticeOnHome() =
        runTest(dispatcher) {
            val repository =
                FakeFieldRepository(
                    listOf(testField("field-1", "Lote Sur", "10.5", agriculture = true, livestock = false)),
                )
            val source = SuspendingReleaseSource(ReleaseFeed.Failed(ReleaseFailure.OFFLINE))
            val monitor =
                UpdateMonitor(
                    testDependencies(service = UpdateService(source)),
                    InMemoryUpdateCheckStore(),
                    MutableClock(now),
                )
            val viewModel = HomeViewModel(repository, monitor)
            backgroundScope.launch { viewModel.updateNotice.collect() }
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()
            val content = assertIs<LoadState.Content<HomeSummary>>(viewModel.uiState.value)

            monitor.check(automatic = true)
            runCurrent()
            assertNull(viewModel.updateNotice.value)
            assertEquals(content, viewModel.uiState.value)

            source.feed = ReleaseFeed.Published(emptyList())
            monitor.check(automatic = false)
            runCurrent()
            assertNull(viewModel.updateNotice.value)
            assertEquals(content, viewModel.uiState.value)
        }

    @Test
    fun homeWithoutUpdateMonitorKeepsExistingSummaryAndNoNotice() =
        runTest(dispatcher) {
            val repository =
                FakeFieldRepository(
                    listOf(testField("field-1", "Lote Norte", "2,5", agriculture = false, livestock = true)),
                )
            val viewModel = HomeViewModel(repository)
            val state =
                assertIs<LoadState.Content<HomeSummary>>(
                    viewModel.uiState.first { it !is LoadState.Loading },
                )
            assertNull(viewModel.updateNotice.value)
            assertEquals(1, state.value.fieldCount)
        }
}
