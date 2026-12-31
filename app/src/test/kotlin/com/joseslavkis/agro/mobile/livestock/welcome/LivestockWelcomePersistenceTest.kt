package com.joseslavkis.agro.mobile.livestock.welcome

import android.content.Context
import com.joseslavkis.agro.mobile.livestock.SharedPreferencesLivestockWelcomeStore
import com.joseslavkis.agro.mobile.livestock.shouldShowLivestockWelcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class LivestockWelcomePersistenceTest {
    private val app: Context
        get() = RuntimeEnvironment.getApplication()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        clearPreferences()
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        clearPreferences()
    }

    @Test
    fun exploringPersistsInRealPreferencesAndPolicyHidesWelcomeAfterRestart() {
        val store = SharedPreferencesLivestockWelcomeStore(app)
        assertFalse(store.isAcknowledged())
        assertTrue(
            shouldShowLivestockWelcome(
                acknowledged = store.isAcknowledged(),
                isHomeRoute = true,
                priorityNoticeVisible = false,
            ),
        )
        val viewModel = LivestockWelcomeViewModel(store)
        viewModel.exploreLivestock()
        val completed = runBlocking { viewModel.uiState.first { it.completedAction != null } }
        assertEquals(LivestockWelcomeAction.ExploreLivestock, completed.completedAction)
        assertFalse(completed.acknowledgeError)
        assertFalse(completed.acknowledging)
        val restarted = SharedPreferencesLivestockWelcomeStore(app)
        assertTrue(restarted.isAcknowledged())
        assertFalse(
            shouldShowLivestockWelcome(
                acknowledged = restarted.isAcknowledged(),
                isHomeRoute = true,
                priorityNoticeVisible = false,
            ),
        )
        assertEquals(LivestockWelcomeUiState(), LivestockWelcomeViewModel(restarted).uiState.value)
    }

    @Test
    fun continuingPersistsInRealPreferences() {
        val store = SharedPreferencesLivestockWelcomeStore(app)
        val viewModel = LivestockWelcomeViewModel(store)
        viewModel.continueToApp()
        val completed = runBlocking { viewModel.uiState.first { it.completedAction != null } }
        assertEquals(LivestockWelcomeAction.Continue, completed.completedAction)
        assertTrue(SharedPreferencesLivestockWelcomeStore(app).isAcknowledged())
    }

    private fun clearPreferences() {
        app
            .getSharedPreferences("feature_discovery", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }
}
