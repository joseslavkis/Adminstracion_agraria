package com.joseslavkis.agro.mobile.core.data.fields

import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Strict WGS84 GeoJSON codec for validated sector shells and holes. Coordinates are [longitude, latitude]. */
internal object SectorGeometryGeoJson {
    private const val TYPE = "MultiPolygon"
    private const val MIN_POLYGON_RINGS = 1
    private const val MIN_RING_POSITIONS = 4

    fun encode(geometry: SectorGeometry): String {
        val polygons = JSONArray()
        geometry.polygons.forEach { polygon ->
            val rings = JSONArray()
            rings.put(encodeRing(polygon.shell))
            polygon.holes.forEach { rings.put(encodeRing(it)) }
            polygons.put(rings)
        }
        return JSONObject()
            .put("type", TYPE)
            .put("coordinates", polygons)
            .toString()
    }

    fun decode(raw: String): SectorGeometry? =
        try {
            val root = JSONObject(raw)
            if (root.keys().asSequence().toSet() == setOf("type", "coordinates") && root.opt("type") == TYPE) {
                decodePolygons(root.optJSONArray("coordinates"))
            } else {
                null
            }
        } catch (_: JSONException) {
            null
        }

    private fun encodeRing(ring: List<GeoPoint>): JSONArray =
        JSONArray().also { array ->
            (ring + ring.first()).forEach { point ->
                array.put(JSONArray().put(point.longitude).put(point.latitude))
            }
        }

    private fun decodePolygons(raw: JSONArray?): SectorGeometry? {
        val polygons =
            raw?.let { coordinates ->
                (0 until coordinates.length())
                    .map { index -> decodePolygon(coordinates.optJSONArray(index)) }
                    .takeIf { decoded -> decoded.isNotEmpty() && decoded.none { it == null } }
                    ?.filterNotNull()
            } ?: return null
        return SectorGeometry.create(polygons)
    }

    private fun decodePolygon(raw: JSONArray?): SectorPolygon? {
        val rings =
            raw?.takeIf { it.length() >= MIN_POLYGON_RINGS }?.let { coordinates ->
                (0 until coordinates.length())
                    .map { index -> decodeRing(coordinates.optJSONArray(index)) }
                    .takeIf { decoded -> decoded.none { it == null } }
                    ?.filterNotNull()
            } ?: return null
        return SectorPolygon(rings.first(), rings.drop(1))
    }

    private fun decodeRing(raw: JSONArray?): List<GeoPoint>? {
        val points =
            raw?.let { coordinates ->
                (0 until coordinates.length())
                    .map { index -> decodePoint(coordinates.optJSONArray(index)) }
                    .takeIf { decoded -> decoded.none { it == null } }
                    ?.filterNotNull()
            } ?: return null
        return points
            .takeIf { it.size >= MIN_RING_POSITIONS && it.first() == it.last() }
            ?.dropLast(1)
    }

    private fun decodePoint(raw: JSONArray?): GeoPoint? =
        raw
            ?.takeIf { it.length() == 2 }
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
