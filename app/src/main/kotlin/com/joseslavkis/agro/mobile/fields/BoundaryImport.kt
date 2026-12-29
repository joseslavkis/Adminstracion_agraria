@file:Suppress("ReturnCount") // Validation rejects early with a typed problem.

package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs

enum class BoundaryImportProblem {
    EMPTY_FILE,
    TOO_LARGE,
    UNSUPPORTED_FORMAT,
    INVALID_SYNTAX,
    UNSUPPORTED_GEOMETRY,
    MULTIPLE_GEOMETRIES,
    HOLES_NOT_SUPPORTED,
    NON_WGS84,
    INVALID_COORDINATES,
    TOO_MANY_VERTICES,
    INVALID_POLYGON,
    READ_FAILED,
}

sealed interface BoundaryImportResult {
    data class Accepted(
        val boundary: FieldBoundary,
        val format: String,
    ) : BoundaryImportResult

    data class Rejected(
        val problem: BoundaryImportProblem,
    ) : BoundaryImportResult
}

internal const val MAX_BOUNDARY_IMPORT_BYTES = 1_048_576
private const val MAX_IMPORT_VERTICES = FieldBoundary.MAX_VERTICES
private const val MIN_RING_POINTS = 4

internal fun parseBoundaryFile(
    fileName: String,
    bytes: ByteArray,
): BoundaryImportResult {
    if (bytes.isEmpty()) return BoundaryImportResult.Rejected(BoundaryImportProblem.EMPTY_FILE)
    if (bytes.size > MAX_BOUNDARY_IMPORT_BYTES) return BoundaryImportResult.Rejected(BoundaryImportProblem.TOO_LARGE)
    val text =
        try {
            Charsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: Exception) {
            return BoundaryImportResult.Rejected(BoundaryImportProblem.INVALID_SYNTAX)
        }
    return when (fileName.substringAfterLast('.', "").lowercase()) {
        "geojson", "json" -> parseGeoJson(text)
        "kml" -> parseKml(text)
        else -> BoundaryImportResult.Rejected(BoundaryImportProblem.UNSUPPORTED_FORMAT)
    }
}

@Suppress("CyclomaticComplexMethod") // Progressive GeoJSON validation rejects early.
private fun parseGeoJson(text: String): BoundaryImportResult {
    val root =
        try {
            JSONObject(text)
        } catch (_: JSONException) {
            return BoundaryImportResult.Rejected(BoundaryImportProblem.INVALID_SYNTAX)
        }
    if (root.opt("crs") != null && !isWgs84Crs(root.optJSONObject("crs"))) {
        return BoundaryImportResult.Rejected(BoundaryImportProblem.NON_WGS84)
    }
    val type = root.optString("type")
    if (type != "Polygon" && type != "Feature") {
        return if (type == "MultiPolygon" || type == "GeometryCollection" || type == "FeatureCollection") {
            BoundaryImportResult.Rejected(BoundaryImportProblem.MULTIPLE_GEOMETRIES)
        } else {
            BoundaryImportResult.Rejected(BoundaryImportProblem.UNSUPPORTED_GEOMETRY)
        }
    }
    val geometry =
        if (type == "Feature") {
            root.optJSONObject("geometry")
                ?: return BoundaryImportResult.Rejected(BoundaryImportProblem.UNSUPPORTED_GEOMETRY)
        } else {
            root
        }
    val geometryType = geometry.optString("type")
    if (geometryType != "Polygon") {
        return if (geometryType == "MultiPolygon") {
            BoundaryImportResult.Rejected(BoundaryImportProblem.MULTIPLE_GEOMETRIES)
        } else {
            BoundaryImportResult.Rejected(BoundaryImportProblem.UNSUPPORTED_GEOMETRY)
        }
    }
    val coordinates =
        geometry.optJSONArray("coordinates")
            ?: return BoundaryImportResult.Rejected(BoundaryImportProblem.INVALID_COORDINATES)
    if (coordinates.length() != 1) return BoundaryImportResult.Rejected(BoundaryImportProblem.HOLES_NOT_SUPPORTED)
    val vertices =
        parseGeoJsonRing(coordinates.optJSONArray(0))
            ?: return BoundaryImportResult.Rejected(BoundaryImportProblem.INVALID_COORDINATES)
    return validateImported(vertices, "GeoJSON")
}

private fun isWgs84Crs(crs: JSONObject?): Boolean {
    val name = crs?.optJSONObject("properties")?.optString("name") ?: return false
    return name.equals("urn:ogc:def:crs:OGC:1.3:CRS84", ignoreCase = true) ||
        name.equals("urn:ogc:def:crs:OGC::CRS84", ignoreCase = true) ||
        name.equals("CRS84", ignoreCase = true) ||
        name.equals("EPSG:4326", ignoreCase = true)
}

