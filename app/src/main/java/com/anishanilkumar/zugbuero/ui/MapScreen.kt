package com.anishanilkumar.zugbuero.ui

import android.graphics.RectF
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import com.anishanilkumar.zugbuero.R
import com.anishanilkumar.zugbuero.core.Nav
import com.anishanilkumar.zugbuero.core.Net
import com.anishanilkumar.zugbuero.data.MapColors
import com.anishanilkumar.zugbuero.data.Store
import com.anishanilkumar.zugbuero.data.duration
import com.anishanilkumar.zugbuero.data.hm
import com.anishanilkumar.zugbuero.data.reachable
import com.anishanilkumar.zugbuero.data.reachableBounds
import com.anishanilkumar.zugbuero.data.reachableGeoJson
import com.anishanilkumar.zugbuero.data.ridesBounds
import com.anishanilkumar.zugbuero.data.ridesGeoJson
import com.anishanilkumar.zugbuero.data.shortName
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
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource

/*
 * The map: where the board's trains go (a dot for every place a train reaches in a
 * long enough ride), and your rides (their tracks coloured by signal, a dot where
 * each ended). Online only: the map's tiles are OpenFreeMap's (OpenStreetMap data).
 */

private const val STYLE = "https://tiles.openfreemap.org/styles/dark"
private const val SOURCE = "re"

private fun hex(c: Color) = String.format("#%06X", 0xFFFFFF and c.toArgb())

@Composable
fun MapScreen(store: Store, place: Place.Map, nav: Nav<Place>) {
    val p = LocalPalette.current
    val online by Net.online.collectAsState()
    val rides by store.rides.collectAsState()
    val minMinutes by store.minMinutes.collectAsState()
    val board = place.board
    var showRides by rememberSaveable { mutableStateOf(board == null) }
    var picked by remember { mutableStateOf<String?>(null) }
    val colors = MapColors(good = hex(p.go), weak = hex(p.gold), dead = hex(p.alert), dot = hex(p.arc), end = hex(p.gold), from = hex(p.ink), unknown = hex(p.slate))
    val home by store.home.collectAsState()
    val places = remember(board, minMinutes, home) { board?.let { reachable(it.departures, minMinutes, home?.let { h -> h.lat to h.lon }) } ?: emptyList() }
    val ridden = rides.filter { !it.running || it.track.size >= 2 }
    // Rides of the last two days without their route yet (begun without signal): asked for now,
    // while Transitous still knows the train. Older ones are drawn from their fixes.
    LaunchedEffect(online) {
        if (!online) return@LaunchedEffect
        val since = System.currentTimeMillis() - 2 * 86_400_000L
        for (r in store.rides.value) if (r.shape.isEmpty() && r.startedAt > since) store.fetchShape(r.id)
    }

    Column(Modifier.fillMaxSize().background(p.ground).statusBarsPadding().navigationBarsPadding()) {
        Column(Modifier.padding(horizontal = Dim.gap), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BackLink(stringResource(if (nav.stack.getOrNull(nav.stack.size - 2) == Place.Log) R.string.log else R.string.trains), { nav.back() })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (board != null) Chip(stringResource(R.string.map_from, shortName(board.station.name)), !showRides, { showRides = false; picked = null })
                Chip(stringResource(R.string.map_my_rides, ridden.size), showRides, { showRides = true; picked = null })
            }
        }
        if (!online) {
            Box(Modifier.padding(Dim.gap)) { Empty(stringResource(R.string.map_needs_signal), stringResource(R.string.map_needs_signal_text)) }
            return@Column
        }
        val geo = if (showRides) ridesGeoJson(ridden, colors) else reachableGeoJson(places, colors, board?.station, stringResource(R.string.map_home_word))
        val focus = if (showRides) ridesBounds(ridden) else reachableBounds(places, board?.station)
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp)) {
            TrainMap(geo, focus, p.ink, p.ground, onTap = { picked = it?.takeIf { id -> id != "from" } })
        }
        Column(Modifier.padding(horizontal = Dim.gap, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val id = picked
            when {
                showRides && ridden.isEmpty() -> Help(stringResource(R.string.map_no_rides))
                showRides && id == null -> Help(stringResource(R.string.map_rides_help))
                showRides -> ridden.firstOrNull { it.id == id }?.let { r ->
                    PickedRow("${r.line} → ${shortName(r.train.end.name)}", stringResource(R.string.map_open_ride, "${dayOf(r.startedAt)} ${hm(r.startedAt)}")) {
                        nav.go(Place.Ride(r.id))
                    }
                }
                places.isEmpty() -> Help(stringResource(R.string.map_no_places, duration(minMinutes)))
                id == null -> Help(stringResource(if (places.any { it.nearHome }) R.string.map_places_help_home else R.string.map_places_help, places.size, duration(minMinutes)))
                else -> places.getOrNull(id.toIntOrNull() ?: -1)?.let { r ->
                    PickedRow("${shortName(r.name)} · ${duration(r.minutes)}" + if (r.nearHome) " · " + stringResource(R.string.map_nearest_home) else "",
                        stringResource(R.string.map_quickest, r.train.line, hm(r.train.departure))) {
                        nav.go(Place.Trip(r.train))
                    }
                }
            }
            Stamp(stringResource(R.string.map_credit), color = p.inkDim, maxLines = 2)
        }
    }
}

