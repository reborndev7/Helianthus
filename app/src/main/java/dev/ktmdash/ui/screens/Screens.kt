package dev.ktmdash.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.ktmdash.BuildConfig
import dev.ktmdash.DashService
import dev.ktmdash.DashText
import dev.ktmdash.Live
import dev.ktmdash.Prefs
import dev.ktmdash.R
import dev.ktmdash.Sub
import dev.ktmdash.Updater
import dev.ktmdash.ble.BccuProtocol.NotificationIcon
import dev.ktmdash.ble.BccuProtocol.TurnIcon
import dev.ktmdash.ble.DashFrame
import dev.ktmdash.ble.DashLink
import dev.ktmdash.ble.Slot
import dev.ktmdash.ui.C
import dev.ktmdash.ui.Card
import dev.ktmdash.ui.CardTitle
import dev.ktmdash.ui.Duke
import dev.ktmdash.ui.Field
import dev.ktmdash.ui.Ico
import dev.ktmdash.ui.Icons
import dev.ktmdash.ui.LineRow
import dev.ktmdash.ui.Note
import dev.ktmdash.ui.OrangeButton
import dev.ktmdash.ui.Saira
import dev.ktmdash.ui.SwitchRow
import dev.ktmdash.ui.T
import dev.ktmdash.ui.TitleBar
import dev.ktmdash.ui.TurnGlyph
import dev.ktmdash.ui.WhiteButton
import dev.ktmdash.ui.darkGlass
import dev.ktmdash.ui.fadeUnderStatusBar
import dev.ktmdash.ui.inset
import dev.ktmdash.ui.liquidPress
import dev.ktmdash.ui.orangeGlass
import dev.ktmdash.ui.paleGlass
import dev.ktmdash.ui.twoTone
import dev.ktmdash.ui.white
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Scrolling screen body; bottom room for the floating tab bar. */
@Composable
fun ScreenColumn(gap: Int = 14, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().fadeUnderStatusBar().verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().imePadding()
        .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 112.dp),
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

