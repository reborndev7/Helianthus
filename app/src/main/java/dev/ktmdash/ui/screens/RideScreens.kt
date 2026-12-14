package dev.ktmdash.ui.screens

import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ktmdash.Prefs
import dev.ktmdash.nav.Guide
import dev.ktmdash.nav.LatLon
import dev.ktmdash.nav.Route
import dev.ktmdash.ride.LiveShare
import dev.ktmdash.ride.Ride
import dev.ktmdash.ride.RideKind
import dev.ktmdash.ride.RideLog
import dev.ktmdash.ride.RideStats
import dev.ktmdash.ui.Badge
import dev.ktmdash.ui.C
import dev.ktmdash.ui.Duke
import dev.ktmdash.ui.Ease
import dev.ktmdash.ui.Ico
import dev.ktmdash.ui.Icons
import dev.ktmdash.ui.Note
import dev.ktmdash.ui.OrangeButton
import dev.ktmdash.ui.Pill
import dev.ktmdash.ui.QuietButton
import dev.ktmdash.ui.RoundButton
import dev.ktmdash.ui.StatTile
import dev.ktmdash.ui.T
import dev.ktmdash.ui.TitleBar
import dev.ktmdash.ui.blockTaps
import dev.ktmdash.ui.fadeUnderStatusBar
import dev.ktmdash.ui.inset
import dev.ktmdash.ui.liquidPress
import dev.ktmdash.ui.paleGlass
import dev.ktmdash.ui.sheet
import dev.ktmdash.ui.twoTone
import dev.ktmdash.ui.white
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** "5 min. ago", "Yesterday": how long since [ms]. */
internal fun ago(ms: Long): String =
    DateUtils.getRelativeTimeSpanString(ms, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

/** The time alone today; with the day and date otherwise. */
internal fun day(ctx: Context, ms: Long): String = DateUtils.formatDateTime(ctx, ms, DateUtils.FORMAT_SHOW_TIME or
    if (DateUtils.isToday(ms)) 0 else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL)

/** "Today", "Sunday", or the date once that is a week ago. */
internal fun weekday(ms: Long): String = when {
    DateUtils.isToday(ms) -> "today"
    System.currentTimeMillis() - ms < 6 * DateUtils.DAY_IN_MILLIS -> java.text.SimpleDateFormat("EEEE", java.util.Locale.getDefault()).format(ms)
    else -> java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(ms)
}

private fun partOfDay(ms: Long) = when (Calendar.getInstance().apply { timeInMillis = ms }.get(Calendar.HOUR_OF_DAY)) {
    in 4..11 -> "morning"; in 12..16 -> "afternoon"; in 17..20 -> "evening"; else -> "night"
}

/** Each ride's numbers are worked out once; a ride still growing has a new length, so it is done again. */
internal object RideCache {
    private val done = ConcurrentHashMap<String, Pair<Long, RideStats.Summary>>()
    /** Off the main thread: reads the whole ride. Null when its file can't be read. */
    fun of(r: Ride): RideStats.Summary? {
        val size = r.file.length()
        done[r.file.name]?.let { (s, v) -> if (s == size) return v }
        return runCatching { RideStats.of(RideLog.fixes(r)).summary() }.getOrNull()?.also { done[r.file.name] = size to it }
    }
}

/** Every ride on this phone, newest first; null while reading. */
@Composable
internal fun rememberRides(reload: Int = 0): State<List<Ride>?> {
    val ctx = LocalContext.current
    val tick = resumeTick()
    return produceState<List<Ride>?>(null, reload, tick) { value = withContext(Dispatchers.IO) { RideLog.list(RideLog.dir(ctx)) } }
}

// ---------------------------------------------------------------- Rides

/** Every ride on this phone, newest first; a tap rides one again on the map. */
@Composable
fun RidesScreen(onBack: () -> Unit) {
    var reload by remember { mutableStateOf(0) }
    val rides by rememberRides(reload)
    var open by remember { mutableStateOf<Ride?>(null) }
    var kind by remember { mutableStateOf(RideKind.ALL) }
    BackHandler(open != null) { open = null }
    open?.let { return RideDetail(it, rides.orEmpty(), { open = null }) { open = null; reload++ } }

    val all = rides ?: return
    if (all.isEmpty()) return NoRides(onBack)
    val stats by produceState(emptyMap<Ride, RideStats.Summary>(), all) {
        for (r in all) withContext(Dispatchers.Default) { RideCache.of(r) }?.let { value = value + (r to it) }
    }
    val shown = all.filter { kind.fits(it, stats[it]) }
    LazyColumn(
        Modifier.fillMaxSize().fadeUnderStatusBar(), verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = WindowInsets.systemBars.asPaddingValues().let { PaddingValues(start = 16.dp, end = 16.dp, top = it.calculateTopPadding() + 12.dp, bottom = it.calculateBottomPadding() + 112.dp) },
    ) {
        item {
            TitleBar("Your", "rides", onBack) { Text("${km(weeks(all).first)} km this week", style = T.Body.copy(fontSize = 15.sp)) }
            Row(Modifier.fillMaxWidth().padding(top = 14.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (k in RideKind.entries) Pill(k.label, k == kind, role = Role.Tab) { kind = k }
            }
        }
        items(shown, key = { it.startMs }) { r -> RideCard(r, stats[r]) { open = r } }
        item {
            Note((if (shown.isEmpty()) "No ${kind.label.lowercase()} rides yet. " else "") +
                "${all.size} ${if (all.size == 1) "ride" else "rides"}, ${Guide.distance(all.sumOf { it.meters })} in all. Kept on this phone only.")
        }
    }
}

@Composable
private fun RideCard(r: Ride, s: RideStats.Summary?, onOpen: () -> Unit) {
    Column(Modifier.fillMaxWidth().liquidPress(corner = 34.dp, onClick = onOpen).paleGlass(34.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.fillMaxWidth().height(132.dp)) {
            Column(Modifier.padding(start = 6.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.inset(16.dp).heightIn(min = 32.dp).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                    Text(day(LocalContext.current, r.startMs), style = T.Sub.copy(color = C.Text), maxLines = 1)
                }
                Text(androidx.compose.ui.text.buildAnnotatedString {
                    // "This evening", "Sunday afternoon"; after dark "this night" isn't English.
                    val part = partOfDay(r.startMs)
                    append(if (DateUtils.isToday(r.startMs)) (if (part == "night") "Today" else "This") else weekday(r.startMs).replaceFirstChar(Char::uppercase)); append("\n")
                    pushStyle(androidx.compose.ui.text.SpanStyle(color = Color.White.copy(alpha = .58f))); append(if (part == "night") "at night" else part); pop()
                }, style = T.Title.copy(fontSize = 29.sp, lineHeight = 34.sp, fontWeight = FontWeight.Medium))
            }
            s?.let { RouteShape(it.shape, Modifier.align(Alignment.BottomEnd).padding(end = 8.dp).size(150.dp, 100.dp)) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Fact(Icons.Rides, "Distance", Guide.distance(r.meters))
            Fact(Icons.Lean, "Lean", s?.let { "${it.deepest.roundToInt()}°" } ?: "")
            Fact(Icons.Clock, "Time", minutes(r.movingS))
        }
        Row(Modifier.fillMaxWidth().height(54.dp).inset(27.dp).padding(start = 18.dp, end = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Replay", style = T.Body.copy(fontSize = 16.sp), modifier = Modifier.weight(1f))
            Box(Modifier.size(44.dp).white(22.dp), contentAlignment = Alignment.Center) { Ico(Icons.Right, C.Ink, 18.dp) }
        }
    }
}

@Composable
private fun Fact(icon: ImageVector, name: String, value: String) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
    Ico(icon, C.Text, 19.dp)
    Column { Text(name, style = T.Sub.copy(fontSize = 13.sp, lineHeight = 16.sp)); Text(value, style = T.Label.copy(fontSize = 16.sp)) }
}

/** The road ridden as a white ribbon, north up, ending in an orange spot. */
@Composable
private fun RouteShape(pts: List<LatLon>, modifier: Modifier) = Canvas(modifier) {
    if (pts.size < 2) return@Canvas
    val k = cos(Math.toRadians(pts[0].lat))
    val xs = pts.map { it.lon * k }; val ys = pts.map { -it.lat }
    val w = xs.max() - xs.min(); val h = ys.max() - ys.min()
    val pad = 9.dp.toPx()
    val z = minOf((size.width - 2 * pad) / maxOf(w, 1e-9), (size.height - 2 * pad) / maxOf(h, 1e-9))
    fun at(i: Int) = Offset((pad + (size.width - 2 * pad - w * z) + (xs[i] - xs.min()) * z).toFloat(), (pad + (size.height - 2 * pad - h * z) / 2 + (ys[i] - ys.min()) * z).toFloat())
    val path = Path().apply { at(0).let { moveTo(it.x, it.y) }; for (i in 1 until pts.size) at(i).let { lineTo(it.x, it.y) } }
    val s = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    translate(4.dp.toPx(), 7.dp.toPx()) { drawPath(path, Color(0x38151A14), style = s) }
    drawPath(path, Color.White, style = s)
    val end = at(pts.size - 1)
    drawCircle(C.Orange, 8.dp.toPx(), end); drawCircle(Color.White, 3.dp.toPx(), end)
}

@Composable
private fun NoRides(onBack: () -> Unit) = androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
    Duke(maxWidth * 1.8f, Modifier.align(Alignment.BottomStart).offset(x = maxWidth * .03f, y = -(maxHeight * .13f)))
    Column(Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
        RoundButton(Icons.Back, "Back", onClick = onBack)
        Text(twoTone("No rides\n", "yet"), style = T.Hero, modifier = Modifier.padding(start = 8.dp, top = 18.dp))
        Text("Just ride. Helianthus records by itself whenever your dash is connected or a route runs.", style = T.Body.copy(fontWeight = FontWeight.Normal, lineHeight = 24.sp),
            modifier = Modifier.padding(start = 8.dp, top = 14.dp, end = 60.dp))
    }
}

// ---------------------------------------------------------------- One ride

@Composable
private fun RideDetail(r: Ride, all: List<Ride>, onBack: () -> Unit, onDeleted: () -> Unit) {
    val ctx = LocalContext.current
    val stats by produceState<RideStats?>(null, r) { value = withContext(Dispatchers.Default) { runCatching { RideStats.of(RideLog.fixes(r)) }.getOrNull() } }
    val record by produceState(false, r, all) {
        value = withContext(Dispatchers.Default) { all.mapNotNull { o -> RideCache.of(o)?.let { o to it.deepest } }.maxByOrNull { it.second }?.first == r }
    }
    val route = remember(stats) { stats?.let { Route(it.fixes.map { f -> f.at }, emptyList(), r.meters, r.movingS) } }
    var at by remember(stats) { mutableFloatStateOf((stats?.deepestAt ?: 0).toFloat()) }
    val i = at.roundToInt()
    var sure by remember { mutableStateOf(false) }
    LaunchedEffect(sure) { if (sure) { delay(4_000); sure = false } }

    Box(Modifier.fillMaxSize().background(C.Bg)) {
        Box(Modifier.fillMaxWidth().fillMaxHeight(.42f)) {
            route?.takeIf { it.points.size >= 2 }?.let { RouteMap(it, it.points.getOrNull(i), null, follow = false, recenter = 0,
                modifier = Modifier.fillMaxSize(), panels = false, spot = it.points.getOrNull(i)) {} }
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundButton(Icons.Back, "Back", dark = true, onClick = onBack)
                Spacer(Modifier.weight(1f))
                if (sure) Pill("Delete for good", hot = true, height = 48.dp) { r.file.delete(); onDeleted() }
                else RoundButton(Icons.Trash, "Delete ride", dark = true) { sure = true }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.61f).sheet().verticalScroll(rememberScrollState()).navigationBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 112.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Text(Guide.distance(r.meters), style = T.Title.copy(fontSize = 44.sp, lineHeight = 46.sp))
                    Text(day(ctx, r.startMs), style = T.Sub.copy(color = C.Text))
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("${minutes(r.movingS)} riding", style = T.Label)
                    Text("${minutes((r.endMs - r.startMs) / 1000.0)} with stops", style = T.Sub)
                }
            }
            val s = stats
            if (s != null && s.fixes.size >= 2) {
                LeanDial(s.lean.getOrElse(i) { 0.0 }, when {
                    i == s.deepestAt && s.deepest >= 5 -> "${if (record) "Your deepest lean yet" else "Deepest lean of this ride"}, to the ${if (s.right >= s.left) "right" else "left"}"
                    abs(s.lean.getOrElse(i) { 0.0 }) < 5 -> "Upright"
                    s.lean[i] > 0 -> "Leaning right"
                    else -> "Leaning left"
                })
                Column {
                    Row { Text("Drag to ride it again", style = T.Sub, modifier = Modifier.weight(1f)); Text("${s.kmh.getOrElse(i) { 0.0 }.roundToInt()} km/h", style = T.Label) }
                    SpeedBars(s.kmh, i, Modifier.fillMaxWidth().height(86.dp).padding(top = 12.dp))
                    Slider(at, { at = it }, valueRange = 0f..(s.fixes.size - 1).toFloat(), modifier = Modifier.semantics { contentDescription = "Ride it again" },
                        colors = SliderDefaults.colors(thumbColor = C.Orange, activeTrackColor = C.Orange, inactiveTrackColor = Color.White.copy(alpha = .2f), inactiveTickColor = Color.Transparent, activeTickColor = Color.Transparent))
                }
                val tiles = Modifier.fillMaxHeight()
                Tiles({ StatTile(Icons.Lean, "${s.left.roundToInt()}° / ${s.right.roundToInt()}°", "", "Lean, left and right", tiles.weight(1f), hot = true) },
                    { StatTile(Icons.Bolt, s.to60S?.let { "%.1f".format(it) } ?: "None", if (s.to60S != null) "s" else "", "Quickest 0 to 60", tiles.weight(1f)) })
                Tiles({ StatTile(Icons.Brake, "%.1f".format(s.brakeG), "g", "Hardest braking", tiles.weight(1f)) },
                    { StatTile(Icons.Stop, "${s.stops}", if (s.stops == 1) "stop" else "stops", "Along the way", tiles.weight(1f)) })
                Tiles({ StatTile(Icons.Top, "${r.topKmh.toInt()}", "km/h", "Top, ${r.avgKmh.toInt()} average", tiles.weight(1f)) },
                    { StatTile(Icons.Hill, s.climbM?.let { "${it.roundToInt()}" } ?: "None", if (s.climbM != null) "m" else "", if (s.climbM != null) "Climbed" else "Climb, from your next ride on", tiles.weight(1f)) })
                Note("Worked out from GPS, so lean is right to within a few degrees.")
            }
        }
    }
}

