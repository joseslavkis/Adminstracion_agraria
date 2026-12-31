package com.joseslavkis.agro.mobile.livestock.chart

import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory
import com.joseslavkis.agro.mobile.core.domain.livestock.DailyLivestockDelta
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockDateRange
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockGranularity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LivestockChartViewModelTest {
    private val testDispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `scope maps to mutually exclusive daily delta filters`() {
        assertNull(LivestockChartScope.Global.sectorFilter())
        assertNull(LivestockChartScope.Global.fieldFilter())
        assertNull(LivestockChartScope.FieldScope(FIELD_ID).sectorFilter())
        assertEquals(FIELD_ID, LivestockChartScope.FieldScope(FIELD_ID).fieldFilter())
        assertEquals(SECTOR_ID, LivestockChartScope.SectorScope(SECTOR_ID).sectorFilter())
        assertNull(LivestockChartScope.SectorScope(SECTOR_ID).fieldFilter())
    }

    @Test
    fun `presets use inclusive day counts matching the granularity thresholds`() {
        assertEquals(
            LivestockDateRange(TODAY.minusDays(41), TODAY),
            LivestockChartPreset.SIX_WEEKS.rangeEnding(TODAY),
        )
        assertEquals(
            LivestockDateRange(TODAY.minusDays(364), TODAY),
            LivestockChartPreset.ONE_YEAR.rangeEnding(TODAY),
        )
        assertEquals(
            LivestockDateRange(TODAY.minusDays(1_824), TODAY),
            LivestockChartPreset.FIVE_YEARS.rangeEnding(TODAY),
        )
    }

    @Test
    fun `defaults to last 365 days all cattle and monthly granularity with one grouped query`() =
        runTest(testDispatcher) {
            val repository = FakeLivestockChartRepository(listOf(delta(LocalDate.of(2026, 1, 10), 40L)))
            val viewModel = LivestockChartViewModel(repository, LivestockChartScope.Global, today = { TODAY })

            val initial = viewModel.uiState.value
            assertTrue(initial.isLoading)
            assertNull(initial.category)
            assertEquals(LivestockDateRange(TODAY.minusDays(364), TODAY), initial.range)
            assertEquals(LivestockGranularity.MONTH, initial.granularity)
            assertFalse(initial.isManualGranularity)
            assertNull(initial.chart)
            assertFalse(initial.hasKnownStock)

            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()

            val state = viewModel.uiState.value
            assertFalse(state.isLoading)
            assertNull(state.category)
            assertEquals(LivestockGranularity.MONTH, state.granularity)
            assertFalse(state.isManualGranularity)
            val chart = assertNotNull(state.chart)
            assertEquals(LivestockGranularity.MONTH, chart.granularity)
            assertEquals(state.range, chart.range)
            assertEquals(40L, chart.maxHead)
            assertTrue(state.hasKnownStock)
            assertEquals(listOf(DailyDeltasCall(null, null, null, TODAY)), repository.calls)
            assertEquals(1, repository.activeCollectors)
            assertEquals(1, repository.maxActiveCollectors)
        }

    @Test
    fun `view model queries the configured field or sector scope and category`() =
        runTest(testDispatcher) {
            val fieldRepository = FakeLivestockChartRepository()
            val fieldViewModel =
                LivestockChartViewModel(
                    fieldRepository,
                    LivestockChartScope.FieldScope(FIELD_ID),
                    today = { TODAY },
                )
            backgroundScope.launch { fieldViewModel.uiState.collect() }
            runCurrent()
            assertEquals(listOf(DailyDeltasCall(null, FIELD_ID, null, TODAY)), fieldRepository.calls)

            val sectorRepository = FakeLivestockChartRepository()
            val sectorViewModel =
                LivestockChartViewModel(
                    sectorRepository,
                    LivestockChartScope.SectorScope(SECTOR_ID),
                    initialCategory = CattleCategory.COW,
                    today = { TODAY },
                )
            backgroundScope.launch { sectorViewModel.uiState.collect() }
            runCurrent()
            assertEquals(
                listOf(DailyDeltasCall(SECTOR_ID, null, CattleCategory.COW, TODAY)),
                sectorRepository.calls,
            )
        }

    @Test
    fun `granularity override recomputes chart from cached deltas without a new query`() =
        runTest(testDispatcher) {
            val repository = FakeLivestockChartRepository(listOf(delta(LocalDate.of(2026, 1, 10), 40L)))
            val viewModel =
                LivestockChartViewModel(
                    repository,
                    LivestockChartScope.Global,
                    initialRange = LivestockDateRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31)),
                    today = { TODAY },
                )
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()
            val weekly = viewModel.uiState.value
            assertEquals(LivestockGranularity.WEEK, weekly.granularity)
            assertFalse(weekly.isManualGranularity)
            assertEquals(1, repository.calls.size)
            assertEquals(1, repository.maxActiveCollectors)

            viewModel.selectGranularity(LivestockGranularity.MONTH)
            runCurrent()
            val monthly = viewModel.uiState.value
            assertTrue(monthly.isManualGranularity)
            assertEquals(LivestockGranularity.MONTH, monthly.granularity)
            val monthlyChart = assertNotNull(monthly.chart)
            assertEquals(LivestockGranularity.MONTH, monthlyChart.granularity)
            assertEquals(1, monthlyChart.points.size)
            assertEquals(40L, monthlyChart.maxHead)
            assertEquals(1, repository.calls.size)
            assertEquals(1, repository.activeCollectors)
            assertEquals(1, repository.maxActiveCollectors)

            viewModel.selectGranularity(LivestockGranularity.YEAR)
            runCurrent()
            val yearly = viewModel.uiState.value
            assertEquals(LivestockGranularity.YEAR, yearly.granularity)
            assertTrue(yearly.isManualGranularity)
            assertEquals(1, assertNotNull(yearly.chart).points.size)
            assertEquals(40L, assertNotNull(yearly.chart).maxHead)
            assertEquals(1, repository.calls.size)
            assertEquals(1, repository.maxActiveCollectors)
        }

    @Test
    fun `manual granularity survives new delta emissions and category changes while only category requeries`() =
        runTest(testDispatcher) {
            val repository = FakeLivestockChartRepository(listOf(delta(LocalDate.of(2026, 1, 10), 40L)))
            val viewModel = LivestockChartViewModel(repository, LivestockChartScope.Global, today = { TODAY })
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()
            viewModel.selectGranularity(LivestockGranularity.YEAR)
            runCurrent()
            assertEquals(LivestockGranularity.YEAR, viewModel.uiState.value.granularity)
            assertEquals(1, repository.calls.size)

            repository.stored.value = repository.stored.value + delta(LocalDate.of(2026, 2, 1), 10L)
            runCurrent()
            val afterEmission = viewModel.uiState.value
            assertEquals(LivestockGranularity.YEAR, afterEmission.granularity)
            assertTrue(afterEmission.isManualGranularity)
            assertEquals(1, repository.calls.size)
            assertEquals(50L, assertNotNull(afterEmission.chart).maxHead)

            viewModel.selectCategory(CattleCategory.COW)
            runCurrent()
            val afterCategory = viewModel.uiState.value
            assertEquals(CattleCategory.COW, afterCategory.category)
            assertEquals(LivestockGranularity.YEAR, afterCategory.granularity)
            assertTrue(afterCategory.isManualGranularity)
            assertEquals(2, repository.calls.size)
            assertEquals(DailyDeltasCall(null, null, CattleCategory.COW, TODAY), repository.calls.last())
            assertEquals(1, repository.activeCollectors)
            assertEquals(1, repository.maxActiveCollectors)
        }

    @Test
    fun `range selection resets manual override and reuses cached deltas when the query bound is unchanged`() =
        runTest(testDispatcher) {
            val repository = FakeLivestockChartRepository(listOf(delta(LocalDate.of(2026, 1, 10), 40L)))
            val viewModel = LivestockChartViewModel(repository, LivestockChartScope.Global, today = { TODAY })
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()
            viewModel.selectGranularity(LivestockGranularity.YEAR)
            runCurrent()
            assertEquals(1, repository.calls.size)

            viewModel.selectPreset(LivestockChartPreset.SIX_WEEKS)
            runCurrent()
            val sixWeeks = viewModel.uiState.value
            assertEquals(LivestockDateRange(TODAY.minusDays(41), TODAY), sixWeeks.range)
            assertEquals(LivestockGranularity.WEEK, sixWeeks.granularity)
            assertFalse(sixWeeks.isManualGranularity)
            assertEquals(1, repository.calls.size)

            viewModel.selectPreset(LivestockChartPreset.ONE_YEAR)
            runCurrent()
            assertEquals(LivestockGranularity.MONTH, viewModel.uiState.value.granularity)
            assertEquals(1, repository.calls.size)

            viewModel.selectPreset(LivestockChartPreset.FIVE_YEARS)
            runCurrent()
            val fiveYears = viewModel.uiState.value
            assertEquals(LivestockDateRange(TODAY.minusDays(1_824), TODAY), fiveYears.range)
            assertEquals(LivestockGranularity.YEAR, fiveYears.granularity)
            assertFalse(fiveYears.isManualGranularity)
            assertEquals(1, repository.calls.size)

            viewModel.selectGranularity(LivestockGranularity.WEEK)
            runCurrent()
            assertEquals(1, repository.calls.size)
            val pastRange = LivestockDateRange(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31))
            viewModel.selectRange(pastRange)
            runCurrent()
            val afterRange = viewModel.uiState.value
            assertEquals(pastRange, afterRange.range)
            assertEquals(LivestockGranularity.MONTH, afterRange.granularity)
            assertFalse(afterRange.isManualGranularity)
            assertEquals(2, repository.calls.size)
            assertEquals(DailyDeltasCall(null, null, null, LocalDate.of(2025, 12, 31)), repository.calls.last())
            assertEquals(1, repository.maxActiveCollectors)
        }

    @Test
    fun `query change shows loading until new deltas arrive and unknown stock is exposed`() =
        runTest(testDispatcher) {
            val repository = FakeLivestockChartRepository()
            val viewModel = LivestockChartViewModel(repository, LivestockChartScope.Global, today = { TODAY })
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()
            val empty = viewModel.uiState.value
            assertFalse(empty.isLoading)
            assertFalse(empty.hasKnownStock)
            assertFalse(assertNotNull(empty.chart).hasKnownStock)

            val gate = CompletableDeferred<Unit>()
            repository.beforeEmit = { call -> if (call.category == CattleCategory.COW) gate.await() }
            viewModel.selectCategory(CattleCategory.COW)
            runCurrent()
            val loading = viewModel.uiState.value
            assertTrue(loading.isLoading)
            assertEquals(CattleCategory.COW, loading.category)
            assertNull(loading.chart)
            assertFalse(loading.hasKnownStock)

            gate.complete(Unit)
            runCurrent()
            val loaded = viewModel.uiState.value
            assertFalse(loaded.isLoading)
            assertFalse(loaded.hasKnownStock)
            assertEquals(CattleCategory.COW, loaded.category)
            assertEquals(1, repository.activeCollectors)
            assertEquals(1, repository.maxActiveCollectors)
        }

    @Test
    fun `known zero stock is distinct from unknown stock`() =
        runTest(testDispatcher) {
            val repository =
                FakeLivestockChartRepository(
                    listOf(
                        delta(LocalDate.of(2026, 1, 10), 5L),
                        delta(LocalDate.of(2026, 1, 10), -5L),
                    ),
                )
            val viewModel = LivestockChartViewModel(repository, LivestockChartScope.Global, today = { TODAY })
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()

            val state = viewModel.uiState.value
            assertFalse(state.isLoading)
            assertTrue(state.hasKnownStock)
            assertEquals(0L, assertNotNull(state.chart).maxHead)
        }

    private fun delta(
        day: LocalDate,
        deltaHead: Long,
    ): DailyLivestockDelta = DailyLivestockDelta(day, deltaHead)

    private companion object {
        val TODAY: LocalDate = LocalDate.of(2026, 12, 29)
        val FIELD_ID: FieldId = requireNotNull(FieldId.parse("field-a"))
        val SECTOR_ID: SectorId = requireNotNull(SectorId.parse("sector-a"))
    }
}
