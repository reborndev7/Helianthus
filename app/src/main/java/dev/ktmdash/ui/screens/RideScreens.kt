package dev.ktmdash.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.location.LocationListener
import android.location.LocationManager
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ktmdash.Prefs
import dev.ktmdash.nav.Guide
import dev.ktmdash.nav.LatLon
import dev.ktmdash.nav.Route
import dev.ktmdash.ride.LiveShare
import dev.ktmdash.ride.Ride
import dev.ktmdash.ride.RideLog
import dev.ktmdash.ui.Backdrop
import dev.ktmdash.ui.C
import dev.ktmdash.ui.Glass
import dev.ktmdash.ui.GlassColumn
import dev.ktmdash.ui.GlassRow
import dev.ktmdash.ui.OrangeButton
import dev.ktmdash.ui.T
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** "5 min. ago", "Yesterday": how long since [ms]. */
internal fun ago(ms: Long): String =
    DateUtils.getRelativeTimeSpanString(ms, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

private fun day(ctx: Context, ms: Long) =
    DateUtils.formatDateTime(ctx, ms, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL)

// ---------------------------------------------------------------- Rides

/** Every ride on this phone, newest first; a tap shows one on the map. */
@Composable
fun RidesScreen(petals: Backdrop) {
    val ctx = LocalContext.current
    var reload by remember { mutableStateOf(0) }
    val rides by produceState<List<Ride>?>(null, reload) { value = withContext(Dispatchers.IO) { RideLog.list(RideLog.dir(ctx)) } }
    var open by remember { mutableStateOf<Ride?>(null) }
    BackHandler(open != null) { open = null }
    open?.let { return RideDetail(petals, it) { open = null; reload++ } }

    val all = rides ?: return
    if (all.isEmpty()) return ScreenColumn {
        Glass(petals, Modifier.fillMaxWidth()) {
            Text("No rides yet. Helianthus records one by itself whenever the dash is linked or a route runs.",
                style = T.Body.copy(color = C.Soft, lineHeight = 21.sp), modifier = Modifier.padding(16.dp))
        }
    }
    LazyColumn(
        Modifier.fillMaxSize().navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 108.dp),
    ) {
        item {
            Text("${all.size} ${if (all.size == 1) "ride" else "rides"}, ${Guide.distance(all.sumOf { it.meters })} in all. Kept on this phone only.",
                style = T.Sub, modifier = Modifier.padding(bottom = 4.dp))
        }
        items(all, key = { it.startMs }) { r ->
            GlassColumn(petals) {
                GlassRow(day(ctx, r.startMs), "${minutes(r.movingS)} riding, ${r.avgKmh.toInt()} km/h average", last = true, minHeight = 64.dp,
                    onClick = { open = r }) { Text(Guide.distance(r.meters), style = T.Body.copy(fontWeight = FontWeight.SemiBold)) }
            }
        }
    }
}

@Composable
private fun RideDetail(petals: Backdrop, r: Ride, onDeleted: () -> Unit) {
    val ctx = LocalContext.current
    val route by produceState<Route?>(null, r) {
        value = withContext(Dispatchers.IO) { runCatching { Route(RideLog.points(r), emptyList(), r.meters, r.movingS) }.getOrNull() }
    }
    var sure by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(day(ctx, r.startMs), style = T.Heading)
        route?.let { RouteMap(it, it.points.firstOrNull(), null, follow = false, recenter = 0,
            modifier = Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)), panels = false) {} }
            ?: Column(Modifier.weight(1f)) {}
        GlassColumn(petals) {
            GlassRow("Distance", minHeight = 48.dp) { Text(Guide.distance(r.meters), style = T.Body) }
            GlassRow("Time riding", "${minutes((r.endMs - r.startMs) / 1000.0)} with stops", minHeight = 48.dp) { Text(minutes(r.movingS), style = T.Body) }
            GlassRow("Average speed", minHeight = 48.dp) { Text("${r.avgKmh.toInt()} km/h", style = T.Body) }
            GlassRow("Top speed", last = true, minHeight = 48.dp) { Text("${r.topKmh.toInt()} km/h", style = T.Body) }
        }
        SmallButton(if (sure) "Tap again to delete for good" else "Delete ride", Modifier.fillMaxWidth()) {
            if (sure) { r.file.delete(); onDeleted() } else sure = true
        }
        LaunchedEffect(sure) { if (sure) { delay(4_000); sure = false } }
    }
}