@Composable
private fun Tiles(vararg tile: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) { tile.forEach { it() } }

/** Lean now, on a 45 degrees each way dial: the orange sweep runs from upright to the lean. */
@Composable
private fun LeanDial(deg: Double, words: String) = Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    Box(Modifier.fillMaxWidth().height(150.dp), contentAlignment = Alignment.BottomCenter) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2, size.height * .98f)
            val r = size.height * .86f
            fun p(d: Float, len: Float): Offset { val a = Math.toRadians(d.toDouble()); return Offset(c.x + (sin(a) * len).toFloat(), c.y - (cos(a) * len).toFloat()) }
            for (d in -45..45 step 5) {
                val big = d % 15 == 0
                drawLine(Color.White.copy(alpha = if (big) .8f else .4f), p(d.toFloat(), r - (if (big) 14 else 9).dp.toPx()), p(d.toFloat(), r), 1.5.dp.toPx(), StrokeCap.Round)
            }
            val sweep = deg.coerceIn(-45.0, 45.0).toFloat()
            val o = r + 7.dp.toPx()
            drawArc(C.Orange, -90f, sweep, false, Offset(c.x - o, c.y - o), Size(2 * o, 2 * o), style = Stroke(9.dp.toPx(), cap = StrokeCap.Round))
        }
        Row(Modifier.fillMaxWidth(.78f).align(Alignment.Center)) { Text("L", style = T.Sub, modifier = Modifier.weight(1f)); Text("R", style = T.Sub) }
        Text("${abs(deg).roundToInt()}°", style = T.Title.copy(fontSize = 72.sp, lineHeight = 76.sp))
    }
    Text(words, style = T.Body.copy(fontSize = 16.sp), textAlign = TextAlign.Center)
}

