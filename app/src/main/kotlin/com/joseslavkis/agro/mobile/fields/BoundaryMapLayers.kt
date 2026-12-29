package com.joseslavkis.agro.mobile.fields

import com.joseslavkis.agro.mobile.R

internal data class BoundaryTileSource(
    val id: String,
    val url: String,
    val maxZoom: Int,
    val cacheable: Boolean,
)

internal enum class BoundaryBaseLayer(
    val labelRes: Int,
    val attributionRes: Int,
    val attributionUrl: String?,
    val tile: BoundaryTileSource?,
) {
    SATELLITE_HYBRID(
        labelRes = R.string.boundary_layer_satellite,
        attributionRes = R.string.boundary_attribution_google,
        attributionUrl = null,
        tile =
            BoundaryTileSource(
                id = "google-hybrid",
                url = "https://mt1.google.com/vt/lyrs=y&x={x}&y={y}&z={z}",
                maxZoom = 20,
                cacheable = false,
            ),
    ),
    OPEN_STREET_MAP(
        labelRes = R.string.boundary_layer_osm,
        attributionRes = R.string.boundary_attribution_osm,
        attributionUrl = "https://www.openstreetmap.org/copyright",
        tile =
            BoundaryTileSource(
                id = "osm",
                url = "https://tile.openstreetmap.org/{z}/{x}/{y}.png",
                maxZoom = 19,
                cacheable = true,
            ),
    ),
    NONE(
        labelRes = R.string.boundary_layer_none,
        attributionRes = R.string.boundary_attribution_offline,
        attributionUrl = null,
        tile = null,
    ),
    ;

    val usesRaster: Boolean
        get() = tile != null

    companion object {
        val DEFAULT: BoundaryBaseLayer = SATELLITE_HYBRID

        fun fromName(name: String?): BoundaryBaseLayer = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

internal object BoundaryMapLayers {
    fun effectiveLayer(
        selected: BoundaryBaseLayer,
        online: Boolean,
    ): BoundaryBaseLayer = if (online) selected else BoundaryBaseLayer.NONE

    fun styleJson(layer: BoundaryBaseLayer): String {
        val tile = layer.tile
        val sources =
            if (tile == null) {
                "{}"
            } else {
                val volatile = if (tile.cacheable) "" else ",\"volatile\":true"
                "{\"${tile.id}\":{\"type\":\"raster\"," +
                    "\"tiles\":[\"${tile.url}\"],\"tileSize\":256," +
                    "\"maxzoom\":${tile.maxZoom}$volatile}}"
            }
        val layers =
            buildString {
                append(BACKGROUND_LAYER_JSON)
                if (tile != null) {
                    append(",{\"id\":\"$BASE_MAP_LAYER_ID\",\"type\":\"raster\",\"source\":\"${tile.id}\"}")
                }
            }
        return "{\"version\":8,\"sources\":$sources,\"layers\":[$layers]}"
    }

    private const val BASE_MAP_LAYER_ID = "base-map"
    private const val BACKGROUND_COLOR = "#F4F1E8"
    private const val BACKGROUND_LAYER_JSON =
        "{\"id\":\"background\",\"type\":\"background\",\"paint\":{\"background-color\":\"$BACKGROUND_COLOR\"}}"
}
