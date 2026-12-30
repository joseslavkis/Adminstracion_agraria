package com.joseslavkis.agro.mobile

import android.net.Uri
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.rainfall.RainfallFieldFilter
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RainfallNavigationTest {
    @Test
    fun rainfallRouteRoundTripsAllEmptySingletonAndSubsetSelections() {
        val fieldA = field("field-a")
        val fieldB = field("field-b")
        val special = field("campo.b,1")

        val allRoute = newRainfallRoute(RainfallFieldFilter.AllFields)
        assertEquals("lluvias/nuevo", allRoute)
        val allArgs = routeArgs(allRoute)
        assertNull(allArgs.first)
        assertNull(allArgs.second)
        assertEquals(RainfallFieldFilter.AllFields, parseRainfallSelection(allArgs.first, allArgs.second))

        val emptyRoute = newRainfallRoute(RainfallFieldFilter.SelectedFields(emptySet()))
        assertEquals("lluvias/nuevo?selection=%25", emptyRoute)
        val emptyArgs = routeArgs(emptyRoute)
        assertNull(emptyArgs.first)
        assertNotNull(emptyArgs.second)
        assertEquals(
            RainfallFieldFilter.SelectedFields(emptySet()),
            parseRainfallSelection(emptyArgs.first, emptyArgs.second),
        )

        val singletonRoute = newRainfallRoute(RainfallFieldFilter.SelectedFields(setOf(fieldA)))
        assertEquals("lluvias/nuevo?fieldId=field-a", singletonRoute)
        val singletonArgs = routeArgs(singletonRoute)
        assertNull(singletonArgs.second)
        assertEquals(
            RainfallFieldFilter.SelectedFields(setOf(fieldA)),
            parseRainfallSelection(singletonArgs.first, singletonArgs.second),
        )

        val subsetRoute = newRainfallRoute(RainfallFieldFilter.SelectedFields(setOf(fieldB, fieldA)))
        assertEquals("lluvias/nuevo?selection=field-a%2Cfield-b", subsetRoute)
        val subsetArgs = routeArgs(subsetRoute)
        assertNull(subsetArgs.first)
        assertNotNull(subsetArgs.second)
        assertEquals(
            RainfallFieldFilter.SelectedFields(setOf(fieldA, fieldB)),
            parseRainfallSelection(subsetArgs.first, subsetArgs.second),
        )

        val specialRoute = newRainfallRoute(RainfallFieldFilter.SelectedFields(setOf(special, fieldA)))
        val specialArgs = routeArgs(specialRoute)
        assertEquals(
            RainfallFieldFilter.SelectedFields(setOf(special, fieldA)),
            parseRainfallSelection(specialArgs.first, specialArgs.second),
        )
        assertNotEquals(emptyRoute, allRoute)
        assertNotEquals(singletonRoute, subsetRoute)
    }

    @Test
    fun legacyFieldIdRouteStaysLiteralSingletonAndAbsentParameterDefaultsToAll() {
        val fieldA = field("field-a")
        val prefixed = field("sel:field-a")
        val legacyRoute = AgroDestination.RainfallForm.withFieldId(fieldA)
        assertEquals("lluvias/nuevo?fieldId=field-a", legacyRoute)
        val legacyArgs = routeArgs(legacyRoute)
        assertNull(legacyArgs.second)
        assertEquals(
            RainfallFieldFilter.SelectedFields(setOf(fieldA)),
            parseRainfallSelection(legacyArgs.first, legacyArgs.second),
        )
        assertEquals(RainfallFieldFilter.AllFields, parseRainfallSelection(null, null))
        assertEquals(RainfallFieldFilter.AllFields, parseRainfallSelection("", null))
        val noFieldRoute = newRainfallRoute(null)
        assertEquals("lluvias/nuevo", noFieldRoute)
        assertEquals(RainfallFieldFilter.AllFields, parseRainfallSelection(null, null))
        assertEquals(legacyRoute, newRainfallRoute(fieldA))

        val prefixedRoute = AgroDestination.RainfallForm.withFieldId(prefixed)
        val prefixedArgs = routeArgs(prefixedRoute)
        assertNull(prefixedArgs.second)
        assertEquals(
            RainfallFieldFilter.SelectedFields(setOf(prefixed)),
            parseRainfallSelection(prefixedArgs.first, prefixedArgs.second),
        )
    }

    @Test
    fun malformedSelectionPayloadFailsClosedToEmptyInsteadOfPartialOrLegacyFallback() {
        assertEquals(
            RainfallFieldFilter.SelectedFields(emptySet()),
            parseRainfallSelection(null, ""),
        )
        assertEquals(
            RainfallFieldFilter.SelectedFields(emptySet()),
            parseRainfallSelection(null, "field-a,,field-b"),
        )
        assertEquals(
            RainfallFieldFilter.SelectedFields(emptySet()),
            parseRainfallSelection(null, "field-a,"),
        )
        assertEquals(
            RainfallFieldFilter.SelectedFields(emptySet()),
            parseRainfallSelection("field-a", "field-b,,field-c"),
        )
        assertEquals(
            RainfallFieldFilter.SelectedFields(emptySet()),
            parseRainfallSelection("field-a", "field-b,%"),
        )
        assertEquals(
            RainfallFieldFilter.SelectedFields(emptySet()),
            parseRainfallSelection(null, "%ZZ"),
        )
        assertEquals(
            RainfallFieldFilter.SelectedFields(setOf(field("field-b"))),
            parseRainfallSelection("field-a", "field-b"),
        )
    }

    private fun field(value: String): FieldId = requireNotNull(FieldId.parse(value))

    private fun routeArgs(route: String): Pair<String?, String?> {
        val uri = Uri.parse(route)
        return uri.getQueryParameter(FIELD_ID_ARG) to uri.getQueryParameter(SELECTION_ARG)
    }
}
