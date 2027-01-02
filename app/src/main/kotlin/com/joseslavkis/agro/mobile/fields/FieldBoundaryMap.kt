// One MapView owns its style, hit targets and draft rendering.
@file:Suppress("ktlint:standard:function-naming", "TooManyFunctions")

package com.joseslavkis.agro.mobile.fields

import android.content.Context
import android.graphics.PointF
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.joseslavkis.agro.mobile.core.designsystem.AgroMapColors
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.core.domain.fields.SectorClassification
import com.joseslavkis.agro.mobile.core.domain.fields.SectorPolygon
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
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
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
import org.maplibre.android.tile.TileOperation
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Geometry
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiPoint
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import kotlin.math.hypot

/** MapView whose dispatch point lets an active point drag own the stream before MapLibre's gestures. */
internal class BoundaryTouchMapView(
    context: Context,
    options: MapLibreMapOptions,
) : MapView(context, options) {
    var intercept: ((MotionEvent) -> Boolean)? = null

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (intercept?.invoke(event) == true) return true
        return super.dispatchTouchEvent(event)
    }

    fun dispatchSeededDown(event: MotionEvent) {
        super.dispatchTouchEvent(event)
    }
}

internal data class ProjectedBoundaryHandle(
    val edge: Int,
    val position: BoundaryScreenPoint,
    val point: GeoPoint,
)

