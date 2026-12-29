package com.joseslavkis.agro.mobile.core.data.fields

import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Stores only the ordered vertices of one WGS84 exterior ring as GeoJSON Polygon.
 *
 * GeoJSON coordinates are [longitude, latitude]. The ring is closed in the serialized
 * representation and validated again by [FieldBoundary.create] when read.
 */
internal object FieldBoundaryGeoJson {
    private const val MIN_RING_VERTICES = 4
    private const val COORDINATE_DIMENSIONS = 2

    fun encode(boundary: FieldBoundary): String {
        val ring = JSONArray()
        boundary.vertices.forEach { point ->
            ring.put(JSONArray().put(point.longitude).put(point.latitude))
        }
        boundary.vertices.first().let { first ->
            ring.put(JSONArray().put(first.longitude).put(first.latitude))
        }
        return JSONObject()
            .put("type", "Polygon")
            .put("coordinates", JSONArray().put(ring))
            .toString()
    }

    fun decode(raw: String): FieldBoundary? =
        try {
            val root = JSONObject(raw)
            val keys = root.keys().asSequence().toSet()
            if (keys == setOf("type", "coordinates") && root.opt("type") == "Polygon") {
                val coordinates = root.optJSONArray("coordinates")
                if (coordinates != null && coordinates.length() == 1) {
                    decodeRing(coordinates.optJSONArray(0))
                } else {
                    null
                }
            } else {
                null
            }
        } catch (_: JSONException) {
            null
        }

    private fun decodeRing(ring: JSONArray?): FieldBoundary? {
        val validSize = ring != null && ring.length() in MIN_RING_VERTICES..FieldBoundary.MAX_VERTICES + 1
        val points =
            ring?.takeIf { validSize }?.let { coordinates ->
                (0 until coordinates.length())
                    .map { index -> decodePoint(coordinates.optJSONArray(index)) }
                    .takeIf { decoded -> decoded.none { it == null } }
                    ?.filterNotNull()
            }
        return points
            ?.takeIf {
                val first = it.first()
                val last = it.last()
                first.latitude == last.latitude && first.longitude == last.longitude
            }?.let(FieldBoundary::create)
    }

    private fun decodePoint(pair: JSONArray?): GeoPoint? =
        pair
            ?.takeIf { it.length() == COORDINATE_DIMENSIONS }
            ?.let { coordinate ->
                val longitude = coordinate.opt(0) as? Number
                val latitude = coordinate.opt(1) as? Number
                if (longitude != null && latitude != null) {
                    GeoPoint(latitude.toDouble(), longitude.toDouble())
                } else {
                    null
                }
            }
}
