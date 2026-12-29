package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class BoundaryImportTest {
    private val ring =
        "[-58.28,-37.82],[-58.27,-37.82],[-58.27,-37.81],[-58.28,-37.81],[-58.28,-37.82]"
    private val geoJson =
        "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Polygon\",\"coordinates\":[[$ring]]}," +
            "\"properties\":{}}"
    private val kml =
        """<?xml version="1.0" encoding="UTF-8"?><kml xmlns="http://www.opengis.net/kml/2.2">""" +
            """<Document><Placemark><Polygon><outerBoundaryIs><LinearRing><coordinates>""" +
            """-58.28,-37.82,0 -58.27,-37.82,0 -58.27,-37.81,0 -58.28,-37.81,0 -58.28,-37.82,0""" +
            """</coordinates></LinearRing></outerBoundaryIs></Polygon></Placemark></Document></kml>"""

    @Test
    fun acceptsOneClosedSimplePolygonFromGeoJsonAndKml() {
        val geojson = assertIs<BoundaryImportResult.Accepted>(parseBoundaryFile("campo.geojson", geoJson.toByteArray()))
        val kmlResult = assertIs<BoundaryImportResult.Accepted>(parseBoundaryFile("campo.kml", kml.toByteArray()))
        assertEquals(4, geojson.boundary.vertices.size)
        assertEquals(geojson.boundary, kmlResult.boundary)
        assertEquals("GeoJSON", geojson.format)
        assertEquals("KML", kmlResult.format)
    }

    @Test
    fun acceptsKmlWithoutNamespaceAndGeoJsonMaybeWithCrs84() {
        val noNamespace = kml.replace(" xmlns=\"http://www.opengis.net/kml/2.2\"", "")
        val kmlResult =
            assertIs<BoundaryImportResult.Accepted>(
                parseBoundaryFile("campo.kml", noNamespace.toByteArray()),
            )
        val withCrs =
            geoJson.dropLast(1) +
                ",\"crs\":{\"type\":\"name\",\"properties\":{\"name\":\"urn:ogc:def:crs:OGC:1.3:CRS84\"}}}"
        val geoResult =
            assertIs<BoundaryImportResult.Accepted>(
                parseBoundaryFile("campo.geojson", withCrs.toByteArray()),
            )
        assertEquals(4, kmlResult.boundary.vertices.size)
        assertEquals(4, geoResult.boundary.vertices.size)
    }

    @Test
    fun rejectsUnsafeOrUnsupportedExternalFilesBeforePreview() {
        fun check(
            name: String,
            body: String,
            problem: BoundaryImportProblem,
        ) {
            assertEquals(
                BoundaryImportResult.Rejected(problem),
                parseBoundaryFile(name, body.toByteArray()),
            )
        }
        check("campo.geojson", geoJson.replace("Polygon", "MultiPolygon"), BoundaryImportProblem.MULTIPLE_GEOMETRIES)
        check("campo.geojson", geoJson.dropLast(1), BoundaryImportProblem.INVALID_SYNTAX)
        check(
            "campo.geojson",
            "${geoJson.dropLast(1)},\"crs\":{\"type\":\"name\",\"properties\":{\"name\":\"EPSG:3857\"}}}",
            BoundaryImportProblem.NON_WGS84,
        )
        check(
            "campo.geojson",
            geoJson.replace("-58.27,-37.81", "-58.27,-95"),
            BoundaryImportProblem.INVALID_COORDINATES,
        )
        val holeRing = "[-58.25,-37.80],[-58.24,-37.80],[-58.24,-37.79],[-58.25,-37.80]"
        val withHole = "{\"type\":\"Polygon\",\"coordinates\":[[$ring],[$holeRing]]}"
        check("campo.geojson", withHole, BoundaryImportProblem.HOLES_NOT_SUPPORTED)
        val kmlWithHole =
            """<kml xmlns="http://www.opengis.net/kml/2.2"><Placemark><Polygon>""" +
                """<outerBoundaryIs><LinearRing><coordinates>""" +
                """-58.28,-37.82 -58.27,-37.82 -58.27,-37.81 -58.28,-37.81 -58.28,-37.82""" +
                """</coordinates></LinearRing></outerBoundaryIs><innerBoundaryIs><LinearRing><coordinates>""" +
                """-58.25,-37.80 -58.24,-37.80 -58.24,-37.79 -58.25,-37.80""" +
                """</coordinates></LinearRing></innerBoundaryIs></Polygon></Placemark></kml>"""
        check("campo.kml", kmlWithHole, BoundaryImportProblem.HOLES_NOT_SUPPORTED)
        val xxe =
            """<?xml version="1.0"?><!DOCTYPE foo [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>""" +
                """<kml><Placemark><Polygon><outerBoundaryIs><LinearRing><coordinates>""" +
                """&xxe;</coordinates></LinearRing></outerBoundaryIs></Polygon></Placemark></kml>"""
        check("campo.kml", xxe, BoundaryImportProblem.INVALID_SYNTAX)
        check(
            "campo.kml",
            kml.replace("<Polygon>", "<LineString>").replace("</Polygon>", "</LineString>"),
            BoundaryImportProblem.UNSUPPORTED_GEOMETRY,
        )
        check("campo.txt", geoJson, BoundaryImportProblem.UNSUPPORTED_FORMAT)
        check("vacio.geojson", "", BoundaryImportProblem.EMPTY_FILE)
        check("grande.geojson", " ".repeat(1_048_577), BoundaryImportProblem.TOO_LARGE)
        val manyPoints =
            (0..2048).joinToString(",") { index ->
                val longitude = -58.28 + index * 0.0000001
                "[$longitude,-37.82]"
            }
        check(
            "muchos.geojson",
            """{"type":"Polygon","coordinates":[[$manyPoints,[-58.28,-37.82]]]}""",
            BoundaryImportProblem.TOO_MANY_VERTICES,
        )
        val invalidRing = "[-58.28,-37.82],[-58.27,-37.81],[-58.27,-37.82],[-58.28,-37.81],[-58.28,-37.82]"
        check(
            "invalido.geojson",
            "{\"type\":\"Polygon\",\"coordinates\":[[$invalidRing]]}",
            BoundaryImportProblem.INVALID_POLYGON,
        )
    }

    @Test
    fun encryptedOrMalformedUtf8IsRejected() {
        val malformed = byteArrayOf(0xC3.toByte(), 0x28)
        assertEquals(
            BoundaryImportResult.Rejected(BoundaryImportProblem.INVALID_SYNTAX),
            parseBoundaryFile("campo.geojson", malformed),
        )
    }

    @Test
    fun draftCodecRoundTripsAndParsesCoordinatesInBothNotations() {
        val points =
            listOf(
                GeoPoint(-37.82, -58.28),
                GeoPoint(-37.82, -58.27),
                GeoPoint(-37.81, -58.27),
            )
        val encoded = encodePoints(points)
        assertEquals(points, decodePoints(encoded))
        val boundary = FieldBoundary.create(points)
        assertEquals(boundary, boundaryFromEncoded(boundary.encodedVertices()))
        assertEquals(-58.25, parseCoordinate("-58,25", latitude = false))
        assertEquals(-37.5, parseCoordinate(" -37.5 ", latitude = true))
        assertEquals(null, parseCoordinate("90", latitude = true))
        assertEquals(null, parseCoordinate("-180.1", latitude = false))
        assertEquals(null, parseCoordinate("not-a-number", latitude = true))
        assertEquals(null, decodePoints(doubleArrayOf(1.0)))
    }
}
