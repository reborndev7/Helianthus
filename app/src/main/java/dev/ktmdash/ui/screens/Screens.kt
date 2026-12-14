package dev.ktmdash.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.produceState
import dev.ktmdash.R
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.ktmdash.DashService
import dev.ktmdash.DashText
import dev.ktmdash.Live
import dev.ktmdash.Prefs
import dev.ktmdash.Sub
import dev.ktmdash.Tab
import dev.ktmdash.ble.BccuProtocol.TurnIcon
import dev.ktmdash.ble.DashFrame
import dev.ktmdash.ble.DashLink
import dev.ktmdash.ble.Slot
import dev.ktmdash.BuildConfig
import dev.ktmdash.Updater
import androidx.compose.ui.draw.alpha
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.ktmdash.ui.Backdrop
import dev.ktmdash.ui.C
import dev.ktmdash.ui.Check
import dev.ktmdash.ui.CheckRow
import dev.ktmdash.ui.Chevron
import dev.ktmdash.ui.Glass
import dev.ktmdash.ui.GlassColumn
import dev.ktmdash.ui.GlassRow
import dev.ktmdash.ui.Hairline
import dev.ktmdash.ui.Ico
import dev.ktmdash.ui.Icons
import dev.ktmdash.ui.OrangeButton
import dev.ktmdash.ui.Saira
import dev.ktmdash.ui.SectionLabel
import dev.ktmdash.ui.T
import dev.ktmdash.ui.TurnGlyph
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.ktmdash.ui.liquidPress
import dev.ktmdash.ui.orangeGlass

/** Scrolling screen body; bottom room for the floating nav. */
@Composable
fun ScreenColumn(gap: Int = 16, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()
        .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 108.dp),
    verticalArrangement = Arrangement.spacedBy(gap.dp),
    content = content,
)

/** Bumps every time the activity resumes, so permission state re-reads after Settings. */
@Composable
fun resumeTick(): Int {
    var tick by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    return tick
}

fun linkLabel(s: DashLink.State) = when (s) {
    DashLink.State.CONNECTED -> "Connected"
    DashLink.State.HANDSHAKE -> "Linking"
    DashLink.State.CONNECTING -> "Connecting"
    DashLink.State.SCANNING -> "Searching"
    DashLink.State.IDLE -> "Not connected"
}

// ---------------------------------------------------------------- Home