/** A newer build is on the release page: what changed, and one tap to download and install it here. */
@Composable
fun UpdateCard(u: Updater.Update) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf(-1f) }
    var problem by remember { mutableStateOf<String?>(null) }
    val downloading = progress >= 0f
    Column(Modifier.fillMaxWidth().orangeGlass(30.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Build ${u.versionCode - 200} is ready", style = T.Title.copy(fontSize = 24.sp, fontWeight = FontWeight.SemiBold))
                Text("You're on ${BuildConfig.VERSION_NAME}", style = T.Sub.copy(color = C.Text))
            }
            Ico(Icons.Update, C.Text, 30.dp)
        }
        if (u.notes.isNotEmpty()) Text(u.notes, style = T.Sub.copy(fontSize = 15.sp, lineHeight = 21.sp, color = C.Text), modifier = Modifier.padding(horizontal = 4.dp))
        if (downloading) Canvas(Modifier.fillMaxWidth().height(6.dp)) {
            drawRoundRect(Color.White.copy(alpha = .3f), cornerRadius = CornerRadius(3.dp.toPx()))
            drawRoundRect(Color.White, size = Size(size.width * progress.coerceIn(0f, 1f), size.height), cornerRadius = CornerRadius(3.dp.toPx()))
        }
        problem?.let { Text(it, style = T.Body.copy(fontSize = 15.sp), modifier = Modifier.padding(horizontal = 4.dp)) }
        WhiteButton(
            when {
                downloading -> "Downloading ${(progress * 100).toInt()}%"
                problem != null -> "Try again"
                else -> "Download and install"
            },
            Modifier.fillMaxWidth(), enabled = !downloading, height = 58.dp,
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

fun appSettings(ctx: android.content.Context) =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", ctx.packageName, null))

/**
 * Replica of the 250 Duke Gen 3 TFT: an empty dash frame (res/drawable-nodpi/dash_frame, made from
 * field photos 2026-12-09) with the app's own parts drawn live where the dash draws them: turn
 * picture, then one white column, Road (small), Distance (big, bold), Info, flag + ETA, Remaining.
 * Positions are pixels of the original 1447x1087 frame; the image is cropped to rows 140-740 (the empty info tiles cut off). [highlight] outlines the slot being edited.
 */
@Composable
fun DashPreview(f: DashFrame, highlight: Slot? = null, banner: String? = null) {
    BoxWithConstraints(
        Modifier.fillMaxWidth().aspectRatio(1447f / 600f).clip(RoundedCornerShape(22.dp)).background(Color.Black),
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
        // A message runs along the top, beside the clock.
        if (banner != null) Row(Modifier.padding(top = h * .07f).offset(x = w * .255f).width(w * .70f).height(h * .25f).clip(RoundedCornerShape(8.dp)).background(C.Route).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Ico(Icons.Messages, C.Ink, 17.dp)
            Text(banner, style = saira.copy(color = C.Ink, fontWeight = FontWeight.SemiBold, fontSize = sp(62f), lineHeight = sp(64f)), maxLines = 1)
        }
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

/** The replica in the dash's black surround. */
@Composable
fun DashBezel(f: DashFrame, highlight: Slot? = null, banner: String? = null) = Box(Modifier.fillMaxWidth().drawBehind {
    val r = CornerRadius(30.dp.toPx())
    drawRoundRect(Color(0xFF050606), cornerRadius = r)
    drawRoundRect(Color(0xFF2D302F), cornerRadius = r, style = Stroke(2.dp.toPx()))
}.padding(10.dp)) { DashPreview(f, highlight, banner) }

// ---------------------------------------------------------------- Messages

@Composable
fun MessagesScreen(onBack: () -> Unit, open: (Sub) -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var allowed by remember { mutableStateOf(prefs.allowed) }
    var senderOnly by remember { mutableStateOf(prefs.senderOnlyMoving) }
    var latin by remember { mutableStateOf(prefs.latinOnly) }
    val last by Live.lastMessage.collectAsState()
    val (sender, text) = last ?: ("Sender" to "message")
    val banner = DashText.banner(sender, text, 0, senderOnly, latin)
    val moving = DashText.banner(sender, text, 40, senderOnly, latin)

    val frame by Live.frame.collectAsState()
    var icon by remember { mutableStateOf(prefs.bannerIcon) }
    var iconOpen by remember { mutableStateOf(false) }
    var bannerSeconds by remember { mutableStateOf(prefs.bannerSeconds) }
    var callPlace by remember { mutableStateOf(prefs.callPlace) }
    var callOpen by remember { mutableStateOf(false) }

    ScreenColumn {
        TitleBar("Messages", "and calls", onBack)
        DashBezel(if (frame.icon != null) frame else SAMPLE, banner = banner)
        Note("${banner.length} of ${DashText.BANNER_MAX} characters, longer text is cut." + (if (moving != banner) " While moving: \"$moving\"." else "") +
            " A caller's name stays up for the whole call.")
        Card {
            CardTitle("Show messages from")
            for ((pkg, label) in Prefs.APPS) SwitchRow(label, if (pkg == Prefs.TEAMS || label == "WhatsApp") "Messages and calls" else "Messages", pkg in allowed) { on ->
                allowed = if (on) allowed + pkg else allowed - pkg; prefs.allowed = allowed
            }
        }
        Card {
            CardTitle("While riding")
            SwitchRow("Sender only while moving", "Above ${DashText.MOVING_KMH} km/h, when the line would be cut", senderOnly) { senderOnly = it; prefs.senderOnlyMoving = it }
            SwitchRow("Plain letters only", "Until the dash font is tested", latin) { latin = it; prefs.latinOnly = it }
        }
        Card {
            CardTitle("Message banner")
            LineRow(Icons.Messages, "Picture beside it", bannerName(icon), value = if (iconOpen) "Hide" else "Change", onClick = { iconOpen = !iconOpen })
            androidx.compose.animation.AnimatedVisibility(iconOpen) {
                Choices(NotificationIcon.entries.filter { it != NotificationIcon.UNKNOWN }, icon, ::bannerName) { icon = it; prefs.bannerIcon = it }
            }
            Text("Seconds it stays up", style = T.Body, modifier = Modifier.padding(start = 4.dp, top = 10.dp, bottom = 8.dp))
            Field(if (bannerSeconds > 0) bannerSeconds.toString() else "", "Seconds, 1 to 600") { t ->
                bannerSeconds = t.filter(Char::isDigit).take(3).toIntOrNull()?.coerceIn(0, 600) ?: 0
                if (bannerSeconds > 0) prefs.bannerSeconds = bannerSeconds
            }
        }
        Card {
            CardTitle("Calls")
            LineRow(Icons.Phone, "Caller's name", "Phone, WhatsApp and Teams. Now: ${callPlace.label}", value = if (callOpen) "Hide" else "Change", onClick = { callOpen = !callOpen })
            androidx.compose.animation.AnimatedVisibility(callOpen) {
                Choices(DashText.CallPlace.entries, callPlace, { it.label }) { callPlace = it; prefs.callPlace = it; DashService.poke(ctx, DashService.ACTION_RELOAD) }
            }
            LineRow(Icons.Buttons, "SET answers, BACK declines", "From the handlebar", hot = true, chevron = true, onClick = { open(Sub.Handlebar) })
        }
    }
}

/** What the dash might show, for previews while nothing is linked. */
internal val SAMPLE = DashFrame(TurnIcon.PASS_STATION, "7:42 pm", "Trip 7 km", "Good evening", "", "(^_^)")

internal fun bannerName(i: NotificationIcon) = when (i) {
    NotificationIcon.INFORMATION -> "Info"
    NotificationIcon.WARNING -> "Warning"
    NotificationIcon.NOTIFICATION_WAYPOINT -> "Flag"
    NotificationIcon.SPEED -> "Speed"
    NotificationIcon.NOTIFICATION_REROUTING -> "Rerouting"
    NotificationIcon.TARGET_REACHED -> "Destination"
    NotificationIcon.GPS_LOST -> "GPS lost"
    NotificationIcon.UNKNOWN -> "None"
}

// ---------------------------------------------------------------- Handlebar

@Composable
fun HandlebarScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var on by remember { mutableStateOf(prefs.buttonsOn) }
    Box(Modifier.fillMaxSize()) {
        // The bike's own handlebar behind the title, fading into the mist.
        BoxWithConstraints(Modifier.fillMaxWidth().height(400.dp).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; clip = true }.fadeBottom()) {
            Duke(maxWidth * 2.3f, Modifier.offset(x = -(maxWidth * .49f), y = (-30).dp))
        }
        ScreenColumn {
            TitleBar("Handlebar", "buttons", onBack)
            Spacer(Modifier.height(180.dp))
            Segmented(listOf("Music" to true, "Off" to false), on) { on = it; prefs.buttonsOn = it }
            Card(gap = 12.dp) {
                HandleKey("UP", "Next track", "Twice: volume up", on)
                HandleKey("DOWN", "Previous track", "Twice: volume down", on)
                HandleKey("SET", "Play or pause", "On a call: answer", on)
                HandleKey("BACK", "Clear the message", "On a call: decline or hang up", on)
            }
            Note("Calls work whichever mode is on. Buttons reach Helianthus only while the dash is linked; the dash's own menu still works as usual.")
        }
    }
}

private fun Modifier.fadeBottom() = drawWithContent {
    drawContent()
    drawRect(Brush.verticalGradient(.45f to Color.Black, .95f to Color.Transparent), blendMode = BlendMode.DstIn)
}

@Composable
private fun HandleKey(key: String, tap: String, also: String, on: Boolean) = Row(
    Modifier.fillMaxWidth().heightIn(min = 72.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Box(Modifier.size(78.dp, 62.dp).darkGlass(20.dp), contentAlignment = Alignment.Center) { Text(key, style = T.Label.copy(fontSize = 16.sp)) }
    Column {
        // Off stops the music keys only; calls keep theirs.
        Text(tap, style = T.Body.copy(fontSize = 19.sp), modifier = Modifier.alpha(if (on) 1f else .45f))
        Text(also, style = T.Sub, modifier = Modifier.alpha(if (on || also.startsWith("On a call")) 1f else .45f))
    }
}

/** Two or three choices in one pill, the orange one is on. */
@Composable
fun <V> Segmented(options: List<Pair<String, V>>, value: V, onPick: (V) -> Unit) = Row(Modifier.fillMaxWidth().darkGlass(30.dp).padding(5.dp)) {
    for ((label, v) in options) Box(
        Modifier.weight(1f).heightIn(min = 50.dp).liquidPress(role = Role.Tab, corner = 25.dp) { onPick(v) }
            .semantics { this.selected = v == value }.then(if (v == value) Modifier.orangeGlass(25.dp) else Modifier),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = T.Body.copy(fontWeight = if (v == value) FontWeight.SemiBold else FontWeight.Medium)) }
}

// ---------------------------------------------------------------- Pairing

@Composable
fun PairingScreen(onBack: () -> Unit) {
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
        if (awaiting) {
            // The dash is showing (or should show) its accept prompt: say so loudly.
            TitleBar("Look at", "your dash", onBack)
            PairingDash()
            Text(twoTone("Press accept.\n", "Just this once."), style = T.Title.copy(fontSize = 38.sp, lineHeight = 42.sp), modifier = Modifier.padding(horizontal = 4.dp))
            Note("Nothing showing? On the dash, open Settings, Connectivity, Bluetooth, Phone pairing, then New Pairing.")
        } else {
            if (linked || label != null) TitleBar("Your", "bike", onBack) else TitleBar("Pair your", "bike", onBack)
            BoxWithConstraints(Modifier.fillMaxWidth()) { val w = maxWidth; Box(Modifier.fillMaxWidth().height(w * .78f)) { Duke(w * 1.12f, Modifier.offset(x = -(w * .03f))) } }
        }

        Card(pale = true) {
            LineRow(Icons.Bike, label ?: "No bike yet", when {
                btName != null && linked -> "$btName, keys stored on phone"
                btName != null -> btName!!
                else -> "Pair once; it reconnects by itself after that"
            }, hot = linked, value = when { linked -> "Connected"; awaiting -> "Check dash"; target != null && link == DashLink.State.IDLE -> "Waiting"; else -> linkLabel(link) })
        }

        // Linked for the first time: let the rider name the bike.
        if (linked && label == null) Card(gap = 12.dp) {
            CardTitle("Linked. Now name your bike")
            Field(naming, "Duke 250, Svartpilen 401...") { naming = it.take(24) }
            OrangeButton("Save name", enabled = naming.isNotBlank()) {
                prefs.bikeName = naming; prefs.bikeNameFor = DashLink.knownAddress(ctx); Live.bikeLabel.value = prefs.bikeName }
        }

        if (!linked) {
            Card(gap = 12.dp) {
                steps.forEachIndexed { i, (title, body) ->
                    Row(Modifier.padding(horizontal = 2.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(Modifier.size(36.dp).then(if (i < 2) Modifier.orangeGlass(18.dp) else Modifier.inset(18.dp)), contentAlignment = Alignment.Center) { Text("${i + 1}", style = T.Label.copy(fontSize = 16.sp)) }
                        Column(Modifier.weight(1f)) { Text(title, style = T.Body); Text(body, style = T.Sub) }
                    }
                }
            }
            OrangeButton(if (link == DashLink.State.SCANNING) "Searching..." else "Scan for bike", enabled = link != DashLink.State.SCANNING) {
                needBluetooth { prefs.enabled = true; DashService.start(ctx, DashService.ACTION_DISCOVER) }
            }
            problem?.let { Text(it, style = T.Body.copy(color = C.OrangeText), modifier = Modifier.padding(horizontal = 4.dp)) }

            val bikes = found.filter { it.likely }
            val others = found.filterNot { it.likely }
            if (found.isNotEmpty()) Card(pale = true, gap = 6.dp) {
                CardTitle(if (bikes.isNotEmpty()) "Your bike" else "No KTM dash found yet")
                for (d in bikes + if (showOthers || bikes.isEmpty()) others else emptyList()) BikeRow(d, busy = target == d.address) {
                    needBluetooth {
                        prefs.enabled = true
                        ctx.startForegroundService(Intent(ctx, DashService::class.java)
                            .setAction(DashService.ACTION_CONNECT).putExtra(DashService.EXTRA_ADDRESS, d.address))
                    }
                }
                if (bikes.isNotEmpty() && others.isNotEmpty() && !showOthers)
                    LineRow(Icons.List, "Show other Bluetooth devices", "${others.size} more, like earbuds. Only if your bike isn't listed", chevron = true, onClick = { showOthers = true })
            }
        }

        Card {
            DashTools()
            if (label != null || btName != null) LineRow(Icons.Trash, "Forget this bike", "Unlink and delete its keys from this phone",
                onClick = { DashService.forget(ctx); Live.bikeLabel.value = null })
        }
    }
}

/** Checks for when something looks wrong on the dash. */
@Composable
private fun DashTools() {
    val ctx = LocalContext.current
    LineRow(Icons.Dash, "Dash symbol test", "Sends every arrow and line", chevron = true, onClick = { DashService.start(ctx, DashService.ACTION_SYMBOL_TEST) })
    LineRow(Icons.Log, "Connection log", "Export for debugging", chevron = true, onClick = {
        ctx.startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Live.logText().ifEmpty { "No log yet." }),
            "Connection log",
        ))
    })
}