// ---------------------------------------------------------------- Where I parked

/** The spot where the dash last went off, with the way there as the crow flies. */
@SuppressLint("MissingPermission") // only runs once location is granted; a refusal is caught
@Composable
fun ParkedScreen(petals: Backdrop) {
    val ctx = LocalContext.current
    val p = remember { Prefs(ctx).parked } ?: return
    val bike = remember(p) { LatLon(p.lat, p.lon) }
    var here by remember { mutableStateOf(lastKnown(ctx)) }
    // The service's GPS is off while the bike is: follow the walk back ourselves, while this is open.
    DisposableEffect(Unit) {
        val lm = ctx.getSystemService(LocationManager::class.java)
        val l = LocationListener { here = LatLon(it.latitude, it.longitude) }
        runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2_000L, 0f, l, ctx.mainLooper) }
        onDispose { runCatching { lm.removeUpdates(l) } }
    }
    Column(Modifier.fillMaxSize().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RouteMap(null, bike, bike, follow = true, recenter = 0,
            modifier = Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)), panels = false) {}
        Glass(petals, Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(here?.let { "${Guide.distance(Guide.meters(it, bike))} away" } ?: "Waiting for GPS", style = T.Heading)
                Text("Dash went off ${day(ctx, p.atMs)}. In a basement this is where GPS was last seen, often the entrance.",
                    style = T.Sub.copy(lineHeight = 17.sp))
            }
        }
    }
}

// ---------------------------------------------------------------- Share live location

@Composable
fun ShareScreen(petals: Backdrop) {
    val ctx = LocalContext.current
    val session by LiveShare.session.collectAsState()
    val sentAt by LiveShare.sentAt.collectAsState()
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(1_000); value = System.currentTimeMillis() } }
    fun sendLink(s: LiveShare.Session) {
        val text = "${Prefs(ctx).name} is riding. Follow live: ${LiveShare.link(s)}"
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Send the link"))
    }
    ScreenColumn {
        Glass(petals, Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val s = session
                Text(if (s != null) "Sharing your location" else "Let someone follow your ride", style = T.Heading)
                Text(when {
                    !LiveShare.configured -> "This build has no sharing server set up yet. See web/README.md in the project."
                    s == null -> "Anyone you send the link to sees your position, speed, name and arrival time on a map, in any browser. It's encrypted: only the link can open it."
                    sentAt == 0L -> "Waiting for the first GPS position to go out."
                    now - sentAt > 90_000 -> "No signal: last sent ${ago(sentAt)}. It catches up by itself."
                    else -> "Last sent ${((now - sentAt) / 1000).coerceAtLeast(0)} s ago."
                }, style = T.Body.copy(fontSize = 14.sp, fontWeight = FontWeight.Normal, color = C.Soft, lineHeight = 20.sp))
            }
        }
        val s = session
        if (s == null) OrangeButton("Start sharing", enabled = LiveShare.configured) { sendLink(LiveShare.start(ctx)) }
        else {
            OrangeButton("Send the link") { sendLink(s) }
            SmallButton("Stop sharing", Modifier.fillMaxWidth()) { LiveShare.stop(ctx) }
        }
        Text("Stops by itself after an hour without moving. Each share has a new link; old ones stop working.",
            style = T.Sub.copy(color = C.Faint, lineHeight = 17.sp))
    }
}
