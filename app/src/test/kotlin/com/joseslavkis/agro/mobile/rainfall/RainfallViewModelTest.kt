package com.joseslavkis.agro.mobile.rainfall

import androidx.lifecycle.SavedStateHandle
import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.core.domain.fields.FieldActivities
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldName
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSaveResult
import com.joseslavkis.agro.mobile.core.domain.fields.FieldValues
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallAmount
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallBatch
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallBucket
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallGranularity
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallId
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallPeriod
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRange
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallReading
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRepository
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallValues
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallWriteResult
import com.joseslavkis.agro.mobile.fields.FakeFieldRepository
import com.joseslavkis.agro.mobile.fields.testField
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.io.IOException
import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RainfallViewModelTest {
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
    fun pendingRangeDoesNotInheritPreviousReadError() =
        runTest(testDispatcher) {
            val compute = PausingDispatcher(testDispatcher)
            val repository =
                FakeRainfallQueryRepository(mainReadings()).apply {
                    readingsFailure = IOException("old range failed")
                }
            val viewModel = newViewModel(FakeFieldRepository(FIELDS), repository, computeDispatcher = compute)
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()
            assertEquals(RainfallQueryState.Error, viewModel.uiState.value.query)

            repository.readingsFailure = null
            val range = RainfallRange(JANUARY_READING_DAY, JANUARY_READING_DAY)
            val newRangeGate = CompletableDeferred<Unit>()
            repository.beforeEmit = { if (it.range == range) newRangeGate.await() }
            compute.paused = true
            viewModel.selectCustomRange(range.start, range.endInclusive)
            runCurrent()
            val pending = viewModel.uiState.value
            compute.resume()
            newRangeGate.complete(Unit)
            runCurrent()

            val readings = viewModel.uiState.value.readings
            assertEquals(listOf("b-jan"), readings.map { it.id.value })
            assertEquals(range, pending.range)
            assertEquals(RainfallQueryState.Loading, pending.query)
        }

    @Test
    fun granularityKeepsReadyContentUntilTheLatestMatchingSummaryIsAvailable() =
        runTest(testDispatcher) {
            val compute = PausingDispatcher(testDispatcher)
            val fieldRepository = FakeFieldRepository(FIELDS)
            val rainfallRepository = FakeRainfallQueryRepository(mainReadings())
            val viewModel = newViewModel(fieldRepository, rainfallRepository, computeDispatcher = compute)
            val visible = mutableListOf<RainfallUiState>()
            backgroundScope.launch { viewModel.uiState.collect { visible += it } }
            runCurrent()
            val original = viewModel.uiState.value
            assertEquals(RainfallGranularity.DAY, original.granularity)
            assertIs<RainfallQueryState.Ready>(original.query)
            val delivered = visible.size

            compute.paused = true
            for (granularity in listOf(RainfallGranularity.WEEK, RainfallGranularity.YEAR, RainfallGranularity.MONTH)) {
                viewModel.selectGranularity(granularity)
                runCurrent()
                assertIs<RainfallQueryState.Ready>(viewModel.uiState.value.query)
                assertEquals(original.granularity, viewModel.uiState.value.granularity)
                assertEquals(original.fieldSummaries, viewModel.uiState.value.fieldSummaries)
            }
            compute.resume()
            runCurrent()

            assertEquals(listOf(RainfallGranularity.MONTH), visible.drop(delivered).map { it.granularity })
            val last = viewModel.uiState.value
            assertEquals(original.readings, last.readings)
            assertEquals(original.fieldFilter, last.fieldFilter)
            assertEquals(original.periodFilter, last.periodFilter)
            assertEquals(original.tab, last.tab)
            assertTrue(last.granularityIsCustom)
            val buckets = last.fieldSummaries.first().buckets
            assertEquals(listOf(LocalDate.of(2026, 12, 1)), buckets.map { it.start })
            visible.forEach { state ->
                (state.query as? RainfallQueryState.Ready)?.let { ready ->
                    assertEquals(state.granularity, assertNotNull(ready.periodChart).granularity)
                    assertEquals(state.granularity, assertNotNull(ready.accumulatedChart).granularity)
                }
            }
            assertEquals(1, rainfallRepository.requests.size)
        }

    @Test
    @Suppress("LongMethod")
    fun defaultQueryLoadsFieldChoicesReadingsAndSeparateFieldSummaries() =
        runTest(testDispatcher) {
            val fieldRepository = FakeFieldRepository(FIELDS)
            val rainfallRepository = FakeRainfallQueryRepository(mainReadings())
            val viewModel = newViewModel(fieldRepository, rainfallRepository)

            val initial = viewModel.uiState.value
            assertEquals(LoadState.Loading, initial.fieldChoices)
            assertEquals(RainfallQueryState.Loading, initial.query)
            assertEquals(RainfallFieldFilter.AllFields, initial.fieldFilter)
            assertEquals(RainfallPeriodFilter.Preset(RainfallPeriod.LAST_30_DAYS), initial.periodFilter)
            assertEquals(RainfallRange(TODAY.minusDays(29), TODAY), initial.range)
            assertEquals(RainfallTab.SUMMARY, initial.tab)
            assertEquals(RainfallGranularity.DAY, initial.suggestedGranularity)
            assertEquals(RainfallGranularity.DAY, initial.granularity)
            assertFalse(initial.granularityIsCustom)

            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()

            val state = viewModel.uiState.value
            val options = assertIs<LoadState.Content<List<RainfallFieldOption>>>(state.fieldChoices).value
            assertEquals(
                listOf(ID_A to "La Esperanza", ID_B to "San José", ID_C to "El Molino"),
                options.map { it.id to it.name },
            )
            val ready = assertIs<RainfallQueryState.Ready>(state.query)
            assertEquals(listOf("a-3", "b-1", "a-2", "a-1"), ready.readings.map { it.id.value })
            assertEquals(ready.readings, state.readings)
            assertEquals(ready.fieldSummaries, state.fieldSummaries)
            assertEquals(listOf(ID_A, ID_B, ID_C), ready.fieldSummaries.map { it.fieldId })

            val summaries = ready.fieldSummaries.associateBy { it.fieldId }
            val summaryA = summaries.getValue(ID_A)
            val summaryB = summaries.getValue(ID_B)
            val summaryC = summaries.getValue(ID_C)
            assertEquals(230.toBigInteger(), summaryA.totalTenths)
            assertEquals(230.toBigInteger(), summaryB.totalTenths)
            assertEquals(1, summaryA.rainyDays)
            assertEquals(DAY_ONE, summaryA.wettestDay?.start)
            assertEquals(230.toBigInteger(), summaryA.wettestDay?.tenths)
            assertEquals(DAY_TWO, summaryA.lastRecordedOn)
            assertEquals(
                listOf(
                    RainfallBucket(DAY_ONE, 230.toBigInteger(), 230.toBigInteger()),
                    RainfallBucket(DAY_TWO, BigInteger.ZERO, 230.toBigInteger()),
                ),
                summaryA.buckets,
            )
            assertNull(summaryC.totalTenths)
            assertNull(summaryC.lastRecordedOn)
            assertNull(summaryC.wettestDay)
            assertEquals(0, summaryC.rainyDays)
            assertEquals(emptyList(), summaryC.buckets)
            assertEquals(listOf(ID_C), ready.fieldsWithoutReadings)
            assertEquals(
                listOf(
                    FakeRainfallQueryRepository.ReadingsRequest(
                        fieldIds = null,
                        range = RainfallRange(TODAY.minusDays(29), TODAY),
                    ),
                ),
                rainfallRepository.requests,
            )
        }

    @Test
    fun noFieldsAreExposedAsEmptyChoicesWithReadyEmptyData() =
        runTest(testDispatcher) {
            val viewModel = newViewModel(FakeFieldRepository(), FakeRainfallQueryRepository())
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()

            val state = viewModel.uiState.value
            assertEquals(LoadState.Empty, state.fieldChoices)
            assertTrue(state.hasNoFields)
            val ready = assertIs<RainfallQueryState.Ready>(state.query)
            assertEquals(emptyList(), ready.readings)
            assertEquals(emptyList(), ready.fieldSummaries)
        }

    @Test
    fun contextualEntryPreselectsFieldAndExplicitEmptySelectionQueriesNone() =
        runTest(testDispatcher) {
            val fieldRepository = FakeFieldRepository(FIELDS)
            val rainfallRepository = FakeRainfallQueryRepository(mainReadings())
            val viewModel = newViewModel(fieldRepository, rainfallRepository, initialFieldId = ID_A)

            assertEquals(RainfallFieldFilter.SelectedFields(setOf(ID_A)), viewModel.uiState.value.fieldFilter)
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()

            assertEquals(setOf(ID_A), rainfallRepository.requests.single().fieldIds)
            val contextual = assertIs<RainfallQueryState.Ready>(viewModel.uiState.value.query)
            assertEquals(listOf("a-3", "a-2", "a-1"), contextual.readings.map { it.id.value })
            assertEquals(listOf(ID_A), contextual.fieldSummaries.map { it.fieldId })

            viewModel.selectFields(emptySet())
            runCurrent()
            assertEquals(RainfallFieldFilter.SelectedFields(emptySet()), viewModel.uiState.value.fieldFilter)
            assertTrue(viewModel.uiState.value.isEmptySelection)
            assertNotNull(rainfallRepository.requests.last().fieldIds)
            assertEquals(emptySet(), rainfallRepository.requests.last().fieldIds)
            val empty = assertIs<RainfallQueryState.Ready>(viewModel.uiState.value.query)
            assertEquals(emptyList(), empty.readings)
            assertEquals(emptyList(), empty.fieldSummaries)

            viewModel.selectFields(setOf(ID_B))
            runCurrent()
            assertEquals(setOf(ID_B), rainfallRepository.requests.last().fieldIds)
            val single = assertIs<RainfallQueryState.Ready>(viewModel.uiState.value.query)
            assertEquals(listOf(ID_B), single.fieldSummaries.map { it.fieldId })
            assertEquals(230.toBigInteger(), single.fieldSummaries.single().totalTenths)
            assertEquals(listOf("b-1"), single.readings.map { it.id.value })

            viewModel.selectAllFields()
            runCurrent()
            assertNull(rainfallRepository.requests.last().fieldIds)
            assertEquals(4, rainfallRepository.requests.size)
            assertEquals(3, assertIs<RainfallQueryState.Ready>(viewModel.uiState.value.query).fieldSummaries.size)
        }

    @Test
    fun fieldChoicesAndSummariesReactToFieldRepositoryChangesWithoutRequery() =
        runTest(testDispatcher) {
            val fieldRepository = FakeFieldRepository(listOf(FIELDS[0], FIELDS[1]))
            val rainfallRepository = FakeRainfallQueryRepository(mainReadings())
            val viewModel = newViewModel(fieldRepository, rainfallRepository)
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()

            val before =
                assertIs<LoadState.Content<List<RainfallFieldOption>>>(
                    viewModel.uiState.value.fieldChoices,
                ).value
            assertEquals(listOf(ID_A, ID_B), before.map { it.id })

            val created =
                fieldRepository.create(
                    id = ID_C,
                    values =
                        FieldValues(
                            name = requireNotNull(FieldName.parse("El Molino")),
                            area = requireNotNull(Hectares.parse("3")),
                            activities = requireNotNull(FieldActivities.of(true, true)),
                        ),
                )
            assertIs<FieldSaveResult.Saved>(created)
            runCurrent()

            val after =
                assertIs<LoadState.Content<List<RainfallFieldOption>>>(
                    viewModel.uiState.value.fieldChoices,
                ).value
            assertEquals(listOf(ID_A, ID_B, ID_C), after.map { it.id })
            val ready = assertIs<RainfallQueryState.Ready>(viewModel.uiState.value.query)
            assertEquals(listOf(ID_A, ID_B, ID_C), ready.fieldSummaries.map { it.fieldId })
            assertNull(ready.fieldSummaries.last().totalTenths)
            assertEquals(1, rainfallRepository.requests.size)
        }

    @Test
    fun presetAndCustomRangesResolveCivilDatesAndIgnoreReversedCustomRange() =
        runTest(testDispatcher) {
            val fieldRepository = FakeFieldRepository(FIELDS)
            val rainfallRepository = FakeRainfallQueryRepository(mainReadings())
            val viewModel = newViewModel(fieldRepository, rainfallRepository)
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()

            viewModel.selectPeriod(RainfallPeriod.LAST_7_DAYS)
            runCurrent()
            val weekRange = RainfallRange(TODAY.minusDays(6), TODAY)
            assertEquals(RainfallPeriodFilter.Preset(RainfallPeriod.LAST_7_DAYS), viewModel.uiState.value.periodFilter)
            assertEquals(weekRange, viewModel.uiState.value.range)
            assertEquals(weekRange, rainfallRepository.requests.last().range)
            assertEquals(RainfallGranularity.DAY, viewModel.uiState.value.suggestedGranularity)

            val customStart = LocalDate.of(2026, 11, 19)
            val customRange = RainfallRange(customStart, TODAY)
            viewModel.selectCustomRange(customStart, TODAY)
            runCurrent()
            val customState = viewModel.uiState.value
            assertEquals(RainfallPeriodFilter.Custom(customRange), customState.periodFilter)
            assertEquals(customRange, customState.range)
            assertEquals(customRange, rainfallRepository.requests.last().range)
            assertEquals(RainfallGranularity.WEEK, customState.suggestedGranularity)
            assertEquals(RainfallGranularity.WEEK, customState.granularity)
            assertFalse(customState.granularityIsCustom)

            val requestsBeforeInvalid = rainfallRepository.requests.size
            viewModel.selectCustomRange(TODAY, TODAY.minusDays(1))
            runCurrent()
            assertEquals(customRange, viewModel.uiState.value.range)
            assertEquals(RainfallPeriodFilter.Custom(customRange), viewModel.uiState.value.periodFilter)
            assertEquals(requestsBeforeInvalid, rainfallRepository.requests.size)

            viewModel.selectPeriod(RainfallPeriod.LAST_12_MONTHS)
            runCurrent()
            val last12MonthsRange = RainfallRange(LocalDate.of(2026, 1, 1), TODAY)
            assertEquals(last12MonthsRange, viewModel.uiState.value.range)
            assertEquals(
                RainfallPeriodFilter.Preset(RainfallPeriod.LAST_12_MONTHS),
                viewModel.uiState.value.periodFilter,
            )
            assertEquals(RainfallGranularity.MONTH, viewModel.uiState.value.suggestedGranularity)
            assertEquals(last12MonthsRange, rainfallRepository.requests.last().range)
        }

    @Test
    fun granularityOverrideRecomputesSummariesWithoutRequeryingAndPeriodResetsIt() =
        runTest(testDispatcher) {
            val sameWeekReadings =
                listOf(
                    reading("sat", ID_A, LocalDate.of(2026, 12, 19), "4", Instant.parse("2026-12-19T10:00:00Z")),
                    reading("sun", ID_A, LocalDate.of(2026, 12, 20), "6", Instant.parse("2026-12-20T10:00:00Z")),
                )
            val fieldRepository = FakeFieldRepository(listOf(FIELDS[0]))
            val rainfallRepository = FakeRainfallQueryRepository(sameWeekReadings)
            val viewModel = newViewModel(fieldRepository, rainfallRepository)
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()

            viewModel.selectCustomRange(LocalDate.of(2026, 11, 19), TODAY)
            runCurrent()
            val weekSummary = assertIs<RainfallQueryState.Ready>(viewModel.uiState.value.query).fieldSummaries.single()
            assertEquals(
                listOf(RainfallBucket(LocalDate.of(2026, 12, 14), 100.toBigInteger(), 100.toBigInteger())),
                weekSummary.buckets,
            )
            val requestsBeforeGranularity = rainfallRepository.requests.size
            assertEquals(RainfallGranularity.WEEK, viewModel.uiState.value.granularity)
            assertFalse(viewModel.uiState.value.granularityIsCustom)

            viewModel.selectGranularity(RainfallGranularity.DAY)
            runCurrent()
            val dayState = viewModel.uiState.value
            assertEquals(RainfallGranularity.DAY, dayState.granularity)
            assertEquals(RainfallGranularity.WEEK, dayState.suggestedGranularity)
            assertTrue(dayState.granularityIsCustom)
            val daySummary = assertIs<RainfallQueryState.Ready>(dayState.query).fieldSummaries.single()
            assertEquals(
                listOf(
                    RainfallBucket(LocalDate.of(2026, 12, 19), 40.toBigInteger(), 40.toBigInteger()),
                    RainfallBucket(LocalDate.of(2026, 12, 20), 60.toBigInteger(), 100.toBigInteger()),
                ),
                daySummary.buckets,
            )
            assertEquals(requestsBeforeGranularity, rainfallRepository.requests.size)

            viewModel.useSuggestedGranularity()
            runCurrent()
            assertEquals(RainfallGranularity.WEEK, viewModel.uiState.value.granularity)
            assertFalse(viewModel.uiState.value.granularityIsCustom)

            viewModel.selectGranularity(RainfallGranularity.DAY)
            runCurrent()
            viewModel.selectPeriod(RainfallPeriod.LAST_12_MONTHS)
            runCurrent()
            val afterPeriod = viewModel.uiState.value
            assertEquals(RainfallGranularity.MONTH, afterPeriod.granularity)
            assertEquals(RainfallGranularity.MONTH, afterPeriod.suggestedGranularity)
            assertFalse(afterPeriod.granularityIsCustom)
            assertEquals(RainfallRange(LocalDate.of(2026, 1, 1), TODAY), rainfallRepository.requests.last().range)
        }

    @Test
    @Suppress("LongMethod")
    fun filterPeriodTabAndGranularitySurviveRecreationOverContextualEntry() =
        runTest(testDispatcher) {
            val fieldRepository = FakeFieldRepository(FIELDS)
            val rainfallRepository = FakeRainfallQueryRepository(mainReadings())
            val saved = SavedStateHandle()
            val first = newViewModel(fieldRepository, rainfallRepository, savedStateHandle = saved)
            backgroundScope.launch { first.uiState.collect() }
            runCurrent()

            first.selectFields(setOf(ID_B))
            first.selectCustomRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31))
            first.selectGranularity(RainfallGranularity.WEEK)
            runCurrent()

            val lastRequest = rainfallRepository.requests.last()
            assertEquals(setOf(ID_B), lastRequest.fieldIds)
            assertEquals(RainfallRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31)), lastRequest.range)
            val ready = assertIs<RainfallQueryState.Ready>(first.uiState.value.query)
            assertEquals(listOf("b-jan"), ready.readings.map { it.id.value })
            assertEquals(550.toBigInteger(), ready.fieldSummaries.single().totalTenths)

            val requestsBeforeTab = rainfallRepository.requests.size
            first.selectTab(RainfallTab.HISTORY)
            runCurrent()
            assertEquals(requestsBeforeTab, rainfallRepository.requests.size)
            assertEquals(RainfallTab.HISTORY, first.uiState.value.tab)
            assertEquals(RainfallFieldFilter.SelectedFields(setOf(ID_B)), first.uiState.value.fieldFilter)
            assertEquals(
                RainfallPeriodFilter.Custom(RainfallRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31))),
                first.uiState.value.periodFilter,
            )

            val restoredRainfall = FakeRainfallQueryRepository(mainReadings())
            val restored =
                newViewModel(
                    FakeFieldRepository(FIELDS),
                    restoredRainfall,
                    savedStateHandle = saved.restoredCopy(),
                    initialFieldId = ID_A,
                )
            val restoredInitial = restored.uiState.value
            assertEquals(RainfallFieldFilter.SelectedFields(setOf(ID_B)), restoredInitial.fieldFilter)
            assertEquals(
                RainfallPeriodFilter.Custom(RainfallRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31))),
                restoredInitial.periodFilter,
            )
            assertEquals(RainfallRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31)), restoredInitial.range)
            assertEquals(RainfallTab.HISTORY, restoredInitial.tab)
            assertEquals(RainfallGranularity.WEEK, restoredInitial.granularity)
            assertEquals(RainfallGranularity.DAY, restoredInitial.suggestedGranularity)
            assertTrue(restoredInitial.granularityIsCustom)

            backgroundScope.launch { restored.uiState.collect() }
            runCurrent()
            val restoredRequest = restoredRainfall.requests.single()
            assertEquals(setOf(ID_B), restoredRequest.fieldIds)
            assertEquals(RainfallRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31)), restoredRequest.range)
            val restoredReady = assertIs<RainfallQueryState.Ready>(restored.uiState.value.query)
            assertEquals(550.toBigInteger(), restoredReady.fieldSummaries.single().totalTenths)
        }

    @Test
    fun explicitEmptyAndExplicitAllSelectionsSurviveRecreation() =
        runTest(testDispatcher) {
            val savedEmpty = SavedStateHandle()
            val emptyViewModel =
                newViewModel(
                    FakeFieldRepository(FIELDS),
                    FakeRainfallQueryRepository(mainReadings()),
                    savedStateHandle = savedEmpty,
                )
            emptyViewModel.selectFields(emptySet())
            val restoredEmpty =
                newViewModel(
                    FakeFieldRepository(FIELDS),
                    FakeRainfallQueryRepository(mainReadings()),
                    savedStateHandle = savedEmpty.restoredCopy(),
                    initialFieldId = ID_A,
                )
            assertEquals(RainfallFieldFilter.SelectedFields(emptySet()), restoredEmpty.uiState.value.fieldFilter)
            assertTrue(restoredEmpty.uiState.value.isEmptySelection)

            val savedAll = SavedStateHandle()
            val contextualViewModel =
                newViewModel(
                    FakeFieldRepository(FIELDS),
                    FakeRainfallQueryRepository(mainReadings()),
                    savedStateHandle = savedAll,
                    initialFieldId = ID_A,
                )
            assertEquals(RainfallFieldFilter.SelectedFields(setOf(ID_A)), contextualViewModel.uiState.value.fieldFilter)
            contextualViewModel.selectAllFields()
            val restoredAll =
                newViewModel(
                    FakeFieldRepository(FIELDS),
                    FakeRainfallQueryRepository(mainReadings()),
                    savedStateHandle = savedAll.restoredCopy(),
                    initialFieldId = ID_A,
                )
            assertEquals(RainfallFieldFilter.AllFields, restoredAll.uiState.value.fieldFilter)
        }

    @Test
    fun queryErrorReplacesStaleReadyDataAndRetryRecovers() =
        runTest(testDispatcher) {
            val fieldRepository = FakeFieldRepository(FIELDS)
            val rainfallRepository =
                FakeRainfallQueryRepository(mainReadings()).apply {
                    readingsFailure = IOException("rainfall read failed")
                }
            val viewModel = newViewModel(fieldRepository, rainfallRepository)
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()

            val failed = viewModel.uiState.value
            assertIs<LoadState.Content<List<RainfallFieldOption>>>(failed.fieldChoices)
            assertEquals(RainfallQueryState.Error, failed.query)
            assertTrue(failed.readings.isEmpty())
            assertTrue(failed.fieldSummaries.isEmpty())

            rainfallRepository.readingsFailure = null
            viewModel.retry()
            runCurrent()
            val ready = assertIs<RainfallQueryState.Ready>(viewModel.uiState.value.query)
            assertEquals(listOf("a-3", "b-1", "a-2", "a-1"), ready.readings.map { it.id.value })
            assertEquals(2, rainfallRepository.requests.size)

            rainfallRepository.readingsFailure = IOException("rainfall read failed again")
            viewModel.selectFields(setOf(ID_B))
            runCurrent()
            assertEquals(RainfallQueryState.Error, viewModel.uiState.value.query)
            assertTrue(
                viewModel.uiState.value.readings
                    .isEmpty(),
            )
            assertEquals(RainfallFieldFilter.SelectedFields(setOf(ID_B)), viewModel.uiState.value.fieldFilter)

            rainfallRepository.readingsFailure = null
            viewModel.retry()
            runCurrent()
            val filtered = assertIs<RainfallQueryState.Ready>(viewModel.uiState.value.query)
            assertEquals(listOf("b-1"), filtered.readings.map { it.id.value })
            assertEquals(listOf(ID_B), filtered.fieldSummaries.map { it.fieldId })
            assertEquals(4, rainfallRepository.requests.size)
        }

    @Test
    fun fieldRepositoryErrorSurfacesAsQueryErrorAndRetryRecovers() =
        runTest(testDispatcher) {
            val fieldRepository =
                FakeFieldRepository(FIELDS).apply {
                    fieldsFailure = IOException("fields read failed")
                }
            val rainfallRepository = FakeRainfallQueryRepository(mainReadings())
            val viewModel = newViewModel(fieldRepository, rainfallRepository)
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()

            assertEquals(LoadState.Error, viewModel.uiState.value.fieldChoices)
            assertEquals(RainfallQueryState.Error, viewModel.uiState.value.query)

            fieldRepository.fieldsFailure = null
            viewModel.retry()
            runCurrent()
            assertIs<LoadState.Content<List<RainfallFieldOption>>>(viewModel.uiState.value.fieldChoices)
            val ready = assertIs<RainfallQueryState.Ready>(viewModel.uiState.value.query)
            assertEquals(3, ready.fieldSummaries.size)
        }

    @Test
    fun changingFiltersClearsStaleReadingsAndCancelsThePreviousQuery() =
        runTest(testDispatcher) {
            val fieldRepository = FakeFieldRepository(FIELDS)
            val rainfallRepository = FakeRainfallQueryRepository(mainReadings())
            val viewModel = newViewModel(fieldRepository, rainfallRepository)
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()
            assertIs<RainfallQueryState.Ready>(viewModel.uiState.value.query)
            assertEquals(1, rainfallRepository.requests.size)

            val gateB = CompletableDeferred<Unit>()
            rainfallRepository.beforeEmit = { request ->
                if (request.fieldIds == setOf(ID_B)) gateB.await()
            }
            viewModel.selectFields(setOf(ID_B))
            runCurrent()
            val pending = viewModel.uiState.value
            assertEquals(RainfallFieldFilter.SelectedFields(setOf(ID_B)), pending.fieldFilter)
            assertEquals(RainfallQueryState.Loading, pending.query)
            assertTrue(pending.readings.isEmpty())
            assertTrue(pending.fieldSummaries.isEmpty())

            gateB.complete(Unit)
            runCurrent()
            val filtered = assertIs<RainfallQueryState.Ready>(viewModel.uiState.value.query)
            assertEquals(listOf("b-1"), filtered.readings.map { it.id.value })
            assertEquals(listOf(ID_B), filtered.fieldSummaries.map { it.fieldId })

            val gateA = CompletableDeferred<Unit>()
            val secondGateB = CompletableDeferred<Unit>()
            rainfallRepository.beforeEmit = { request ->
                when (request.fieldIds) {
                    setOf(ID_A) -> gateA.await()
                    setOf(ID_B) -> secondGateB.await()
                    else -> Unit
                }
            }
            viewModel.selectFields(setOf(ID_A))
            runCurrent()
            viewModel.selectFields(setOf(ID_B))
            runCurrent()
            gateA.complete(Unit)
            runCurrent()
            assertEquals(RainfallQueryState.Loading, viewModel.uiState.value.query)
            assertEquals(RainfallFieldFilter.SelectedFields(setOf(ID_B)), viewModel.uiState.value.fieldFilter)

            secondGateB.complete(Unit)
            runCurrent()
            val latest = assertIs<RainfallQueryState.Ready>(viewModel.uiState.value.query)
            assertEquals(listOf("b-1"), latest.readings.map { it.id.value })
            assertEquals(listOf(ID_B), latest.fieldSummaries.map { it.fieldId })
        }

    @Test
    fun reactiveReadingChangesUpdateHistoryAndSummariesWithoutRequery() =
        runTest(testDispatcher) {
            val fieldRepository = FakeFieldRepository(FIELDS)
            val rainfallRepository = FakeRainfallQueryRepository(mainReadings())
            val viewModel = newViewModel(fieldRepository, rainfallRepository)
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()

            val added = reading("b-2", ID_B, DAY_TWO, "5", Instant.parse("2026-12-21T12:00:00Z"))
            rainfallRepository.stored.value = mainReadings() + added
            runCurrent()

            val ready = assertIs<RainfallQueryState.Ready>(viewModel.uiState.value.query)
            assertEquals(listOf("b-2", "a-3", "b-1", "a-2", "a-1"), ready.readings.map { it.id.value })
            val summaryB = ready.fieldSummaries.single { it.fieldId == ID_B }
            assertEquals(280.toBigInteger(), summaryB.totalTenths)
            assertEquals(2, summaryB.rainyDays)
            assertEquals(DAY_TWO, summaryB.lastRecordedOn)
            assertEquals(DAY_ONE, summaryB.wettestDay?.start)
            assertEquals(230.toBigInteger(), summaryB.wettestDay?.tenths)
            assertEquals(
                listOf(
                    RainfallBucket(DAY_ONE, 230.toBigInteger(), 230.toBigInteger()),
                    RainfallBucket(DAY_TWO, 50.toBigInteger(), 280.toBigInteger()),
                ),
                summaryB.buckets,
            )
            assertEquals(1, rainfallRepository.requests.size)
        }

    @Suppress("LongParameterList") // Test factory mirrors the ViewModel constructor without production defaults.
    private fun newViewModel(
        fieldRepository: FieldRepository,
        rainfallRepository: RainfallRepository,
        savedStateHandle: SavedStateHandle = SavedStateHandle(),
        initialFieldId: FieldId? = null,
        civilToday: LocalDate = TODAY,
        computeDispatcher: CoroutineDispatcher = testDispatcher,
    ): RainfallViewModel =
        RainfallViewModel(
            fieldRepository = fieldRepository,
            rainfallRepository = rainfallRepository,
            savedStateHandle = savedStateHandle,
            initialFieldId = initialFieldId,
            today = { civilToday },
            computeDispatcher = computeDispatcher,
        )

    private fun SavedStateHandle.restoredCopy(): SavedStateHandle {
        val entries = keys().associateWith { key -> get<Any>(key) }
        return SavedStateHandle(entries)
    }

    internal companion object {
        val TODAY: LocalDate = LocalDate.of(2026, 12, 29)
        val DAY_ONE: LocalDate = LocalDate.of(2026, 12, 20)
        val DAY_TWO: LocalDate = LocalDate.of(2026, 12, 21)
        val JANUARY_READING_DAY: LocalDate = LocalDate.of(2026, 1, 15)
        val ID_A: FieldId = requireNotNull(FieldId.parse("field-a"))
        val ID_B: FieldId = requireNotNull(FieldId.parse("field-b"))
        val ID_C: FieldId = requireNotNull(FieldId.parse("field-c"))
        val FIELDS =
            listOf(
                testField("field-a", "La Esperanza", "10", agriculture = true, livestock = false),
                testField("field-b", "San José", "5", agriculture = false, livestock = true),
                testField("field-c", "El Molino", "3", agriculture = true, livestock = true),
            )

        fun mainReadings(): List<RainfallReading> =
            listOf(
                reading("a-1", ID_A, DAY_ONE, "10.5", Instant.parse("2026-12-20T10:00:00Z")),
                reading("a-2", ID_A, DAY_ONE, "12,5", Instant.parse("2026-12-20T11:00:00Z")),
                reading("a-3", ID_A, DAY_TWO, "0", Instant.parse("2026-12-21T09:00:00Z")),
                reading("b-1", ID_B, DAY_ONE, "23", Instant.parse("2026-12-20T15:00:00Z")),
                reading("b-jan", ID_B, JANUARY_READING_DAY, "55", Instant.parse("2026-01-15T12:00:00Z")),
                reading("a-old", ID_A, LocalDate.of(2026, 11, 1), "50", Instant.parse("2026-11-01T12:00:00Z")),
            )

        fun reading(
            id: String,
            fieldId: FieldId,
            on: LocalDate,
            amount: String,
            createdAt: Instant,
        ): RainfallReading =
            RainfallReading(
                id = requireNotNull(RainfallId.parse(id)),
                fieldId = fieldId,
                on = on,
                amount = requireNotNull(RainfallAmount.parse(amount)),
                notes = null,
                createdAt = createdAt,
                modifiedAt = createdAt,
            )
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class RainfallViewModelOrderingTest {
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
    fun pendingFieldDoesNotInheritPreviousReadErrorDuringAba() =
        runTest(testDispatcher) {
            val compute = PausingDispatcher(testDispatcher)
            val fieldA = setOf(RainfallViewModelTest.ID_A)
            val fieldB = setOf(RainfallViewModelTest.ID_B)
            val repository =
                FakeRainfallQueryRepository(RainfallViewModelTest.mainReadings()).apply {
                    readingsFailure = IOException("old field failed")
                }
            val viewModel =
                RainfallViewModel(
                    FakeFieldRepository(RainfallViewModelTest.FIELDS),
                    repository,
                    initialFieldId = fieldA.single(),
                    today = { RainfallViewModelTest.TODAY },
                    computeDispatcher = compute,
                )
            backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()
            assertEquals(RainfallQueryState.Error, viewModel.uiState.value.query)

            val gateA = CompletableDeferred<Unit>()
            val gateB = CompletableDeferred<Unit>()
            repository.readingsFailure = null
            repository.beforeEmit = { request ->
                when (request.fieldIds) {
                    fieldA -> gateA.await()
                    fieldB -> gateB.await()
                }
            }
            compute.paused = true
            viewModel.selectFields(fieldB)
            runCurrent()
            val pendingB = viewModel.uiState.value
            compute.resume()
            runCurrent()
            assertEquals(listOf(fieldA, fieldB), repository.requests.map { it.fieldIds })

            viewModel.selectFields(fieldA)
            runCurrent()
            gateB.complete(Unit)
            runCurrent()
            val pendingA = viewModel.uiState.value
            gateA.complete(Unit)
            runCurrent()

            assertEquals(RainfallFieldFilter.SelectedFields(fieldB), pendingB.fieldFilter)
            assertEquals(RainfallQueryState.Loading, pendingB.query)
            assertEquals(RainfallFieldFilter.SelectedFields(fieldA), pendingA.fieldFilter)
            assertEquals(RainfallQueryState.Loading, pendingA.query)
            assertEquals(listOf(fieldA, fieldB, fieldA), repository.requests.map { it.fieldIds })
            val readings = viewModel.uiState.value.readings
            assertEquals(listOf("a-3", "a-2", "a-1"), readings.map { it.id.value })
        }
}

private class PausingDispatcher(
    private val delegate: CoroutineDispatcher,
) : CoroutineDispatcher() {
    private val pending = mutableListOf<Pair<CoroutineContext, Runnable>>()
    var paused = false

    override fun dispatch(
        context: CoroutineContext,
        block: Runnable,
    ) {
        if (paused) pending += context to block else delegate.dispatch(context, block)
    }

    fun resume() {
        paused = false
        pending.forEach { (context, block) -> delegate.dispatch(context, block) }
        pending.clear()
    }
}

private class FakeRainfallQueryRepository(
    initial: List<RainfallReading> = emptyList(),
) : RainfallRepository {
    data class ReadingsRequest(
        val fieldIds: Set<FieldId>?,
        val range: RainfallRange,
    )

    val stored = MutableStateFlow(initial)
    val requests = mutableListOf<ReadingsRequest>()
    var readingsFailure: Exception? = null
    var beforeEmit: suspend (ReadingsRequest) -> Unit = {}

    override fun readings(
        fieldIds: Set<FieldId>?,
        range: RainfallRange,
    ): Flow<List<RainfallReading>> =
        flow {
            val request = ReadingsRequest(fieldIds, range)
            requests += request
            beforeEmit(request)
            readingsFailure?.let { throw it }
            emitAll(
                stored.map { readings ->
                    readings.filter { reading ->
                        reading.on in range && (fieldIds == null || reading.fieldId in fieldIds)
                    }
                },
            )
        }

    override suspend fun find(id: RainfallId): RainfallReading? = stored.value.firstOrNull { it.id == id }

    override suspend fun record(batch: RainfallBatch): RainfallWriteResult = error("not part of the query contract")

    override suspend fun edit(
        id: RainfallId,
        values: RainfallValues,
    ): RainfallWriteResult = error("not part of the query contract")

    override suspend fun delete(id: RainfallId): Boolean = error("not part of the query contract")
}
