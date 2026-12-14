package dev.ktmdash.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import dev.ktmdash.BikePresence
import dev.ktmdash.DashService
import dev.ktmdash.DashText
import dev.ktmdash.Live
import dev.ktmdash.Prefs
import dev.ktmdash.Sub
import dev.ktmdash.ble.DashLink
import dev.ktmdash.nav.Guide
import dev.ktmdash.nav.LatLon
import dev.ktmdash.ride.LiveShare
import dev.ktmdash.ride.Ride
import dev.ktmdash.ride.RideStats
import dev.ktmdash.ui.C
import dev.ktmdash.ui.Card
import dev.ktmdash.ui.Duke
import dev.ktmdash.ui.Ease
import dev.ktmdash.ui.Ico
import dev.ktmdash.ui.Icons
import dev.ktmdash.ui.LineRow
import dev.ktmdash.ui.RoundButton
import dev.ktmdash.ui.SwitchRow
import dev.ktmdash.ui.T
import dev.ktmdash.ui.darkGlass
import dev.ktmdash.ui.liquidPress
import dev.ktmdash.ui.orangeGlass
import dev.ktmdash.ui.paleGlass
import dev.ktmdash.ui.twoTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import kotlin.math.roundToInt

/** Where the bike was left and how far that is, or null while it is linked (then it is right here). */
@Composable
internal fun parkedBike(): Prefs.Parked? {
    val ctx = LocalContext.current
    val link by Live.link.collectAsState()
    val tick = resumeTick()
    return remember(tick, link) { Prefs(ctx).parked }.takeIf { link != DashLink.State.CONNECTED }
}

internal fun away(from: LatLon?, p: Prefs.Parked) = from?.let { Guide.distance(Guide.meters(it, LatLon(p.lat, p.lon))) }

// ---------------------------------------------------------------- Welcome

/** The first thing on opening the app: the bike, how it is, and a slide into the app. */
@Composable
fun WelcomeScreen(onStart: () -> Unit) {
    val ctx = LocalContext.current
    val link by Live.link.collectAsState()
    val gps by Live.here.collectAsState()
    val parked = parkedBike()
    val here = gps ?: remember { lastKnown(ctx) }
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val w = maxWidth
        Duke(w * 1.85f, Modifier.align(Alignment.BottomStart).offset(x = w * .02f, y = -(maxHeight * .16f)))
        Column(Modifier.statusBarsPadding().padding(start = 24.dp, end = 24.dp, top = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(DashText.timeGreeting(Calendar.getInstance().get(Calendar.HOUR_OF_DAY), 20), style = T.Body.copy(fontSize = 19.sp))
            Text("Ready\nto ride", style = T.Hero.copy(fontSize = 62.sp, lineHeight = 62.sp), modifier = Modifier.semantics { heading() })
            Row(Modifier.padding(top = 22.dp).paleGlass(21.dp).heightIn(min = 42.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LinkDot(link)
                Text("Dash ${linkLabel(link).lowercase()}", style = T.Body.copy(fontSize = 15.sp))
            }
        }
        parked?.let { p ->
            away(here, p)?.let { d ->
                Row(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 24.dp, bottom = 170.dp).darkGlass(21.dp).heightIn(min = 42.dp).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Ico(Icons.Pin, C.Text, 18.dp); Text("$d away", style = T.Body.copy(fontSize = 15.sp))
                }
            }
        }
        SlideToStart(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 36.dp), onStart)
    }
}

@Composable
private fun LinkDot(link: DashLink.State) = Canvas(Modifier.size(8.dp)) {
    drawCircle(if (link == DashLink.State.CONNECTED) Color.White else Color.White.copy(alpha = .45f))
}

