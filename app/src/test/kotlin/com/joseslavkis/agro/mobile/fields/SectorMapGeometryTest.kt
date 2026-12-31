package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldId
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSectorDistribution
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorId
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.UnclassifiedSurface
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiPolygon
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SectorMapGeometryTest {
    private val at = Instant.parse("2026-12-30T12:00:00Z")
    private val square =
        listOf(
            GeoPoint(-37.82, -58.28),
            GeoPoint(-37.82, -58.275),
            GeoPoint(-37.81, -58.275),
            GeoPoint(-37.81, -58.28),
        )
    private val hole =
        listOf(
            GeoPoint(-37.818, -58.278),
            GeoPoint(-37.818, -58.277),
            GeoPoint(-37.817, -58.277),
            GeoPoint(-37.817, -58.278),
        )
    private val geometry: SectorGeometry =
        requireNotNull(SectorGeometry.create(listOf(SectorPolygon(square, listOf(hole)))))
    private val fieldId = requireNotNull(FieldId.parse("field-1"))

    @Test
    fun convertsGeometryWithHolesIntoClosedMapLibreRings() {
        val multiPolygon = geometry.toMapLibreGeometry()
        val polygon = multiPolygon.polygons().single()
        assertEquals(2, polygon.coordinates().size)
        val shell = polygon.coordinates().first()
        assertEquals(square.size + 1, shell.size)
        assertEquals(shell.first(), shell.last())
        assertEquals(square.first().longitude, shell.first().longitude())
        assertEquals(square.first().latitude, shell.first().latitude())
        val inner = polygon.coordinates()[1]
        assertEquals(hole.size + 1, inner.size)
        assertEquals(inner.first(), inner.last())
        assertEquals(1, polygon.inner().size)
    }

    @Test
    fun sectorFeaturesKeepOnlyTheRequestedClassification() {
        val agricultural = sector("agricultural", SectorClassification.AGRICULTURAL, geometry)
        val livestock =
            sector(
                "livestock",
                SectorClassification.LIVESTOCK,
                requireNotNull(SectorGeometry.create(listOf(SectorPolygon(square)))),
            )
        val selected = sectorFeatures(listOf(agricultural, livestock), SectorClassification.AGRICULTURAL)
        assertEquals(1, selected.items().size)
        assertIs<MultiPolygon>(selected.items().single().geometry())
        assertTrue(sectorFeatures(listOf(livestock), SectorClassification.AGRICULTURAL).items().isEmpty())
    }

    @Test
    fun selectedFeaturesHighlightSectorCategoryAndUnclassifiedRemainder() {
        val agricultural = sector("agricultural", SectorClassification.AGRICULTURAL, geometry)
        val livestock =
            sector(
                "livestock",
                SectorClassification.LIVESTOCK,
                requireNotNull(SectorGeometry.create(listOf(SectorPolygon(square)))),
            )
        val sectors = listOf(agricultural, livestock)
        val sectorSelection = selectedFeatures(sectors, null, SectorSelection.Sector(agricultural.id))
        val selectedPolygon = assertIs<MultiPolygon>(sectorSelection.items().single().geometry())
        assertEquals(
            2,
            selectedPolygon
                .polygons()
                .single()
                .coordinates()
                .size,
        )
        val categorySelection =
            selectedFeatures(sectors, null, SectorSelection.Category(SectorClassification.LIVESTOCK))
        val categoryPolygon = assertIs<MultiPolygon>(categorySelection.items().single().geometry())
        assertEquals(
            1,
            categoryPolygon
                .polygons()
                .single()
                .coordinates()
                .size,
        )
        val remaining =
            UnclassifiedSurface.Remaining(
                polygons = listOf(SectorPolygon(square)),
                areaSquareMeters = 100.0,
                percentOfCartographicArea = 10.0,
            )
        val remainderSelection =
            selectedFeatures(
                sectors,
                FieldSectorDistribution.Measured(
                    cartographicAreaSquareMeters = 1000.0,
                    categories = emptyList(),
                    unclassified = remaining,
                ),
                SectorSelection.Unclassified,
            )
        assertEquals(1, remainderSelection.items().size)
        assertTrue(selectedFeatures(sectors, null, SectorSelection.Field).items().isEmpty())
        assertTrue(selectedFeatures(sectors, null, SectorSelection.Ambiguous).items().isEmpty())
        assertTrue(
            selectedFeatures(sectors, null, SectorSelection.Sector(requireNotNull(SectorId.parse("missing"))))
                .items()
                .isEmpty(),
        )
    }

    @Test
    fun unclassifiedRemainderAndBoundaryOutlineUseClosedRings() {
        val remaining =
            UnclassifiedSurface.Remaining(
                polygons = listOf(SectorPolygon(square)),
                areaSquareMeters = 100.0,
                percentOfCartographicArea = 10.0,
            )
        val remainder = unclassifiedFeatures(remaining)
        assertEquals(1, remainder.items().size)
        val geometry = assertIs<MultiPolygon>(remainder.items().single().geometry())
        val ring =
            geometry
                .polygons()
                .single()
                .coordinates()
                .single()
        assertEquals(square.size + 1, ring.size)
        assertEquals(ring.first(), ring.last())
        assertTrue(unclassifiedFeatures(null).items().isEmpty())

        val boundary =
            requireNotNull(
                FieldBoundary.create(
                    listOf(
                        GeoPoint(-37.82, -58.28),
                        GeoPoint(-37.82, -58.27),
                        GeoPoint(-37.81, -58.27),
                    ),
                ),
            )
        val outline = boundaryOutlineFeatures(boundary)
        val line = assertIs<LineString>(outline.items().single().geometry())
        assertEquals(boundary.vertices.size + 1, line.coordinates().size)
        assertEquals(line.coordinates().first(), line.coordinates().last())
    }

    private fun FeatureCollection.items(): List<Feature> = features().orEmpty()

    private fun sector(
        id: String,
        classification: SectorClassification,
        geometry: SectorGeometry,
    ): FieldSector =
        FieldSector(
            id = requireNotNull(SectorId.parse(id)),
            fieldId = fieldId,
            classification = classification,
            name = null,
            geometry = geometry,
            createdAt = at,
            modifiedAt = at,
        )
}