@Composable
private fun SpeedBars(kmh: List<Double>, at: Int, modifier: Modifier) = Canvas(modifier) {
    val n = 48
    val top = maxOf(kmh.max(), 1.0)
    val step = size.width / n
    for (b in 0 until n) {
        val from = b * kmh.size / n
        val v = kmh.subList(from, maxOf(from + 1, (b + 1) * kmh.size / n)).average()
        val h = maxOf(3.dp.toPx(), (size.height * v / top).toFloat())
        val now = at * n / kmh.size
        drawRoundRect(if (b == now) C.Route else if (b < now) Color.White else Color.White.copy(alpha = .35f),
            Offset(b * step + step * .25f, size.height - h), Size(step * .5f, h), CornerRadius(step * .25f))
    }
}

// ---------------------------------------------------------------- Share live location

/** Rises over any screen: start a share, send its link again, see that it is getting out, stop it. */
@Composable
fun ShareSheet(show: Boolean, onClose: () -> Unit) {
    // Added as it opens, so it goes before the Back of the screen underneath.
    if (show) BackHandler(onBack = onClose)
    AnimatedVisibility(show, enter = fadeIn(tween(180)), exit = fadeOut(tween(180))) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .55f))
            .clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Close", onClick = onClose))
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(show, enter = slideInVertically(tween(320, easing = Ease)) { it }, exit = slideOutVertically(tween(200)) { it }) { ShareBody(onClose) }
    }
}