/** Slides open; a plain tap (or TalkBack) works too, for gloves. */
@Composable
private fun SlideToStart(modifier: Modifier, onStart: () -> Unit) = BoxWithConstraints(
    modifier.fillMaxWidth().height(76.dp).liquidPress(corner = 38.dp, onClick = onStart).paleGlass(38.dp).semantics { contentDescription = "Slide to start" },
    contentAlignment = Alignment.CenterStart,
) {
    val scope = rememberCoroutineScope()
    val x = remember { Animatable(0f) }
    val end = with(LocalDensity.current) { (maxWidth - 76.dp).toPx() }
    Row(Modifier.fillMaxWidth().padding(start = 84.dp, end = 24.dp).alpha(1f - (x.value / end).coerceIn(0f, 1f)), verticalAlignment = Alignment.CenterVertically) {
        Text("Slide to start", style = T.Body.copy(fontSize = 19.sp), modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
        for (a in listOf(.35f, .65f, 1f)) Ico(Icons.Right, C.Text.copy(alpha = a), 16.dp)
    }
    Box(
        Modifier.offset { IntOffset(x.value.roundToInt(), 0) }.padding(6.dp).size(64.dp)
            .draggable(rememberDraggableState { d -> scope.launch { x.snapTo((x.value + d).coerceIn(0f, end)) } }, Orientation.Horizontal,
                onDragStopped = { if (x.value > end * .6f) { x.animateTo(end, tween(120)); onStart() } else x.animateTo(0f, tween(260, easing = Ease)) })
            .orangeGlass(32.dp),
        contentAlignment = Alignment.Center,
    ) { Ico(Icons.Bike, C.Text, 28.dp) }
}

// ---------------------------------------------------------------- Home

@Composable
fun HomeScreen(open: (Sub) -> Unit, onNavigate: (findBike: Boolean) -> Unit, onDash: () -> Unit, onShare: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val link by Live.link.collectAsState()
    val bike by Live.bikeLabel.collectAsState()
    val gps by Live.here.collectAsState()
    val sharing by LiveShare.session.collectAsState()
    val update by Live.update.collectAsState()
    val tick = resumeTick()
    val listening = remember(tick) { ctx.packageName in NotificationManagerCompat.getEnabledListenerPackages(ctx) }
    val bluetooth = remember(tick) { DashService.hasBluetooth(ctx) }
    var on by remember(tick) { mutableStateOf(prefs.enabled) }
    val here = gps ?: remember(tick) { lastKnown(ctx) }
    val parked = parkedBike()
    val rides by rememberRides()

    ScreenColumn(gap = 12) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            RoundButton(Icons.Rides, "Rides") { open(Sub.Rides) }
            Row(Modifier.heightIn(min = 48.dp).liquidPress(corner = 24.dp) { if (link == DashLink.State.CONNECTED) onDash() else open(Sub.Pairing) }.paleGlass(24.dp)
                .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Ico(Icons.Dash, C.Text, 20.dp); LinkDot(link)
                Text(if (on) linkLabel(link) else "Off", style = T.Body.copy(fontSize = 15.sp))
            }
            RoundButton(Icons.Share, if (sharing != null) "Sharing your ride, open" else "Share live location", hot = sharing != null, onClick = onShare)
        }

        Column {
            // The bike runs a little past both edges, tags float on it.
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val w = maxWidth
                Box(Modifier.fillMaxWidth().height(w * .70f)) { Duke(w * 1.02f, Modifier.offset(x = -(w * .01f))) }
                parked?.let { p ->
                    Tag(Icons.Pin, "Parked", away(here, p)?.let { "$it away" } ?: ago(p.atMs), Modifier.align(Alignment.TopEnd)) { onNavigate(true) }
                }
                rides?.firstOrNull()?.let { r ->
                    Tag(Icons.Rides, "Last ride", "${Guide.distance(r.meters)}, ${weekday(r.startMs)}", Modifier.align(Alignment.BottomEnd)) { open(Sub.Rides) }
                }
            }
            Row(Modifier.fillMaxWidth().liquidPress(corner = 20.dp) { open(Sub.Pairing) }.padding(horizontal = 4.dp, vertical = 4.dp)) {
                Column {
                    Text(bike?.let { b -> twoTone(b.substringBeforeLast(' ', ""), b.substringAfterLast(' ')) } ?: twoTone("Add your", "bike"),
                        style = T.Title.copy(fontSize = 40.sp, lineHeight = 44.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(when {
                        link == DashLink.State.CONNECTED -> "Dash connected"
                        parked != null -> "Parked since ${day(ctx, parked.atMs)}"
                        bike == null -> "Pair once, it reconnects by itself after that"
                        else -> "Switch the ignition on and it connects by itself"
                    }, style = T.Sub.copy(fontSize = 16.sp, color = C.Text))
                }
            }
        }

        // Things only the rider can allow come before everything else.
        if (!bluetooth || !listening) Card {
            if (!bluetooth) LineRow(Icons.Dash, "Nearby devices", "Needed to reach the dash", hot = true, value = "Allow", onClick = { ctx.startActivity(appSettings(ctx)) })
            if (!listening) LineRow(Icons.Bell, "Notification access", "Needed for turns, messages and calls", hot = true, value = "Allow",
                onClick = { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) })
        }
        if (!on) Card { SwitchRow("Helianthus on", "Off: nothing runs until you turn it on", false) { on = it; DashService.setEnabled(ctx, it) } }
        StartWithBike { Card { it() } }
        update?.let { UpdateCard(it) }

        Row(Modifier.fillMaxWidth().height(64.dp).liquidPress(corner = 32.dp) { onNavigate(false) }.paleGlass(32.dp).padding(start = 22.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("Where to?", style = T.Body.copy(fontSize = 19.sp), modifier = Modifier.weight(1f))
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) { drawCircle(C.Ink); drawCircle(C.Orange, style = Stroke(3.dp.toPx()), radius = size.minDimension / 2 - 1.5.dp.toPx()) }
                Ico(Icons.Search, C.Text, 20.dp)
            }
        }

        rides?.takeIf { it.isNotEmpty() }?.let { all ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                WeekCard(all, Modifier.weight(1f).fillMaxHeight()) { open(Sub.Rides) }
                BestLeanCard(all, Modifier.weight(1f).fillMaxHeight()) { open(Sub.Rides) }
            }
        } ?: rides?.let {
            Card(pale = true) { LineRow(Icons.Rides, "No rides yet", "Just ride. Helianthus records by itself once your dash connects.", hot = true, onClick = { open(Sub.Rides) }, chevron = true) }
        }
    }
}

