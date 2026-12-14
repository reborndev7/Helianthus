package dev.ktmdash.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.location.LocationListener
import android.location.LocationManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import dev.ktmdash.BuildConfig
import dev.ktmdash.DashService
import dev.ktmdash.Live
import dev.ktmdash.Prefs
import dev.ktmdash.nav.GoogleNav
import dev.ktmdash.nav.Guide
import dev.ktmdash.nav.LatLon
import dev.ktmdash.nav.NavParse
import dev.ktmdash.nav.Route
import dev.ktmdash.nav.Router
import dev.ktmdash.nav.Step
import dev.ktmdash.ride.LiveShare
import dev.ktmdash.search.Navigate
import dev.ktmdash.search.Place
import dev.ktmdash.search.PlaceSearch
import dev.ktmdash.ui.C
import dev.ktmdash.ui.Card
import dev.ktmdash.ui.CardTitle
import dev.ktmdash.ui.Field
import dev.ktmdash.ui.Ico
import dev.ktmdash.ui.Icons
import dev.ktmdash.ui.LineRow
import dev.ktmdash.ui.OrangeButton
import dev.ktmdash.ui.Pill
import dev.ktmdash.ui.QuietButton
import dev.ktmdash.ui.RoundButton
import dev.ktmdash.ui.Switch
import dev.ktmdash.ui.SwitchRow
import dev.ktmdash.ui.T
import dev.ktmdash.ui.TitleBar
import dev.ktmdash.ui.TurnGlyph
import dev.ktmdash.ui.blockTaps
import dev.ktmdash.ui.inset
import dev.ktmdash.ui.liquidPress
import dev.ktmdash.ui.orangeGlass
import dev.ktmdash.ui.sheet
import dev.ktmdash.ui.solidGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Calendar
import kotlin.math.cos
import kotlin.math.sin

/**
 * The map, with everything else on a sheet that rises from the bottom: where to, the parked bike,
 * sharing the ride; then the chosen place and its route; then the ride itself. Long-press the map
 * to drop a pin: the named places there (a house listed on Google Maps, a building, the street
 * address) are offered, and the pin can be saved as Home or Work under any name.
 */