private fun parseGeoJsonRing(raw: JSONArray?): List<GeoPoint>? {
    if (raw == null || raw.length() < MIN_RING_POINTS) return null
    val points = mutableListOf<GeoPoint>()
    for (index in 0 until raw.length()) {
        val coordinate = raw.optJSONArray(index) ?: return null
        if (coordinate.length() < 2) return null
        val longitude = coordinate.optDouble(0)
        val latitude = coordinate.optDouble(1)
        if (!validInputCoordinate(latitude, longitude)) return null
        points.add(GeoPoint(latitude = latitude, longitude = longitude))
    }
    val first = points.first()
    val last = points.last()
    if (first.latitude != last.latitude || first.longitude != last.longitude) return null
    return points.dropLast(1)
}

private fun parseKml(text: String): BoundaryImportResult {
    val document =
        try {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            try {
                factory.setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "")
                factory.setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "")
            } catch (_: IllegalArgumentException) {
                // Older parsers may not expose these attributes; DOCTYPE and external entities are already disabled.
            }
            factory.newDocumentBuilder().parse(InputSource(StringReader(text)))
        } catch (_: Exception) {
            return BoundaryImportResult.Rejected(BoundaryImportProblem.INVALID_SYNTAX)
        }
    val polygons = elements(document.documentElement, "Polygon")
    if (polygons.isEmpty()) return BoundaryImportResult.Rejected(BoundaryImportProblem.UNSUPPORTED_GEOMETRY)
    if (polygons.size > 1) return BoundaryImportResult.Rejected(BoundaryImportProblem.MULTIPLE_GEOMETRIES)
    val polygon = polygons.single()
    if (elements(polygon, "innerBoundaryIs").isNotEmpty()) {
        return BoundaryImportResult.Rejected(BoundaryImportProblem.HOLES_NOT_SUPPORTED)
    }
    val outer =
        elements(polygon, "outerBoundaryIs").singleOrNull()
            ?: return BoundaryImportResult.Rejected(BoundaryImportProblem.INVALID_COORDINATES)
    val linearRing =
        elements(outer, "LinearRing").singleOrNull()
            ?: return BoundaryImportResult.Rejected(BoundaryImportProblem.INVALID_COORDINATES)
    val coordinates =
        elements(linearRing, "coordinates").singleOrNull()?.textContent
            ?: return BoundaryImportResult.Rejected(BoundaryImportProblem.INVALID_COORDINATES)
    val vertices =
        parseKmlCoordinates(coordinates)
            ?: return BoundaryImportResult.Rejected(BoundaryImportProblem.INVALID_COORDINATES)
    return validateImported(vertices, "KML")
}

private fun parseKmlCoordinates(raw: String): List<GeoPoint>? {
    val tuples = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (tuples.size < MIN_RING_POINTS) return null
    val points = mutableListOf<GeoPoint>()
    for (tuple in tuples) {
        val parts = tuple.split(',')
        if (parts.size < 2) return null
        val longitude = parts[0].toDoubleOrNull() ?: return null
        val latitude = parts[1].toDoubleOrNull() ?: return null
        if (!validInputCoordinate(latitude, longitude)) return null
        points.add(GeoPoint(latitude = latitude, longitude = longitude))
    }
    val first = points.first()
    val last = points.last()
    if (first.latitude != last.latitude || first.longitude != last.longitude) return null
    return points.dropLast(1)
}

private fun elements(
    parent: Element,
    localName: String,
): List<Element> {
    val result = mutableListOf<Element>()

    fun visit(node: Node) {
        if (node is Element && (node.localName == localName || node.nodeName == localName)) {
            result.add(node)
        }
        val children = node.childNodes
        for (index in 0 until children.length) {
            visit(children.item(index))
        }
    }
    visit(parent)
    return result
}

private fun validateImported(
    vertices: List<GeoPoint>,
    format: String,
): BoundaryImportResult {
    if (vertices.size > MAX_IMPORT_VERTICES) {
        return BoundaryImportResult.Rejected(BoundaryImportProblem.TOO_MANY_VERTICES)
    }
    if (vertices.size < MIN_IMPORT_VERTICES || vertices.toSet().size != vertices.size) {
        return BoundaryImportResult.Rejected(BoundaryImportProblem.INVALID_POLYGON)
    }
    if (vertices.any { abs(it.latitude) >= MAX_LATITUDE_DEGREES || abs(it.longitude) > MAX_LONGITUDE_DEGREES }) {
        return BoundaryImportResult.Rejected(BoundaryImportProblem.INVALID_COORDINATES)
    }
    val boundary =
        FieldBoundary.create(vertices)
            ?: return BoundaryImportResult.Rejected(BoundaryImportProblem.INVALID_POLYGON)
    return BoundaryImportResult.Accepted(boundary, format)
}

private fun validInputCoordinate(
    latitude: Double,
    longitude: Double,
): Boolean =
    latitude.isFinite() &&
        longitude.isFinite() &&
        abs(latitude) <= MAX_LATITUDE_DEGREES &&
        abs(longitude) <= MAX_LONGITUDE_DEGREES

private const val MIN_IMPORT_VERTICES = 3
private const val MAX_LATITUDE_DEGREES = 90.0
private const val MAX_LONGITUDE_DEGREES = 180.0