/** A small floating label on the bike, tappable. */
@Composable
private fun Tag(icon: ImageVector, what: String, value: String, modifier: Modifier, onClick: () -> Unit) = Row(
    modifier.liquidPress(corner = 18.dp, onClick = onClick).darkGlass(18.dp).padding(start = 6.dp, top = 6.dp, bottom = 6.dp, end = 14.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    Box(Modifier.size(38.dp).orangeGlass(13.dp), contentAlignment = Alignment.Center) { Ico(icon, C.Text, 20.dp) }
    Column {
        Text(what, style = T.Sub.copy(fontSize = 13.sp, lineHeight = 15.sp))
        Text(value, style = T.Label.copy(lineHeight = 18.sp), maxLines = 1)
    }
}

/** This week's kilometres, the ring filling towards last week's. */
@Composable
private fun WeekCard(rides: List<Ride>, modifier: Modifier, onClick: () -> Unit) {
    val (now, last) = remember(rides) { weeks(rides) }
    Column(modifier.heightIn(min = 224.dp).liquidPress(corner = 30.dp, onClick = onClick).orangeGlass(30.dp).padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
        CardHead("This week")
        Box(Modifier.align(Alignment.CenterHorizontally).size(118.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val s = Stroke(13.dp.toPx(), cap = StrokeCap.Round); val i = s.width / 2
                val box = Size(size.width - s.width, size.height - s.width)
                drawArc(Color.White.copy(alpha = .3f), 0f, 360f, false, Offset(i, i), box, style = s)
                drawArc(Color.White, -90f, 360f * (now / maxOf(last, now, 1.0)).toFloat(), false, Offset(i, i), box, style = s)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(km(now), style = T.Title.copy(fontSize = 28.sp, lineHeight = 28.sp)); Text("km", style = T.Sub.copy(color = C.Text))
            }
        }
        Text(if (last > 0) "Last week, ${km(last)} km" else "Your first week here", style = T.Sub.copy(color = C.Text), modifier = Modifier.align(Alignment.CenterHorizontally))
    }
}

/** The deepest lean over every ride, on a 0 to 45 degree bar. */
@Composable
private fun BestLeanCard(rides: List<Ride>, modifier: Modifier, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val best by produceState<Pair<Ride, RideStats.Summary>?>(null, rides) {
        value = withContext(Dispatchers.Default) { rides.mapNotNull { r -> RideCache.of(r)?.let { r to it } }.maxByOrNull { it.second.deepest } }
    }
    Column(modifier.heightIn(min = 224.dp).liquidPress(corner = 30.dp, onClick = onClick).darkGlass(30.dp).padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
        CardHead("Best lean")
        val s = best?.second
        Column {
            Text(s?.let { "${it.deepest.roundToInt()}°" } ?: "", style = T.Title.copy(fontSize = 48.sp, lineHeight = 50.sp))
            Text(best?.let { (r, st) -> "To the ${if (st.right >= st.left) "right" else "left"}, ${weekday(r.startMs)}" } ?: "", style = T.Sub)
        }
        Column {
            Canvas(Modifier.fillMaxWidth().height(28.dp)) {
                val h = 10.dp.toPx()
                drawRoundRect(Brush.horizontalGradient(listOf(Color(0xFF7FA3D1), Color(0xFFE6DED6), Color(0xFFF0A183), C.Orange)), size = Size(size.width, h), cornerRadius = CornerRadius(h / 2))
                val x = size.width * ((s?.deepest ?: 0.0) / 45).coerceIn(0.03, .97).toFloat()
                val t = 6.dp.toPx(); val y = h + 5.dp.toPx()
                if (s != null) drawPath(Path().apply { moveTo(x, y); lineTo(x + t, y + t * 1.6f); lineTo(x - t, y + t * 1.6f); close() }, C.Orange)
            }
            Row { Text("0°", style = T.Sub, modifier = Modifier.weight(1f)); Text("45°", style = T.Sub) }
        }
    }
}

@Composable
private fun CardHead(title: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(title, style = T.Label, modifier = Modifier.weight(1f))
    Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) { Canvas(Modifier.fillMaxSize()) { drawCircle(C.Ink.copy(alpha = .78f)) }; Ico(Icons.Arrow, C.Text, 16.dp) }
}