@Composable
fun NavigateScreen(findBike: Boolean, onFindBike: (Boolean) -> Unit, onShare: () -> Unit) {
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
    var searching by remember { mutableStateOf(false) }
    var turnsOpen by remember { mutableStateOf(false) }
    var overview by remember { mutableIntStateOf(0) }
    var avoidTolls by remember { mutableStateOf(prefs.avoidTolls) }
    var avoidHighways by remember { mutableStateOf(prefs.avoidHighways) }
    var avoidFerries by remember { mutableStateOf(prefs.avoidFerries) }
    var helmetOnly by remember { mutableStateOf(prefs.helmetOnly) }
    var screenOn by remember { mutableStateOf(prefs.rideScreenOn) }
    var mapTheme by remember { mutableStateOf(prefs.mapTheme) }
    var recenter by remember { mutableIntStateOf(0) }
    val riding = active != null || googleRide
    val parked = parkedBike()
    val bike = remember(parked) { parked?.let { LatLon(it.lat, it.lon) } }
    // The service's GPS is off while the bike is: find the rider ourselves, while this map is open.
    var onFoot by remember { mutableStateOf<LatLon?>(null) }
    if (!riding) WatchGps { onFoot = it }
    val here = onFoot?.takeIf { !riding } ?: gps ?: remember { lastKnown(ctx) }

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
        searching = false; onFindBike(false)
    }
    fun clear() { picked = null; pin = null; pinName = ""; nearby = emptyList(); query = ""; results = emptyList() }
    fun save(asHome: Boolean) {
        val p = picked ?: return
        val named = if (pin != null && pinName.isNotBlank()) p.copy(name = pinName.trim()) else p
        if (asHome) { prefs.home = named; home = named } else { prefs.work = named; work = named }
    }

    fun dropPin(ll: LatLon) {
        pin = ll; pinName = ""; results = emptyList(); query = ""; searching = false; onFindBike(false)
        picked = Place("Dropped pin", "%.5f, %.5f".format(ll.lat, ll.lon), lat = ll.lat, lon = ll.lon)
    }

    val ride = active
    // The screen stays lit through a ride, when the rider wants it.
    val hostView = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(screenOn && (googleRide || ride != null)) {
        hostView.keepScreenOn = screenOn && (googleRide || ride != null)
        onDispose { hostView.keepScreenOn = false }
    }
    val target = picked?.let { p -> p.lat?.let { LatLon(it, p.lon!!) } } ?: pin
    val sharing by LiveShare.session.collectAsState()
    val toBike = findBike && bike != null && !riding
    // The first fix on this map: go there, unless a place or the bike is being looked at.
    LaunchedEffect(onFoot != null) { if (onFoot != null && picked == null && pin == null && !toBike) recenter++ }
    LaunchedEffect(riding) { turnsOpen = false; if (riding) { searching = false; onFindBike(false) } }
    LaunchedEffect(findBike) { if (findBike) clear() }
    // Back steps out of what is open on the map first; leaving Navigate comes last.
    BackHandler(!riding && !full && (picked != null || toBike)) { if (toBike) onFindBike(false) else clear() }
    BackHandler(searching) { searching = false; if (picked == null) query = "" }
    BackHandler(turnsOpen) { turnsOpen = false }

    // Bottom room: the tab bar floats over the sheet unless the map is full screen.
    val bottom = if (full) 16.dp else 104.dp
    BoxWithConstraints(Modifier.fillMaxSize().background(C.Bg)) {
        val maxPanel = maxHeight * .6f

        if (googleRide) {
            // Google draws the map and the turn card with its lanes. It gets the space above our sheet,
            // and the sheet sits above the tab bar, so nothing covers anything.
            var voiceOn by remember { mutableStateOf(prefs.rideVoice) }
            val ahead by Live.stepsAhead.collectAsState()
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    GoogleNavView(overview, Modifier.fillMaxSize())
                    RideButtons(sharing != null, onShare, Modifier.align(BiasAlignment(1f, .1f)).padding(end = 12.dp)) {
                        RoundButton(if (voiceOn) Icons.Voice else Icons.Mute, if (voiceOn) "Voice on, turn off" else "Voice off, turn on", size = 54.dp, dark = true) {
                            voiceOn = !voiceOn; prefs.rideVoice = voiceOn; GoogleNav.voice(ctx, voiceOn)
                        }
                        FullButton(full, 54.dp)
                        RoundButton(Icons.Rides, "Show the whole route", size = 54.dp, dark = true) { overview++ }
                    }
                }
                RideSheet(bottom, null, ahead.size, onTurns = { turnsOpen = true }) { GoogleNav.stop() }
            }
            if (turnsOpen) Turns(ahead, { turnsOpen = false }, onShare)
            return@BoxWithConstraints
        }

        // A new colour choice redraws the map.
        androidx.compose.runtime.key(mapTheme) {
        RouteMap(
            route = ride ?: preview, rider = here, pin = if (ride == null) target else null, follow = ride != null,
            recenter = recenter, modifier = Modifier.fillMaxSize(),
            bike = if (ride == null) bike else null, toBike = toBike,
            onLongPress = { ll -> if (ride == null) dropPin(ll) },
        )
        }

        // White status bar icons stay readable over a light map.
        Canvas(Modifier.fillMaxWidth().height(96.dp)) { drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0x8C000000), Color.Transparent))) }

        if (ride != null) {
            val s = progress
            // Each turn with the distance to it: the first from the rider, the rest from the turn before.
            val from = s?.step ?: 0
            val ahead = ride.steps.drop(from).mapIndexed { k, st -> st.copy(distanceM = if (k == 0) s?.toTurnM ?: 0.0 else ride.steps[from + k - 1].distanceM) }
            NextTurn(ride, s, note, Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp))
            RideButtons(sharing != null, onShare, Modifier.align(BiasAlignment(1f, -.12f)).padding(end = 16.dp)) {
                FullButton(full, 54.dp)
                RoundButton(Icons.Locate, "Centre on me", size = 54.dp, dark = true) { recenter++ }
            }
            Box(Modifier.align(Alignment.BottomCenter)) {
                RideSheet(bottom, ride.trafficDelayS, ahead.size, onTurns = { turnsOpen = true }) { DashService.start(ctx, DashService.ACTION_ROUTE_END) }
            }
            if (turnsOpen) Turns(ahead, { turnsOpen = false }, onShare)
            return@BoxWithConstraints
        }

        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
            if (picked != null || toBike) RoundButton(Icons.Back, "Back", dark = true) { if (toBike) onFindBike(false) else clear() }
            Spacer(Modifier.weight(1f))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                RoundButton(Icons.Locate, "Centre on me", dark = true) { recenter++ }
                FullButton(full, 48.dp)
            }
        }

        val p = picked
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = maxPanel).sheet().blockTaps().verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding()
                .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = bottom),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (toBike && parked != null) {
                Text(away(here, parked)?.let { "$it away" } ?: "Waiting for GPS", style = T.Title.copy(fontSize = 44.sp, lineHeight = 48.sp))
                walk(here, bike)?.let { Text(it, style = T.Body) }
                Text("Dash went off ${day(ctx, parked.atMs)}. In a basement this is where GPS was last seen, often the entrance.", style = T.Sub)
            } else if (p != null) {
                if (pin != null) {
                    CardTitle("Name this place")
                    Field(pinName, if (nearbyLoading) "Looking for names here..." else "e.g. Sunny Woods") { pinName = it.take(32) }
                } else Column(Modifier.fillMaxWidth().liquidPress(corner = 16.dp) { searching = true }.padding(horizontal = 4.dp)) {
                    Text(p.name, style = T.Heading, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (p.address.isNotEmpty()) Text(p.address, style = T.Sub)
                }
                val r = preview
                if (r != null) Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.Bottom) {
                    Text(minutes(r.durationS), style = T.Title.copy(fontSize = 44.sp, lineHeight = 48.sp), modifier = Modifier.weight(1f))
                    Column(horizontalAlignment = Alignment.End) {
                        Text(Guide.distance(r.distanceM) + traffic(r.trafficDelayS), style = T.Sub.copy(fontSize = 15.sp, color = C.Text))
                        Text("Arrive ${clock(prefs, r.durationS)}", style = T.Label)
                    }
                } else Text(previewNote ?: "", style = T.Body.copy(color = C.OrangeText), modifier = Modifier.padding(horizontal = 4.dp))
                OrangeButton("Start route", enabled = p.lat != null, icon = Icons.Navigate, height = 64.dp) {
                    val to = LatLon(p.lat ?: return@OrangeButton, p.lon ?: return@OrangeButton)
                    val act = ctx as? android.app.Activity
                    // Starting a ride is asking for Helianthus: it turns on (the Settings switch shows it).
                    Prefs(ctx).enabled = true
                    if (GoogleNav.available && act != null) GoogleNav.start(act, to.lat, to.lon, p.name, p.googleId, twoWheeler) { DashService.startRoute(ctx, to) }
                    else DashService.startRoute(ctx, to)
                }
                note?.let { Text(it, style = T.Body.copy(color = C.OrangeText), modifier = Modifier.padding(horizontal = 4.dp)) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuietButton("Save as Home", Modifier.weight(1f)) { save(true) }
                    QuietButton("Save as Work", Modifier.weight(1f)) { save(false) }
                }
                if (pin != null) {
                    if (nearby.isNotEmpty()) {
                        Text("Named here on the map", style = T.Label, modifier = Modifier.padding(horizontal = 4.dp))
                        nearby.take(5).forEach { n ->
                            LineRow(Icons.Pin, n.name, n.address.ifEmpty { null }, hot = n.name == pinName, minHeight = 56.dp, onClick = {
                                pinName = n.name
                                picked = n.copy(lat = n.lat ?: p.lat, lon = n.lon ?: p.lon)
                            })
                        }
                    } else if (!nearbyLoading) Text("No named place here. Type the name you want.", style = T.Sub, modifier = Modifier.padding(horizontal = 4.dp))
                }
            } else {
                Row(Modifier.fillMaxWidth().height(62.dp).liquidPress(corner = 31.dp) { searching = true }.inset(31.dp).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Ico(Icons.Search, C.Text, 21.dp)
                    Text("Search, or hold the map", style = T.Body.copy(fontSize = 18.sp), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp).weight(1f))
                    Box(Modifier.size(46.dp).orangeGlass(23.dp), contentAlignment = Alignment.Center) { Ico(Icons.Right, C.Text, 18.dp) }
                }
                // Full screen is for the map: only the search stays.
                if (!full) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("Home", icon = Icons.Home) { home?.let(::choose) ?: run { searching = true } }
                    Pill("Work", icon = Icons.Work) { work?.let(::choose) ?: run { searching = true } }
                    here?.let { Pill("Pin this spot", icon = Icons.Pin) { dropPin(it) } }
                }
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (parked != null) Tile(Modifier.weight(1f).liquidPress(corner = 28.dp) { onFindBike(true) }.orangeGlass(28.dp), "Your bike", { Ico(Icons.Arrow, C.Text, 18.dp) },
                        away(here, parked) ?: "Parked", walk(here, bike) ?: ago(parked.atMs))
                    Tile(Modifier.weight(1f).liquidPress(corner = 28.dp, onClick = onShare).inset(28.dp), "Share live", { Switch(sharing != null) },
                        if (sharing != null) "On" else "Off", if (sharing != null) "Tap to send the link or stop" else "Family follows you on a map")
                }
                }
                note?.let { Text(it, style = T.Body.copy(color = C.OrangeText), modifier = Modifier.padding(horizontal = 4.dp)) }
            }
            if (!toBike && !(full && p == null)) Card {
                LineRow(Icons.Settings, "Route options", listOfNotNull(if (twoWheeler) "Two-wheeler" else "Car roads",
                    listOfNotNull("tolls".takeIf { avoidTolls }, "highways".takeIf { avoidHighways }, "ferries".takeIf { avoidFerries })
                        .takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = "no "),
                    if (lhRoundabouts) "left-hand roundabouts" else "right-hand roundabouts").joinToString(", "),
                    value = if (options) "Hide" else "Change", onClick = { options = !options })
                AnimatedVisibility(options) {
                    Column {
                        SwitchRow("Two-wheeler roads", "Bike-friendly routing", twoWheeler) { twoWheeler = it; prefs.twoWheeler = it }
                        SwitchRow("Avoid tolls", "Only if there's another way", avoidTolls) { avoidTolls = it; prefs.avoidTolls = it }
                        SwitchRow("Avoid highways", "Slower, often more fun", avoidHighways) { avoidHighways = it; prefs.avoidHighways = it }
                        SwitchRow("Avoid ferries", "Stay on land", avoidFerries) { avoidFerries = it; prefs.avoidFerries = it }
                        SwitchRow("Left-hand traffic", "Roundabouts the Indian way", lhRoundabouts) { lhRoundabouts = it; prefs.leftHandRoundabouts = it }
                        SwitchRow("Voice only in the helmet", "Quiet with no helmet connected", helmetOnly) { helmetOnly = it; prefs.helmetOnly = it }
                        SwitchRow("Keep screen on", "While a route runs", screenOn) { screenOn = it; prefs.rideScreenOn = it }
                        LineRow(null, "Map colours", when (mapTheme) {
                            Prefs.MAP_DARK -> "Always dark"; Prefs.MAP_LIGHT -> "Always light"; else -> "Dark at night, light by day"
                        }, value = "Change", onClick = { mapTheme = (mapTheme + 1) % 3; prefs.mapTheme = mapTheme })
                    }
                }
            }
        }

        if (searching) SearchPage(query, { query = it; if (it != picked?.name) { picked = null; pin = null } }, results, searched && picked == null, home, work, bottom, here,
            onBack = { searching = false; if (picked == null) query = "" }, onClear = ::clear, onChoose = ::choose)
    }
}