@Composable
fun HomeScreen(petals: Backdrop, go: (Tab) -> Unit, open: (Sub) -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val frame by Live.frame.collectAsState()
    val link by Live.link.collectAsState()
    val navigating by Live.navigating.collectAsState()
    val tick = resumeTick()
    val listening = remember(tick) { ctx.packageName in NotificationManagerCompat.getEnabledListenerPackages(ctx) }
    val bluetooth = remember(tick) { DashService.hasBluetooth(ctx) }
    var on by remember(tick) { mutableStateOf(prefs.enabled) }
    var watched by remember(tick) { mutableStateOf(dev.ktmdash.BikePresence.linked(ctx)) }
    var watchNote by remember { mutableStateOf<String?>(null) }
    val known = remember(tick, link) { dev.ktmdash.ble.DashLink.knownAddress(ctx) != null }
    val askWatch = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()) {
        dev.ktmdash.BikePresence.watch(ctx)
        watched = dev.ktmdash.BikePresence.linked(ctx)
        watchNote = if (watched) null else "Not allowed. Tap to try again"
    }

    ScreenColumn {
        Glass(petals, Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("On your dash now", style = T.Label, modifier = Modifier.weight(1f))
                    Text(when {
                        link != DashLink.State.CONNECTED -> "Not linked"
                        navigating -> "Guidance"
                        else -> "Idle"
                    }, style = T.Sub)
                }
                DashPreview(frame, guidance = navigating)
                Text("A preview only. This exact text is what the dash shows.", style = T.Sub.copy(color = C.Faint))
            }
        }

        val update by Live.update.collectAsState()
        update?.let { UpdateCard(petals, it) }

        OrangeButton("Where to?", leading = { Ico(Icons.Search, C.OnOrange, 22.dp) }) { go(Tab.Navigate) }
        GlassColumn(petals) {
            GlassRow("Vlog recorder", "Helmet mic, stabilizer, photos", onClick = { open(Sub.Vlog) }) { Chevron() }
            val sharing by dev.ktmdash.ride.LiveShare.session.collectAsState()
            GlassRow("Share live location", if (sharing != null) "On. Tap to send the link again or stop" else "Family follows your ride on a map",
                onClick = { open(Sub.Share) }) { if (sharing != null) Text("On", style = T.Body.copy(color = C.OrangeText)) else Chevron() }
            // The bike is right here while it is linked.
            val parked = remember(tick, link) { prefs.parked }.takeIf { link != DashLink.State.CONNECTED }
            GlassRow("Rides", "Route, distance, time and speed", last = parked == null, onClick = { open(Sub.Rides) }) { Chevron() }
            parked?.let { GlassRow("Where I parked", ago(it.atMs), last = true, onClick = { open(Sub.Parked) }) { Chevron() } }
        }

        if (!listening || !bluetooth) GlassColumn(petals) {
            if (!bluetooth) GlassRow("Nearby devices", "Needed to reach the dash", last = listening,
                onClick = { ctx.startActivity(appSettings(ctx)) }) { Text("Allow", style = T.Body.copy(color = C.OrangeText)) }
            if (!listening) GlassRow("Notification access", "Needed for turns, messages and calls", last = true,
                onClick = { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) {
                Text("Allow", style = T.Body.copy(color = C.OrangeText))
            }
        }

        GlassColumn(petals) {
            CheckRow("Helianthus on", if (on) "Runs only while your bike is on" else "Off: nothing runs until you turn it on", on) {
                on = it; DashService.setEnabled(ctx, it)
            }
            // Without this, Helianthus only starts when opened; with it, Android wakes it as the bike comes on.
            if (known && !watched) GlassRow("Start with the bike", watchNote ?: "Wakes by itself when the ignition is on. Ignition on, then tap",
                onClick = {
                    val act = ctx as? android.app.Activity ?: return@GlassRow
                    watchNote = "Looking for the bike..."
                    dev.ktmdash.BikePresence.ask(act, { askWatch.launch(androidx.activity.result.IntentSenderRequest.Builder(it).build()) }) { watchNote = it }
                }) { Text("Allow", style = T.Body.copy(color = C.OrangeText)) }
            GlassRow("Dash link", "Encrypted Bluetooth LE, auto-reconnect", onClick = { open(Sub.Pairing) }) {
                Text(linkLabel(link), style = T.Sub.copy(fontSize = 13.sp, color = C.Soft))
            }
            GlassRow("Messages & calls", Prefs.APPS.filterKeys { it in prefs.allowed }.values.joinToString(", ").ifEmpty { "None yet" },
                onClick = { go(Tab.Messages) }) { Text("${prefs.allowed.size} apps", style = T.Sub.copy(fontSize = 13.sp)) }
            GlassRow("Handlebar buttons", "UP / DOWN / SET / BACK", last = true, onClick = { go(Tab.Handlebar) }) {
                Text(if (prefs.buttonsOn) "Music" else "Off", style = T.Sub.copy(fontSize = 13.sp))
            }
        }
    }
}

/** A newer build is on the release page: what changed, and one tap to download and install it here. */
@Composable
fun UpdateCard(petals: Backdrop, u: Updater.Update) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf(-1f) }
    var problem by remember { mutableStateOf<String?>(null) }
    val downloading = progress >= 0f
    Glass(petals, Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Update ready, build ${u.versionCode - 200}", style = T.Body.copy(fontWeight = FontWeight.SemiBold))
            if (u.notes.isNotEmpty()) Text(u.notes, style = T.Body.copy(fontSize = 13.sp, fontWeight = FontWeight.Normal, color = C.Muted, lineHeight = 19.sp))
            if (downloading) Canvas(Modifier.fillMaxWidth().heightIn(min = 4.dp, max = 4.dp)) {
                drawRoundRect(C.Line, cornerRadius = CornerRadius(2.dp.toPx()))
                drawRoundRect(C.Orange, size = Size(size.width * progress.coerceIn(0f, 1f), size.height), cornerRadius = CornerRadius(2.dp.toPx()))
            }
            problem?.let { Text(it, style = T.Sub.copy(color = C.OrangeText)) }
            OrangeButton(
                when {
                    downloading -> "Downloading ${(progress * 100).toInt()}%"
                    problem != null -> "Try again"
                    else -> "Download and install"
                },
                enabled = !downloading,
            ) {
                problem = null; progress = 0f
                scope.launch {
                    // Whatever happens, the card comes back to a usable state.
                    try {
                        val app = ctx.applicationContext
                        val err = withContext(Dispatchers.IO) { Updater.download(app, u.apk) { p -> scope.launch { progress = p } } }
                        problem = when {
                            err != null -> "Download failed: $err."
                            !Updater.install(app) -> "Allow Helianthus to install updates, then tap Try again."
                            else -> null
                        }
                    } catch (e: Exception) {
                        problem = "Update failed: ${e.message ?: "unknown error"}."
                    } finally { progress = -1f }
                }
            }
        }
    }
}

