package dev.ktmdash.ui.screens

import android.content.Context
import android.graphics.Color as AColor
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import org.maplibre.android.maps.MapLibreMapOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.ktmdash.BuildConfig
import dev.ktmdash.DashService
import dev.ktmdash.Live
import dev.ktmdash.Prefs
import dev.ktmdash.nav.Guide
import dev.ktmdash.nav.LatLon
import dev.ktmdash.nav.NavParse
import dev.ktmdash.nav.Route
import dev.ktmdash.nav.Router
import dev.ktmdash.search.Navigate
import dev.ktmdash.search.Place
import dev.ktmdash.search.PlaceSearch
import dev.ktmdash.ui.Backdrop
import dev.ktmdash.ui.C
import dev.ktmdash.ui.CheckRow
import dev.ktmdash.ui.Glass
import dev.ktmdash.ui.GlassColumn
import dev.ktmdash.ui.GlassRow
import dev.ktmdash.ui.Ico
import dev.ktmdash.ui.Icons
import dev.ktmdash.ui.OrangeButton
import dev.ktmdash.ui.Saira
import dev.ktmdash.ui.SectionLabel
import dev.ktmdash.ui.T
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

@Composable
fun NavigateScreen(petals: Backdrop) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val search = remember {
        PlaceSearch(BuildConfig.GOOGLE_PLACES_KEY, BuildConfig.GEOAPIFY_KEY, Navigate::http)
            .also { it.androidHeaders = Navigate.androidHeaders(ctx) }
    }
    val router = remember { Router(BuildConfig.GOOGLE_PLACES_KEY, Navigate::http).also { it.androidHeaders = Navigate.androidHeaders(ctx) } }
    val active by Live.route.collectAsState()
    val progress by Live.guide.collectAsState()
    val gps by Live.here.collectAsState()
    val note by Live.routeNote.collectAsState()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<Place>()) }
    var picked by remember { mutableStateOf<Place?>(null) }
    var preview by remember { mutableStateOf<Route?>(null) }
    var previewNote by remember { mutableStateOf<String?>(null) }
    var home by remember { mutableStateOf(prefs.home) }
    var work by remember { mutableStateOf(prefs.work) }
    var twoWheeler by remember { mutableStateOf(prefs.twoWheeler) }
    var lhRoundabouts by remember { mutableStateOf(prefs.leftHandRoundabouts) }
    val here = gps ?: remember { lastKnown(ctx) }

    // Search 300 ms after the last keystroke; picking a result fills the field without searching.
    LaunchedEffect(query) {
        if (query.isBlank() || query == picked?.name) { results = emptyList(); return@LaunchedEffect }
        delay(300)
        results = withContext(Dispatchers.IO) { search.search(query, here?.lat, here?.lon) }
    }

    // A pick gets coordinates (Google suggestions have none) and a route preview.
    LaunchedEffect(picked, twoWheeler, lhRoundabouts) {
        preview = null; previewNote = null
        val p = picked ?: return@LaunchedEffect
        previewNote = "Finding a route"
        val located = withContext(Dispatchers.IO) { search.locate(p) }
        if (located == null) { previewNote = "Couldn't find that place on the map. Try another result."; return@LaunchedEffect }
        picked = located
        val from = here ?: run { previewNote = "Waiting for GPS. Allow location and step outside."; return@LaunchedEffect }
        val r = withContext(Dispatchers.IO) { router.route(from, LatLon(located.lat!!, located.lon!!), twoWheeler, lhRoundabouts) }
        preview = r
        previewNote = if (r == null) "No route found. Check the connection." else null
    }

    ScreenColumn(18) {
        val ride = active
        if (ride != null) {
            Riding(petals, ride, progress, here, note)
            return@ScreenColumn
        }

        Column {
            SectionLabel("Where to")
            GlassField(petals, query, "Place or address") { query = it; picked = null }
            if (results.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                GlassColumn(petals) {
                    results.forEachIndexed { i, r ->
                        GlassRow(r.name, r.address.ifEmpty { null }, last = i == results.size - 1, minHeight = 56.dp,
                            leading = { Ico(Icons.Pin, C.OrangeText) },
                            onClick = { picked = r; query = r.name; results = emptyList(); search.endSession() })
                    }
                }
            }
        }

        if (picked != null) {
            Glass(petals, Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    RouteMap(preview, here, follow = false, modifier = Modifier.fillMaxWidth().height(240.dp))
                    val p = preview
                    Text(
                        if (p != null) "${Guide.distance(p.distanceM)}, ${minutes(p.durationS)}" else previewNote ?: "",
                        style = if (p != null) T.Body else T.Sub.copy(color = C.OrangeText),
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
            OrangeButton("Start route", enabled = picked?.lat != null) {
                val p = picked ?: return@OrangeButton
                DashService.startRoute(ctx, LatLon(p.lat ?: return@OrangeButton, p.lon ?: return@OrangeButton))
            }
            if (note != null) Text(note!!, style = T.Sub.copy(color = C.OrangeText))
        }

        Column {
            SectionLabel("Favourites")
            GlassColumn(petals) {
                Favourite("Home", Icons.Home, home, picked, last = false) { p -> if (home == null) { prefs.home = p; home = p } else pick(p) { picked = it; query = it.name } }
                Favourite("Work", Icons.Work, work, picked, last = true) { p -> if (work == null) { prefs.work = p; work = p } else pick(p) { picked = it; query = it.name } }
            }
        }

        GlassColumn(petals) {
            CheckRow("Two-wheeler routing", "Bike-friendly roads", twoWheeler) { twoWheeler = it; prefs.twoWheeler = it }
            CheckRow("Left-hand traffic roundabouts", "On for India", lhRoundabouts, last = true) { lhRoundabouts = it; prefs.leftHandRoundabouts = it }
        }
    }
}

/** While a route runs: the next turn, the map following the rider, End route, then every turn. */
@Composable
private fun Riding(petals: Backdrop, ride: Route, s: Guide.State?, here: LatLon?, note: String?) {
    val ctx = LocalContext.current
    val next = s?.let { ride.steps.getOrNull(it.step) }
    Glass(petals, Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(s?.let { Guide.distance(it.toTurnM) } ?: "--",
                    style = T.Body.copy(fontFamily = Saira, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 34.sp),
                    modifier = Modifier.weight(1f))
                Text(next?.let { NavParse.label(it.icon) } ?: "Starting", style = T.Body.copy(color = C.OrangeText, fontSize = 17.sp))
            }
            Text(next?.instruction ?: "Ride to the start of the route", style = T.Body, maxLines = 2)
            if (s != null) Text("Arrive ${s.frame.eta}, ${Guide.distance(s.remainingM)} to go", style = T.Sub)
            if (note != null) Text(note, style = T.Sub.copy(color = C.OrangeText))
        }
    }
    Glass(petals, Modifier.fillMaxWidth()) {
        RouteMap(ride, here, follow = true, modifier = Modifier.fillMaxWidth().height(300.dp).padding(12.dp))
    }
    OrangeButton("End route") { DashService.start(ctx, DashService.ACTION_ROUTE_END) }
    Column {
        SectionLabel("Directions")
        GlassColumn(petals) {
            val from = s?.step ?: 0
            val steps = ride.steps.drop(from)
            steps.forEachIndexed { i, st ->
                GlassRow(st.instruction.ifEmpty { NavParse.label(st.icon) }, if (st.distanceM > 0) "Then ${Guide.distance(st.distanceM)}" else null,
                    last = i == steps.size - 1, minHeight = 52.dp,
                    leading = { Ico(Icons.Navigate, if (i == 0) C.OrangeText else C.Faint) })
            }
        }
    }
}

