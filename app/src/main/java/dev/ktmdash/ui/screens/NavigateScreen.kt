package dev.ktmdash.ui.screens

import android.content.Context
import android.graphics.Color as AColor
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.ktmdash.BuildConfig
import dev.ktmdash.nav.GoogleNav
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
import dev.ktmdash.ui.GlassRow
import dev.ktmdash.ui.Ico
import dev.ktmdash.ui.Icons
import dev.ktmdash.ui.OrangeButton
import dev.ktmdash.ui.Saira
import dev.ktmdash.ui.T
import dev.ktmdash.ui.TurnGlyph
import dev.ktmdash.ui.liquidPress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** Panels over the map: nearly solid, since the glass refracts the petals, not the map. */
private val MAP_PANEL = Color(0xFF141517).copy(alpha = .9f)

/**
 * Edge-to-edge map with the search on top and the place, route and favourites in a panel
 * at the bottom. Long-press the map to drop a pin: the named places there (a house listed
 * on Google Maps, a building, the street address) are offered, and the pin can be saved
 * as Home or Work under any name.
 */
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
    val full by Live.mapFullscreen.collectAsState()
    val googleRide by Live.googleRide.collectAsState()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<Place>()) }
    var searched by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Place?>(null) }
    var pin by remember { mutableStateOf<LatLon?>(null) }
    var nearby by remember { mutableStateOf(emptyList<Place>()) }
    var nearbyLoading by remember { mutableStateOf(false) }
    var pinName by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<Route?>(null) }
    var previewNote by remember { mutableStateOf<String?>(null) }
    var home by remember { mutableStateOf(prefs.home) }
    var work by remember { mutableStateOf(prefs.work) }
    var twoWheeler by remember { mutableStateOf(prefs.twoWheeler) }
    var lhRoundabouts by remember { mutableStateOf(prefs.leftHandRoundabouts) }
    var options by remember { mutableStateOf(false) }
    var avoidTolls by remember { mutableStateOf(prefs.avoidTolls) }
    var avoidHighways by remember { mutableStateOf(prefs.avoidHighways) }
    var avoidFerries by remember { mutableStateOf(prefs.avoidFerries) }
    var helmetOnly by remember { mutableStateOf(prefs.helmetOnly) }
    var screenOn by remember { mutableStateOf(prefs.rideScreenOn) }
    var mapTheme by remember { mutableStateOf(prefs.mapTheme) }
    var recenter by remember { mutableIntStateOf(0) }
    val here = gps ?: remember { lastKnown(ctx) }

    // Search 300 ms after the last keystroke; picking a result fills the field without searching.
    LaunchedEffect(query) {
        searched = false
        if (query.isBlank() || query == picked?.name) { results = emptyList(); return@LaunchedEffect }
        delay(300)
        results = withContext(Dispatchers.IO) { search.search(query, here?.lat, here?.lon) }
        searched = true
    }

    // A dropped pin: ask what is named there. The nearest name fills the label.
    LaunchedEffect(pin) {
        val p = pin ?: return@LaunchedEffect
        nearby = emptyList(); nearbyLoading = true
        val found = withContext(Dispatchers.IO) { search.nearby(p.lat, p.lon) }
        if (pin != p) return@LaunchedEffect
        nearbyLoading = false
        nearby = found
        if (pinName.isEmpty()) found.firstOrNull()?.let { pinName = it.name; picked = picked?.copy(name = it.name, address = it.address) }
    }

    // A pick gets coordinates (Google suggestions have none) and a route preview.
    LaunchedEffect(picked?.googleId, picked?.lat, picked?.lon, twoWheeler, lhRoundabouts, avoidTolls, avoidHighways, avoidFerries) {
        preview = null; previewNote = null
        val p = picked ?: return@LaunchedEffect
        previewNote = "Finding a route"
        val located = withContext(Dispatchers.IO) { search.locate(p) }
        if (located == null) { previewNote = "Couldn't find that place on the map. Try another result."; return@LaunchedEffect }
        if (located.lat != p.lat) picked = located
        val from = here ?: run { previewNote = "Waiting for GPS. Allow location and step outside."; return@LaunchedEffect }
        val r = withContext(Dispatchers.IO) { router.route(from, LatLon(located.lat!!, located.lon!!), twoWheeler, lhRoundabouts, prefs.avoid) }
        preview = r
        previewNote = if (r == null) "No route found. Check the connection." else null
    }

    fun choose(p: Place) {
        picked = p; query = p.name; results = emptyList(); pin = null; pinName = ""; search.endSession()
    }
    fun clear() { picked = null; pin = null; pinName = ""; nearby = emptyList(); query = ""; results = emptyList() }
    fun save(asHome: Boolean) {
        val p = picked ?: return
        val named = if (pin != null && pinName.isNotBlank()) p.copy(name = pinName.trim()) else p
        if (asHome) { prefs.home = named; home = named } else { prefs.work = named; work = named }
    }

    val ride = active
    // The screen stays lit through a ride, when the rider wants it.
    val hostView = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(screenOn && (googleRide || ride != null)) {
        hostView.keepScreenOn = screenOn && (googleRide || ride != null)
        onDispose { hostView.keepScreenOn = false }
    }
    val target = picked?.let { p -> p.lat?.let { LatLon(it, p.lon!!) } } ?: pin
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val maxPanel = maxHeight * .55f
        // A new colour choice redraws the map.
        androidx.compose.runtime.key(mapTheme) {
        RouteMap(
            route = ride ?: preview, rider = here, pin = if (ride == null) target else null, follow = ride != null,
            recenter = recenter, modifier = Modifier.fillMaxSize(),
            onLongPress = { ll ->
                if (ride == null) {
                    pin = ll; pinName = ""; results = emptyList(); query = ""
                    picked = Place("Dropped pin", "%.5f, %.5f".format(ll.lat, ll.lon), lat = ll.lat, lon = ll.lon)
                }
            },
        )
        }

        // Bottom room: the tab bar floats over the map unless it is full screen.
        val bottom = if (full) 20.dp else 108.dp
        val top = Modifier.fillMaxWidth().then(if (full) Modifier.statusBarsPadding() else Modifier).padding(start = 16.dp, end = 16.dp, top = 4.dp)

        if (googleRide) {
            // Google draws the whole ride: turn card, lanes, speed limit, ETA, recentre. It gets the space
            // above our controls, and the controls sit above the tab bar, so nothing covers anything.
            var voiceOn by remember { mutableStateOf(prefs.rideVoice) }
            Column(Modifier.fillMaxSize().background(C.Bg)) {
                GoogleNavView(Modifier.weight(1f).fillMaxWidth())
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottom),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    SmallButton(if (voiceOn) "Voice on" else "Voice off", Modifier.width(112.dp).heightIn(min = 56.dp)) {
                        voiceOn = !voiceOn; prefs.rideVoice = voiceOn; GoogleNav.voice(ctx, voiceOn)
                    }
                    OrangeButton("End route", Modifier.weight(1f)) { GoogleNav.stop() }
                }
            }
            return@BoxWithConstraints
        }

        if (ride != null) {
            Column(top, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                NextTurn(petals, ride, progress, note)
                MapButtons(full, onRecenter = { recenter++ })
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, bottom = bottom),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Directions(petals, ride, progress, maxPanel * .6f)
                OrangeButton("End route") { DashService.start(ctx, DashService.ACTION_ROUTE_END) }
            }
            return@BoxWithConstraints
        }

        Column(top, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    GlassField(petals, query, "Search, or long-press the map") { query = it; if (it != picked?.name) { picked = null; pin = null } }
                }
                if (query.isNotEmpty() || picked != null) Box(
                    Modifier.padding(start = 8.dp).size(48.dp).liquidPress { clear() }.semantics { contentDescription = "Clear" },
                    contentAlignment = Alignment.Center,
                ) { Ico(Icons.Close, C.Soft, 22.dp) }
            }
            if (results.isNotEmpty()) {
                Glass(petals, Modifier.fillMaxWidth(), body = MAP_PANEL) {
                    Column(Modifier.heightIn(max = maxPanel).verticalScroll(rememberScrollState())) {
                        results.forEachIndexed { i, r ->
                            GlassRow(r.name, r.address.ifEmpty { null }, last = i == results.size - 1, minHeight = 56.dp,
                                leading = { Ico(Icons.Pin, C.OrangeText) }, onClick = { choose(r) })
                        }
                    }
                }
            } else if (searched && query.isNotBlank() && picked == null) {
                Glass(petals, Modifier.fillMaxWidth(), body = MAP_PANEL) {
                    Text("Nothing found for \"$query\". Long-press the spot on the map to drop a pin and name it.",
                        style = T.Sub.copy(color = C.Soft, lineHeight = 17.sp), modifier = Modifier.padding(14.dp))
                }
            } else MapButtons(full, onRecenter = { recenter++ })
        }

        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = bottom),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val p = picked
            if (p != null) {
                Glass(petals, Modifier.fillMaxWidth(), body = MAP_PANEL) {
                    Column(Modifier.heightIn(max = maxPanel).verticalScroll(rememberScrollState()).padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (pin != null) {
                            Text("Name this place", style = T.Label)
                            GlassField(petals, pinName, if (nearbyLoading) "Looking for names here..." else "e.g. Sunny Woods") { pinName = it.take(32) }
                            if (nearby.isNotEmpty()) {
                                Text("Named here on the map", style = T.Label)
                                nearby.take(5).forEach { n ->
                                    PickRow(n.name, n.address, n.name == pinName) {
                                        pinName = n.name
                                        picked = n.copy(lat = n.lat ?: p.lat, lon = n.lon ?: p.lon)
                                    }
                                }
                            } else if (!nearbyLoading) Text("No named place here. Type the name you want.", style = T.Sub)
                        } else {
                            Text(p.name, style = T.Body.copy(fontWeight = FontWeight.SemiBold, fontSize = 17.sp))
                            if (p.address.isNotEmpty()) Text(p.address, style = T.Sub)
                        }
                        val r = preview
                        Text(
                            if (r != null) "${Guide.distance(r.distanceM)}, ${minutes(r.durationS)}" +
                                (r.trafficDelayS?.let { d -> if (d >= 120) ", ${(d / 60).toInt()} min of traffic" else ", traffic clear" } ?: "")
                            else previewNote ?: "",
                            style = if (r != null) T.Body else T.Sub.copy(color = C.OrangeText),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SmallButton("Save as Home", Modifier.weight(1f)) { save(true) }
                            SmallButton("Save as Work", Modifier.weight(1f)) { save(false) }
                        }
                    }
                }
                OrangeButton("Start route", enabled = p.lat != null) {
                    val to = LatLon(p.lat ?: return@OrangeButton, p.lon ?: return@OrangeButton)
                    val act = ctx as? android.app.Activity
                    // Starting a ride is asking for Helianthus: it turns on (the Home switch shows it).
                    dev.ktmdash.Prefs(ctx).enabled = true
                    if (GoogleNav.available && act != null) GoogleNav.start(act, to.lat, to.lon, p.name, p.googleId, twoWheeler) { DashService.startRoute(ctx, to) }
                    else DashService.startRoute(ctx, to)
                }
                note?.let { Text(it, style = T.Sub.copy(color = C.OrangeText)) }
            } else {
                Glass(petals, Modifier.fillMaxWidth(), body = MAP_PANEL) {
                    Column {
                        Favourite("Home", Icons.Home, home, last = false) { choose(it) }
                        Favourite("Work", Icons.Work, work, last = false) { choose(it) }
                        GlassRow("Route options", listOfNotNull(if (twoWheeler) "Two-wheeler" else "Car roads",
                            listOfNotNull("tolls".takeIf { avoidTolls }, "highways".takeIf { avoidHighways }, "ferries".takeIf { avoidFerries })
                                .takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = "no "),
                            if (lhRoundabouts) "left-hand roundabouts" else "right-hand roundabouts").joinToString(", "),
                            last = !options, minHeight = 52.dp, onClick = { options = !options }) {
                            Text(if (options) "Hide" else "Change", style = T.Body.copy(fontSize = 13.sp, color = C.OrangeText))
                        }
                        AnimatedVisibility(options) {
                            Column {
                                CheckRow("Two-wheeler routing", "Bike-friendly roads", twoWheeler) { twoWheeler = it; prefs.twoWheeler = it }
                                CheckRow("Left-hand traffic roundabouts", "On for India", lhRoundabouts) {
                                    lhRoundabouts = it; prefs.leftHandRoundabouts = it
                                }
                                CheckRow("Avoid tolls", "Used only when there's no other way", avoidTolls) { avoidTolls = it; prefs.avoidTolls = it }
                                CheckRow("Avoid highways", "Slower, often more fun", avoidHighways) { avoidHighways = it; prefs.avoidHighways = it }
                                CheckRow("Avoid ferries", null, avoidFerries) { avoidFerries = it; prefs.avoidFerries = it }
                                CheckRow("Voice only in the helmet", "Quiet when no Bluetooth helmet is connected", helmetOnly) {
                                    helmetOnly = it; prefs.helmetOnly = it
                                }
                                CheckRow("Keep screen on", "While a route runs", screenOn) { screenOn = it; prefs.rideScreenOn = it }
                                GlassRow("Map colours", when (mapTheme) {
                                    Prefs.MAP_DARK -> "Always dark"; Prefs.MAP_LIGHT -> "Always light"; else -> "Dark at night, light by day"
                                }, last = true, minHeight = 52.dp, onClick = {
                                    mapTheme = (mapTheme + 1) % 3; prefs.mapTheme = mapTheme
                                }) { Text("Change", style = T.Body.copy(fontSize = 13.sp, color = C.OrangeText)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Full-screen and recentre buttons, top right over the map. */
@Composable
private fun MapButtons(full: Boolean, onRecenter: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RoundButton(if (full) Icons.Collapse else Icons.Expand, if (full) "Exit full screen" else "Full screen") {
                Live.mapFullscreen.value = !full
            }
            RoundButton(Icons.Locate, "Centre on me", onRecenter)
        }
    }
}

@Composable
private fun RoundButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).liquidPress(onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
            drawCircle(MAP_PANEL)
            drawCircle(Color.White.copy(alpha = .18f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        }
        Ico(icon, C.Text, 22.dp)
    }
}

@Composable
internal fun SmallButton(text: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.heightIn(min = 44.dp).liquidPress(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
            drawRoundRect(Color.White.copy(alpha = .07f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()))
            drawRoundRect(Color.White.copy(alpha = .16f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()),
                style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        }
        Text(text, style = T.Body.copy(fontSize = 14.sp, color = C.OrangeText))
    }
}

@Composable
private fun PickRow(name: String, address: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).liquidPress(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Ico(Icons.Pin, if (selected) C.OrangeText else C.Faint)
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(name, style = T.Body.copy(fontSize = 14.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium))
            if (address.isNotEmpty()) Text(address, style = T.Sub, maxLines = 1)
        }
    }
}

/** While a route runs: the next turn as the dash draws it. */
@Composable
private fun NextTurn(petals: Backdrop, ride: Route, s: Guide.State?, note: String?) {
    val next = s?.let { ride.steps.getOrNull(it.step) }
    Glass(petals, Modifier.fillMaxWidth(), body = MAP_PANEL) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            next?.let { TurnGlyph(it.icon, C.Text, 52.dp); androidx.compose.foundation.layout.Spacer(Modifier.size(14.dp)) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(s?.let { Guide.distance(it.toTurnM) } ?: "--",
                        style = T.Body.copy(fontFamily = Saira, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 30.sp),
                        modifier = Modifier.weight(1f))
                    Text(next?.let { NavParse.label(it.icon) } ?: "Starting", style = T.Body.copy(color = C.OrangeText, fontSize = 15.sp))
                }
                Text(next?.instruction ?: "Ride to the start of the route", style = T.Body.copy(fontSize = 14.sp), maxLines = 2)
                if (s != null) Text("Arrive ${s.frame.eta}, ${Guide.distance(s.remainingM)} to go" +
                    (ride.trafficDelayS?.let { d -> if (d >= 120) ", +${(d / 60).toInt()} min traffic" else ", traffic clear" } ?: ""), style = T.Sub)
                if (note != null) Text(note, style = T.Sub.copy(color = C.OrangeText))
            }
        }
    }
}