// ---------------------------------------------------------------- Search

/** Full-page search: saved places on top, results with how far they are as the crow flies. */
@Composable
private fun SearchPage(query: String, onQuery: (String) -> Unit, results: List<Place>, searched: Boolean, home: Place?, work: Place?, bottom: Dp, here: LatLon?,
    onBack: () -> Unit, onClear: () -> Unit, onChoose: (Place) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    fun far(p: Place) = if (here != null && p.lat != null && p.lon != null) Guide.distance(Guide.meters(here, LatLon(p.lat, p.lon))) else null
    Column(Modifier.fillMaxSize().background(C.Bg).blockTaps().statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RoundButton(Icons.Back, "Back", onClick = onBack)
            Field(query, "Search for a place", Modifier.weight(1f).focusRequester(focus), onQuery)
            if (query.isNotEmpty()) RoundButton(Icons.Close, "Clear", onClick = onClear)
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for ((name, icon, saved) in listOf(Triple("Home", Icons.Home, home), Triple("Work", Icons.Work, work)))
                Row(Modifier.weight(1f).fillMaxHeight().heightIn(min = 88.dp).liquidPress(enabled = saved != null, corner = 28.dp) { saved?.let(onChoose) }
                    .then(if (name == "Home" && saved != null) Modifier.orangeGlass(28.dp) else Modifier.inset(28.dp)).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Ico(icon, C.Text, 22.dp)
                    Column {
                        Text(name, style = T.Label.copy(fontSize = 17.sp))
                        Text(saved?.let { s -> listOfNotNull(s.name.takeIf { it != name }, far(s)).joinToString(", ").ifEmpty { s.address } } ?: "Not saved yet",
                            style = T.Sub.copy(color = C.Text), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding().padding(bottom = bottom)) {
            results.forEachIndexed { i, r -> LineRow(Icons.Pin, r.name, r.address.ifEmpty { null }, hot = i == 0, value = far(r), onClick = { onChoose(r) }) }
            if (results.isEmpty()) Text(if (searched && query.isNotBlank()) "Nothing found for \"$query\". Hold the spot on the map to drop a pin and name it."
                else "Or go back and hold the map anywhere to drop a pin. Any place can be saved as Home or Work.",
                style = T.Sub.copy(fontSize = 15.sp, lineHeight = 21.sp), modifier = Modifier.padding(4.dp))
        }
    }
}

@Composable
private fun Tile(modifier: Modifier, title: String, corner: @Composable () -> Unit, value: String, sub: String) = Column(
    modifier.fillMaxHeight().heightIn(min = 138.dp).padding(start = 18.dp, end = 14.dp, top = 14.dp, bottom = 16.dp), verticalArrangement = Arrangement.SpaceBetween,
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) { Text(title, style = T.Label, modifier = Modifier.weight(1f)); corner() }
    Column {
        Text(value, style = T.Title.copy(fontSize = 32.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(sub, style = T.Sub.copy(color = C.Text))
    }
}

/** "2 minutes' walk" at a stroll, for a bike near enough to walk to. */
private fun walk(here: LatLon?, bike: LatLon?): String? {
    val m = if (here == null || bike == null) return null else Guide.meters(here, bike)
    if (m > 5_000) return null
    val min = (m / 75).toInt().coerceAtLeast(1)
    return if (min == 1) "1 minute's walk" else "$min minutes' walk"
}

@SuppressLint("MissingPermission") // a refusal is caught
@Composable
private fun WatchGps(onFix: (LatLon?) -> Unit) {
    val ctx = LocalContext.current
    val fix by rememberUpdatedState(onFix)
    LifecycleStartEffect(Unit) {
        val lm = ctx.getSystemService(LocationManager::class.java)
        val l = LocationListener { fix(LatLon(it.latitude, it.longitude)) }
        runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2_000L, 0f, l, ctx.mainLooper) }
        onStopOrDispose { runCatching { lm.removeUpdates(l) }; fix(null) }
    }
}

// ---------------------------------------------------------------- Riding

@Composable
private fun FullButton(full: Boolean, size: Dp) = RoundButton(if (full) Icons.Collapse else Icons.Expand, if (full) "Exit full screen" else "Full screen", size = size, dark = true) {
    Live.mapFullscreen.value = !full
}

@Composable
private fun RideButtons(live: Boolean, onShare: () -> Unit, modifier: Modifier, more: @Composable ColumnScope.() -> Unit) = Column(
    modifier, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    Pill(if (live) "Live" else "Share ride", icon = Icons.Share, dark = true, hot = live, height = 54.dp, onClick = onShare)
    more()
}

/** Speed, arrival, the turns to come, and End. */
@Composable
private fun RideSheet(bottom: Dp, trafficS: Double?, turns: Int, onTurns: () -> Unit, onEnd: () -> Unit) {
    val ctx = LocalContext.current
    val nav by Live.nav.collectAsState()
    val speed by Live.speedKmh.collectAsState()
    Row(Modifier.fillMaxWidth().sheet().blockTaps().navigationBarsPadding().padding(start = 16.dp, end = 20.dp, top = 16.dp, bottom = bottom), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        SpeedDial(speed)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column {
                Text("Arrive", style = T.Sub)
                Text(nav?.eta?.ifEmpty { null }?.let { clock(Prefs(ctx), it) } ?: "--", style = T.Title.copy(fontSize = 32.sp, lineHeight = 34.sp), maxLines = 1)
                Text(listOfNotNull(nav?.remaining?.ifEmpty { null }?.let { it + traffic(trafficS) } ?: "Finding the way").joinToString(), style = T.Sub, maxLines = 2)
            }
            if (turns > 0) Pill(if (turns == 1) "1 turn left" else "$turns turns left", icon = Icons.List, modifier = Modifier.fillMaxWidth(), onClick = onTurns)
            OrangeButton("End", icon = Icons.Close, height = 54.dp, onClick = onEnd)
        }
    }
}