private fun minutes(s: Double): String {
    val m = (s / 60).toInt().coerceAtLeast(1)
    return if (m < 60) "$m min" else "${m / 60} h ${m % 60} min"
}

private fun lastKnown(ctx: Context): LatLon? {
    if (ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) return null
    return runCatching {
        val lm = ctx.getSystemService(android.location.LocationManager::class.java)
        (lm.getLastKnownLocation(android.location.LocationManager.GPS_PROVIDER)
            ?: lm.getLastKnownLocation(android.location.LocationManager.NETWORK_PROVIDER))?.let { LatLon(it.latitude, it.longitude) }
    }.getOrNull()
}

private const val MAP_STYLE = "https://tiles.openfreemap.org/styles/dark"

/** MapLibre over OpenFreeMap's dark style: the route in orange and the rider as a dot. */
@Composable
private fun RouteMap(route: Route?, rider: LatLon?, follow: Boolean, modifier: Modifier) {
    val ctx = LocalContext.current
    // Texture mode so the map clips to the card's rounded corners.
    val view = remember {
        MapLibre.getInstance(ctx)
        MapView(ctx, MapLibreMapOptions.createFromAttributes(ctx).textureMode(true)).apply { onCreate(null) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(obs)
        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) view.onStart()
        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onResume()
        onDispose { owner.lifecycle.removeObserver(obs); view.onPause(); view.onStop(); view.onDestroy() }
    }
    LaunchedEffect(view) {
        view.getMapAsync { m ->
            m.uiSettings.isRotateGesturesEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            m.cameraPosition = CameraPosition.Builder().target(LatLng(rider?.lat ?: 12.97, rider?.lon ?: 77.59)).zoom(12.0).build()
            m.setStyle(Style.Builder().fromUri(MAP_STYLE)) { s ->
                s.addSource(GeoJsonSource("route"))
                s.addSource(GeoJsonSource("rider"))
                s.addLayer(LineLayer("route", "route").withProperties(
                    PropertyFactory.lineColor(AColor.parseColor("#FF6A00")), PropertyFactory.lineWidth(5f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)))
                s.addLayer(CircleLayer("rider", "rider").withProperties(
                    PropertyFactory.circleColor(AColor.parseColor("#F4F4F5")), PropertyFactory.circleRadius(7f),
                    PropertyFactory.circleStrokeColor(AColor.parseColor("#FF6A00")), PropertyFactory.circleStrokeWidth(3f)))
                style = s
            }
            map = m
        }
    }
    LaunchedEffect(style, route) {
        val s = style ?: return@LaunchedEffect
        val pts = route?.points.orEmpty()
        (s.getSource("route") as? GeoJsonSource)?.setGeoJson(LineString.fromLngLats(pts.map { Point.fromLngLat(it.lon, it.lat) }))
        if (!follow && pts.size >= 2) map?.easeCamera(CameraUpdateFactory.newLatLngBounds(
            LatLngBounds.Builder().includes(pts.map { LatLng(it.lat, it.lon) }).build(), 60))
    }
    LaunchedEffect(style, rider, follow) {
        val s = style ?: return@LaunchedEffect
        val r = rider ?: return@LaunchedEffect
        (s.getSource("rider") as? GeoJsonSource)?.setGeoJson(Point.fromLngLat(r.lon, r.lat))
        if (follow) map?.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(r.lat, r.lon), 16.0))
    }
    AndroidView({ view }, modifier.clip(RoundedCornerShape(12.dp)))
}

private inline fun pick(p: Place?, set: (Place) -> Unit) { if (p != null) set(p) }

/**
 * A saved place. Empty: tapping saves the current pick into it. Saved: tapping picks it.
 * [onTap] gets the place to save (the pick) or the saved place.
 */
@Composable
private fun Favourite(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, saved: Place?, picked: Place?, last: Boolean, onTap: (Place?) -> Unit) {
    val sub = saved?.let { listOf(it.name, it.address).filter(String::isNotBlank).joinToString(", ") }
        ?: if (picked != null) "Tap to save ${picked.name}" else "Search, then tap here to save"
    GlassRow(label, sub, last = last, minHeight = 60.dp, leading = { Ico(icon, C.OrangeText) },
        onClick = { onTap(saved ?: picked) })
}
