package com.joseslavkis.agro.mobile.home

import com.joseslavkis.agro.mobile.LoadState
import com.joseslavkis.agro.mobile.core.domain.fields.Hectares
import com.joseslavkis.agro.mobile.fields.FakeFieldRepository
import com.joseslavkis.agro.mobile.fields.testField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun emptyDatabaseShowsEmptyStateAfterLoading() =
        runTest(dispatcher) {
            val viewModel = HomeViewModel(FakeFieldRepository())
            assertEquals(LoadState.Loading, viewModel.uiState.value)
            assertEquals(LoadState.Empty, viewModel.uiState.first { it !is LoadState.Loading })
        }

    @Test
    fun populatedDatabaseShowsRealCountAndExactTotalArea() =
        runTest(dispatcher) {
            val repository =
                FakeFieldRepository(
                    listOf(
                        testField("field-1", "Lote Sur", "10.5", agriculture = true, livestock = false),
                        testField("field-2", "Lote Norte", "0,25", agriculture = false, livestock = true),
                    ),
                )
            val viewModel = HomeViewModel(repository)
            val state = assertIs<LoadState.Content<HomeSummary>>(viewModel.uiState.first { it is LoadState.Content })
            assertEquals(2, state.value.fieldCount)
            assertEquals(requireNotNull(Hectares.parse("10.75")), state.value.totalArea)
            assertEquals(107_500L, state.value.totalArea.squareMeters)
        }

    @Test
    fun repositoryFailureShowsErrorState() =
        runTest(dispatcher) {
            val repository = FakeFieldRepository().apply { fieldsFailure = IOException("unreadable") }
            val viewModel = HomeViewModel(repository)
            assertEquals(LoadState.Error, viewModel.uiState.first { it !is LoadState.Loading })
        }
}
