package com.joseslavkis.agro.mobile.fields

import android.content.Context
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

data class BoundaryEditorCamera(
    val latitude: Double,
    val longitude: Double,
    val zoom: Double,
) {
    companion object {
        val Default = BoundaryEditorCamera(latitude = -38.0, longitude = -63.0, zoom = 4.0)
    }
}

/** Remembers the last camera used to delimit so a new field does not start over the whole country. */
internal class BoundaryCameraMemory(
    context: Context,
) {
    private val preferences =
        context.applicationContext.getSharedPreferences(CAMERA_PREFERENCES, Context.MODE_PRIVATE)

    fun read(): BoundaryEditorCamera? {
        val latitude = Double.fromBits(preferences.getLong(KEY_LATITUDE, 0L))
        val longitude = Double.fromBits(preferences.getLong(KEY_LONGITUDE, 0L))
        val zoom = Double.fromBits(preferences.getLong(KEY_ZOOM, 0L))
        val camera = BoundaryEditorCamera(latitude, longitude, zoom)
        return camera.takeIf(BoundaryEditorCamera::isUsable)
    }

    fun write(camera: BoundaryEditorCamera) {
        preferences
            .edit()
            .putLong(KEY_LATITUDE, camera.latitude.toRawBits())
            .putLong(KEY_LONGITUDE, camera.longitude.toRawBits())
            .putLong(KEY_ZOOM, camera.zoom.toRawBits())
            .apply()
    }

    private companion object {
        const val CAMERA_PREFERENCES = "boundary_editor_camera"
        const val KEY_LATITUDE = "latitude"
        const val KEY_LONGITUDE = "longitude"
        const val KEY_ZOOM = "zoom"
    }
}

private const val CAMERA_MIN_ZOOM = 0.0
private const val CAMERA_MAX_ZOOM = 22.0

internal fun BoundaryEditorCamera.isUsable(): Boolean =
    zoom.isFinite() && zoom in CAMERA_MIN_ZOOM..CAMERA_MAX_ZOOM && GeoPoint(latitude, longitude).isValidCoordinate()

internal fun GeoPoint.isValidCoordinate(): Boolean =
    latitude.isFinite() &&
        longitude.isFinite() &&
        abs(latitude) < MAX_LATITUDE &&
        abs(longitude) <= MAX_LONGITUDE

internal fun parseCoordinate(
    raw: String,
    latitude: Boolean,
): Double? {
    val normalized = raw.trim().replace(',', '.')
    val value =
        normalized
            .takeIf(COORDINATE_PATTERN::matches)
            ?.toDoubleOrNull()
            ?.takeIf(Double::isFinite)
            ?: return null
    val limit = if (latitude) MAX_LATITUDE else MAX_LONGITUDE
    val inRange = if (latitude) abs(value) < limit else abs(value) <= limit
    return value.takeIf { inRange }
}

internal fun encodePoints(points: List<GeoPoint>): DoubleArray =
    DoubleArray(points.size * COORDINATE_DIMENSIONS) { index ->
        val point = points[index / COORDINATE_DIMENSIONS]
        if (index % COORDINATE_DIMENSIONS == 0) point.latitude else point.longitude
    }

internal fun decodePoints(raw: DoubleArray?): List<GeoPoint>? {
    if (raw == null || raw.size % COORDINATE_DIMENSIONS != 0) return null
    return (raw.indices step COORDINATE_DIMENSIONS).map { index ->
        GeoPoint(latitude = raw[index], longitude = raw[index + 1])
    }
}

internal fun FieldBoundary?.encodedVertices(): DoubleArray = encodePoints(orEmptyVertices())

internal fun boundaryFromEncoded(raw: DoubleArray?): FieldBoundary? =
    decodePoints(raw)?.takeIf { points -> points.all(GeoPoint::isValidCoordinate) }?.let(FieldBoundary::create)

internal fun FieldBoundary?.orEmptyVertices(): List<GeoPoint> = this?.vertices.orEmpty()

internal fun formatMeters(meters: Double): String =
    NumberFormat.getIntegerInstance(Locale.forLanguageTag("es-AR")).format(meters.roundToLong())

internal fun formatCoordinate(value: Double): String = String.format(Locale.US, "%.6f", value)

private val COORDINATE_PATTERN = Regex("^-?\\d+(?:\\.\\d+)?$")
private const val COORDINATE_DIMENSIONS = 2
private const val MAX_LATITUDE = 90.0
private const val MAX_LONGITUDE = 180.0