@Composable
private fun SpeedDial(kmh: Int) = Box(Modifier.size(150.dp).semantics(mergeDescendants = true) {}, contentAlignment = Alignment.Center) {
    Canvas(Modifier.fillMaxSize()) {
        val c = Offset(size.width / 2, size.height / 2)
        val out = size.minDimension / 2
        // 0 to 160 over 240 degrees, starting bottom left.
        for (i in 0..24) {
            val a = Math.toRadians(150.0 + i * 10)
            fun p(r: Float) = Offset(c.x + (cos(a) * r).toFloat(), c.y + (sin(a) * r).toFloat())
            drawLine(Color.White.copy(alpha = if (i % 3 == 0) .7f else .35f), p(out - (if (i % 3 == 0) 9 else 6).dp.toPx()), p(out), 1.3.dp.toPx(), StrokeCap.Round)
        }
        val r = out - 20.dp.toPx()
        val box = Size(2 * r, 2 * r); val tl = Offset(c.x - r, c.y - r)
        val s = Stroke(10.dp.toPx(), cap = StrokeCap.Round)
        drawArc(Color.White.copy(alpha = .14f), 150f, 240f, false, tl, box, style = s)
        if (kmh > 0) drawArc(C.Orange, 150f, 240f * (kmh / 160f).coerceAtMost(1f), false, tl, box, style = s)
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$kmh", style = T.Title.copy(fontSize = 48.sp, lineHeight = 48.sp, fontWeight = FontWeight.Normal)); Text("km/h", style = T.Sub.copy(color = C.Text))
    }
}