@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod") // Map lifecycle stays safe.
@Composable
internal fun FieldBoundaryMap(
    state: BoundaryEditorUiState,
    baseLayer: BoundaryBaseLayer,
    online: Boolean,
    startCamera: BoundaryEditorCamera,
    reduceMotion: Boolean,
    onMapReady: (MapLibreMap?) -> Unit,
    onSelectVertex: (Int?) -> Unit,
    onSelectEdges: (List<Int>) -> Unit,
    onClearSelection: () -> Unit,
    onReportNotice: (BoundaryNotice?) -> Unit,
    onStartDrag: (BoundaryHit.DragTarget) -> Unit,
    onUpdateDrag: (GeoPoint) -> Unit,
    onFinishDrag: (GeoPoint) -> Unit,
    onCancelDrag: () -> Unit,
    onCameraIdle: (BoundaryEditorCamera) -> Unit,
    onImageryError: () -> Unit,
    modifier: Modifier = Modifier,
    fieldContext: FieldMapContext? = null,
    sectorDraft: Boolean = false,
    draftPolygons: List<SectorPolygon>? = null,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current.density
    val edgeAutoPan = remember(density) { BoundaryEdgeAutoPan(density = density) }
    val effectiveLayer = BoundaryMapLayers.effectiveLayer(baseLayer, online)
    val currentState = rememberUpdatedState(state)
    val currentDraftPolygons = rememberUpdatedState(draftPolygons)
    val currentFieldContext = rememberUpdatedState(fieldContext)
    val currentEffectiveLayer = rememberUpdatedState(effectiveLayer)
    val currentOnMapReady = rememberUpdatedState(onMapReady)
    val currentSelectVertex = rememberUpdatedState(onSelectVertex)
    val currentSelectEdges = rememberUpdatedState(onSelectEdges)
    val currentClearSelection = rememberUpdatedState(onClearSelection)
    val currentReportNotice = rememberUpdatedState(onReportNotice)
    val currentStartDrag = rememberUpdatedState(onStartDrag)
    val currentUpdateDrag = rememberUpdatedState(onUpdateDrag)
    val currentFinishDrag = rememberUpdatedState(onFinishDrag)
    val currentCancelDrag = rememberUpdatedState(onCancelDrag)
    val currentCameraIdle = rememberUpdatedState(onCameraIdle)
    val currentImageryError = rememberUpdatedState(onImageryError)
    val mapView =
        remember {
            ensureMapLibreInitialized(context)
            BoundaryTouchMapView(context, mapOptions(context, startCamera)).also { it.onCreate(null) }
        }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var lastFitRevision by remember { mutableStateOf(0) }
    var appliedStartCamera by remember { mutableStateOf(false) }
    var cameraRevision by remember { mutableStateOf(0) }
    val gesture =
        remember(mapView) {
            BoundaryDragGesture(
                touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat(),
                capture = { touch ->
                    map?.let { active -> captureDragTarget(active, density, currentState.value, touch) }
                },
                onStart = { target -> currentStartDrag.value(target) },
                onTap = { target ->
                    when (target) {
                        is BoundaryHit.Vertex -> currentSelectVertex.value(target.index)
                        is BoundaryHit.Midpoint -> currentSelectEdges.value(listOf(target.edge))
                    }
                },
                onPosition = { _, position, committed ->
                    val active = map
                    if (active != null) {
                        val latLng = active.projection.fromScreenLocation(PointF(position.x, position.y))
                        val point = GeoPoint(latLng.latitude, latLng.longitude)
                        if (committed) currentFinishDrag.value(point) else currentUpdateDrag.value(point)
                    }
                },
                onCancel = { currentCancelDrag.value() },
                seedMapGesture = { down -> mapView.dispatchSeededDown(down) },
            )
        }
    mapView.intercept = gesture::onTouch

    DisposableEffect(lifecycleOwner, mapView) {
        val lifecycle = lifecycleOwner.lifecycle
        var started = false
        var resumed = false
        var lastLayoutWidth = 0
        var lastLayoutHeight = 0
        val layoutListener =
            View.OnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
                val width = right - left
                val height = bottom - top
                if (width != lastLayoutWidth || height != lastLayoutHeight) {
                    lastLayoutWidth = width
                    lastLayoutHeight = height
                    val position = gesture.currentDragPosition()
                    val activeMap = map
                    if (position != null && activeMap != null) {
                        if (width > 0 && height > 0) {
                            val latLng = activeMap.projection.fromScreenLocation(PointF(position.x, position.y))
                            currentUpdateDrag.value(GeoPoint(latLng.latitude, latLng.longitude))
                        }
                    }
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
                        gesture.cancel()
                        if (resumed) {
                            mapView.onPause()
                            resumed = false
                        }
                    }

                    Lifecycle.Event.ON_STOP -> {
                        gesture.cancel()
                        if (started) {
                            mapView.onStop()
                            started = false
                        }
                    }

                    else -> {}
                }
            }
        lifecycle.addObserver(observer)
        mapView.addOnLayoutChangeListener(layoutListener)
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
            currentOnMapReady.value(active)
            active.addOnCameraIdleListener {
                cameraRevision++
                val position = active.cameraPosition
                position.target?.let { target ->
                    currentCameraIdle.value(
                        BoundaryEditorCamera(
                            latitude = target.latitude,
                            longitude = target.longitude,
                            zoom = position.zoom,
                        ),
                    )
                }
            }
            active.addOnMapClickListener { location ->
                handleMapClick(
                    map = active,
                    location = location,
                    density = density,
                    state = currentState.value,
                    selectVertex = { index -> currentSelectVertex.value(index) },
                    selectEdges = { edges -> currentSelectEdges.value(edges) },
                    clearSelection = { currentClearSelection.value() },
                    reportNotice = { notice -> currentReportNotice.value(notice) },
                )
            }
            mapView.addOnTileActionListener { operation, _, _, _, _, _, sourceId ->
                if (operation == TileOperation.Error && sourceId == currentEffectiveLayer.value.tile?.id) {
                    currentImageryError.value()
                }
            }
            mapView.addOnDidFailLoadingMapListener {
                if (currentEffectiveLayer.value.tile != null) {
                    currentImageryError.value()
                }
            }
        }
        onDispose {
            mapView.removeOnLayoutChangeListener(layoutListener)
            gesture.cancel()
            lifecycle.removeObserver(observer)
            currentOnMapReady.value(null)
            if (resumed) mapView.onPause()
            if (started) mapView.onStop()
            mapView.onDestroy()
        }
    }

    LaunchedEffect(map, effectiveLayer, sectorDraft) {
        val activeMap = map ?: return@LaunchedEffect
        val requestedLayer = effectiveLayer
        // A style reload replaces the projection; an active drag cannot continue across it. No-op without a press.
        gesture.cancel()
        // setStyle resets the camera; keep the producer's view across the initial load and layer switches.
        val cameraBeforeStyle = activeMap.cameraPosition
        style = null
        activeMap.setStyle(Style.Builder().fromJson(BoundaryMapLayers.styleJson(requestedLayer))) { loaded ->
            if (currentEffectiveLayer.value == requestedLayer) {
                if (appliedStartCamera) {
                    cameraBeforeStyle.target?.let { target ->
                        moveCameraTo(activeMap, target, cameraBeforeStyle.zoom)
                    }
                } else {
                    moveCameraTo(
                        activeMap,
                        LatLng(startCamera.latitude, startCamera.longitude),
                        startCamera.zoom,
                    )
                    appliedStartCamera = true
                }
                style = loaded
                configureDraftLayers(loaded, currentFieldContext.value, sectorDraft)
                renderContextLayers(loaded, currentFieldContext.value)
                renderDraftGeometry(loaded, currentState.value, sectorDraft, currentDraftPolygons.value)
                renderEditingControls(loaded, activeMap, density, currentState.value)
            }
        }
    }

    // Camera changes only move projection-dependent handles; geometry and vertices keep their coordinates.
    val handlesVisible = state.drag == null
    LaunchedEffect(style, map, handlesVisible, state.vertices, state.selectedEdges, state.topology, cameraRevision) {
        val activeStyle = style ?: return@LaunchedEffect
        val activeMap = map ?: return@LaunchedEffect
        renderHandles(activeStyle, activeMap, density, currentState.value)
    }

    LaunchedEffect(style, fieldContext) {
        val activeStyle = style ?: return@LaunchedEffect
        renderContextLayers(activeStyle, fieldContext)
    }

    LaunchedEffect(style, state.displayVertices, state.topology, state.invalidShape, sectorDraft, draftPolygons) {
        renderDraftGeometry(style ?: return@LaunchedEffect, currentState.value, sectorDraft, draftPolygons)
    }

    LaunchedEffect(style, state.displayVertices, state.topology, state.selectedEdges) {
        renderSelectedEdges(style ?: return@LaunchedEffect, currentState.value)
    }

    LaunchedEffect(style, state.vertices, state.selectedVertex, state.drag == null) {
        renderSelectedVertex(style ?: return@LaunchedEffect, currentState.value)
    }

    LaunchedEffect(style, state.displayVertices, state.drag?.target, state.drag == null) {
        renderDragHalo(style ?: return@LaunchedEffect, currentState.value)
    }

    LaunchedEffect(style, map, state.fitRevision) {
        if (style == null) return@LaunchedEffect
        val activeMap = map ?: return@LaunchedEffect
        if (state.fitRevision > lastFitRevision && state.fitRevision > 0) {
            val vertices = currentFieldContext.value?.boundary?.vertices ?: state.vertices
            fitBoundaryCamera(activeMap, vertices, reduceMotion)
            lastFitRevision = state.fitRevision
        }
    }

    val dragging = state.drag != null
    LaunchedEffect(dragging, map, style) {
        val activeMap = map ?: return@LaunchedEffect
        if (!dragging || style == null) return@LaunchedEffect
        runEdgeAutoPan(
            map = activeMap,
            mapView = mapView,
            gesture = gesture,
            edgeAutoPan = edgeAutoPan,
            onDrag = { point -> currentUpdateDrag.value(point) },
        )
    }

    AndroidView(
        factory = { mapView },
        modifier = modifier,
    )
}