fun appSettings(ctx: android.content.Context) =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", ctx.packageName, null))

/**
 * Replica of the 250 Duke Gen 3 TFT: an empty dash frame (res/drawable-nodpi/dash_frame, made from
 * field photos 2026-12-09) with the app's own parts drawn live where the dash draws them: turn
 * picture, then one white column, Road (small), Distance (big, bold), Info, flag + ETA, Remaining.
 * Positions are pixels of the original 1447x1087 frame; the image is cropped to rows 140-740 (the empty info tiles cut off). [highlight] outlines the slot being edited.
 */
@Composable
fun DashPreview(f: DashFrame, guidance: Boolean = false, highlight: Slot? = null) {
    BoxWithConstraints(
        Modifier.fillMaxWidth().aspectRatio(1447f / 600f).clip(RoundedCornerShape(12.dp)).background(Color.Black).dashedBorder(),
    ) {
        val w = maxWidth; val h = maxHeight
        Image(painterResource(R.drawable.dash_frame), null, Modifier.fillMaxSize())
        val sp = with(LocalDensity.current) { { px: Float -> (w * (px / 1447f)).toSp() } }
        val saira = T.Body.copy(fontFamily = Saira, color = Color.White)
        // Each line: its text, and the frame pixel row of its centre (from the photos).
        @Composable fun line(slot: Slot, centreY: Float, sizePx: Float, x: Float = 620f, bold: Boolean = false, flag: Boolean = false) {
            // ponytail: the dash font draws a slashed zero; Saira has none, so the preview swaps the glyph.
            // Like the dash: no picture, no centre lines.
            if (f.icon == null || f.icon == TurnIcon.UNDEFINED) return
            val t = f.text(slot).replace('0', '\u00D8').ifEmpty { if (slot == highlight) "(empty)" else return }
            val size = sp(sizePx)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.offset(w * (x / 1447f), h * ((centreY - 140f) / 600f) - h * (sizePx * .62f / 600f))
                    .then(if (slot == highlight) Modifier.border(1.5.dp, C.Orange, RoundedCornerShape(4.dp)).padding(horizontal = 3.dp) else Modifier)
                    .alpha(if (slot in f.dim) .5f else 1f),
            ) {
                if (flag) { Flag(w * (30f / 1447f)); Spacer(Modifier.width(w * (3f / 1447f))) }
                Text(t, maxLines = 1, softWrap = false, style = saira.copy(fontSize = size, lineHeight = size,
                    fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal))
            }
        }
        f.icon?.takeIf { it != TurnIcon.UNDEFINED }?.let {
            val s = h * (160f / 600f)
            TurnGlyph(it, Color.White, s, Modifier.offset(w * (515f / 1447f) - s / 2, h * ((528f - 140f) / 600f) - s / 2)
                .semantics { contentDescription = DashText.iconName(it) })
        }
        // The dash's own clock, top left, from the phone (the dash sets its clock from the phone too).
        val now by produceState(java.util.Calendar.getInstance()) { while (true) { value = java.util.Calendar.getInstance(); kotlinx.coroutines.delay(1_000) } }
        val hour = now.get(java.util.Calendar.HOUR).let { if (it == 0) 12 else it }
        val clock = "%d:%02d".format(hour, now.get(java.util.Calendar.MINUTE)).replace('0', '\u00D8')
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.offset(w * (82f / 1447f), h * ((192f - 140f) / 600f))) {
            Text(clock, style = saira.copy(fontSize = sp(54f), lineHeight = sp(54f), fontWeight = FontWeight.Bold))
            Text(if (now.get(java.util.Calendar.AM_PM) == 0) "am" else "pm",
                style = saira.copy(fontSize = sp(44f), lineHeight = sp(54f), fontWeight = FontWeight.Bold))
        }
        line(Slot.ROAD, 410f, 40f)
        line(Slot.DISTANCE, 515f, 50f, bold = true)
        line(Slot.INFO, 566f, 42f)
        line(Slot.ETA, 607f, 42f, flag = true)
        line(Slot.REMAINING, 650f, 42f, x = 668f)
    }
}

