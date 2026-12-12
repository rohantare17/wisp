package io.github.rohantare17.wisp.app.ui.go

import android.graphics.Color as AColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import io.github.rohantare17.wisp.Place
import io.github.rohantare17.wisp.WalkLadder
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** Free vector map tiles from OpenStreetMap data: no key, no account (decided 12 Dec 2026). */
const val MAP_STYLE = "https://tiles.openfreemap.org/styles/liberty"

private const val SRC_PINS = "wisp-pins"
private const val SRC_ROUTE = "wisp-route"
private const val SRC_PLACE = "wisp-place"
private const val L_PINS = "wisp-pin-labels"

/**
 * The walk ladder on a map: one price pin per step (one GPU layer, not a view per pin), the place, and the walking
 * route to the selected step. A tap on a pin selects it. The camera follows the selection; nothing recomposes the map.
 */
@Composable
fun LadderMap(
    center: Place,
    steps: List<WalkLadder.Step>,
    selected: Int,
    route: List<Pair<Double, Double>>?,
    accent: Int,
    onSelect: (Int) -> Unit,
    onReady: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val select by rememberUpdatedState(onSelect)
    val ready by rememberUpdatedState(onReady)
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val view = remember {
        MapLibre.getInstance(context)
        MapView(context).apply {
            onCreate(null)
            // Dragging the map moves the map, not the screen around it.
            setOnTouchListener { v, e ->
                if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) v.parent?.requestDisallowInterceptTouchEvent(true)
                false
            }
            getMapAsync { m ->
                m.uiSettings.isRotateGesturesEnabled = false
                m.uiSettings.isTiltGesturesEnabled = false
                m.uiSettings.isLogoEnabled = false
                m.cameraPosition = org.maplibre.android.camera.CameraPosition.Builder()
                    .target(LatLng(center.lat, center.lon)).zoom(15.0).build()
                m.setStyle(Style.Builder().fromUri(MAP_STYLE)) { s ->
                    addLayers(s, accent)
                    map = m; style = s
                    ready()
                }
                m.addOnMapClickListener { p ->
                    val hit = m.queryRenderedFeatures(m.projection.toScreenLocation(p), L_PINS, "$L_PINS-dot").firstOrNull()
                    val k = hit?.getNumberProperty("k")?.toInt()
                    if (k != null) { select(k); true } else false
                }
            }
        }
    }

    DisposableEffect(lifecycle, view) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) view.onStart()
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onResume()
        onDispose {
            lifecycle.removeObserver(obs)
            view.onPause(); view.onStop(); view.onDestroy()
        }
    }

    AndroidView(factory = { view }, modifier = modifier, update = {
        val s = style ?: return@AndroidView
        val m = map ?: return@AndroidView
        (s.getSource(SRC_PINS) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(steps.mapIndexed { k, st ->
            Feature.fromGeometry(Point.fromLngLat(st.row.lon, st.row.lat)).apply {
                addNumberProperty("k", k)
                addBooleanProperty("sel", k == selected)
                addStringProperty("label", WalkLadder.money(st.total) + if (st.charges) " ⚡" else "")
            }
        }))
        (s.getSource(SRC_PLACE) as? GeoJsonSource)?.setGeoJson(Feature.fromGeometry(Point.fromLngLat(center.lon, center.lat)))
        val st = steps.getOrNull(selected)
        val line = route ?: st?.let { listOf(it.row.lat to it.row.lon, center.lat to center.lon) }
        (s.getSource(SRC_ROUTE) as? GeoJsonSource)?.setGeoJson(
            if (line == null) FeatureCollection.fromFeatures(emptyList())
            else FeatureCollection.fromFeature(Feature.fromGeometry(LineString.fromLngLats(line.map { Point.fromLngLat(it.second, it.first) }))))
        if (st != null) {
            val b = LatLngBounds.Builder().include(LatLng(center.lat, center.lon)).include(LatLng(st.row.lat, st.row.lon))
            line?.forEach { b.include(LatLng(it.first, it.second)) }
            val pad = (it.width / 6).coerceAtLeast(60)
            m.easeCamera(CameraUpdateFactory.newLatLngBounds(b.build(), pad, pad * 2, pad, pad), 450)
        }
    })
}

private fun addLayers(s: Style, accent: Int) {
    s.addSource(GeoJsonSource(SRC_ROUTE, FeatureCollection.fromFeatures(emptyList())))
    s.addSource(GeoJsonSource(SRC_PINS, FeatureCollection.fromFeatures(emptyList())))
    s.addSource(GeoJsonSource(SRC_PLACE, FeatureCollection.fromFeatures(emptyList())))
    s.addLayer(LineLayer("$SRC_ROUTE-line", SRC_ROUTE).withProperties(
        PropertyFactory.lineColor(accent), PropertyFactory.lineWidth(4f),
        PropertyFactory.lineDasharray(arrayOf(1.2f, 1.2f)), PropertyFactory.lineCap(Property.LINE_CAP_ROUND)))
    s.addLayer(CircleLayer("$L_PINS-dot", SRC_PINS).withProperties(
        PropertyFactory.circleRadius(Expression.switchCase(Expression.get("sel"), Expression.literal(7f), Expression.literal(5f))),
        PropertyFactory.circleColor(Expression.switchCase(Expression.get("sel"), Expression.color(accent), Expression.color(AColor.WHITE))),
        PropertyFactory.circleStrokeColor(Expression.color(0xFF1E2140.toInt())), PropertyFactory.circleStrokeWidth(1.5f)))
    s.addLayer(SymbolLayer(L_PINS, SRC_PINS).withProperties(
        PropertyFactory.textField(Expression.get("label")),
        PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
        PropertyFactory.textSize(Expression.switchCase(Expression.get("sel"), Expression.literal(15f), Expression.literal(12.5f))),
        PropertyFactory.textColor(Expression.switchCase(Expression.get("sel"), Expression.color(accent), Expression.color(0xFF1E2140.toInt()))),
        PropertyFactory.textHaloColor(AColor.WHITE), PropertyFactory.textHaloWidth(2f),
        PropertyFactory.textOffset(arrayOf(0f, -1.3f)), PropertyFactory.textAllowOverlap(true), PropertyFactory.textIgnorePlacement(true),
        PropertyFactory.symbolSortKey(Expression.switchCase(Expression.get("sel"), Expression.literal(1f), Expression.literal(0f)))))
    s.addLayer(CircleLayer("$SRC_PLACE-dot", SRC_PLACE).withProperties(
        PropertyFactory.circleRadius(8f), PropertyFactory.circleColor(0xFFD85A30.toInt()),
        PropertyFactory.circleStrokeColor(AColor.WHITE), PropertyFactory.circleStrokeWidth(3f)))
}
