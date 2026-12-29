@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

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
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import org.maplibre.android.MapLibre
import org.maplibre.android.RenderingEngine
import org.maplibre.android.WellKnownTileServer
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.visibility
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiPoint
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import kotlin.math.hypot

@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod") // Map lifecycle stays safe.
@Composable
internal fun FieldBoundaryMap(
    state: BoundaryEditorUiState,
    onMapReady: (MapLibreMap?) -> Unit,
    onAddVertex: (GeoPoint) -> Unit,
    onSelectVertex: (Int?) -> Unit,
    onCameraIdle: (BoundaryEditorCamera) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentState = rememberUpdatedState(state)
    val currentOnAddVertex = rememberUpdatedState(onAddVertex)
    val currentOnSelectVertex = rememberUpdatedState(onSelectVertex)
    val currentOnCameraIdle = rememberUpdatedState(onCameraIdle)
    val mapView =
        remember {
            ensureMapLibreInitialized(context)
            MapView(context, mapOptions(context, state.camera)).also { it.onCreate(null) }
        }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var lastFitRevision by remember { mutableStateOf(0) }

    DisposableEffect(lifecycleOwner, mapView) {
        val lifecycle = lifecycleOwner.lifecycle
        var started = false
        var resumed = false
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
            onMapReady(active)
            active.uiSettings.isDoubleTapGesturesEnabled = currentState.value.mode != BoundaryEditorMode.TAP
            active.addOnCameraIdleListener {
                val position = active.cameraPosition
                position.target?.let { target ->
                    currentOnCameraIdle.value(
                        BoundaryEditorCamera(
                            latitude = target.latitude,
                            longitude = target.longitude,
                            zoom = position.zoom,
                        ),
                    )
                }
            }
            active.addOnMapClickListener { location ->
                handleMapTap(
                    mapView = mapView,
                    map = active,
                    location = location,
                    state = currentState.value,
                    onAddVertex = currentOnAddVertex.value,
                    onSelectVertex = currentOnSelectVertex.value,
                )
            }
            active.setStyle(Style.Builder().fromJson(BASE_STYLE_JSON)) { loaded ->
                style = loaded
                configureDraftLayers(loaded)
                renderDraft(loaded, currentState.value)
                applyBaseMapVisibility(loaded, currentState.value.showBaseMap)
            }
        }
        onDispose {
            lifecycle.removeObserver(observer)
            onMapReady(null)
            if (resumed) mapView.onPause()
            if (started) mapView.onStop()
            mapView.onDestroy()
        }
    }

    LaunchedEffect(style, state.vertices, state.boundary, state.selectedVertex, state.showBaseMap, state.invalidShape) {
        val activeStyle = style ?: return@LaunchedEffect
        renderDraft(activeStyle, state)
        applyBaseMapVisibility(activeStyle, state.showBaseMap)
    }

    LaunchedEffect(style, map, state.fitRevision) {
        if (style == null) return@LaunchedEffect
        val activeMap = map ?: return@LaunchedEffect
        if (state.fitRevision > lastFitRevision && state.fitRevision > 0) {
            fitCamera(activeMap, state.vertices)
            lastFitRevision = state.fitRevision
        }
    }

    LaunchedEffect(state.mode, map) {
        map?.uiSettings?.isDoubleTapGesturesEnabled = state.mode != BoundaryEditorMode.TAP
    }

    AndroidView(
        factory = { mapView },
        modifier = modifier,
    )
}

private fun ensureMapLibreInitialized(context: Context) {
    if (!MapLibre.hasInstance()) {
        MapLibre.getInstance(
            context.applicationContext,
            null,
            WellKnownTileServer.MapLibre,
            RenderingEngine.Type.OPENGL,
        )
    }
}

private fun mapOptions(
    context: Context,
    camera: BoundaryEditorCamera,
): MapLibreMapOptions =
    MapLibreMapOptions
        .createFromAttributes(context)
        .textureMode(true)
        .attributionEnabled(false)
        .logoEnabled(false)
        .rotateGesturesEnabled(false)
        .tiltGesturesEnabled(false)
        .camera(
            CameraPosition
                .Builder()
                .target(LatLng(camera.latitude, camera.longitude))
                .zoom(camera.zoom)
                .build(),
        )