/** The dash's chequered flag before the ETA. */
@Composable
private fun Flag(width: Dp) = Canvas(Modifier.size(width, width * 1.15f)) {
    val c = size.width / 4
    for (x in 0 until 4) for (y in 0 until 3) if ((x + y) % 2 == 0)
        drawRect(Color.White, Offset(x * c, y * c), Size(c, c))
    drawRect(Color.White, Offset(0f, 0f), Size(1.dp.toPx(), size.height))
}

private fun Modifier.dashedBorder() = drawWithContent {
    drawContent()
    val w = 2.dp.toPx()
    drawRoundRect(C.Orange, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w),
        cornerRadius = CornerRadius(12.dp.toPx()),
        style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))))
}

// ---------------------------------------------------------------- Messages

@Composable
fun MessagesScreen(petals: Backdrop, go: (Tab) -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var allowed by remember { mutableStateOf(prefs.allowed) }
    var senderOnly by remember { mutableStateOf(prefs.senderOnlyMoving) }
    var latin by remember { mutableStateOf(prefs.latinOnly) }
    val last by Live.lastMessage.collectAsState()
    val (sender, text) = last ?: ("Sender" to "message")
    val banner = DashText.banner(sender, text, 0, senderOnly, latin)
    val moving = DashText.banner(sender, text, 40, senderOnly, latin)

    ScreenColumn {
        Glass(petals, Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Banner preview", style = T.Label)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 40.dp).clip(RoundedCornerShape(6.dp)).background(C.Banner).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Ico(Icons.Info, C.OnOrange, 16.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(banner, style = T.Body.copy(fontFamily = Saira, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = C.OnOrange))
                }
                Text(
                    "${banner.length} of ${DashText.BANNER_MAX} characters. Longer text is cut." +
                        if (moving != banner) " Moving: \"$moving\"" else "",
                    style = T.Sub,
                )
            }
        }

        Column {
            SectionLabel("Forward from")
            GlassColumn(petals) {
                Prefs.APPS.entries.forEachIndexed { i, (pkg, label) ->
                    CheckRow(label, null, pkg in allowed, last = i == Prefs.APPS.size - 1) { on ->
                        allowed = if (on) allowed + pkg else allowed - pkg; prefs.allowed = allowed
                    }
                }
            }
        }

        Column {
            SectionLabel("While riding")
            GlassColumn(petals) {
                CheckRow("Sender only while moving", "Above ${DashText.MOVING_KMH} km/h, when the line would be cut", senderOnly) {
                    senderOnly = it; prefs.senderOnlyMoving = it
                }
                CheckRow("Basic Latin only", "Until the dash font is tested", latin, last = true) { latin = it; prefs.latinOnly = it }
            }
        }

        Column {
            SectionLabel("Calls")
            Glass(petals, Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row { Text("Caller name on dash", style = T.Body.copy(fontSize = 14.sp), modifier = Modifier.weight(1f)); Text("On", style = T.Body.copy(fontSize = 14.sp, color = C.Soft)) }
                    Text("Phone, WhatsApp and Teams calls, whichever app rings.", style = T.Body.copy(fontSize = 14.sp, color = C.Muted))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("SET answers, BACK declines", style = T.Body.copy(fontSize = 14.sp, color = C.Muted), modifier = Modifier.weight(1f))
                        Text("Buttons", style = T.Body.copy(fontSize = 14.sp, color = C.OrangeText),
                            modifier = Modifier.liquidPress { go(Tab.Handlebar) }.padding(vertical = 8.dp, horizontal = 4.dp))
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Handlebar

@Composable
fun HandlebarScreen(petals: Backdrop) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var on by remember { mutableStateOf(prefs.buttonsOn) }
    val rows = listOf(
        Triple("UP", "Next track", "Volume +"),
        Triple("DOWN", "Previous track", "Volume -"),
        Triple("SET", "Play / pause", ""),
        Triple("BACK", "Clear banner", ""),
    )

    ScreenColumn(18) {
        Column {
            SectionLabel("Mode")
            Glass(petals, Modifier.fillMaxWidth(), corner = 14.dp) {
                Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for ((label, value) in listOf("Music" to true, "Off" to false)) {
                        val sel = on == value
                        Box(
                            Modifier.weight(1f).heightIn(min = 44.dp)
                                .liquidPress(role = androidx.compose.ui.semantics.Role.Tab) { on = value; prefs.buttonsOn = value }
                                .then(if (sel) Modifier.orangeGlass(10.dp) else Modifier),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(label, style = if (sel) T.Button.copy(fontSize = 14.sp) else T.Body.copy(fontSize = 14.sp, color = C.Soft))
                        }
                    }
                }
            }
        }

        Column {
            SectionLabel("Buttons")
            GlassColumn(petals) {
                TableRow("", "Tap", "Double", header = true)
                rows.forEachIndexed { i, (k, tap, dbl) -> TableRow(k, tap, dbl, last = i == rows.size - 1, dim = !on) }
            }
        }

        Glass(petals, Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("During a call", style = T.Body.copy(fontWeight = FontWeight.SemiBold))
                Text("SET answers and BACK declines or hangs up, whatever the mode.", style = T.Body.copy(fontSize = 13.sp, color = C.Muted, lineHeight = 19.sp))
            }
        }

        Text("Buttons reach Helianthus only while the dash is linked. The dash's own menu still works as usual.",
            style = T.Sub.copy(color = C.Faint, lineHeight = 18.sp))
    }
}

