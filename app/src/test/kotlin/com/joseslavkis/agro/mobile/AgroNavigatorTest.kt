package com.joseslavkis.agro.mobile

import androidx.lifecycle.ViewModelStore
import androidx.navigation.NavController
import androidx.navigation.NavDestination
import androidx.navigation.NavDestinationBuilder
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.Navigator
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.fields.boundaryFromEncoded
import com.joseslavkis.agro.mobile.updates.UpdateNotice
import com.joseslavkis.agro.mobile.updates.testMetadata
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AgroNavigatorTest {
    @Test
    fun selectingPrimaryDestinationsKeepsHomeAsTheOnlyRootAndCannotDiscardAnEditor() {
        val (controller, navigator) = buildNavigator()
        assertTrue(navigator.selectPrimary(AgroDestination.Fields))
        assertFalse(navigator.selectPrimary(AgroDestination.Fields))
        assertTrue(navigator.selectPrimary(AgroDestination.Settings))
        assertEquals(2, controller.stackSize())
        assertTrue(navigator.navigate(AgroDestination.Settings, AgroDestination.Updates))
        assertFalse(navigator.selectPrimary(AgroDestination.Inicio))
        assertTrue(navigator.back(AgroDestination.Updates))
        assertEquals(AgroDestination.Settings.route, controller.currentRoute())
        assertTrue(navigator.selectPrimary(AgroDestination.Inicio))
        assertEquals(1, controller.stackSize())
        assertFalse(navigator.selectPrimary(AgroDestination.NewField))
    }

    @Test
    fun replacingRainfallEntryWithCorrectionDoesNotLeaveTheNewDraftBelow() {
        val (controller, navigator) = buildNavigator()
        assertTrue(navigator.selectPrimary(AgroDestination.Rainfall))
        assertTrue(navigator.navigate(AgroDestination.Rainfall, newRainfallRoute(null)))
        val editRoute =
            editRainfallRoute(
                com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallId
                    .generate(),
            )
        assertTrue(navigator.replace(AgroDestination.RainfallForm, editRoute))
        assertEquals(AgroDestination.RainfallEdit.route, controller.currentRoute())
        assertTrue(navigator.back(AgroDestination.RainfallEdit))
        assertEquals(AgroDestination.Rainfall.route, controller.currentRoute())
        assertEquals(2, controller.stackSize())
    }

    @Test
    fun updateWinsOverDiscoveryExceptInHiddenContexts() {
        val notice = UpdateNotice("0.1.0", 2, testMetadata())
        assertEquals("field_boundary_satellite", globalNotice(null, true, AgroDestination.Inicio.route, false)?.id)
        assertEquals("update:3", globalNotice(notice, true, AgroDestination.Inicio.route, false)?.id)
        assertEquals("update:3", globalNotice(notice, false, AgroDestination.Fields.route, false)?.id)
        assertNull(globalNotice(null, true, AgroDestination.Fields.route, false))
        assertNull(globalNotice(notice, true, AgroDestination.Updates.route, false))
        assertNull(globalNotice(notice, true, AgroDestination.FieldBoundary.route, false))
        assertNull(globalNotice(notice, true, AgroDestination.EditFieldBoundary.route, false))
        assertNull(globalNotice(notice, true, AgroDestination.NewFieldBoundary.route, false))
        assertNull(globalNotice(notice, true, AgroDestination.NewField.route, true))
    }

    @Test
    fun sectorDiscoveryYieldsToUpdateAndOnlyShowsInInicio() {
        val notice = UpdateNotice("0.1.0", 2, testMetadata())
        assertEquals(
            "field_sectors",
            globalNotice(null, true, AgroDestination.Inicio.route, false, sectorDiscovery = true)?.id,
        )
        assertEquals(
            "update:3",
            globalNotice(notice, true, AgroDestination.Inicio.route, false, sectorDiscovery = true)?.id,
        )
        assertNull(globalNotice(null, true, AgroDestination.Fields.route, false, sectorDiscovery = true))
        assertEquals(
            "field_boundary_satellite",
            globalNotice(null, true, AgroDestination.Inicio.route, false)?.id,
        )
    }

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
    fun expandedMapSharesOnlyTheMatchingDetailEntryAndBackRestoresIt() {
        val (controller, navigator) = buildNavigator()
        val id = FieldId.generate()
        assertTrue(navigator.navigate(AgroDestination.Inicio, AgroDestination.Fields))
        assertTrue(navigator.navigate(AgroDestination.Fields, AgroDestination.FieldDetail.withFieldId(id)))
        val detail = controller.currentBackStackEntry
        assertTrue(navigator.navigate(AgroDestination.FieldDetail, AgroDestination.FieldMap.withFieldId(id)))
        assertEquals(detail, navigator.fieldDetailForMap(id))
        assertNull(navigator.fieldDetailForMap(FieldId.generate()))
        assertTrue(navigator.back(AgroDestination.FieldMap))
        assertEquals(detail, controller.currentBackStackEntry)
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
    fun newFieldReturnsToEitherOriginWithoutAnExtraPop() {
        val (navController, navigator) = buildNavigator()
        val home = AgroDestination.Inicio
        val fields = AgroDestination.Fields
        val form = AgroDestination.NewField

        for (origin in listOf(home, fields)) {
            if (origin == fields) assertTrue(navigator.navigate(home, fields))
            val before = navController.currentBackStack.value.toList()

            assertTrue(navigator.navigate(origin, form))
            assertFalse(navigator.navigate(origin, form))
            assertTrue(navigator.back(form))
            assertFalse(navigator.back(form))
            assertEquals(before, navController.currentBackStack.value)
        }
    }

    @Test
    fun boundaryResultPopsAndStoresTheEncodedPerimeterOnThePreviousDestination() {
        val (navController, navigator) = buildNavigator()
        val fieldId = FieldId.generate()
        assertTrue(navigator.navigate(AgroDestination.Inicio, AgroDestination.Fields))
        assertTrue(navigator.navigate(AgroDestination.Fields, AgroDestination.FieldDetail.withFieldId(fieldId)))
        assertTrue(
            navigator.navigate(
                AgroDestination.FieldDetail,
                AgroDestination.FieldBoundary.withFieldId(fieldId),
            ),
        )
        val boundary =
            requireNotNull(
                FieldBoundary.create(
                    listOf(
                        GeoPoint(-37.82, -58.28),
                        GeoPoint(-37.82, -58.27),
                        GeoPoint(-37.81, -58.27),
                        GeoPoint(-37.81, -58.28),
                    ),
                ),
            )
        assertTrue(navigator.backWithBoundary(AgroDestination.FieldBoundary, boundary))
        assertEquals(AgroDestination.FieldDetail.route, navController.currentRoute())
        val encoded = navController.currentBackStackEntry?.savedStateHandle?.get<DoubleArray>("boundaryResult")
        assertEquals(boundary, boundaryFromEncoded(encoded))
        assertFalse(navigator.backWithBoundary(AgroDestination.FieldBoundary, boundary))
    }

    @Test
    fun editFormBoundaryDraftResultReturnsToEditFormAndDistinguishesRemovalFromAbsentResult() {
        val (navController, navigator) = buildNavigator()
        val fieldId = FieldId.generate()
        assertTrue(navigator.navigate(AgroDestination.Inicio, AgroDestination.Fields))
        assertTrue(navigator.navigate(AgroDestination.Fields, AgroDestination.FieldDetail.withFieldId(fieldId)))
        assertTrue(navigator.navigate(AgroDestination.FieldDetail, AgroDestination.EditField.withFieldId(fieldId)))
        assertNull(navController.currentBackStackEntry?.savedStateHandle?.get<DoubleArray>("boundaryResult"))
        assertTrue(
            navigator.navigate(
                AgroDestination.EditField,
                AgroDestination.EditFieldBoundary.withFieldId(fieldId),
            ),
        )
        assertEquals(AgroDestination.EditFieldBoundary.route, navController.currentRoute())
        val boundary =
            requireNotNull(
                FieldBoundary.create(
                    listOf(
                        GeoPoint(-37.82, -58.28),
                        GeoPoint(-37.82, -58.27),
                        GeoPoint(-37.81, -58.27),
                        GeoPoint(-37.81, -58.28),
                    ),
                ),
            )
        assertTrue(navigator.backWithBoundary(AgroDestination.EditFieldBoundary, boundary))
        assertEquals(AgroDestination.EditField.route, navController.currentRoute())
        val editEntry = navController.currentBackStackEntry
        val encoded = editEntry?.savedStateHandle?.get<DoubleArray>("boundaryResult")
        assertEquals(boundary, boundaryFromEncoded(encoded))

        assertTrue(
            navigator.navigate(
                AgroDestination.EditField,
                AgroDestination.EditFieldBoundary.withFieldId(fieldId),
            ),
        )
        assertTrue(navigator.backWithBoundary(AgroDestination.EditFieldBoundary, null))
        assertEquals(AgroDestination.EditField.route, navController.currentRoute())
        val removal = navController.currentBackStackEntry?.savedStateHandle?.get<DoubleArray>("boundaryResult")
        assertNotNull(removal)
        assertTrue(removal.isEmpty())
        assertNull(boundaryFromEncoded(removal))
        assertFalse(navigator.backWithBoundary(AgroDestination.EditFieldBoundary, null))
    }

    @Test
    fun savedFieldResultPopsAndStoresTheMessageOnThePreviousDestination() {
        val (navController, navigator) = buildNavigator()
        assertTrue(navigator.navigate(AgroDestination.Inicio, AgroDestination.Fields))
        assertTrue(navigator.navigate(AgroDestination.Fields, AgroDestination.NewField))

        assertTrue(navigator.backWithResult(AgroDestination.NewField, "La Esperanza"))
        assertEquals(AgroDestination.Fields.route, navController.currentRoute())
        assertEquals(
            "La Esperanza",
            navController.currentBackStackEntry?.savedStateHandle?.get<String>("savedFieldName"),
        )
        assertFalse(navigator.backWithResult(AgroDestination.NewField, "Tarde"))
        assertEquals(AgroDestination.Fields.route, navController.currentRoute())
    }

    @Test
    fun blankFieldArgumentsReturnOneLevelWithoutASecondPop() {
        val (navController, navigator) = buildNavigator()
        val home = AgroDestination.Inicio
        val fields = AgroDestination.Fields
        val detail = AgroDestination.FieldDetail
        val edit = AgroDestination.EditField

        assertTrue(navigator.navigate(home, fields))
        val invalidCases =
            listOf(
                Triple(fields, detail, "campos/%20"),
                Triple(detail, edit, "campos/%20/editar"),
            )
        for ((origin, invalid, route) in invalidCases) {
            if (origin == detail) {
                assertTrue(navigator.navigate(fields, detail.withFieldId(FieldId.generate())))
            }
            val before = navController.currentBackStack.value.toList()

            assertTrue(navigator.navigate(origin, route))
            val argument = navController.currentBackStackEntry?.arguments?.getString("fieldId")
            assertEquals(" ", argument)
            assertEquals(null, FieldId.parse(requireNotNull(argument)))
            assertTrue(navigator.back(invalid))
            assertFalse(navigator.back(invalid))
            assertEquals(before, navController.currentBackStack.value)
        }
    }

    @Test
    fun openUpdatesNavigatesFromAnyDestinationWithoutDuplicatingIt() {
        val (navController, navigator) = buildNavigator()

        assertTrue(navigator.openUpdates())
        assertEquals(AgroDestination.Updates.route, navController.currentRoute())
        assertEquals(2, navController.stackSize())
        assertFalse(navigator.openUpdates())
        assertEquals(2, navController.stackSize())
        assertTrue(navigator.back(AgroDestination.Updates))
        assertEquals(AgroDestination.Inicio.route, navController.currentRoute())

        val fieldId = FieldId.generate()
        assertTrue(navigator.navigate(AgroDestination.Inicio, AgroDestination.Fields))
        assertTrue(navigator.navigate(AgroDestination.Fields, AgroDestination.FieldDetail.withFieldId(fieldId)))
        assertTrue(
            navigator.navigate(
                AgroDestination.FieldDetail,
                AgroDestination.EditField.withFieldId(fieldId),
            ),
        )
        val stackBefore = navController.stackSize()
        assertTrue(navigator.openUpdates())
        assertEquals(AgroDestination.Updates.route, navController.currentRoute())
        assertEquals(stackBefore + 1, navController.stackSize())
        assertTrue(navigator.back(AgroDestination.Updates))
        assertEquals(AgroDestination.EditField.route, navController.currentRoute())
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

    @Test
    fun updateNoticeIsHiddenOnUpdatesAndWhileTheKeyboardIsVisible() {
        val notice = UpdateNotice("0.1.0", 2, testMetadata())

        val fromHome = globalNotice(notice, false, AgroDestination.Inicio.route, imeVisible = false)
        assertEquals(GlobalNotice.Update(notice), fromHome)
        assertNull(globalNotice(notice, false, AgroDestination.Updates.route, imeVisible = false))
        assertNull(globalNotice(notice, false, AgroDestination.NewField.route, imeVisible = true))
        assertNull(globalNotice(null, false, AgroDestination.Inicio.route, imeVisible = false))
    }

    private fun buildNavigator(): Pair<NavController, AgroNavigator> {
        val navController =
            NavHostController(RuntimeEnvironment.getApplication()).apply {
                setViewModelStore(ViewModelStore())
            }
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
            AgroDestination.NewFieldBoundary,
            AgroDestination.FieldDetail,
            AgroDestination.FieldMap,
            AgroDestination.EditField,
            AgroDestination.EditFieldBoundary,
            AgroDestination.FieldBoundary,
            AgroDestination.Updates,
            AgroDestination.Settings,
            AgroDestination.Rainfall,
            AgroDestination.FieldRainfall,
            AgroDestination.RainfallForm,
            AgroDestination.RainfallEdit,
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
