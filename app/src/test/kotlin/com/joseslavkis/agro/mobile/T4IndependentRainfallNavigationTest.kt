package com.joseslavkis.agro.mobile

import android.net.Uri
import androidx.lifecycle.ViewModelStore
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRepository
import com.joseslavkis.agro.mobile.fields.FakeFieldRepository
import com.joseslavkis.agro.mobile.rainfall.RainfallFieldFilter
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class T4IndependentRainfallNavigationTest {
    @Test
    fun realGraphPreservesLiteralLegacyQuery() {
        val nav = graph()
        val id = requireNotNull(FieldId.parse("sel:ñ &%,?+"))
        val route = newRainfallRoute(id)
        assertEquals("lluvias/nuevo?fieldId=sel%3A%C3%B1%20%26%25%2C%3F%2B", route)
        nav.navigate(route)
        assertEquals(id.value, nav.currentBackStackEntry?.arguments?.getString(FIELD_ID_ARG))
        nav.popBackStack()
        nav.navigate("lluvias/nuevo")
        assertNull(nav.currentBackStackEntry?.arguments?.getString(FIELD_ID_ARG))
    }

    @Test
    fun realGraphRestoresExistingFormBackStackAndDraft() {
        val old = graph(legacy = true)
        old.navigate("lluvias/nuevo?fieldId=field-a")
        old.currentBackStackEntry!!.savedStateHandle["rainfallForm.amount"] = "12,3"
        val saved = requireNotNull(old.saveState())
        val restored = graph(saved = saved)
        assertEquals("field-a", restored.currentBackStackEntry?.arguments?.getString(FIELD_ID_ARG))
        assertEquals("12,3", restored.currentBackStackEntry?.savedStateHandle?.get<String>("rainfallForm.amount"))
    }

    @Test
    fun realGraphNeverWidensSuppliedEmptyOrMalformedSelection() {
        val malformed =
            listOf(
                "",
                "%",
                "%ZZ",
                " ",
                "null",
                "field-a",
                "field-a,,field-b",
                "field-a,",
                "field-a,%",
                "field-a,field-a",
                "field-a,field-b,field-b",
                "selection=null",
                "selection=%25ZZ",
            )
        val results =
            malformed.associateWith { payload ->
                val nav = graph()
                val navigated =
                    try {
                        nav.navigate(scopeRoute(payload))
                        true
                    } catch (_: IllegalArgumentException) {
                        false
                    }
                val entry = nav.currentBackStackEntry
                if (navigated && entry?.destination?.route == AgroDestination.RainfallFormScope.route) {
                    parseRainfallScope(entry.arguments?.getString(SELECTION_ARG))
                } else {
                    null
                }
            }
        assertTrue(results.values.any { it != null }, "malformed scope probes must exercise the scoped destination")
        results.forEach { (payload, parsed) ->
            if (parsed != null) {
                assertEquals(
                    RainfallFieldFilter.SelectedFields(emptySet()),
                    parsed,
                    "payload '$payload'",
                )
            }
        }
    }

    @Test
    fun realGraphRoundTripsExplicitEmptyAndUriSensitiveSubset() {
        val first = requireNotNull(FieldId.parse("cañada, 100%/este?&+"))
        val second = requireNotNull(FieldId.parse("campo.1"))
        val subset = setOf(first, second)
        val cases =
            listOf(
                RainfallFieldFilter.SelectedFields(emptySet()) to AgroDestination.RainfallFormScope.route,
                RainfallFieldFilter.SelectedFields(subset) to AgroDestination.RainfallFormScope.route,
                RainfallFieldFilter.AllFields to AgroDestination.RainfallForm.route,
                RainfallFieldFilter.SelectedFields(setOf(second)) to AgroDestination.RainfallForm.route,
            )
        for ((selection, expectedRoute) in cases) {
            val nav = graph()
            nav.navigate(newRainfallRoute(selection))
            val entry = requireNotNull(nav.currentBackStackEntry)
            assertEquals(expectedRoute, entry.destination.route)
            assertEquals(selection, selectionOf(entry))
        }
    }

    @Test
    fun realGraphScopeDestinationKeepsBackGuardWorking() {
        val nav = graph()
        nav.navigate(AgroDestination.Rainfall.route)
        nav.navigate(newRainfallRoute(RainfallFieldFilter.SelectedFields(emptySet())))
        assertEquals(
            AgroDestination.RainfallFormScope.route,
            nav.currentBackStackEntry?.destination?.route,
        )
        val navigator = AgroNavigator(nav)
        assertTrue(navigator.back(AgroDestination.RainfallFormScope))
        assertEquals(AgroDestination.Rainfall.route, nav.currentBackStackEntry?.destination?.route)
    }

    private fun selectionOf(entry: NavBackStackEntry): RainfallFieldFilter =
        if (entry.destination.route == AgroDestination.RainfallFormScope.route) {
            parseRainfallScope(entry.arguments?.getString(SELECTION_ARG))
        } else {
            parseRainfallSelection(entry.arguments?.getString(FIELD_ID_ARG))
        }

    private fun scopeRoute(payload: String): String =
        AgroDestination.RainfallFormScope.route.substringBefore("{$SELECTION_ARG}") + Uri.encode(payload)

    private fun graph(
        legacy: Boolean = false,
        saved: android.os.Bundle? = null,
    ): NavHostController {
        val nav = NavHostController(RuntimeEnvironment.getApplication())
        nav.setViewModelStore(ViewModelStore())
        nav.navigatorProvider.addNavigator(ComposeNavigator())
        nav.restoreState(saved)
        val builder = NavGraphBuilder(nav.navigatorProvider, AgroDestination.Inicio.route, null)
        builder.composable(AgroDestination.Inicio.route) {}
        if (legacy) {
            builder.composable(
                "lluvias/nuevo?fieldId={fieldId}",
                listOf(
                    navArgument(FIELD_ID_ARG) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                ),
            ) {}
        } else {
            val repo =
                Proxy.newProxyInstance(
                    RainfallRepository::class.java.classLoader,
                    arrayOf(RainfallRepository::class.java),
                ) { _, method, _ -> error("Unexpected repository call: ${method.name}") } as RainfallRepository
            builder.rainfallDestinations(FakeFieldRepository(), repo, AgroNavigator(nav))
        }
        nav.graph = builder.build()
        return nav
    }
}
