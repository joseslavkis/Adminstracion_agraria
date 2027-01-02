package com.joseslavkis.agro.mobile.livestock

import android.annotation.SuppressLint
import android.content.Context
import com.joseslavkis.agro.mobile.R
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LivestockDiscoveryPreferencesTest {
    private val app: Context
        get() = RuntimeEnvironment.getApplication()

    @BeforeTest
    @SuppressLint("ApplySharedPref")
    fun clearDiscoveryPreferences() {
        app
            .getSharedPreferences("feature_discovery", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun welcomeAppearsOnceOnHomeAndSurvivesRestart() =
        runTest {
            val store = SharedPreferencesLivestockWelcomeStore(app)
            assertFalse(store.isAcknowledged())
            assertTrue(
                shouldShowLivestockWelcome(
                    acknowledged = store.isAcknowledged(),
                    isHomeRoute = true,
                    priorityNoticeVisible = false,
                ),
            )
            assertTrue(store.acknowledge())
            val restarted = SharedPreferencesLivestockWelcomeStore(app)
            assertTrue(restarted.isAcknowledged())
            assertFalse(
                shouldShowLivestockWelcome(
                    acknowledged = restarted.isAcknowledged(),
                    isHomeRoute = true,
                    priorityNoticeVisible = false,
                ),
            )
        }

    @Test
    fun acknowledgementUsesStableFeatureKeyFromDiscoveryPreferences() =
        runTest {
            assertTrue(SharedPreferencesLivestockWelcomeStore(app).acknowledge())
            val preferences = app.getSharedPreferences("feature_discovery", Context.MODE_PRIVATE)
            assertEquals(setOf("livestock_bovine_v1"), preferences.all.keys)
            assertTrue(preferences.getBoolean("livestock_bovine_v1", false))
            assertTrue(SharedPreferencesLivestockWelcomeStore(app).isAcknowledged())
        }

    @Test
    @SuppressLint("ApplySharedPref")
    fun acknowledgedWelcomeSurvivesNoticeDismissalKeys() =
        runTest {
            val preferences = app.getSharedPreferences("feature_discovery", Context.MODE_PRIVATE)
            preferences
                .edit()
                .putBoolean("livestock_bovine_v1", true)
                .putStringSet("livestock_notice_dismissed_fields", setOf("field-1"))
                .commit()
            assertTrue(SharedPreferencesLivestockWelcomeStore(app).isAcknowledged())
            assertFalse(shouldShowLivestockWelcome(true, isHomeRoute = true, priorityNoticeVisible = false))
            assertTrue(preferences.contains("livestock_notice_dismissed_fields"))
        }

    @Test
    fun welcomeIsHiddenWhileLoadingOrBlocked() {
        assertFalse(shouldShowLivestockWelcome(null, isHomeRoute = true, priorityNoticeVisible = false))
        assertFalse(shouldShowLivestockWelcome(false, isHomeRoute = true, priorityNoticeVisible = true))
        assertFalse(shouldShowLivestockWelcome(false, isHomeRoute = false, priorityNoticeVisible = false))
        assertFalse(
            shouldShowLivestockWelcome(
                acknowledged = false,
                isHomeRoute = true,
                priorityNoticeVisible = false,
                startupBlocked = true,
            ),
        )
        assertFalse(shouldShowLivestockWelcome(true, isHomeRoute = true, priorityNoticeVisible = false))
    }

    @Test
    fun welcomeStringsMatchProductCopy() {
        assertEquals("Ganadería bovina", app.getString(R.string.livestock_welcome_title))
        assertEquals(
            "Registrar las existencias de cada potrero.",
            app.getString(R.string.livestock_welcome_capability_stock),
        )
        assertEquals(
            "Trasladar ganado entre potreros y campos.",
            app.getString(R.string.livestock_welcome_capability_transfers),
        )
        assertEquals(
            "Cambiar categorías y registrar mortandad.",
            app.getString(R.string.livestock_welcome_capability_categories),
        )
        assertEquals(
            "Consultar historiales, gráficos e indicadores.",
            app.getString(R.string.livestock_welcome_capability_history),
        )
        assertEquals("Explorar Ganadería", app.getString(R.string.livestock_welcome_primary))
        assertEquals("Continuar", app.getString(R.string.livestock_welcome_secondary))
        assertEquals(
            "No pudimos guardar tu elección. Volvé a intentar.",
            app.getString(R.string.livestock_welcome_error),
        )
    }
}