@Composable
private fun TableRow(key: String, tap: String, dbl: String, header: Boolean = false, last: Boolean = false, dim: Boolean = false) {
    Box {
        Row(
            Modifier.fillMaxWidth().heightIn(min = if (header) 38.dp else 58.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val cell = if (header) T.Label.copy(fontSize = 12.sp) else T.Body.copy(fontSize = 13.sp, fontWeight = FontWeight.Normal, color = if (dim) C.Faint else C.Text)
            Text(key, style = T.Heading.copy(fontSize = 15.sp, letterSpacing = 0.sp, color = if (dim) C.Faint else C.OrangeText), modifier = Modifier.width(70.dp))
            Text(tap, style = cell, modifier = Modifier.weight(1f))
            Text(dbl.ifEmpty { if (header) "" else "-" }, style = if (header) cell else cell.copy(color = if (dim) C.Faint else C.Soft), modifier = Modifier.weight(1f))
        }
        if (!last) Hairline(Modifier.align(Alignment.BottomCenter))
    }
}

// ---------------------------------------------------------------- Pairing

@Composable
fun PairingScreen(petals: Backdrop) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val link by Live.link.collectAsState()
    val btName by Live.bike.collectAsState()
    val label by Live.bikeLabel.collectAsState()
    val found by Live.found.collectAsState()
    val problem by Live.problem.collectAsState()
    val target by Live.target.collectAsState()
    val awaiting by Live.awaitingDash.collectAsState()
    var naming by remember(btName) { mutableStateOf(btName.orEmpty()) }
    var showOthers by remember { mutableStateOf(false) }
    val linked = link == DashLink.State.CONNECTED
    val steps = listOf(
        "Ignition on" to "Dash awake. Force stop the KTMconnect app if it is on this phone (Settings > Apps): the dash talks to one app at a time",
        "Tap Connect beside your bike" to "A bike already paired in Android connects by itself",
        "Accept on the dash" to "First time only. If it doesn't ask, open Settings > Connectivity > Bluetooth > Phone pairing > New Pairing on the dash",
    )
    // Opening this screen unlinked lists bikes straight away, no extra tap; never while the rider has Helianthus off.
    LaunchedEffect(Unit) {
        if (prefs.enabled && !linked && target == null && found.isEmpty() && DashService.hasBluetooth(ctx)) DashService.start(ctx, DashService.ACTION_DISCOVER)
    }
    fun needBluetooth(action: () -> Unit) = if (DashService.hasBluetooth(ctx)) action() else ctx.startActivity(appSettings(ctx))

    ScreenColumn {
        Glass(petals, Modifier.fillMaxWidth()) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(label ?: "No bike yet", style = T.Heading)
                    Text(when {
                        btName != null && linked -> "$btName, keys stored on phone"
                        btName != null -> btName!!
                        else -> "Pair once; it reconnects by itself after that"
                    }, style = T.Sub)
                }
                Text(when { linked -> "Connected"; awaiting -> "Check dash"; target != null && link == DashLink.State.IDLE -> "Waiting"; else -> linkLabel(link) },
                    style = T.Body.copy(fontSize = 13.sp, color = if (linked) C.OrangeText else C.Soft))
            }
        }

        // The dash is showing (or should show) its accept prompt: say so loudly.
        if (awaiting) Box(Modifier.fillMaxWidth().orangeGlass(16.dp).padding(16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Look at your dash", style = T.Button)
                Text("Accept Helianthus there to finish pairing. This happens once.", style = T.Body.copy(fontSize = 14.sp, color = C.OnOrange))
            }
        }

        // Linked for the first time: let the rider name the bike.
        if (linked && label == null) Glass(petals, Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Linked. What should we call this bike?", style = T.Body.copy(fontWeight = FontWeight.SemiBold))
                GlassField(petals, naming, "Duke 250, Svartpilen 401...") { naming = it.take(24) }
                OrangeButton("Save name", enabled = naming.isNotBlank()) {
                    prefs.bikeName = naming; prefs.bikeNameFor = dev.ktmdash.ble.DashLink.knownAddress(ctx); Live.bikeLabel.value = prefs.bikeName }
            }
        }

        if (!linked) {
            Column {
                SectionLabel("Pair a bike")
                GlassColumn(petals) {
                    steps.forEachIndexed { i, (title, body) ->
                        Box {
                            Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                                Text("${i + 1}", style = T.Body.copy(fontFamily = Saira, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, color = C.OrangeText),
                                    modifier = Modifier.width(32.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(title, style = T.Body)
                                    Text(body, style = T.Body.copy(fontSize = 13.sp, fontWeight = FontWeight.Normal, color = C.Muted, lineHeight = 19.sp))
                                }
                            }
                            if (i < steps.size - 1) Hairline(Modifier.align(Alignment.BottomCenter))
                        }
                    }
                }
            }

            OrangeButton(if (link == DashLink.State.SCANNING) "Searching..." else "Scan for bike", enabled = link != DashLink.State.SCANNING) {
                needBluetooth { prefs.enabled = true; DashService.start(ctx, DashService.ACTION_DISCOVER) }
            }
            problem?.let { Text(it, style = T.Sub.copy(color = C.OrangeText)) }

            val bikes = found.filter { it.likely }
            val others = found.filterNot { it.likely }
            if (found.isNotEmpty()) Column {
                SectionLabel(if (bikes.isNotEmpty()) "Your bike" else "No KTM dash found yet")
                GlassColumn(petals) {
                    val shown = bikes + if (showOthers || bikes.isEmpty()) others else emptyList()
                    shown.forEachIndexed { i, d ->
                        BikeRow(petals, d, busy = target == d.address, last = i == shown.size - 1 && (bikes.isEmpty() || showOthers || others.isEmpty())) {
                            needBluetooth {
                                prefs.enabled = true
                                ctx.startForegroundService(Intent(ctx, DashService::class.java)
                                    .setAction(DashService.ACTION_CONNECT).putExtra(DashService.EXTRA_ADDRESS, d.address))
                            }
                        }
                    }
                    if (bikes.isNotEmpty() && others.isNotEmpty() && !showOthers)
                        GlassRow("Show other Bluetooth devices", "${others.size} more, like earbuds. Only if your bike isn't listed", last = true, minHeight = 56.dp,
                            onClick = { showOthers = true }) { Chevron() }
                }
            }
        }

        GlassColumn(petals) {
            GlassRow("Dash symbol test", "Send every arrow and slot to check layout", minHeight = 60.dp,
                onClick = { DashService.start(ctx, DashService.ACTION_SYMBOL_TEST) }) { Chevron() }
            GlassRow("Connection log", "Export for debugging", last = label == null && btName == null, minHeight = 60.dp, onClick = {
                ctx.startActivity(Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Live.logText().ifEmpty { "No log yet." }),
                    "Connection log",
                ))
            }) { Chevron() }
            if (label != null || btName != null) GlassRow("Forget this bike", "Unlink and delete its keys from this phone", last = true, minHeight = 60.dp,
                onClick = { DashService.forget(ctx); Live.bikeLabel.value = null }) { Chevron() }
        }
    }
}