/** The dash as it asks to pair: Decline on the left, Accept on the right. Laid out on a 358 x 222 board. */
@Composable
private fun PairingDash() = Box(Modifier.fillMaxWidth().drawBehind {
    val r = CornerRadius(30.dp.toPx())
    drawRoundRect(Brush.linearGradient(listOf(Color(0xFF34383A), Color(0xFF0D0E0F), Color(0xFF1B1E1F))), cornerRadius = r)
    drawRoundRect(Color.White.copy(alpha = .22f), cornerRadius = r, style = Stroke(1.dp.toPx()))
}.padding(10.dp).clearAndSetSemantics { contentDescription = "Your dash asking to pair with Helianthus, with Decline on the left and Accept on the right" }) {
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(358f / 222f).clip(RoundedCornerShape(10.dp)).background(Color.Black)) {
        val u = maxWidth / 358f
        val sp = with(LocalDensity.current) { { px: Float -> (u * px).toSp() } }
        val saira = T.Body.copy(fontFamily = Saira, color = Color.White)
        Image(painterResource(R.drawable.dash_pairing), null, Modifier.offset(u * 2, u * 2).size(u * 354, u * 210), contentScale = ContentScale.FillBounds)
        Canvas(Modifier.offset(u * 110, u * 94).size(u * 28, u * 40)) {
            val k = size.width / 24f
            drawPath(Path().apply { moveTo(4 * k, 10 * k); lineTo(19 * k, 24 * k); lineTo(11 * k, 31 * k); lineTo(11 * k, 3 * k); lineTo(19 * k, 10 * k); lineTo(4 * k, 24 * k) },
                Color.White, style = Stroke(2.8f * k, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        }
        Column(Modifier.offset(u * 150, u * 80)) {
            Text("Pair with", style = saira.copy(fontSize = sp(13f), lineHeight = sp(16f), fontWeight = FontWeight.Normal))
            Text("Helianthus", style = saira.copy(fontSize = sp(23f), lineHeight = sp(28f), fontWeight = FontWeight.Bold))
            Text("New phone", style = saira.copy(fontSize = sp(13f), lineHeight = sp(16f), fontWeight = FontWeight.Normal))
        }
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(u * 42).background(Brush.horizontalGradient(listOf(Color(0xFF2FA83F), Color(0xFF5BD56C))))) {
            Box(Modifier.width(u * 140).fillMaxHeight().drawBehind {
                drawPath(Path().apply { lineTo(size.width, 0f); lineTo(size.width * .92f, size.height / 2); lineTo(size.width, size.height); lineTo(0f, size.height); close() }, Color(0xFFD32B2B))
            }, contentAlignment = Alignment.Center) { Text("Decline", style = saira.copy(fontSize = sp(17f), fontWeight = FontWeight.Bold)) }
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) { Text("Accept", style = saira.copy(fontSize = sp(17f), fontWeight = FontWeight.Bold, color = Color(0xFF07150A))) }
        }
    }
}