private suspend fun runEdgeAutoPan(
    map: MapLibreMap,
    mapView: MapView,
    gesture: BoundaryDragGesture,
    edgeAutoPan: BoundaryEdgeAutoPan,
    onDrag: (GeoPoint) -> Unit,
) {
    var previousFrameNanos = 0L
    while (true) {
        val frameNanos = withFrameNanos { it }
        val previous = previousFrameNanos
        previousFrameNanos = frameNanos
        if (previous != 0L) {
            val deltaSeconds = ((frameNanos - previous) / NANOS_PER_SECOND).coerceIn(0f, MAX_FRAME_DELTA_SECONDS)
            if (deltaSeconds > 0f) {
                applyEdgeAutoPanFrame(map, mapView, gesture, edgeAutoPan, deltaSeconds, onDrag)
            }
        }
    }
}

@Suppress("LongParameterList") // Frame step mirrors the map/gesture wiring.
private fun applyEdgeAutoPanFrame(
    map: MapLibreMap,
    mapView: MapView,
    gesture: BoundaryDragGesture,
    edgeAutoPan: BoundaryEdgeAutoPan,
    deltaSeconds: Float,
    onDrag: (GeoPoint) -> Unit,
) {
    val position = gesture.currentDragPosition()
    val width = mapView.width.toFloat()
    val height = mapView.height.toFloat()
    if (position == null || width <= 0f || height <= 0f) return
    val pan = edgeAutoPan.velocity(position, width, height)
    val dx = pan.x * deltaSeconds
    val dy = pan.y * deltaSeconds
    if (!pan.isActive || hypot(dx, dy) < MIN_PAN_STEP_PX) return
    val projection = map.projection
    // Content moves by (+dx, +dy): the new center and dragged geo were previously at offset (-dx, -dy).
    // The pre-move projection keeps this independent of when MapLibre refreshes its projection.
    val center = projection.fromScreenLocation(PointF(width / 2f - dx, height / 2f - dy))
    val dragged = projection.fromScreenLocation(PointF(position.x - dx, position.y - dy))
    map.moveCamera(
        CameraUpdateFactory.newCameraPosition(
            CameraPosition
                .Builder(map.cameraPosition)
                .target(LatLng(center.latitude, center.longitude))
                .build(),
        ),
    )
    onDrag(GeoPoint(dragged.latitude, dragged.longitude))
}

