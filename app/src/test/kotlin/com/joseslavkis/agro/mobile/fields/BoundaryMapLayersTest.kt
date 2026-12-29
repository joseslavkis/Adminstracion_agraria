package com.joseslavkis.agro.mobile.fields

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BoundaryMapLayersTest {
    @Test
    fun defaultsToGoogleHybridWithOnlyItsRasterSource() {
        assertEquals(BoundaryBaseLayer.SATELLITE_HYBRID, BoundaryBaseLayer.DEFAULT)
        val style = JSONObject(BoundaryMapLayers.styleJson(BoundaryBaseLayer.DEFAULT))
        assertEquals(8, style.getInt("version"))
        val sources = style.getJSONObject("sources")
        assertEquals(listOf("google-hybrid"), sources.keys().asSequence().toList())
        val google = sources.getJSONObject("google-hybrid")
        assertEquals("raster", google.getString("type"))
        assertEquals(
            "https://mt1.google.com/vt/lyrs=y&x={x}&y={y}&z={z}",
            google.getJSONArray("tiles").getString(0),
        )
        assertEquals(256, google.getInt("tileSize"))
        assertTrue(google.getBoolean("volatile"))
        val layers = style.getJSONArray("layers")
        assertEquals(2, layers.length())
        assertEquals("background", layers.getJSONObject(0).getString("id"))
        assertEquals("base-map", layers.getJSONObject(1).getString("id"))
        assertEquals("google-hybrid", layers.getJSONObject(1).getString("source"))
        assertFalse(style.toString().contains("openstreetmap"))
    }

    @Test
    fun openStreetMapAlternativeKeepsReferenceSourceAndAttribution() {
        val style = JSONObject(BoundaryMapLayers.styleJson(BoundaryBaseLayer.OPEN_STREET_MAP))
        val sources = style.getJSONObject("sources")
        assertEquals(listOf("osm"), sources.keys().asSequence().toList())
        val osm = sources.getJSONObject("osm")
        assertEquals("raster", osm.getString("type"))
        assertEquals("https://tile.openstreetmap.org/{z}/{x}/{y}.png", osm.getJSONArray("tiles").getString(0))
        assertEquals(19, osm.getInt("maxzoom"))
        assertFalse(osm.has("volatile"))
        val layer = style.getJSONArray("layers").getJSONObject(1)
        assertEquals("osm", layer.getString("source"))
        assertEquals("https://www.openstreetmap.org/copyright", BoundaryBaseLayer.OPEN_STREET_MAP.attributionUrl)
        assertEquals(true, BoundaryBaseLayer.OPEN_STREET_MAP.tile?.cacheable)
        assertFalse(style.toString().contains("google"))
    }

    @Test
    fun noneLayerRequestsNoRasterSource() {
        val style = JSONObject(BoundaryMapLayers.styleJson(BoundaryBaseLayer.NONE))
        assertEquals(0, style.getJSONObject("sources").length())
        val layers = style.getJSONArray("layers")
        assertEquals(1, layers.length())
        assertEquals("background", layers.getJSONObject(0).getString("id"))
        assertFalse(BoundaryBaseLayer.NONE.usesRaster)
        assertNull(BoundaryBaseLayer.NONE.tile)
    }

    @Test
    fun offlineOmitsRasterRequestsAndLayerNamesRestoreDefault() {
        assertEquals(
            BoundaryBaseLayer.NONE,
            BoundaryMapLayers.effectiveLayer(BoundaryBaseLayer.SATELLITE_HYBRID, online = false),
        )
        assertEquals(
            BoundaryBaseLayer.NONE,
            BoundaryMapLayers.effectiveLayer(BoundaryBaseLayer.OPEN_STREET_MAP, online = false),
        )
        assertEquals(
            BoundaryBaseLayer.NONE,
            BoundaryMapLayers.effectiveLayer(BoundaryBaseLayer.NONE, online = true),
        )
        assertEquals(
            BoundaryBaseLayer.SATELLITE_HYBRID,
            BoundaryMapLayers.effectiveLayer(BoundaryBaseLayer.SATELLITE_HYBRID, online = true),
        )
        assertEquals(BoundaryBaseLayer.OPEN_STREET_MAP, BoundaryBaseLayer.fromName("OPEN_STREET_MAP"))
        assertEquals(BoundaryBaseLayer.DEFAULT, BoundaryBaseLayer.fromName("missing"))
        assertEquals(BoundaryBaseLayer.DEFAULT, BoundaryBaseLayer.fromName(null))
    }

    @Test
    fun attributionIsDistinctAndPreservesOpenStreetMapLink() {
        val attributions = BoundaryBaseLayer.entries.map { it.attributionRes }
        assertEquals(attributions.size, attributions.distinct().size)
        assertEquals("https://www.openstreetmap.org/copyright", BoundaryBaseLayer.OPEN_STREET_MAP.attributionUrl)
        assertNull(BoundaryBaseLayer.SATELLITE_HYBRID.attributionUrl)
        assertNull(BoundaryBaseLayer.NONE.attributionUrl)
        val labels = BoundaryBaseLayer.entries.map { it.labelRes }
        assertEquals(labels.size, labels.distinct().size)
    }
}
