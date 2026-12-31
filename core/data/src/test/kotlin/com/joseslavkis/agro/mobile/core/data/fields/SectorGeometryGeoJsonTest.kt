package com.joseslavkis.agro.mobile.core.data.fields

import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import org.json.JSONArray
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SectorGeometryGeoJsonTest {
    private val shell =
        listOf(
            GeoPoint(-37.82, -58.28),
            GeoPoint(-37.82, -58.27),
            GeoPoint(-37.81, -58.27),
            GeoPoint(-37.81, -58.28),
        )
    private val hole =
        listOf(
            GeoPoint(-37.818, -58.278),
            GeoPoint(-37.817, -58.278),
            GeoPoint(-37.817, -58.277),
            GeoPoint(-37.818, -58.277),
        )
    private val disjoint =
        listOf(
            GeoPoint(-37.80, -58.26),
            GeoPoint(-37.80, -58.25),
            GeoPoint(-37.79, -58.25),
            GeoPoint(-37.79, -58.26),
        )

    @Test
    fun roundTripsSinglePolygonWithoutHoles() {
        val geometry = shape(listOf(SectorPolygon(shell)))
        val encoded = SectorGeometryGeoJson.encode(geometry)
        val root = JSONObject(encoded)
        assertEquals("MultiPolygon", root.getString("type"))
        val polygons = root.getJSONArray("coordinates")
        assertEquals(1, polygons.length())
        val rings = polygons.getJSONArray(0)
        assertEquals(1, rings.length())
        val ring = rings.getJSONArray(0)
        assertEquals(shell.size + 1, ring.length())
        assertEquals(-58.28, ring.getJSONArray(0).getDouble(0))
        assertEquals(-37.82, ring.getJSONArray(0).getDouble(1))
        assertEquals(
            ring.getJSONArray(0).toString(),
            ring.getJSONArray(ring.length() - 1).toString(),
        )
        assertEquals(geometry, SectorGeometryGeoJson.decode(encoded))
    }

    @Test
    fun roundTripsHolesAndDisjointComponents() {
        val geometry = shape(listOf(SectorPolygon(shell, listOf(hole)), SectorPolygon(disjoint)))
        val root = JSONObject(SectorGeometryGeoJson.encode(geometry))
        val polygons = root.getJSONArray("coordinates")
        assertEquals(2, polygons.length())
        assertEquals(2, polygons.getJSONArray(0).length())
        assertEquals(1, polygons.getJSONArray(1).length())
        assertEquals(geometry, SectorGeometryGeoJson.decode(root.toString()))
    }

    @Test
    @Suppress("LongMethod")
    fun rejectsMalformedOrNonWgs84Documents() {
        fun document(): JSONObject = JSONObject(SectorGeometryGeoJson.encode(shape(listOf(SectorPolygon(shell)))))

        fun withCoordinates(rings: JSONArray): String = document().put("coordinates", JSONArray().put(rings)).toString()

        val ring = document().getJSONArray("coordinates").getJSONArray(0).getJSONArray(0)
        assertNull(SectorGeometryGeoJson.decode(""))
        assertNull(SectorGeometryGeoJson.decode("not json"))
        assertNull(SectorGeometryGeoJson.decode("[]"))
        assertNull(SectorGeometryGeoJson.decode(document().put("properties", JSONObject()).toString()))
        assertNull(SectorGeometryGeoJson.decode(document().put("type", "Polygon").toString()))
        assertNull(SectorGeometryGeoJson.decode(document().put("type", "multipolygon").toString()))
        assertNull(SectorGeometryGeoJson.decode(document().put("coordinates", JSONArray()).toString()))
        assertNull(SectorGeometryGeoJson.decode(withCoordinates(JSONArray())))
        assertNull(SectorGeometryGeoJson.decode(withCoordinates(JSONArray().put(JSONArray()))))
        val openRing = JSONArray()
        for (index in 0 until ring.length() - 1) openRing.put(ring.get(index))
        assertNull(SectorGeometryGeoJson.decode(withCoordinates(JSONArray().put(openRing))))
        val shortRing = JSONArray().put(ring.get(0)).put(ring.get(1)).put(ring.get(0))
        assertNull(SectorGeometryGeoJson.decode(withCoordinates(JSONArray().put(shortRing))))
        val withAltitude =
            JSONArray()
                .put(JSONArray().put(-58.28).put(-37.82).put(0))
                .put(JSONArray().put(-58.27).put(-37.82).put(0))
                .put(JSONArray().put(-58.27).put(-37.81).put(0))
                .put(JSONArray().put(-58.28).put(-37.82).put(0))
        assertNull(SectorGeometryGeoJson.decode(withCoordinates(JSONArray().put(withAltitude))))
        val stringCoordinate =
            JSONArray()
                .put(JSONArray().put("longitude").put(-37.82))
                .put(JSONArray().put(-58.27).put(-37.82))
                .put(JSONArray().put(-58.27).put(-37.81))
                .put(JSONArray().put("longitude").put(-37.82))
        assertNull(SectorGeometryGeoJson.decode(withCoordinates(JSONArray().put(stringCoordinate))))
        val polarRing =
            JSONArray()
                .put(JSONArray().put(-58.28).put(90.0))
                .put(JSONArray().put(-58.27).put(-37.82))
                .put(JSONArray().put(-58.27).put(-37.81))
                .put(JSONArray().put(-58.28).put(90.0))
        assertNull(SectorGeometryGeoJson.decode(withCoordinates(JSONArray().put(polarRing))))
        val bowTie =
            JSONArray()
                .put(JSONArray().put(-58.28).put(-37.82))
                .put(JSONArray().put(-58.27).put(-37.81))
                .put(JSONArray().put(-58.27).put(-37.82))
                .put(JSONArray().put(-58.28).put(-37.81))
                .put(JSONArray().put(-58.28).put(-37.82))
        assertNull(SectorGeometryGeoJson.decode(withCoordinates(JSONArray().put(bowTie))))
        assertEquals(
            shape(listOf(SectorPolygon(shell))),
            SectorGeometryGeoJson.decode(SectorGeometryGeoJson.encode(shape(listOf(SectorPolygon(shell))))),
        )
    }

    private fun shape(polygons: List<SectorPolygon>): SectorGeometry = requireNotNull(SectorGeometry.create(polygons))
}