// ---------------------------------------------------------------- Settings

@Composable
fun SettingsScreen(petals: Backdrop, open: (Sub) -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(prefs.name) }
    val update by Live.update.collectAsState()
    var checking by remember { mutableStateOf(false) }
    var checked by remember { mutableStateOf(false) }

    ScreenColumn(18) {
        Column {
            SectionLabel("Your name on the dash")
            GlassField(petals, name, "Rider") { name = it.take(16); prefs.name = name }
        }
        GlassColumn(petals) {
            GlassRow("Dash layout", "What each slot shows, idle and while navigating", minHeight = 58.dp, onClick = { open(Sub.Layout) }) { Chevron() }
            GlassRow("Bike and pairing", minHeight = 54.dp, onClick = { open(Sub.Pairing) }) { Chevron() }
            GlassRow("Open-source licences", minHeight = 54.dp, last = true, onClick = { open(Sub.Licences) }) { Chevron() }
        }
        update?.let { UpdateCard(petals, it) } ?: GlassColumn(petals) {
            GlassRow("Version ${BuildConfig.VERSION_NAME}", when {
                checking -> "Checking..."
                checked -> "You have the latest build"
                else -> "Updates come from the GitHub release"
            }, last = true, minHeight = 58.dp, onClick = {
                checking = true
                scope.launch {
                    Live.update.value = withContext(Dispatchers.IO) { Updater.check() }
                    checking = false; checked = true
                }
            }) { Text("Check", style = T.Body.copy(color = C.OrangeText)) }
        }
    }
}