/** Every turn still ahead, folded to a single row until opened. */
@Composable
private fun Directions(petals: Backdrop, ride: Route, s: Guide.State?, max: Dp) {
    var open by remember { mutableStateOf(false) }
    val steps = ride.steps.drop(s?.step ?: 0)
    Glass(petals, Modifier.fillMaxWidth(), body = MAP_PANEL) {
        Column {
            GlassRow("Directions", "${steps.size} turns left", last = !open, minHeight = 52.dp, onClick = { open = !open }) {
                Text(if (open) "Hide" else "Show", style = T.Body.copy(fontSize = 13.sp, color = C.OrangeText))
            }
            AnimatedVisibility(open) {
                Column(Modifier.heightIn(max = max).verticalScroll(rememberScrollState())) {
                    steps.forEachIndexed { i, st ->
                        GlassRow(st.instruction.ifEmpty { NavParse.label(st.icon) }, if (st.distanceM > 0) "Then ${Guide.distance(st.distanceM)}" else null,
                            last = i == steps.size - 1, minHeight = 52.dp,
                            leading = { TurnGlyph(st.icon, if (i == 0) C.OrangeText else C.Muted, 26.dp) })
                    }
                }
            }
        }
    }
}

internal fun minutes(s: Double): String {
    val m = (s / 60).toInt().coerceAtLeast(1)
    return if (m < 60) "$m min" else "${m / 60} h ${m % 60} min"
}