/** One device in the pairing list: the whole row and a clear Connect button both connect. */
@Composable
private fun BikeRow(d: DashLink.Found, busy: Boolean, onConnect: () -> Unit) = LineRow(Icons.Bike, d.name, when {
    busy -> "Connecting. Keep the ignition on"
    d.bonded -> "Paired in Android"
    else -> "Nearby"
}, hot = d.likely, minHeight = 72.dp, value = if (busy) "Connecting..." else null, onClick = if (busy) null else onConnect,
    trailing = if (busy) null else { { WhiteButton("Connect", onClick = onConnect) } })

// ---------------------------------------------------------------- Settings

@Composable
fun SettingsScreen(open: (Sub) -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(prefs.name) }
    val update by Live.update.collectAsState()
    var checking by remember { mutableStateOf(false) }
    var checked by remember { mutableStateOf(false) }

    val link by Live.link.collectAsState()
    val bike by Live.bikeLabel.collectAsState()
    val tick = resumeTick()
    val listening = remember(tick) { ctx.packageName in NotificationManagerCompat.getEnabledListenerPackages(ctx) }
    val bluetooth = remember(tick) { DashService.hasBluetooth(ctx) }
    var on by remember(tick) { mutableStateOf(prefs.enabled) }

    ScreenColumn {
        TitleBar("Your", "settings")
        Column(Modifier.fillMaxWidth().liquidPress(corner = 30.dp) { open(Sub.Pairing) }.paleGlass(30.dp).padding(16.dp)) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val w = maxWidth * .62f
                Box(Modifier.align(Alignment.TopEnd).size(w, w * .72f)) { Duke(w) }
                Column(Modifier.padding(4.dp).width(maxWidth * .42f)) {
                    Text(bike?.let { b -> twoTone(b.substringBeforeLast(' ', ""), b.substringAfterLast(' ')) } ?: twoTone("Add your", "bike"), style = T.Title.copy(lineHeight = 34.sp), maxLines = 3)
                    Text(linkLabel(link), style = T.Sub.copy(color = C.Text), modifier = Modifier.padding(top = 6.dp))
                }
            }
            LineRow(Icons.Bike, "Bike and pairing", "Connect, rename or forget", hot = true, chevron = true)
        }
        Card {
            SwitchRow("Helianthus on", if (on) "Runs only while your bike is on" else "Off: nothing runs until you turn it on", on) { on = it; DashService.setEnabled(ctx, it) }
            StartWithBike(showDone = true) { it() }
        }
        Card(gap = 8.dp) {
            CardTitle("Your name on the dash")
            Field(name, "Rider") { name = it.take(16); prefs.name = name }
            Column { DashTools() }
        }
        update?.let { UpdateCard(it) } ?: Card {
            LineRow(Icons.Update, "Version ${BuildConfig.VERSION_NAME}", when {
                checking -> "Checking..."
                checked -> "You have the latest build"
                else -> "Updates come from the GitHub release"
            }, value = "Check", onClick = {
                checking = true
                scope.launch {
                    Live.update.value = withContext(Dispatchers.IO) { Updater.check() }
                    checking = false; checked = true
                }
            })
        }
        Card {
            LineRow(Icons.Bell, "Notification access", "For turns, messages and calls", hot = !listening, value = if (listening) "Allowed" else "Allow",
                onClick = { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) })
            LineRow(Icons.Dash, "Nearby devices", "To reach the dash", hot = !bluetooth, value = if (bluetooth) "Allowed" else "Allow", onClick = { ctx.startActivity(appSettings(ctx)) })
            LineRow(Icons.List, "Open-source licences", "Fonts, maps and code", chevron = true, onClick = { open(Sub.Licences) })
        }
    }
}

// ---------------------------------------------------------------- Licences

@Composable
fun LicencesScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val licences = listOf(
        Triple("KTM-Nav-GEN3", "Dash protocol and navigation parsing are adapted from this project.", "KTM-Nav-GEN3.txt"),
        Triple("Urbanist, Saira", "Fonts, SIL Open Font License 1.1.", "OFL.txt"),
        Triple("Google Navigation SDK", "Maps, routing and voice guidance on a ride.", "GoogleNavigationSDK-NOTICE.txt"),
    )
    ScreenColumn {
        TitleBar("Open-source", "licences", onBack)
        for ((name, what, file) in licences) {
            val text = remember(file) { ctx.assets.open("licenses/$file").bufferedReader().use { it.readText() } }
            Card(gap = 8.dp) {
                Text(name, style = T.Heading)
                Text(what, style = T.Sub)
                Text(text, style = T.Sub.copy(fontSize = 12.sp, lineHeight = 17.sp))
            }
        }
    }
}
