package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorGeometry
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
import com.joseslavkis.agro.mobile.core.domain.fields.UnclassifiedSurface
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiPolygon
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

/** MapLibre GeoJSON conversion for read-only sector rendering; stored domain geometry is untouched. */
internal fun SectorGeometry.toMapLibreGeometry(): MultiPolygon = polygons.toMapLibreMultiPolygon()

internal fun boundaryOutlineFeatures(boundary: FieldBoundary): FeatureCollection {
    val line =
        LineString.fromLngLats(
            (boundary.vertices + boundary.vertices.first()).map(GeoPoint::toMapLibrePoint),
        )
    return FeatureCollection.fromFeatures(listOf(Feature.fromGeometry(line)))
}

internal fun sectorFeatures(
    sectors: List<FieldSector>,
    classification: SectorClassification,
): FeatureCollection =
    FeatureCollection.fromFeatures(
        sectors
            .filter { it.classification == classification }
            .map { sector -> Feature.fromGeometry(sector.geometry.toMapLibreGeometry()) },
    )

internal fun unclassifiedFeatures(remaining: UnclassifiedSurface.Remaining?): FeatureCollection =
    FeatureCollection.fromFeatures(
        listOfNotNull(remaining?.polygons?.let { Feature.fromGeometry(it.toMapLibreMultiPolygon()) }),
    )

private fun List<SectorPolygon>.toMapLibreMultiPolygon(): MultiPolygon =
    MultiPolygon.fromPolygons(
        map { polygon ->
            Polygon.fromLngLats(
                listOf(polygon.shell.toClosedRing()) + polygon.holes.map { it.toClosedRing() },
            )
        },
    )

private fun List<GeoPoint>.toClosedRing(): List<Point> = (this + first()).map(GeoPoint::toMapLibrePoint)

private fun GeoPoint.toMapLibrePoint(): Point = Point.fromLngLat(longitude, latitude)
