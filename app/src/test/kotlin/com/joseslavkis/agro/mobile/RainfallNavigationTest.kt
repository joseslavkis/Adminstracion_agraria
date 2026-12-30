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
        assertNull(routeFieldId(allRoute))
        assertNull(scopeArg(allRoute))

        val emptyRoute = newRainfallRoute(RainfallFieldFilter.SelectedFields(emptySet()))
        assertEquals("lluvias/nuevo/seleccion/%25", emptyRoute)
        assertNull(routeFieldId(emptyRoute))
        assertNotNull(scopeArg(emptyRoute))
        assertEquals(
            RainfallFieldFilter.SelectedFields(emptySet()),
            parseRainfallScope(scopeArg(emptyRoute)),
        )

        val singletonRoute = newRainfallRoute(RainfallFieldFilter.SelectedFields(setOf(fieldA)))
        assertEquals("lluvias/nuevo?fieldId=field-a", singletonRoute)
        assertNull(scopeArg(singletonRoute))
        assertEquals(
            RainfallFieldFilter.SelectedFields(setOf(fieldA)),
            parseRainfallSelection(routeFieldId(singletonRoute)),
        )

        val subsetRoute = newRainfallRoute(RainfallFieldFilter.SelectedFields(setOf(fieldB, fieldA)))
        assertEquals("lluvias/nuevo/seleccion/field-a%2Cfield-b", subsetRoute)
        assertNull(routeFieldId(subsetRoute))
        assertEquals(
            RainfallFieldFilter.SelectedFields(setOf(fieldA, fieldB)),
            parseRainfallScope(scopeArg(subsetRoute)),
        )

        val specialRoute = newRainfallRoute(RainfallFieldFilter.SelectedFields(setOf(special, fieldA)))
        assertEquals(
            RainfallFieldFilter.SelectedFields(setOf(special, fieldA)),
            parseRainfallScope(scopeArg(specialRoute)),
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
        assertNull(scopeArg(legacyRoute))
        assertEquals(
            RainfallFieldFilter.SelectedFields(setOf(fieldA)),
            parseRainfallSelection(routeFieldId(legacyRoute)),
        )
        assertEquals(RainfallFieldFilter.AllFields, parseRainfallSelection(null))
        assertEquals(RainfallFieldFilter.AllFields, parseRainfallSelection(""))
        val noFieldRoute = newRainfallRoute(null)
        assertEquals("lluvias/nuevo", noFieldRoute)
        assertEquals(legacyRoute, newRainfallRoute(fieldA))

        val prefixedRoute = AgroDestination.RainfallForm.withFieldId(prefixed)
        assertNull(scopeArg(prefixedRoute))
        assertEquals(
            RainfallFieldFilter.SelectedFields(setOf(prefixed)),
            parseRainfallSelection(routeFieldId(prefixedRoute)),
        )
    }

    @Test
    fun malformedScopePayloadFailsClosedToEmptyInsteadOfAllOrLegacyFallback() {
        val invalid =
            listOf(
                null,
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
            )
        invalid.forEach { payload ->
            assertEquals(
                RainfallFieldFilter.SelectedFields(emptySet()),
                parseRainfallScope(payload),
                "payload '$payload'",
            )
        }
        assertEquals(
            RainfallFieldFilter.SelectedFields(setOf(field("field-a"), field("field-b"))),
            parseRainfallScope("field-a,field-b"),
        )
    }

    private fun field(value: String): FieldId = requireNotNull(FieldId.parse(value))

    private fun routeFieldId(route: String): String? = Uri.parse(route).getQueryParameter(FIELD_ID_ARG)

    private fun scopeArg(route: String): String? {
        val prefix = "lluvias/nuevo/seleccion/"
        if (!route.startsWith(prefix)) return null
        val encoded = route.removePrefix(prefix)
        return if (encoded.isEmpty()) null else Uri.decode(encoded)
    }
}
