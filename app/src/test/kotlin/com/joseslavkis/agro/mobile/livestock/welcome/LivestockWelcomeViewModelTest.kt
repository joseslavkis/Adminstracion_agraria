package com.joseslavkis.agro.mobile.livestock.welcome

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.joseslavkis.agro.mobile.livestock.LivestockWelcomePreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LivestockWelcomeViewModelTest {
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
    fun initialStateIsIdle() {
        val state = LivestockWelcomeViewModel(FakeWelcomeStore()).uiState.value
        assertEquals(LivestockWelcomeUiState(), state)
        assertFalse(state.acknowledging)
        assertFalse(state.acknowledgeError)
        assertNull(state.completedAction)
    }

    @Test
    fun exploreAcknowledgesOnceAndSignalsExploreAction() =
        runTest(dispatcher) {
            val store = FakeWelcomeStore()
            val viewModel = LivestockWelcomeViewModel(store)
            viewModel.exploreLivestock()
            assertTrue(viewModel.uiState.value.acknowledging)
            runCurrent()
            assertEquals(1, store.calls)
            assertTrue(store.isAcknowledged())
            assertEquals(
                LivestockWelcomeUiState(completedAction = LivestockWelcomeAction.ExploreLivestock),
                viewModel.uiState.value,
            )
            viewModel.consumeCompletedAction()
            assertEquals(LivestockWelcomeUiState(), viewModel.uiState.value)
        }

    @Test
    fun continueAcknowledgesOnceAndSignalsContinueAction() =
        runTest(dispatcher) {
            val store = FakeWelcomeStore()
            val viewModel = LivestockWelcomeViewModel(store)
            viewModel.continueToApp()
            assertTrue(viewModel.uiState.value.acknowledging)
            runCurrent()
            assertEquals(1, store.calls)
            assertTrue(store.isAcknowledged())
            assertEquals(
                LivestockWelcomeUiState(completedAction = LivestockWelcomeAction.Continue),
                viewModel.uiState.value,
            )
        }

    @Test
    fun repeatedActionsWhileAcknowledgingCallStoreOnceAndSignalOnce() =
        runTest(dispatcher) {
            val gate = CompletableDeferred<Unit>()
            val store = FakeWelcomeStore(gate = gate)
            val viewModel = LivestockWelcomeViewModel(store)
            viewModel.exploreLivestock()
            runCurrent()
            assertTrue(viewModel.uiState.value.acknowledging)
            viewModel.exploreLivestock()
            viewModel.continueToApp()
            runCurrent()
            assertEquals(1, store.calls)
            assertNull(viewModel.uiState.value.completedAction)
            gate.complete(Unit)
            runCurrent()
            assertEquals(1, store.calls)
            assertEquals(LivestockWelcomeAction.ExploreLivestock, viewModel.uiState.value.completedAction)
            viewModel.consumeCompletedAction()
            viewModel.continueToApp()
            runCurrent()
            assertEquals(1, store.calls)
            assertNull(viewModel.uiState.value.completedAction)
        }

    @Test
    fun failedAcknowledgementShowsErrorAndRetrySucceeds() =
        runTest(dispatcher) {
            val store = FakeWelcomeStore(result = false)
            val viewModel = LivestockWelcomeViewModel(store)
            viewModel.exploreLivestock()
            runCurrent()
            assertEquals(LivestockWelcomeUiState(acknowledgeError = true), viewModel.uiState.value)
            assertFalse(store.isAcknowledged())
            store.result = true
            viewModel.exploreLivestock()
            assertTrue(viewModel.uiState.value.acknowledging)
            assertFalse(viewModel.uiState.value.acknowledgeError)
            runCurrent()
            assertEquals(2, store.calls)
            assertTrue(store.isAcknowledged())
            assertEquals(
                LivestockWelcomeUiState(completedAction = LivestockWelcomeAction.ExploreLivestock),
                viewModel.uiState.value,
            )
        }

    @Test
    fun failedContinueShowsErrorWithoutSignallingContinue() =
        runTest(dispatcher) {
            val store = FakeWelcomeStore(result = false)
            val viewModel = LivestockWelcomeViewModel(store)
            viewModel.continueToApp()
            runCurrent()
            assertEquals(LivestockWelcomeUiState(acknowledgeError = true), viewModel.uiState.value)
            assertNull(viewModel.uiState.value.completedAction)
        }

    @Test
    fun clearingViewModelCancelsPendingAcknowledgementWithoutErrorOrNavigation() =
        runTest(dispatcher) {
            val gate = CompletableDeferred<Unit>()
            val store = FakeWelcomeStore(gate = gate)
            val viewModelStore = ViewModelStore()
            val provider = ViewModelProvider(viewModelStore, WelcomeViewModelFactory(store))
            val viewModel = provider[LivestockWelcomeViewModel::class.java]
            viewModel.exploreLivestock()
            runCurrent()
            assertTrue(viewModel.uiState.value.acknowledging)
            viewModelStore.clear()
            runCurrent()
            assertTrue(store.cancelled)
            assertEquals(1, store.calls)
            assertFalse(viewModel.uiState.value.acknowledgeError)
            assertNull(viewModel.uiState.value.completedAction)
        }
}

private class WelcomeViewModelFactory(
    private val store: LivestockWelcomePreferences,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = LivestockWelcomeViewModel(store) as T
}