@Composable
private fun PickedRow(title: String, meta: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.rowTitle, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Stamp(meta)
        }
        Grow()
        Stamp("›", color = p.arc)
    }
}

/** MapLibre's view, kept in step with the screen's lifecycle; [geo] is drawn over the tiles. */
@Composable
private fun TrainMap(geo: String, focus: List<Pair<Double, Double>>, ink: Color, ground: Color, onTap: (String?) -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = remember { MapLibre.getInstance(context); MapView(context).also { it.onCreate(null) } }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }

    DisposableEffect(lifecycle, view) {
        val watcher = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(watcher)
        onDispose {
            lifecycle.removeObserver(watcher)
            view.onPause(); view.onStop(); view.onDestroy()
        }
    }

    LaunchedEffect(view) {
        view.getMapAsync { m ->
            map = m
            m.uiSettings.isRotateGesturesEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            m.setStyle(Style.Builder().fromUri(STYLE)) { style = it }
            m.addOnMapClickListener { at ->
                val pt = m.projection.toScreenLocation(at)
                val hit = m.queryRenderedFeatures(RectF(pt.x - 24, pt.y - 24, pt.x + 24, pt.y + 24), "re-dots").firstOrNull()
                onTap(hit?.getStringProperty("id"))
                true
            }
        }
    }

    LaunchedEffect(style, geo) {
        val s = style ?: return@LaunchedEffect
        val source = s.getSourceAs<GeoJsonSource>(SOURCE)
        if (source != null) source.setGeoJson(geo)
        else {
            s.addSource(GeoJsonSource(SOURCE, geo))
            val isLine = Expression.eq(Expression.geometryType(), Expression.literal("LineString"))
            val isPoint = Expression.eq(Expression.geometryType(), Expression.literal("Point"))
            s.addLayer(LineLayer("re-lines", SOURCE).withFilter(isLine).withProperties(
                PropertyFactory.lineColor(Expression.get("color")), PropertyFactory.lineWidth(4f),
                PropertyFactory.lineCap("round"), PropertyFactory.lineJoin("round")))
            s.addLayer(CircleLayer("re-dots", SOURCE).withFilter(isPoint).withProperties(
                PropertyFactory.circleColor(Expression.get("color")), PropertyFactory.circleRadius(6f),
                PropertyFactory.circleStrokeColor(hex(ground)), PropertyFactory.circleStrokeWidth(1.5f)))
            s.addLayer(SymbolLayer("re-labels", SOURCE).withFilter(isPoint).withProperties(
                PropertyFactory.textField(Expression.get("label")), PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                PropertyFactory.textSize(12f), PropertyFactory.textOffset(arrayOf(0f, 1.1f)), PropertyFactory.textAnchor("top"),
                PropertyFactory.textColor(hex(ink)), PropertyFactory.textHaloColor(hex(ground)), PropertyFactory.textHaloWidth(1.5f),
                PropertyFactory.textOptional(true)))
        }
        val m = map ?: return@LaunchedEffect
        when {
            focus.size >= 2 -> {
                val b = LatLngBounds.Builder().includes(focus.map { LatLng(it.first, it.second) }).build()
                m.moveCamera(CameraUpdateFactory.newLatLngBounds(b, 96))
            }
            focus.size == 1 -> m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(focus[0].first, focus[0].second), 9.0))
            else -> m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(52.52, 13.40), 7.0))
        }
    }

    AndroidView({ view }, Modifier.fillMaxSize())
}
