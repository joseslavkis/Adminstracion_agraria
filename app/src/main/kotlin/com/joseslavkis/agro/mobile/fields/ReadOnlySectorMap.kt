@file:Suppress("ktlint:standard:function-naming", "TooManyFunctions")

package com.joseslavkis.agro.mobile.fields

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.joseslavkis.agro.mobile.core.designsystem.AgroMapColors
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSector
import com.joseslavkis.agro.mobile.core.domain.fields.FieldSectorDistribution
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.UnclassifiedSurface
import org.maplibre.android.MapLibre
import org.maplibre.android.RenderingEngine
import org.maplibre.android.WellKnownTileServer
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.tile.TileOperation

/** Read-only MapLibre view for field and sectors; it exposes no editing handles or persistence. */
@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod") // MapView lifecycle stays safe.
@Composable
internal fun ReadOnlySectorMap(
    boundary: FieldBoundary,
    sectors: List<FieldSector>,
    distribution: FieldSectorDistribution?,
    selection: SectorSelection,
    viewport: SectorMapViewport,
    showSectors: Boolean,
    baseLayer: BoundaryBaseLayer,
    online: Boolean,
    reduceMotion: Boolean,
    fitRevision: Int,
    onSectorTap: (GeoPoint) -> Unit,
    modifier: Modifier = Modifier,
    onImageryError: () -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val effectiveLayer = remember(baseLayer, online) { BoundaryMapLayers.effectiveLayer(baseLayer, online) }
    val currentBoundary = rememberUpdatedState(boundary)
    val currentSectors = rememberUpdatedState(sectors)
    val currentDistribution = rememberUpdatedState(distribution)
    val currentSelection = rememberUpdatedState(selection)
    val currentShowSectors = rememberUpdatedState(showSectors)
    val currentEffectiveLayer = rememberUpdatedState(effectiveLayer)
    val currentOnSectorTap = rememberUpdatedState(onSectorTap)
    val currentOnImageryError = rememberUpdatedState(onImageryError)
    val mapView =
        remember {
            ensureSectorMapLibre(context)
            MapView(context, sectorMapOptions(context)).also { it.onCreate(null) }
        }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var appliedInitialCamera by remember { mutableStateOf(false) }
    var lastFitRevision by remember { mutableStateOf(fitRevision) }

    DisposableEffect(lifecycleOwner, mapView) {
        val lifecycle = lifecycleOwner.lifecycle
        var started = false
        var resumed = false
        val captureCamera = {
            if (appliedInitialCamera && style != null) {
                map?.cameraSnapshot()?.let { viewport.camera = it }
            }
        }
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> {
                        if (!started) {
                            mapView.onStart()
                            started = true
                        }
                    }

                    Lifecycle.Event.ON_RESUME -> {
                        if (!resumed) {
                            mapView.onResume()
                            resumed = true
                        }
                    }

                    Lifecycle.Event.ON_PAUSE -> {
                        if (resumed) {
                            captureCamera()
                            mapView.onPause()
                            resumed = false
                        }
                    }

                    Lifecycle.Event.ON_STOP -> {
                        if (started) {
                            mapView.onStop()
                            started = false
                        }
                    }

                    else -> {}
                }
            }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            mapView.onStart()
            started = true
        }
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            mapView.onResume()
            resumed = true
        }
        mapView.getMapAsync { active ->
            map = active
            active.addOnCameraMoveListener { if (resumed) captureCamera() }
            active.addOnCameraIdleListener { if (resumed) captureCamera() }
            active.addOnMapClickListener { location ->
                currentOnSectorTap.value(GeoPoint(location.latitude, location.longitude))
                true
            }
            mapView.addOnTileActionListener { operation, _, _, _, _, _, sourceId ->
                if (operation == TileOperation.Error && sourceId == currentEffectiveLayer.value.tile?.id) {
                    currentOnImageryError.value()
                }
            }
            mapView.addOnDidFailLoadingMapListener {
                if (currentEffectiveLayer.value.tile != null) currentOnImageryError.value()
            }
        }
        onDispose {
            lifecycle.removeObserver(observer)
            if (resumed) {
                captureCamera()
                mapView.onPause()
            }
            if (started) mapView.onStop()
            mapView.onDestroy()
        }
    }

    LaunchedEffect(map, effectiveLayer) {
        val activeMap = map ?: return@LaunchedEffect
        val requestedLayer = effectiveLayer
        val cameraBeforeStyle = activeMap.cameraPosition
        style = null
        activeMap.setStyle(Style.Builder().fromJson(BoundaryMapLayers.styleJson(requestedLayer))) { loaded ->
            if (currentEffectiveLayer.value == requestedLayer) {
                style = loaded
                configureSectorLayers(loaded)
                renderSectorLayers(
                    loaded,
                    currentBoundary.value,
                    currentSectors.value,
                    currentDistribution.value,
                    currentSelection.value,
                    currentShowSectors.value,
                )
                if (appliedInitialCamera) {
                    cameraBeforeStyle.target?.let { target ->
                        moveSectorCamera(activeMap, target, cameraBeforeStyle.zoom)
                    }
                } else {
                    appliedInitialCamera = true
                    val saved = viewport.camera
                    if (saved == null) {
                        fitBoundaryCamera(activeMap, currentBoundary.value.vertices, reduceMotion = true)
                    } else {
                        moveSectorCamera(activeMap, LatLng(saved.latitude, saved.longitude), saved.zoom)
                    }
                }
            }
        }
    }

    LaunchedEffect(style, boundary, sectors, distribution, selection, showSectors) {
        val activeStyle = style ?: return@LaunchedEffect
        renderSectorLayers(activeStyle, boundary, sectors, distribution, selection, showSectors)
    }

    LaunchedEffect(style, map, fitRevision) {
        val activeStyle = style ?: return@LaunchedEffect
        val activeMap = map ?: return@LaunchedEffect
        if (fitRevision > lastFitRevision) {
            fitBoundaryCamera(activeMap, currentBoundary.value.vertices, reduceMotion)
            lastFitRevision = fitRevision
        }
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

private fun configureSectorLayers(style: Style) {
    style.addSource(GeoJsonSource(SOURCE_UNCLASSIFIED))
    style.addSource(GeoJsonSource(SOURCE_SELECTION))
    style.addSource(GeoJsonSource(SOURCE_FIELD_OUTLINE))
    SECTOR_LAYER_SPECS.forEach { spec -> style.addSource(GeoJsonSource(spec.sourceId)) }
    style.addLayer(
        FillLayer(LAYER_UNCLASSIFIED_FILL, SOURCE_UNCLASSIFIED).withProperties(
            fillColor(UNCLASSIFIED_COLOR),
            fillOpacity(UNCLASSIFIED_OPACITY),
        ),
    )
    SECTOR_LAYER_SPECS.forEach { spec ->
        style.addLayer(
            FillLayer(spec.fillLayerId, spec.sourceId).withProperties(
                fillColor(spec.fill),
                fillOpacity(SECTOR_FILL_OPACITY),
            ),
        )
        style.addLayer(
            LineLayer(spec.lineLayerId, spec.sourceId).withProperties(
                lineColor(spec.line),
                lineWidth(SECTOR_LINE_WIDTH),
                lineJoin(Property.LINE_JOIN_ROUND),
                lineCap(Property.LINE_CAP_ROUND),
            ),
        )
    }
    style.addLayer(
        FillLayer(LAYER_SELECTION_FILL, SOURCE_SELECTION).withProperties(
            fillColor(SELECTION_COLOR),
            fillOpacity(SELECTION_FILL_OPACITY),
        ),
    )
    style.addLayer(
        LineLayer(LAYER_SELECTION_LINE, SOURCE_SELECTION).withProperties(
            lineColor(SELECTION_COLOR),
            lineWidth(SELECTION_LINE_WIDTH),
            lineJoin(Property.LINE_JOIN_ROUND),
            lineCap(Property.LINE_CAP_ROUND),
        ),
    )
    style.addLayer(
        LineLayer(LAYER_FIELD_CASE, SOURCE_FIELD_OUTLINE).withProperties(
            lineColor(FIELD_CASE_COLOR),
            lineWidth(FIELD_CASE_WIDTH),
            lineJoin(Property.LINE_JOIN_ROUND),
            lineCap(Property.LINE_CAP_ROUND),
        ),
    )
    style.addLayer(
        LineLayer(LAYER_FIELD_LINE, SOURCE_FIELD_OUTLINE).withProperties(
            lineColor(FIELD_LINE_COLOR),
            lineWidth(FIELD_LINE_WIDTH),
            lineJoin(Property.LINE_JOIN_ROUND),
            lineCap(Property.LINE_CAP_ROUND),
        ),
    )
}

@Suppress("LongParameterList") // Render facade mirrors the visible map inputs.
private fun renderSectorLayers(
    style: Style,
    boundary: FieldBoundary,
    sectors: List<FieldSector>,
    distribution: FieldSectorDistribution?,
    selection: SectorSelection,
    showSectors: Boolean,
) {
    val remaining =
        if (showSectors) {
            (distribution as? FieldSectorDistribution.Measured)?.unclassified as? UnclassifiedSurface.Remaining
        } else {
            null
        }
    val visibleSectors = if (showSectors) sectors else emptyList()
    val visibleSelection = if (showSectors) selection else SectorSelection.Field
    style
        .getSourceAs<GeoJsonSource>(SOURCE_FIELD_OUTLINE)
        ?.setGeoJson(boundaryOutlineFeatures(boundary))
    style
        .getSourceAs<GeoJsonSource>(SOURCE_UNCLASSIFIED)
        ?.setGeoJson(unclassifiedFeatures(remaining))
    SECTOR_LAYER_SPECS.forEach { spec ->
        style
            .getSourceAs<GeoJsonSource>(spec.sourceId)
            ?.setGeoJson(sectorFeatures(sectors, spec.classification))
    }
    style
        .getSourceAs<GeoJsonSource>(SOURCE_SELECTION)
        ?.setGeoJson(selectedFeatures(visibleSectors, distribution, visibleSelection))
}

private fun ensureSectorMapLibre(context: Context) {
    if (!MapLibre.hasInstance()) {
        MapLibre.getInstance(
            context.applicationContext,
            null,
            WellKnownTileServer.MapLibre,
            RenderingEngine.Type.OPENGL,
        )
    }
}

private fun sectorMapOptions(context: Context): MapLibreMapOptions =
    MapLibreMapOptions
        .createFromAttributes(context)
        .textureMode(true)
        .setPrefetchZoomDelta(0)
        .attributionEnabled(false)
        .logoEnabled(false)
        .rotateGesturesEnabled(false)
        .tiltGesturesEnabled(false)

private fun moveSectorCamera(
    map: MapLibreMap,
    target: LatLng,
    zoom: Double,
) {
    map.moveCamera(
        CameraUpdateFactory.newCameraPosition(
            CameraPosition
                .Builder()
                .target(target)
                .zoom(zoom)
                .build(),
        ),
    )
}

private fun MapLibreMap.cameraSnapshot(): BoundaryEditorCamera? {
    val position = cameraPosition
    return position.target?.let { BoundaryEditorCamera(it.latitude, it.longitude, position.zoom) }
}

private data class SectorLayerSpec(
    val classification: SectorClassification,
    val sourceId: String,
    val fillLayerId: String,
    val lineLayerId: String,
    val fill: String,
    val line: String,
)

private val SECTOR_LAYER_SPECS =
    listOf(
        SectorLayerSpec(
            SectorClassification.AGRICULTURAL,
            SOURCE_SECTOR_AGRICULTURAL,
            LAYER_AGRICULTURAL_FILL,
            LAYER_AGRICULTURAL_LINE,
            AGRICULTURAL_FILL,
            AGRICULTURAL_LINE,
        ),
        SectorLayerSpec(
            SectorClassification.LIVESTOCK,
            SOURCE_SECTOR_LIVESTOCK,
            LAYER_LIVESTOCK_FILL,
            LAYER_LIVESTOCK_LINE,
            LIVESTOCK_FILL,
            LIVESTOCK_LINE,
        ),
        SectorLayerSpec(
            SectorClassification.NON_PRODUCTIVE,
            SOURCE_SECTOR_NON_PRODUCTIVE,
            LAYER_NON_PRODUCTIVE_FILL,
            LAYER_NON_PRODUCTIVE_LINE,
            NON_PRODUCTIVE_FILL,
            NON_PRODUCTIVE_LINE,
        ),
    )

private const val SOURCE_UNCLASSIFIED = "sector-unclassified-source"
private const val SOURCE_SELECTION = "sector-selection-source"
private const val SOURCE_SECTOR_AGRICULTURAL = "sector-agricultural-source"
private const val SOURCE_SECTOR_LIVESTOCK = "sector-livestock-source"
private const val SOURCE_SECTOR_NON_PRODUCTIVE = "sector-non-productive-source"
private const val SOURCE_FIELD_OUTLINE = "sector-field-outline-source"
private const val LAYER_UNCLASSIFIED_FILL = "sector-unclassified-fill"
private const val LAYER_SELECTION_FILL = "sector-selection-fill"
private const val LAYER_SELECTION_LINE = "sector-selection-line"
private const val LAYER_AGRICULTURAL_FILL = "sector-agricultural-fill"
private const val LAYER_AGRICULTURAL_LINE = "sector-agricultural-line"
private const val LAYER_LIVESTOCK_FILL = "sector-livestock-fill"
private const val LAYER_LIVESTOCK_LINE = "sector-livestock-line"
private const val LAYER_NON_PRODUCTIVE_FILL = "sector-non-productive-fill"
private const val LAYER_NON_PRODUCTIVE_LINE = "sector-non-productive-line"
private const val LAYER_FIELD_CASE = "sector-field-case"
private const val LAYER_FIELD_LINE = "sector-field-line"
private const val FIELD_CASE_COLOR = "#17211B"
private const val FIELD_LINE_COLOR = "#FBF9F3"
internal const val UNCLASSIFIED_COLOR = "#8A8578"
private const val SELECTION_COLOR = AgroMapColors.SELECTION
internal const val AGRICULTURAL_FILL = "#B9822E"
private const val AGRICULTURAL_LINE = "#7A5318"
internal const val LIVESTOCK_FILL = "#3E7850"
private const val LIVESTOCK_LINE = "#244B31"
internal const val NON_PRODUCTIVE_FILL = "#5E7380"
private const val NON_PRODUCTIVE_LINE = "#3B4B55"
private const val UNCLASSIFIED_OPACITY = 0.22f
private const val SELECTION_FILL_OPACITY = 0.18f
private const val SELECTION_LINE_WIDTH = 4.5f
private const val SECTOR_FILL_OPACITY = 0.42f
private const val SECTOR_LINE_WIDTH = 1.6f
private const val FIELD_CASE_WIDTH = 6f
private const val FIELD_LINE_WIDTH = 3f