internal fun lastKnown(ctx: Context): LatLon? {
    if (ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) return null
    return runCatching {
        val lm = ctx.getSystemService(android.location.LocationManager::class.java)
        (lm.getLastKnownLocation(android.location.LocationManager.GPS_PROVIDER)
            ?: lm.getLastKnownLocation(android.location.LocationManager.NETWORK_PROVIDER))?.let { LatLon(it.latitude, it.longitude) }
    }.getOrNull()
}

private const val MAP_STYLE = "https://tiles.openfreemap.org/styles/dark"

/**
 * MapLibre over OpenFreeMap's dark style: the route in orange, the rider as a dot, a
 * dropped or chosen place as an orange pin. Long-press reports where.
 */
@Composable
internal fun RouteMap(
    route: Route?, rider: LatLon?, pin: LatLon?, follow: Boolean, recenter: Int, modifier: Modifier,
    /** Search and panels cover part of the map: fit routes into what is left. */
    panels: Boolean = true,
    onLongPress: (LatLon) -> Unit,
) {
    // Constant per build, so the branch never flips between compositions.
    if (BuildConfig.GOOGLE_PLACES_KEY.isNotBlank()) return GoogleRouteMap(route, rider, pin, follow, recenter, modifier, panels, onLongPress)
    val ctx = LocalContext.current
    val longPress by rememberUpdatedState(onLongPress)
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
        // addObserver replays ON_START / ON_RESUME up to the current state; calling them again by hand
        // sends start after resume, which Google's navigation view rejects with a crash.
        owner.lifecycle.addObserver(obs)
        onDispose {
            owner.lifecycle.removeObserver(obs)
            // Undo only the steps the view went through, in order (the navigation view checks).
            val st = owner.lifecycle.currentState
            if (st.isAtLeast(Lifecycle.State.RESUMED)) view.onPause()
            if (st.isAtLeast(Lifecycle.State.STARTED)) view.onStop()
            view.onDestroy()
        }
    }
    LaunchedEffect(view) {
        view.getMapAsync { m ->
            m.uiSettings.isRotateGesturesEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            // The attribution stays (OpenFreeMap / OSM require it); the logo and compass make room for the panels.
            m.uiSettings.isLogoEnabled = false
            m.uiSettings.isCompassEnabled = false
            m.cameraPosition = CameraPosition.Builder().target(LatLng(rider?.lat ?: 12.97, rider?.lon ?: 77.59)).zoom(14.0).build()
            m.addOnMapLongClickListener { ll -> longPress(LatLon(ll.latitude, ll.longitude)); true }
            m.setStyle(Style.Builder().fromUri(MAP_STYLE)) { s ->
                s.addSource(GeoJsonSource("route"))
                s.addSource(GeoJsonSource("rider"))
                s.addSource(GeoJsonSource("pin"))
                s.addLayer(LineLayer("route", "route").withProperties(
                    PropertyFactory.lineColor(AColor.parseColor("#FF6A00")), PropertyFactory.lineWidth(5f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)))
                s.addLayer(CircleLayer("pin", "pin").withProperties(
                    PropertyFactory.circleColor(AColor.parseColor("#FF6A00")), PropertyFactory.circleRadius(9f),
                    PropertyFactory.circleStrokeColor(AColor.parseColor("#111214")), PropertyFactory.circleStrokeWidth(3f)))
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
        // Padding keeps the route clear of the search on top and the panel below.
        if (!follow && pts.size >= 2) map?.easeCamera(CameraUpdateFactory.newLatLngBounds(
            LatLngBounds.Builder().includes(pts.map { LatLng(it.lat, it.lon) }).build(), 80, if (panels) 260 else 80, 80, if (panels) 620 else 80))
    }
    LaunchedEffect(style, pin) {
        val s = style ?: return@LaunchedEffect
        val src = s.getSource("pin") as? GeoJsonSource ?: return@LaunchedEffect
        val p = pin
        if (p == null) src.setGeoJson(org.maplibre.geojson.FeatureCollection.fromFeatures(emptyList()))
        else {
            src.setGeoJson(Point.fromLngLat(p.lon, p.lat))
            if (route == null) map?.easeCamera(CameraUpdateFactory.newLatLng(LatLng(p.lat, p.lon)))
        }
    }
    LaunchedEffect(style, rider, follow, recenter) {
        val s = style ?: return@LaunchedEffect
        val r = rider ?: return@LaunchedEffect
        (s.getSource("rider") as? GeoJsonSource)?.setGeoJson(Point.fromLngLat(r.lon, r.lat))
        if (follow) map?.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(r.lat, r.lon), 16.0))
    }
    LaunchedEffect(recenter) {
        if (recenter == 0) return@LaunchedEffect
        rider?.let { r -> map?.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(r.lat, r.lon), 16.0)) }
    }
    AndroidView({ view }, modifier)
}

/** A saved place: tapping it picks it as the destination. Empty until a place is saved. */
@Composable
private fun Favourite(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, saved: Place?, last: Boolean, onPick: (Place) -> Unit) {
    val sub = saved?.let { listOf(it.name, it.address).filter(String::isNotBlank).distinct().joinToString(", ") }
        ?: "Search or long-press the map, then Save as $label"
    GlassRow(label, sub, last = last, minHeight = 60.dp, leading = { Ico(icon, C.OrangeText) },
        onClick = saved?.let { s -> { onPick(s) } })
}