/** The next turn as the dash draws it, big enough to read from the saddle. */
@Composable
private fun NextTurn(ride: Route, s: Guide.State?, note: String?, modifier: Modifier) {
    val next = s?.let { ride.steps.getOrNull(it.step) }
    val then = s?.let { ride.steps.getOrNull(it.step + 1) }
    Column(modifier.fillMaxWidth().solidGlass(36.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Box(Modifier.size(96.dp).orangeGlass(28.dp), contentAlignment = Alignment.Center) {
                if (next != null) TurnGlyph(next.icon, C.Text, 64.dp) else Ico(Icons.Navigate, C.Text, 44.dp)
            }
            // "200 m" split, so the number can be huge.
            val d = s?.let { Guide.distance(it.toTurnM) } ?: "--"
            Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
                Text(d.substringBefore(' '), style = T.Title.copy(fontSize = 78.sp, lineHeight = 80.sp, fontWeight = FontWeight.Normal), maxLines = 1, softWrap = false)
                Text(d.substringAfter(' ', ""), style = T.Title.copy(fontSize = 30.sp), modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(next?.road?.ifBlank { null } ?: next?.instruction ?: "Ride to the start of the route", style = T.Heading.copy(fontWeight = FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (next != null && next.road.isNotBlank()) Text(next.instruction.ifEmpty { NavParse.label(next.icon) }, style = T.Sub, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            then?.let { Text("then", style = T.Sub, modifier = Modifier.padding(start = 10.dp, end = 8.dp)); TurnGlyph(it.icon, C.Text, 26.dp) }
        }
        if (note != null) Text(note, style = T.Sub.copy(color = C.OrangeText))
    }
}

/** Every turn still ahead, the next one in orange. */
@Composable
private fun Turns(steps: List<Step>, onBack: () -> Unit, onShare: () -> Unit) {
    val n = steps.size
    Column(Modifier.fillMaxSize().background(C.Bg).blockTaps().statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding()
        .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 112.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TitleBar("$n", if (n == 1) "turn left" else "turns left", onBack) { RoundButton(Icons.Share, "Share live location", onClick = onShare) }
        Spacer(Modifier.height(8.dp))
        steps.forEachIndexed { i, st ->
            val first = i == 0
            Row(Modifier.fillMaxWidth().heightIn(min = if (first) 124.dp else 92.dp).then(if (first) Modifier.orangeGlass(34.dp) else Modifier).padding(start = if (first) 16.dp else 8.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.size(if (first) 72.dp else 62.dp).inset(36.dp), contentAlignment = Alignment.Center) { TurnGlyph(st.icon, C.Text, if (first) 44.dp else 34.dp) }
                Column(Modifier.weight(1f)) {
                    Text(st.instruction.ifEmpty { NavParse.label(st.icon) }, style = T.Heading.copy(fontSize = if (first) 22.sp else 18.sp, fontWeight = FontWeight.Medium))
                    if (st.road.isNotBlank() && st.road !in st.instruction) Text(st.road, style = T.Sub.copy(color = if (first) C.Text else C.Muted))
                }
                if (st.distanceM > 0) Text(Guide.distance(st.distanceM), style = T.Body.copy(fontSize = if (first) 22.sp else 17.sp, fontWeight = if (first) FontWeight.SemiBold else FontWeight.Normal))
            }
        }
    }
}

// ---------------------------------------------------------------- Words

private fun traffic(delayS: Double?) = delayS?.let { if (it >= 120) ", ${(it / 60).toInt()} min of traffic" else ", traffic clear" } ?: ""

/** The time [inS] seconds from now, in the rider's 12 or 24 hour way. */
private fun clock(prefs: Prefs, inS: Double): String {
    val c = Calendar.getInstance().apply { add(Calendar.SECOND, inS.toInt()) }
    return clock(prefs, "%d:%02d".format(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE)))
}

/** "20:06" as it is, or "8:06 pm". */
internal fun clock(prefs: Prefs, hm: String): String {
    val h = hm.substringBefore(':').toIntOrNull() ?: return hm
    if (prefs.clock24 || ':' !in hm) return hm
    return "${(h % 12).let { if (it == 0) 12 else it }}:${hm.substringAfter(':')} ${if (h < 12) "am" else "pm"}"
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