@Composable
private fun ShareBody(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val session by LiveShare.session.collectAsState()
    val sentAt by LiveShare.sentAt.collectAsState()
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(1_000); value = System.currentTimeMillis() } }
    fun sendLink(s: LiveShare.Session) {
        val text = "${Prefs(ctx).name} is riding. Follow live: ${LiveShare.link(s)}"
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Send the link"))
    }
    val s = session
    Column(Modifier.fillMaxWidth().sheet().blockTaps().navigationBarsPadding()
        .padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (s != null) twoTone("You're", "live") else twoTone("Share your", "ride"), style = T.Title.copy(fontSize = 34.sp))
                Text(when {
                    !LiveShare.configured -> "This build has no sharing server set up yet. See web/README.md in the project."
                    s == null -> "Whoever gets the link follows you on a map, in any browser."
                    sentAt == 0L -> "Waiting for the first GPS position to go out."
                    now - sentAt > 90_000 -> "No signal: last sent ${ago(sentAt)}. It catches up by itself."
                    else -> "Last sent ${((now - sentAt) / 1000).coerceAtLeast(0)} s ago"
                }, style = T.Sub.copy(fontSize = 15.sp))
            }
            RoundButton(Icons.Close, "Close", onClick = onClose)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
            for ((icon, what) in listOf(Icons.Pin to "Position", Icons.Dash to "Speed", Icons.Clock to "Arrival", Icons.Name to "Name"))
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) { Badge(icon); Text(what, style = T.Sub.copy(color = C.Text)) }
        }
        if (s == null) OrangeButton("Start sharing", enabled = LiveShare.configured, icon = Icons.Share) { sendLink(LiveShare.start(ctx)) }
        else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OrangeButton("Send the link", Modifier.weight(1f)) { sendLink(s) }
            QuietButton("Stop sharing", Modifier.weight(1f), height = 60.dp) { LiveShare.stop(ctx) }
        }
        Text("Encrypted: only the link can open it. Stops by itself after an hour without moving. Each share has a new link; old ones stop working.",
            style = T.Sub.copy(color = C.Muted), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}