private fun moveCameraTo(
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
        .setPrefetchZoomDelta(0)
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

private fun configureDraftLayers(
    style: Style,
    fieldContext: FieldMapContext?,
    sectorDraft: Boolean,
) {
    if (fieldContext != null) configureContextLayers(style)
    addShapeLayers(style, sectorDraft)
    addPointLayers(style, sectorDraft)
}

private fun configureContextLayers(style: Style) {
    style.addSource(GeoJsonSource(CONTEXT_FIELD_OUTLINE))
    SectorClassification.entries.forEach { classification ->
        val source = contextSectorSource(classification)
        style.addSource(GeoJsonSource(source))
        style.addLayer(
            FillLayer(contextSectorFillLayer(classification), source).withProperties(
                fillColor(contextSectorFill(classification)),
                fillOpacity(CONTEXT_FILL_OPACITY),
            ),
        )
        style.addLayer(
            LineLayer(contextSectorLineLayer(classification), source).withProperties(
                lineColor(contextSectorFill(classification)),
                lineWidth(CONTEXT_LINE_WIDTH),
                lineJoin(Property.LINE_JOIN_ROUND),
                lineCap(Property.LINE_CAP_ROUND),
            ),
        )
    }
    style.addLayer(
        LineLayer(CONTEXT_FIELD_CASE, CONTEXT_FIELD_OUTLINE).withProperties(
            lineColor(INK_COLOR),
            lineWidth(CONTEXT_FIELD_CASE_WIDTH),
            lineJoin(Property.LINE_JOIN_ROUND),
            lineCap(Property.LINE_CAP_ROUND),
        ),
    )
    style.addLayer(
        LineLayer(CONTEXT_FIELD_LINE, CONTEXT_FIELD_OUTLINE).withProperties(
            lineColor(CORE_COLOR),
            lineWidth(CONTEXT_FIELD_LINE_WIDTH),
            lineJoin(Property.LINE_JOIN_ROUND),
            lineCap(Property.LINE_CAP_ROUND),
        ),
    )
}

private fun renderContextLayers(
    style: Style,
    fieldContext: FieldMapContext?,
) {
    val context = fieldContext ?: return
    style
        .getSourceAs<GeoJsonSource>(CONTEXT_FIELD_OUTLINE)
        ?.setGeoJson(boundaryOutlineFeatures(context.boundary))
    SectorClassification.entries.forEach { classification ->
        style
            .getSourceAs<GeoJsonSource>(contextSectorSource(classification))
            ?.setGeoJson(sectorFeatures(context.sectors, classification))
    }
}

private fun contextSectorSource(c: SectorClassification) = "editor-context-source-${c.name}"

private fun contextSectorFillLayer(c: SectorClassification) = "editor-context-fill-${c.name}"

private fun contextSectorLineLayer(c: SectorClassification) = "editor-context-line-${c.name}"

private fun contextSectorFill(classification: SectorClassification): String =
    when (classification) {
        SectorClassification.AGRICULTURAL -> AGRICULTURAL_FILL
        SectorClassification.LIVESTOCK -> LIVESTOCK_FILL
        SectorClassification.NON_PRODUCTIVE -> NON_PRODUCTIVE_FILL
    }

private fun addShapeLayers(
    style: Style,
    sectorDraft: Boolean,
) {
    style.addSource(GeoJsonSource(SOURCE_DRAFT_FILL))
    style.addSource(GeoJsonSource(SOURCE_DRAFT_OUTLINE))
    style.addSource(GeoJsonSource(SOURCE_DRAFT_VERTICES))
    style.addLayer(
        FillLayer(LAYER_DRAFT_FILL, SOURCE_DRAFT_FILL).withProperties(
            fillColor(if (sectorDraft) AgroMapColors.SECTOR_DRAFT else INK_COLOR),
            fillOpacity(if (sectorDraft) SECTOR_DRAFT_FILL_OPACITY else DRAFT_FILL_OPACITY),
        ),
    )
    style.addLayer(
        LineLayer(LAYER_DRAFT_CASE, SOURCE_DRAFT_OUTLINE).withProperties(
            lineColor(INK_COLOR),
            lineWidth(DRAFT_CASE_WIDTH),
            lineJoin(Property.LINE_JOIN_ROUND),
            lineCap(Property.LINE_CAP_ROUND),
        ),
    )
    style.addLayer(
        LineLayer(LAYER_DRAFT_LINE, SOURCE_DRAFT_OUTLINE).withProperties(
            lineColor(draftOutlineColor(sectorDraft, invalid = false)),
            lineWidth(DRAFT_LINE_WIDTH),
            lineJoin(Property.LINE_JOIN_ROUND),
            lineCap(Property.LINE_CAP_ROUND),
        ),
    )
    style.addSource(GeoJsonSource(SOURCE_SELECTED_EDGES))
    style.addLayer(
        LineLayer(LAYER_SELECTED_EDGES, SOURCE_SELECTED_EDGES).withProperties(
            lineColor(AMBER_COLOR),
            lineWidth(SELECTED_EDGE_WIDTH),
            lineJoin(Property.LINE_JOIN_ROUND),
            lineCap(Property.LINE_CAP_ROUND),
        ),
    )
}

private fun addPointLayers(
    style: Style,
    sectorDraft: Boolean,
) {
    style.addLayer(
        CircleLayer(LAYER_DRAFT_POINTS, SOURCE_DRAFT_VERTICES).withProperties(
            circleRadius(VERTEX_RADIUS),
            circleColor(if (sectorDraft) AgroMapColors.SECTOR_DRAFT else CORE_COLOR),
            circleStrokeColor(INK_COLOR),
            circleStrokeWidth(VERTEX_STROKE_WIDTH),
        ),
    )
    style.addSource(GeoJsonSource(SOURCE_HANDLES))
    style.addLayer(
        CircleLayer(LAYER_HANDLES, SOURCE_HANDLES).withProperties(
            circleRadius(HANDLE_RADIUS),
            circleColor(INK_COLOR),
            circleStrokeColor(AMBER_COLOR),
            circleStrokeWidth(HANDLE_STROKE_WIDTH),
        ),
    )
    style.addSource(GeoJsonSource(SOURCE_SELECTED_VERTEX))
    style.addLayer(
        CircleLayer(LAYER_SELECTED_VERTEX, SOURCE_SELECTED_VERTEX).withProperties(
            circleRadius(SELECTED_VERTEX_RADIUS),
            circleColor(AMBER_COLOR),
            circleStrokeColor(INK_COLOR),
            circleStrokeWidth(SELECTED_VERTEX_STROKE_WIDTH),
            visibility(Property.NONE),
        ),
    )
    style.addSource(GeoJsonSource(SOURCE_DRAG_HALO))
    style.addLayer(
        CircleLayer(LAYER_DRAG_HALO, SOURCE_DRAG_HALO).withProperties(
            circleRadius(DRAG_HALO_RADIUS),
            circleColor(AMBER_COLOR),
            circleOpacity(0f),
            circleStrokeColor(AMBER_COLOR),
            circleStrokeWidth(DRAG_HALO_STROKE_WIDTH),
            visibility(Property.NONE),
        ),
    )
}

private fun renderEditingControls(
    style: Style,
    map: MapLibreMap,
    density: Float,
    state: BoundaryEditorUiState,
) {
    renderSelectedEdges(style, state)
    renderHandles(style, map, density, state)
    renderSelectedVertex(style, state)
    renderDragHalo(style, state)
}

private fun renderDraftGeometry(
    style: Style,
    state: BoundaryEditorUiState,
    sectorDraft: Boolean,
    draftPolygons: List<SectorPolygon>?,
) {
    val geometry =
        boundaryRenderGeometry(
            vertices = state.displayVertices,
            topology = state.topology,
            invalid = state.invalidShape,
            selectedEdges = state.selectedEdges,
        )
    val fill =
        geometry.fillRing?.let { ring ->
            draftPolygons?.toMapLibreMultiPolygon() ?: Polygon.fromLngLats(listOf(ring.map(GeoPoint::toMapLibrePoint)))
        }
    style
        .getSourceAs<GeoJsonSource>(SOURCE_DRAFT_FILL)
        ?.setGeoJson(featureCollection(fill))
    val outline =
        geometry.outlineLine
            .takeIf { it.size >= MIN_LINE_VERTICES }
            ?.let { LineString.fromLngLats(it.map(GeoPoint::toMapLibrePoint)) }
    style
        .getSourceAs<GeoJsonSource>(SOURCE_DRAFT_OUTLINE)
        ?.setGeoJson(featureCollection(outline))
    val points = geometry.vertexPoints
    val vertexGeometry = if (points.isEmpty()) null else MultiPoint.fromLngLats(points.map(GeoPoint::toMapLibrePoint))
    style
        .getSourceAs<GeoJsonSource>(SOURCE_DRAFT_VERTICES)
        ?.setGeoJson(featureCollection(vertexGeometry))
    style
        .getLayerAs<LineLayer>(LAYER_DRAFT_LINE)
        ?.setProperties(lineColor(draftOutlineColor(sectorDraft, state.invalidShape)))
}

internal fun draftOutlineColor(
    sectorDraft: Boolean,
    invalid: Boolean,
): String =
    when {
        invalid -> ERROR_COLOR
        sectorDraft -> AgroMapColors.SECTOR_DRAFT
        else -> CORE_COLOR
    }

private fun renderSelectedEdges(
    style: Style,
    state: BoundaryEditorUiState,
) {
    val geometry =
        boundaryRenderGeometry(
            vertices = state.displayVertices,
            topology = state.topology,
            invalid = state.invalidShape,
            selectedEdges = state.selectedEdges,
        )
    val features =
        geometry.selectedEdgeLines.map { (start, end) ->
            Feature.fromGeometry(
                LineString.fromLngLats(
                    listOf(start.toMapLibrePoint(), end.toMapLibrePoint()),
                ),
            )
        }
    style
        .getSourceAs<GeoJsonSource>(SOURCE_SELECTED_EDGES)
        ?.setGeoJson(FeatureCollection.fromFeatures(features))
}

private fun renderHandles(
    style: Style,
    map: MapLibreMap,
    density: Float,
    state: BoundaryEditorUiState,
) {
    val handles =
        if (state.drag == null) {
            projectedBoundaryHandles(map, density, state.vertices, state.selectedEdges, state.topology)
        } else {
            emptyList()
        }
    style
        .getSourceAs<GeoJsonSource>(SOURCE_HANDLES)
        ?.setGeoJson(
            FeatureCollection.fromFeatures(
                handles.map { Feature.fromGeometry(it.point.toMapLibrePoint()) },
            ),
        )
}

private fun renderSelectedVertex(
    style: Style,
    state: BoundaryEditorUiState,
) {
    val selected =
        if (state.drag == null) {
            state.selectedVertex?.takeIf { it in state.vertices.indices }?.let { state.vertices[it] }
        } else {
            null
        }
    style
        .getSourceAs<GeoJsonSource>(SOURCE_SELECTED_VERTEX)
        ?.setGeoJson(featureCollection(selected?.toMapLibrePoint()))
    style
        .getLayerAs<CircleLayer>(LAYER_SELECTED_VERTEX)
        ?.setProperties(visibility(if (selected != null) Property.VISIBLE else Property.NONE))
}

private fun renderDragHalo(
    style: Style,
    state: BoundaryEditorUiState,
) {
    val dragged = state.drag?.let { state.displayVertices.getOrNull(it.vertexIndex) }
    style
        .getSourceAs<GeoJsonSource>(SOURCE_DRAG_HALO)
        ?.setGeoJson(featureCollection(dragged?.toMapLibrePoint()))
    style
        .getLayerAs<CircleLayer>(LAYER_DRAG_HALO)
        ?.setProperties(visibility(if (dragged != null) Property.VISIBLE else Property.NONE))
}

@Suppress("LongParameterList") // A tap resolves the viewer's hit targets and forwards one selection action.
private fun handleMapClick(
    map: MapLibreMap,
    location: LatLng,
    density: Float,
    state: BoundaryEditorUiState,
    selectVertex: (Int) -> Unit,
    selectEdges: (List<Int>) -> Unit,
    clearSelection: () -> Unit,
    reportNotice: (BoundaryNotice) -> Unit,
): Boolean {
    if (state.loadStatus != BoundaryEditorLoadStatus.READY || state.saving) return false
    if (state.drag == null) {
        resolveMapTap(map, location, density, state, selectVertex, selectEdges, clearSelection, reportNotice)
    }
    return true
}

@Suppress("LongParameterList") // A resolved tap distinguishes near targets, an ambiguous hit and empty ground.
private fun resolveMapTap(
    map: MapLibreMap,
    location: LatLng,
    density: Float,
    state: BoundaryEditorUiState,
    selectVertex: (Int) -> Unit,
    selectEdges: (List<Int>) -> Unit,
    clearSelection: () -> Unit,
    reportNotice: (BoundaryNotice) -> Unit,
) {
    val touch = map.boundaryScreenPoint(GeoPoint(location.latitude, location.longitude))
    val screen = state.vertices.map { map.boundaryScreenPoint(it) }
    val handles =
        projectedBoundaryHandles(map, density, state.vertices, state.selectedEdges, state.topology)
            .map { BoundaryHandle(it.edge, it.position) }
    when (val hit = resolveBoundaryHit(screen, handles, touch, density, state.topology)) {
        is BoundaryHit.Vertex -> {
            selectVertex(hit.index)
        }

        is BoundaryHit.Edge -> {
            selectEdges(listOf(hit.index))
        }

        is BoundaryHit.Midpoint -> {
            selectEdges(listOf(hit.edge))
        }

        BoundaryHit.Ambiguous -> {
            reportNotice(BoundaryNotice.AMBIGUOUS_TARGET)
        }

        BoundaryHit.Background -> {
            clearSelection()
        }
    }
}

private fun captureDragTarget(
    map: MapLibreMap,
    density: Float,
    state: BoundaryEditorUiState,
    touch: BoundaryScreenPoint,
): Pair<BoundaryHit.DragTarget, BoundaryScreenPoint>? {
    val editable = state.loadStatus == BoundaryEditorLoadStatus.READY && !state.saving && state.drag == null
    if (!editable) return null
    val screen = state.vertices.map { map.boundaryScreenPoint(it) }
    val handles = projectedBoundaryHandles(map, density, state.vertices, state.selectedEdges, state.topology)
    val hit =
        resolveBoundaryHit(
            screen,
            handles.map { BoundaryHandle(it.edge, it.position) },
            touch,
            density,
            state.topology,
        )
    return when (hit) {
        is BoundaryHit.Vertex -> {
            BoundaryHit.Vertex(hit.index) to screen[hit.index]
        }

        is BoundaryHit.Midpoint -> {
            handles.firstOrNull { it.edge == hit.edge }?.let { BoundaryHit.Midpoint(it.edge) to it.position }
        }

        else -> {
            null
        }
    }
}

internal fun projectedBoundaryHandles(
    map: MapLibreMap,
    density: Float,
    vertices: List<GeoPoint>,
    edges: List<Int>,
    topology: BoundaryTopology,
): List<ProjectedBoundaryHandle> {
    if (edges.isEmpty() || vertices.isEmpty()) return emptyList()
    val screen = vertices.map { map.boundaryScreenPoint(it) }
    return boundaryMidpoints(screen, edges, HANDLE_MIN_SPACING_DP * density, topology).mapNotNull { handle ->
        val latLng = map.projection.fromScreenLocation(PointF(handle.position.x, handle.position.y))
        ProjectedBoundaryHandle(
            edge = handle.edge,
            position = handle.position,
            point = GeoPoint(latitude = latLng.latitude, longitude = latLng.longitude),
        )
    }
}

private fun GeoPoint.toMapLibrePoint(): Point = Point.fromLngLat(longitude, latitude)

private fun featureCollection(geometry: Geometry?): FeatureCollection =
    FeatureCollection.fromFeatures(listOfNotNull(geometry?.let(Feature::fromGeometry)))

private fun MapLibreMap.boundaryScreenPoint(point: GeoPoint): BoundaryScreenPoint =
    projection
        .toScreenLocation(LatLng(point.latitude, point.longitude))
        .let { BoundaryScreenPoint(it.x, it.y) }

internal fun MapLibreMap.crosshairPoint(): GeoPoint? {
    if (width <= 0f || height <= 0f) return null
    val center = projection.fromScreenLocation(PointF(width / 2f, height / 2f))
    return GeoPoint(center.latitude, center.longitude).takeIf(GeoPoint::isValidCoordinate)
}

internal fun fitBoundaryCamera(
    map: MapLibreMap,
    vertices: List<GeoPoint>,
    reduceMotion: Boolean,
) {
    if (vertices.isEmpty()) return
    val points = vertices.map { LatLng(it.latitude, it.longitude) }
    val update =
        if (points.size == 1) {
            CameraUpdateFactory.newLatLngZoom(points.first(), SINGLE_POINT_ZOOM)
        } else {
            val builder = LatLngBounds.Builder()
            points.forEach(builder::include)
            val bounds = builder.build()
            if (bounds.latitudeSpan == 0.0 || bounds.longitudeSpan == 0.0) {
                CameraUpdateFactory.newLatLngZoom(bounds.center, SINGLE_POINT_ZOOM)
            } else {
                CameraUpdateFactory.newLatLngBounds(bounds, MAP_PADDING_PX)
            }
        }
    if (reduceMotion) map.moveCamera(update) else map.animateCamera(update, CAMERA_ANIMATION_MS)
}

private const val CONTEXT_FIELD_OUTLINE = "editor-context-field-outline"
private const val CONTEXT_FIELD_CASE = "editor-context-field-case"
private const val CONTEXT_FIELD_LINE = "editor-context-field-line"
private const val CONTEXT_FILL_OPACITY = 0.35f
private const val CONTEXT_LINE_WIDTH = 1.6f
private const val CONTEXT_FIELD_CASE_WIDTH = 6f
private const val CONTEXT_FIELD_LINE_WIDTH = 3f
private const val SOURCE_DRAFT_FILL = "boundary-draft-fill-source"
private const val SOURCE_DRAFT_OUTLINE = "boundary-draft-outline-source"
private const val SOURCE_DRAFT_VERTICES = "boundary-draft-vertices-source"
private const val SOURCE_SELECTED_EDGES = "boundary-selected-edges"
private const val SOURCE_HANDLES = "boundary-handles"
private const val SOURCE_SELECTED_VERTEX = "boundary-selected-vertex"
private const val SOURCE_DRAG_HALO = "boundary-drag-halo"
private const val LAYER_DRAFT_FILL = "boundary-draft-fill"
private const val LAYER_DRAFT_CASE = "boundary-draft-case"
private const val LAYER_DRAFT_LINE = "boundary-draft-line"
private const val LAYER_SELECTED_EDGES = "boundary-selected-edges"
private const val LAYER_DRAFT_POINTS = "boundary-draft-points"
private const val LAYER_HANDLES = "boundary-handles"
private const val LAYER_SELECTED_VERTEX = "boundary-selected-vertex"
private const val LAYER_DRAG_HALO = "boundary-drag-halo"
private const val INK_COLOR = AgroMapColors.DRAFT_CASING
private const val CORE_COLOR = "#FBF9F3"
private const val ERROR_COLOR = "#FF7A6B"
private const val AMBER_COLOR = AgroMapColors.SELECTION
private const val HANDLE_MIN_SPACING_DP = 48f
private const val MIN_LINE_VERTICES = 2
private const val SINGLE_POINT_ZOOM = 15.0
private const val CAMERA_ANIMATION_MS = 300
private const val MAP_PADDING_PX = 72
private const val NANOS_PER_SECOND = 1_000_000_000f
private const val MAX_FRAME_DELTA_SECONDS = 0.05f
private const val MIN_PAN_STEP_PX = 0.05f
private const val DRAFT_FILL_OPACITY = 0.13f
private const val SECTOR_DRAFT_FILL_OPACITY = 0.24f
private const val DRAFT_CASE_WIDTH = 7f
private const val DRAFT_LINE_WIDTH = 3f
private const val SELECTED_EDGE_WIDTH = 4.4f
private const val VERTEX_RADIUS = 6.5f
private const val VERTEX_STROKE_WIDTH = 2.2f
private const val HANDLE_RADIUS = 4.2f
private const val HANDLE_STROKE_WIDTH = 2.2f
private const val SELECTED_VERTEX_RADIUS = 10f
private const val SELECTED_VERTEX_STROKE_WIDTH = 3f
private const val DRAG_HALO_RADIUS = 18f
private const val DRAG_HALO_STROKE_WIDTH = 2.6f