// ---------------------------------------------------------------- Licences

@Composable
fun LicencesScreen(petals: Backdrop) {
    val ctx = LocalContext.current
    val licences = listOf(
        Triple("KTM-Nav-GEN3", "Dash protocol and navigation parsing are adapted from this project.", "KTM-Nav-GEN3.txt"),
        Triple("Barlow, Saira, Bricolage Grotesque", "Fonts, SIL Open Font License 1.1.", "OFL.txt"),
        Triple("Google Navigation SDK", "Maps, routing and voice guidance on a ride.", "GoogleNavigationSDK-NOTICE.txt"),
    )
    ScreenColumn {
        for ((name, what, file) in licences) {
            val text = remember(file) { ctx.assets.open("licenses/$file").bufferedReader().use { it.readText() } }
            Glass(petals, Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(name, style = T.Body.copy(fontWeight = FontWeight.SemiBold))
                    Text(what, style = T.Sub)
                    Text(text, style = T.Body.copy(fontSize = 12.sp, fontWeight = FontWeight.Normal, color = C.Muted, lineHeight = 17.sp))
                }
            }
        }
    }
}

@Composable
fun GlassField(petals: Backdrop, value: String, placeholder: String, onChange: (String) -> Unit) {
    Glass(petals, Modifier.fillMaxWidth().border(1.dp, C.Field, RoundedCornerShape(14.dp)), corner = 14.dp) {
        Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(placeholder, style = T.Body.copy(fontSize = 16.sp, color = C.Faint))
            BasicTextField(value, onChange, singleLine = true, textStyle = T.Body.copy(fontSize = 16.sp),
                cursorBrush = SolidColor(C.Orange), modifier = Modifier.fillMaxWidth())
        }
    }
}

/** One device in the pairing list: the whole row and a clear Connect button both connect. */
@Composable
private fun BikeRow(petals: Backdrop, d: DashLink.Found, busy: Boolean, last: Boolean, onConnect: () -> Unit) {
    GlassRow(d.name, when {
        busy -> "Connecting. Keep the ignition on"
        d.bonded -> "Paired in Android"
        else -> "Nearby"
    }, last = last, minHeight = 64.dp,
        leading = { Ico(Icons.Buttons, if (d.likely) C.OrangeText else C.Muted) },
        onClick = if (busy) null else onConnect) {
        Box(
            Modifier.heightIn(min = 44.dp).then(if (busy) Modifier else Modifier.orangeGlass(12.dp))
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(if (busy) "Connecting..." else "Connect",
                style = if (busy) T.Body.copy(fontSize = 14.sp, color = C.OrangeText) else T.Button.copy(fontSize = 14.sp))
        }
    }
}