private fun configureDraftLayers(style: Style) {
    style.addSource(GeoJsonSource(SOURCE_DRAFT))
    style.addLayer(
        FillLayer(LAYER_DRAFT_FILL, SOURCE_DRAFT).withProperties(
            fillColor(INK_COLOR),
            fillOpacity(DRAFT_FILL_OPACITY),
        ),
    )
    style.addLayer(
        LineLayer(LAYER_DRAFT_CASE, SOURCE_DRAFT).withProperties(
            lineColor(PAPER_COLOR),
            lineWidth(DRAFT_CASE_WIDTH),
            lineJoin(Property.LINE_JOIN_ROUND),
            lineCap(Property.LINE_CAP_ROUND),
        ),
    )
    style.addLayer(
        LineLayer(LAYER_DRAFT_LINE, SOURCE_DRAFT).withProperties(
            lineColor(INK_COLOR),
            lineWidth(DRAFT_LINE_WIDTH),
            lineJoin(Property.LINE_JOIN_ROUND),
            lineCap(Property.LINE_CAP_ROUND),
        ),
    )
    style.addLayer(
        CircleLayer(LAYER_DRAFT_POINTS, SOURCE_DRAFT).withProperties(
            circleRadius(DRAFT_POINT_RADIUS),
            circleColor(PAPER_BRIGHT_COLOR),
            circleStrokeColor(INK_COLOR),
            circleStrokeWidth(DRAFT_POINT_STROKE_WIDTH),
        ),
    )
    style.addSource(GeoJsonSource(SOURCE_SELECTED_VERTEX))
    style.addLayer(
        CircleLayer(LAYER_SELECTED_VERTEX, SOURCE_SELECTED_VERTEX).withProperties(
            circleRadius(SELECTED_POINT_RADIUS),
            circleColor(SELECTED_VERTEX_COLOR),
            circleStrokeColor(SELECTED_VERTEX_STROKE_COLOR),
            circleStrokeWidth(SELECTED_POINT_STROKE_WIDTH),
            visibility(Property.NONE),
        ),
    )
}

private fun renderDraft(
    style: Style,
    state: BoundaryEditorUiState,
) {
    val points = state.vertices.map { Point.fromLngLat(it.longitude, it.latitude) }
    val features =
        buildList {
            if (points.isNotEmpty()) add(Feature.fromGeometry(MultiPoint.fromLngLats(points)))
            if (points.size > 1) {
                if (state.boundary != null) {
                    add(Feature.fromGeometry(Polygon.fromLngLats(listOf(points + points.first()))))
                } else {
                    val line = if (state.invalidShape) points + points.first() else points
                    add(Feature.fromGeometry(LineString.fromLngLats(line)))
                }
            }
        }
    style.getSourceAs<GeoJsonSource>(SOURCE_DRAFT)?.setGeoJson(FeatureCollection.fromFeatures(features))
    style
        .getLayerAs<LineLayer>(LAYER_DRAFT_LINE)
        ?.setProperties(lineColor(if (state.invalidShape) ERROR_COLOR else INK_COLOR))
    val selected = state.selectedVertex?.let { state.vertices.getOrNull(it) }
    val selectedFeatures =
        selected?.let { point ->
            FeatureCollection.fromFeatures(
                listOf(Feature.fromGeometry(Point.fromLngLat(point.longitude, point.latitude))),
            )
        } ?: FeatureCollection.fromFeatures(emptyList())
    style.getSourceAs<GeoJsonSource>(SOURCE_SELECTED_VERTEX)?.setGeoJson(selectedFeatures)
    style
        .getLayerAs<CircleLayer>(LAYER_SELECTED_VERTEX)
        ?.setProperties(visibility(if (selected != null) Property.VISIBLE else Property.NONE))
}

private fun applyBaseMapVisibility(
    style: Style,
    visible: Boolean,
) {
    style
        .getLayerAs<org.maplibre.android.style.layers.RasterLayer>(LAYER_BASE_MAP)
        ?.setProperties(visibility(if (visible) Property.VISIBLE else Property.NONE))
}

@Suppress("LongParameterList") // Map tap handler reads viewer state and forwards two editor actions.
private fun handleMapTap(
    mapView: MapView,
    map: MapLibreMap,
    location: LatLng,
    state: BoundaryEditorUiState,
    onAddVertex: (GeoPoint) -> Unit,
    onSelectVertex: (Int?) -> Unit,
): Boolean =
    when (state.mode) {
        BoundaryEditorMode.TAP -> {
            if (state.canAddVertex) {
                onAddVertex(GeoPoint(latitude = location.latitude, longitude = location.longitude))
            }
            true
        }

        BoundaryEditorMode.VERTEX -> {
            onSelectVertex(findNearestVertexIndex(mapView, map, state.vertices, location))
            true
        }

        BoundaryEditorMode.EXPLORE,
        BoundaryEditorMode.CROSSHAIR,
        -> {
            false
        }
    }

