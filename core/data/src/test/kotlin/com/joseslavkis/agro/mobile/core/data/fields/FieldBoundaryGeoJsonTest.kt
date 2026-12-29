package com.joseslavkis.agro.mobile.core.data.fields

import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import org.json.JSONArray
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FieldBoundaryGeoJsonTest {
    private val boundary =
        requireNotNull(
            FieldBoundary.create(
                listOf(
                    GeoPoint(-37.82123456789012, -58.28123456789012),
                    GeoPoint(-37.82, -58.27),
                    GeoPoint(-37.81, -58.28),
                ),
            ),
        )

    @Test
    fun writesOneClosedPolygonRingInLongitudeLatitudeOrder() {
        val root = JSONObject(FieldBoundaryGeoJson.encode(boundary))
        assertEquals("Polygon", root.getString("type"))
        val ring = root.getJSONArray("coordinates").getJSONArray(0)
        assertEquals(boundary.vertices.size + 1, ring.length())
        val first = ring.getJSONArray(0)
        assertEquals(boundary.vertices.first().longitude, first.getDouble(0))
        assertEquals(boundary.vertices.first().latitude, first.getDouble(1))
        assertEquals(first.toString(), ring.getJSONArray(ring.length() - 1).toString())
        assertEquals(boundary, FieldBoundaryGeoJson.decode(root.toString()))
    }

    @Test
    fun rejectsEverythingExceptOneClosedSimpleWgs84Polygon() {
        fun valid(): JSONObject = JSONObject(FieldBoundaryGeoJson.encode(boundary))
        val ring = valid().getJSONArray("coordinates").getJSONArray(0)
        assertNull(FieldBoundaryGeoJson.decode("not json"))
        assertNull(FieldBoundaryGeoJson.decode(valid().put("properties", JSONObject()).toString()))
        assertNull(FieldBoundaryGeoJson.decode(valid().put("type", "LineString").toString()))
        assertNull(
            FieldBoundaryGeoJson.decode(
                valid().put("coordinates", JSONArray().put(ring).put(JSONArray())).toString(),
            ),
        )
        val openRing = JSONArray()
        for (index in 0 until ring.length() - 1) openRing.put(ring.get(index))
        assertNull(FieldBoundaryGeoJson.decode(valid().put("coordinates", JSONArray().put(openRing)).toString()))
        val stringCoordinate = JSONArray().put(JSONArray().put("longitude").put(1.0))
        assertNull(
            FieldBoundaryGeoJson.decode(
                valid().put("coordinates", JSONArray().put(stringCoordinate)).toString(),
            ),
        )
        assertNull(FieldBoundaryGeoJson.decode(valid().put("type", "polygon").toString()))
        val outOfRangeLatitude =
            JSONArray()
                .put(JSONArray().put(-58.28).put(-95.0))
                .put(JSONArray().put(-58.27).put(-37.82))
                .put(JSONArray().put(-58.27).put(-37.81))
                .put(JSONArray().put(-58.28).put(-95.0))
        assertNull(
            FieldBoundaryGeoJson.decode(valid().put("coordinates", JSONArray().put(outOfRangeLatitude)).toString()),
        )
        assertNotNull(FieldBoundaryGeoJson.decode(FieldBoundaryGeoJson.encode(boundary)))
    }
}