internal fun km(v: Double) = if (v < 10) "%.1f".format(v) else "${v.roundToInt()}"

/** Kilometres this calendar week and the one before. */
internal fun weeks(rides: List<Ride>): Pair<Double, Double> {
    val start = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_YEAR, -((get(Calendar.DAY_OF_WEEK) - firstDayOfWeek + 7) % 7))
    }
    val now = start.timeInMillis
    start.add(Calendar.DAY_OF_YEAR, -7)
    val before = start.timeInMillis
    return rides.filter { it.startMs >= now }.sumOf { it.meters } / 1000 to rides.filter { it.startMs in before until now }.sumOf { it.meters } / 1000
}

// ---------------------------------------------------------------- Start with the bike

/**
 * Android wakes Helianthus as the bike comes on, once the rider has allowed it. Without that it only
 * starts when opened. Shows nothing (not even [around]) when there is nothing to ask.
 */
@Composable
fun StartWithBike(showDone: Boolean = false, around: @Composable (@Composable () -> Unit) -> Unit) {
    val ctx = LocalContext.current
    val link by Live.link.collectAsState()
    val tick = resumeTick()
    var watched by remember(tick) { mutableStateOf(BikePresence.linked(ctx)) }
    var note by remember { mutableStateOf<String?>(null) }
    val known = remember(tick, link) { DashLink.knownAddress(ctx) != null }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        BikePresence.watch(ctx)
        watched = BikePresence.linked(ctx)
        note = if (watched) null else "Not allowed. Tap to try again"
    }
    if (watched) { if (showDone) around { LineRow(Icons.Power, "Start with the bike", "Wakes when the ignition is on", value = "On") } }
    else if (known) around {
        LineRow(Icons.Power, "Start with the bike", note ?: "Wakes by itself when the ignition is on. Ignition on, then tap", hot = true, value = "Allow", onClick = {
            val act = ctx as? android.app.Activity ?: return@LineRow
            note = "Looking for the bike..."
            BikePresence.ask(act, { ask.launch(IntentSenderRequest.Builder(it).build()) }) { note = it }
        })
    }
}
