package com.joseslavkis.agro.mobile

import androidx.navigation.NavController
import androidx.navigation.NavDestination
import androidx.navigation.NavDestinationBuilder
import androidx.navigation.NavGraphBuilder
import androidx.navigation.Navigator
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AgroNavigatorTest {
    @Test
    fun staleSourceCallbacksCannotNavigate() {
        val (navController, navigator) = buildNavigator()
        val fieldId = FieldId.generate()

        assertTrue(navigator.navigate(AgroDestination.Inicio, AgroDestination.Fields))
        assertEquals(AgroDestination.Fields.route, navController.currentRoute())
        assertEquals(2, navController.stackSize())

        assertFalse(navigator.navigate(AgroDestination.Inicio, AgroDestination.NewField))
        assertFalse(navigator.navigate(AgroDestination.Inicio, AgroDestination.Fields))
        assertEquals(AgroDestination.Fields.route, navController.currentRoute())
        assertEquals(2, navController.stackSize())

        assertTrue(
            navigator.navigate(
                AgroDestination.Fields,
                AgroDestination.FieldDetail.withFieldId(fieldId),
            ),
        )
        assertEquals(AgroDestination.FieldDetail.route, navController.currentRoute())
        assertEquals(3, navController.stackSize())

        assertFalse(
            navigator.navigate(
                AgroDestination.Fields,
                AgroDestination.FieldDetail.withFieldId(FieldId.generate()),
            ),
        )
        assertEquals(3, navController.stackSize())

        assertTrue(
            navigator.navigate(
                AgroDestination.FieldDetail,
                AgroDestination.EditField.withFieldId(fieldId),
            ),
        )
        assertEquals(AgroDestination.EditField.route, navController.currentRoute())
        assertEquals(4, navController.stackSize())

        assertFalse(
            navigator.navigate(
                AgroDestination.FieldDetail,
                AgroDestination.EditField.withFieldId(fieldId),
            ),
        )
        assertEquals(4, navController.stackSize())
    }

    @Test
    fun backPopsOneScreenAndRejectsStaleCallbacks() {
        val (navController, navigator) = buildNavigator()
        val fieldId = FieldId.generate()
        assertTrue(navigator.navigate(AgroDestination.Inicio, AgroDestination.Fields))
        assertTrue(navigator.navigate(AgroDestination.Fields, AgroDestination.FieldDetail.withFieldId(fieldId)))
        assertTrue(navigator.navigate(AgroDestination.FieldDetail, AgroDestination.EditField.withFieldId(fieldId)))

        assertFalse(navigator.back(AgroDestination.FieldDetail))
        assertEquals(AgroDestination.EditField.route, navController.currentRoute())
        assertEquals(4, navController.stackSize())

        assertTrue(navigator.back(AgroDestination.EditField))
        assertEquals(AgroDestination.FieldDetail.route, navController.currentRoute())
        assertEquals(3, navController.stackSize())

        assertFalse(navigator.back(AgroDestination.EditField))
        assertEquals(AgroDestination.FieldDetail.route, navController.currentRoute())
        assertEquals(3, navController.stackSize())

        assertTrue(navigator.back(AgroDestination.FieldDetail))
        assertEquals(AgroDestination.Fields.route, navController.currentRoute())
        assertEquals(2, navController.stackSize())

        assertFalse(navigator.back(AgroDestination.FieldDetail))
        assertEquals(AgroDestination.Fields.route, navController.currentRoute())

        assertTrue(navigator.back(AgroDestination.Fields))
        assertEquals(AgroDestination.Inicio.route, navController.currentRoute())
        assertEquals(1, navController.stackSize())

        assertFalse(navigator.back(AgroDestination.Fields))
        assertFalse(navigator.back(AgroDestination.Inicio))
        assertEquals(AgroDestination.Inicio.route, navController.currentRoute())
        assertEquals(1, navController.stackSize())
    }

    @Test
    fun repeatedNavigationAndBackKeepSingleDestinationsAndStartRoot() {
        val (navController, navigator) = buildNavigator()

        assertTrue(navigator.navigate(AgroDestination.Inicio, AgroDestination.Fields))
        assertFalse(navigator.navigate(AgroDestination.Inicio, AgroDestination.Fields))
        assertEquals(2, navController.stackSize())

        assertTrue(navigator.back(AgroDestination.Fields))
        assertFalse(navigator.back(AgroDestination.Fields))
        assertEquals(AgroDestination.Inicio.route, navController.currentRoute())
        assertEquals(1, navController.stackSize())

        assertFalse(navController.popBackStack(AgroDestination.Inicio.route, inclusive = false))
        assertEquals(AgroDestination.Inicio.route, navController.currentRoute())
        assertEquals(1, navController.stackSize())
        assertFalse(navigator.back(AgroDestination.Inicio))
        assertEquals(AgroDestination.Inicio.route, navController.currentRoute())
    }

    private fun buildNavigator(): Pair<NavController, AgroNavigator> {
        val navController = NavController(RuntimeEnvironment.getApplication())
        val testNavigator = TestNavigator()
        navController.navigatorProvider.addNavigator(TEST_NAVIGATOR, testNavigator)
        val graph: NavGraphBuilder =
            NavGraphBuilder(
                navController.navigatorProvider,
                AgroDestination.Inicio.route,
                null,
            )
        listOf(
            AgroDestination.Inicio,
            AgroDestination.Fields,
            AgroDestination.NewField,
            AgroDestination.FieldDetail,
            AgroDestination.EditField,
            AgroDestination.Updates,
        ).forEach { destination ->
            graph.addDestination(NavDestinationBuilder(testNavigator, destination.route).build())
        }
        navController.graph = graph.build()
        return navController to AgroNavigator(navController)
    }

    private fun NavController.currentRoute(): String? = currentBackStackEntry?.destination?.route

    private fun NavController.stackSize(): Int = currentBackStack.value.count { it.destination.route != null }

    @Navigator.Name(TEST_NAVIGATOR)
    private class TestNavigator : Navigator<NavDestination>() {
        override fun createDestination(): NavDestination = NavDestination(this)
    }

    private companion object {
        const val TEST_NAVIGATOR = "test"
    }
}