private fun findNearestVertexIndex(
    mapView: MapView,
    map: MapLibreMap,
    vertices: List<GeoPoint>,
    location: LatLng,
): Int? {
    val tap = map.projection.toScreenLocation(location)
    val threshold = VERTEX_TOUCH_THRESHOLD_DP * mapView.resources.displayMetrics.density
    return vertices
        .withIndex()
        .map { (index, vertex) ->
            val screen = map.projection.toScreenLocation(LatLng(vertex.latitude, vertex.longitude))
            index to hypot((screen.x - tap.x).toDouble(), (screen.y - tap.y).toDouble())
        }.filter { (_, distance) -> distance <= threshold }
        .minByOrNull { (_, distance) -> distance }
        ?.first
}

private fun fitCamera(
    map: MapLibreMap,
    vertices: List<GeoPoint>,
) {
    if (vertices.isEmpty()) return
    val points = vertices.map { LatLng(it.latitude, it.longitude) }
    if (points.size == 1) {
        map.animateCamera(CameraUpdateFactory.newLatLngZoom(points.first(), SINGLE_POINT_ZOOM), CAMERA_ANIMATION_MS)
        return
    }
    val builder = LatLngBounds.Builder()
    points.forEach(builder::include)
    val bounds = builder.build()
    if (bounds.latitudeSpan == 0.0 || bounds.longitudeSpan == 0.0) {
        map.animateCamera(CameraUpdateFactory.newLatLngZoom(bounds.center, SINGLE_POINT_ZOOM), CAMERA_ANIMATION_MS)
    } else {
        map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, MAP_PADDING_PX), CAMERA_ANIMATION_MS)
    }
}

private const val SOURCE_DRAFT = "boundary-draft"
private const val SOURCE_SELECTED_VERTEX = "boundary-selected-vertex"
private const val LAYER_BASE_MAP = "osm"
private const val LAYER_DRAFT_FILL = "boundary-draft-fill"
private const val LAYER_DRAFT_CASE = "boundary-draft-case"
private const val LAYER_DRAFT_LINE = "boundary-draft-line"
private const val LAYER_DRAFT_POINTS = "boundary-draft-points"
private const val LAYER_SELECTED_VERTEX = "boundary-selected-vertex"
private const val INK_COLOR = "#1E2521"
private const val PAPER_COLOR = "#F4F1E8"
private const val PAPER_BRIGHT_COLOR = "#FBF9F3"
private const val ERROR_COLOR = "#952A1E"
private const val SELECTED_VERTEX_COLOR = "#F6E6BF"
private const val SELECTED_VERTEX_STROKE_COLOR = "#6B4800"
private const val VERTEX_TOUCH_THRESHOLD_DP = 40f
private const val SINGLE_POINT_ZOOM = 15.0
private const val CAMERA_ANIMATION_MS = 300
private const val MAP_PADDING_PX = 72
private const val DRAFT_FILL_OPACITY = 0.14f
private const val DRAFT_CASE_WIDTH = 5.5f
private const val DRAFT_LINE_WIDTH = 2.4f
private const val DRAFT_POINT_RADIUS = 6f
private const val DRAFT_POINT_STROKE_WIDTH = 2.2f
private const val SELECTED_POINT_RADIUS = 9f
private const val SELECTED_POINT_STROKE_WIDTH = 3f
private const val BASE_STYLE_JSON =
    "{\"version\":8,\"sources\":{\"osm\":{\"type\":\"raster\"," +
        "\"tiles\":[\"https://tile.openstreetmap.org/{z}/{x}/{y}.png\"]," +
        "\"tileSize\":256,\"maxzoom\":19,\"attribution\":\"© OpenStreetMap contributors\"}}," +
        "\"layers\":[{\"id\":\"background\",\"type\":\"background\",\"paint\":{\"background-color\":\"#F4F1E8\"}}," +
        "{\"id\":\"osm\",\"type\":\"raster\",\"source\":\"osm\"}]}"
