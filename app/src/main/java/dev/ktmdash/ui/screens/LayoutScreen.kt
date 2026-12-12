package dev.ktmdash.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ktmdash.DashService
import dev.ktmdash.DashText
import dev.ktmdash.Live
import dev.ktmdash.Prefs
import dev.ktmdash.ble.BccuProtocol.NotificationIcon
import dev.ktmdash.ble.BccuProtocol.TurnIcon
import dev.ktmdash.ble.DashFrame
import dev.ktmdash.ble.Slot
import dev.ktmdash.ui.Backdrop
import dev.ktmdash.ui.C
import dev.ktmdash.ui.Check
import dev.ktmdash.ui.CheckRow
import dev.ktmdash.ui.Glass
import dev.ktmdash.ui.GlassColumn
import dev.ktmdash.ui.GlassRow
import dev.ktmdash.ui.Hairline
import dev.ktmdash.ui.SectionLabel
import dev.ktmdash.ui.T
import dev.ktmdash.ui.liquidPress
import dev.ktmdash.ui.orangeGlass
import java.util.Calendar

/**
 * Everything the rider can change on the dash: what each of the five centre slots shows when
 * idle and while navigating (any item, or their own text), dimmed slots, the idle picture, where
 * a caller's name goes, and the banner's icon and duration. Colours and fonts are drawn by the
 * dash firmware, so they are not offered.
 */
@Composable
fun LayoutScreen(petals: Backdrop) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var layout by remember { mutableStateOf(prefs.layout) }
    var dim by remember { mutableStateOf(prefs.dim) }
    var custom by remember { mutableStateOf(prefs.custom) }
    var navLayout by remember { mutableStateOf(prefs.navLayout) }
    var navDim by remember { mutableStateOf(prefs.navDim) }
    var navCustom by remember { mutableStateOf(prefs.navCustom) }
    var callPlace by remember { mutableStateOf(prefs.callPlace) }
    var greet by remember { mutableStateOf(prefs.greet) }
    var icon by remember { mutableStateOf(prefs.bannerIcon) }
    var bannerSeconds by remember { mutableStateOf(prefs.bannerSeconds) }
    var mode by remember { mutableStateOf(Mode.IDLE) }
    var idleIcon by remember { mutableStateOf(prefs.idleIcon) }
    var clock24 by remember { mutableStateOf(prefs.clock24) }
    var hellos by remember { mutableStateOf(prefs.hellos) }
    var cards by remember { mutableStateOf(prefs.cards) }
    var cardSeconds by remember { mutableStateOf(prefs.cardSeconds) }
    var cardsOpen by remember { mutableStateOf(false) }
    var iconOpen by remember { mutableStateOf(false) }
    var emote by remember { mutableStateOf(prefs.emote) }
    var emoteOpen by remember { mutableStateOf(false) }
    var callOpen by remember { mutableStateOf(false) }
    var bannerOpen by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<Pair<Mode, Slot>?>(null) }
    val trip by Live.tripKm.collectAsState()
    val speed by Live.speedKmh.collectAsState()

    /** Save, and let the service redraw the dash now. */
    fun changed() = DashService.poke(ctx, DashService.ACTION_RELOAD)

    val sampleTrack = "Kesariya - Arijit Singh"
    val cal = Calendar.getInstance()
    val clock = "%d:%02d".format(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
    val idle = DashText.idle(DashText.Idle(
        hour = cal.get(Calendar.HOUR_OF_DAY), minute = cal.get(Calendar.MINUTE),
        day = cal.get(Calendar.DAY_OF_MONTH), month = cal.get(Calendar.MONTH),
        name = prefs.name, tripKm = trip, speedKmh = speed, batteryPct = 87, unread = 2, track = sampleTrack,
        title = "Kesariya", artist = "Arijit Singh",
        greet = greet, latinOnly = prefs.latinOnly, layout = layout, dim = dim, emote = emote, icon = idleIcon, custom = custom, clock24 = clock24, hellos = hellos,
    ))
    val preview = when (mode) {
        Mode.IDLE -> idle
        Mode.NAV -> DashText.guided(
            DashFrame(TurnIcon.QUITE_RIGHT, "400 m", "", "Outer Ring Road", "11:09", "12.4 km"),
            navLayout, sampleTrack, prefs.latinOnly,
            DashText.Phone(batteryPct = 87, unread = 2, clock = clock, trafficDelayS = 360.0, speedKmh = speed), navDim, navCustom,
        )
        Mode.CALL -> DashText.withCaller(idle, "Asha Rao", guiding = false, place = callPlace)

    }

    ScreenColumn {
        Glass(petals, Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Segmented(listOf("Idle" to Mode.IDLE, "Navigating" to Mode.NAV, "Call" to Mode.CALL), mode) { mode = it }
                DashPreview(preview, guidance = mode == Mode.NAV, highlight = open?.takeIf { it.first == mode }?.second)
                Text("Open a slot below and it's outlined here. Sample music, battery, messages, traffic and caller.",
                    style = T.Sub.copy(color = C.Faint))
            }
        }

        Column {
            SectionLabel("Idle screen, when no route is running")
            GlassColumn(petals) {
                SlotRows(petals, Mode.IDLE, DashText.Item.entries, { it.label }, DashText.Item.CUSTOM,
                    layout, dim, custom, open, { open = it },
                    onPick = { slot, item -> layout = layout + (slot to item); prefs.layout = layout; changed() },
                    onDim = { slot -> dim = if (slot in dim) dim - slot else dim + slot; prefs.dim = dim; changed() },
                    onText = { slot, t -> custom = custom + (slot to t.take(Prefs.CUSTOM_MAX)); prefs.custom = custom; changed() },
                    onMode = { mode = it },
                )
                GlassRow("Dash picture", "Any of the dash's ${TurnIcon.entries.size - 2} built-in icons, beside the text",
                    onClick = { iconOpen = !iconOpen }) {
                    Text(idleIcon?.let(DashText::iconName) ?: "No picture", style = T.Body.copy(fontSize = 13.sp, color = C.Soft), maxLines = 1)
                }
                AnimatedVisibility(iconOpen) {
                    Column(Modifier.padding(start = 16.dp, bottom = 8.dp)) {
                        val order = DashText.CALM_ICONS + TurnIcon.entries.drop(2).filter { it !in DashText.CALM_ICONS }
                        for (i in order) Choice(DashText.iconName(i) + if (i in DashText.CALM_ICONS) ", no arrow" else "", i == idleIcon) {
                            idleIcon = i; prefs.idleIcon = i; changed()
                        }
                        Choice("No picture, hides the text too", idleIcon == null) { idleIcon = null; prefs.idleIcon = null; changed() }
                        Text("The dash shows the centre lines only beside a picture. With no picture, the panel stays empty.",
                            style = T.Sub.copy(color = C.Faint, lineHeight = 17.sp), modifier = Modifier.padding(end = 16.dp, top = 4.dp))
                    }
                }
                Hairline()
                GlassRow("Emote", if (DashText.Item.EMOTE in layout.values) "The face in the Emote slot" else "Not on the dash yet: set a slot above to Emote", onClick = { emoteOpen = !emoteOpen }) {
                    Text(emote.ifEmpty { "(^_^)" }, style = T.Body.copy(fontSize = 13.sp, color = C.Soft), maxLines = 1)
                }
                AnimatedVisibility(emoteOpen) {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (row in DashText.EMOTES.chunked(4)) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (e in row) {
                                val sel = e == emote || (emote.isEmpty() && e == "(^_^)")
                                Box(
                                    Modifier.weight(1f).heightIn(min = 44.dp).liquidPress(role = Role.RadioButton) {
                                        emote = if (e == "(^_^)") "" else e; prefs.emote = emote; changed()
                                    }.then(if (sel) Modifier.orangeGlass(10.dp) else Modifier),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(e, maxLines = 1, style = if (sel) T.Button.copy(fontSize = 14.sp) else T.Body.copy(fontSize = 14.sp, color = C.Soft))
                                }
                            }
                        }
                        GlassField(petals, emote, "Or type your own, 8 characters") {
                            emote = it.take(8); prefs.emote = emote; changed()
                        }
                        Text(
                            if (prefs.latinOnly && DashText.hasUndrawable(emote))
                                "The dash font has keyboard characters only, so emoji show as \"?\". Use a text face instead."
                            else "Keyboard characters only: the dash font can't draw emoji. The default (^_^) turns to \\m/ past 100 km.",
                            style = T.Sub.copy(color = if (prefs.latinOnly && DashText.hasUndrawable(emote)) C.OrangeText else C.Faint, lineHeight = 17.sp),
                        )
                    }
                }
                Hairline()
                CheckRow("Greeting on connect", "\"${DashText.greeting(19, prefs.name)}\" for 5 s, where the greeting line is", greet) {
                    greet = it; prefs.greet = it; changed()
                }
                CheckRow("Hello in many languages", if (prefs.latinOnly) "Good evening, Hello, Hola, Bonjour... ${DashText.HELLO_SECONDS} s each. Hindi and Bengali join with Basic Latin off"
                    else "Good evening, Hello, नमस्ते, নমস্কার, Hola... ${DashText.HELLO_SECONDS} s each, on the greeting line", hellos) {
                    hellos = it; prefs.hellos = it; changed()
                }
                CheckRow("24-hour clock", if (clock24) "17:05" else "5:05 pm", clock24) { clock24 = it; prefs.clock24 = it; changed() }
                GlassRow("Rotate cards", if (cards.isEmpty()) "Off: your layout stays up"
                    else "Your layout, " + DashText.Card.entries.filter { it in cards }.joinToString(", ") { it.label.substringBefore(",").lowercase() } +
                        ", ${cardSeconds} s each",
                    last = !cardsOpen, onClick = { cardsOpen = !cardsOpen }) {
                    Text(if (cardsOpen) "Hide" else "Change", style = T.Body.copy(fontSize = 13.sp, color = C.OrangeText))
                }
                AnimatedVisibility(cardsOpen) {
                    Column(Modifier.padding(start = 16.dp, bottom = 8.dp)) {
                        for (c in DashText.Card.entries.drop(1)) Choice(c.label, c in cards, box = true) {
                            cards = if (c in cards) cards - c else cards + c; prefs.cards = cards; changed()
                        }
                        Text("Each card shows for", style = T.Sub.copy(color = C.Faint), modifier = Modifier.padding(top = 8.dp))
                        for (s in listOf(5, 10, 20, 30)) Choice("$s seconds", s == cardSeconds) { cardSeconds = s; prefs.cardSeconds = s; changed() }
                        Text("Your layout always comes first, and right after linking it stays up for the greeting. The picture above shows on every card.",
                            style = T.Sub.copy(color = C.Faint, lineHeight = 17.sp), modifier = Modifier.padding(end = 16.dp, top = 4.dp))
                    }
                }
            }
        }

        Column {
            SectionLabel("While navigating")
            GlassColumn(petals) {
                SlotRows(petals, Mode.NAV, DashText.NavItem.entries, { it.label }, DashText.NavItem.CUSTOM,
                    navLayout, navDim, navCustom, open, { open = it },
                    onPick = { slot, item -> navLayout = navLayout + (slot to item); prefs.navLayout = navLayout; changed() },
                    onDim = { slot -> navDim = if (slot in navDim) navDim - slot else navDim + slot; prefs.navDim = navDim; changed() },
                    onText = { slot, t -> navCustom = navCustom + (slot to t.take(Prefs.CUSTOM_MAX)); prefs.navCustom = navCustom; changed() },
                    last = true, onMode = { mode = it },
                )
            }
            Text("Traffic comes from routes started in Helianthus. With Google Maps guidance it shows the turn instead.",
                style = T.Sub.copy(color = C.Faint, lineHeight = 17.sp), modifier = Modifier.padding(top = 6.dp))
        }

        Column {
            SectionLabel("During a call")
            GlassColumn(petals) {
                GlassRow("Caller's name", "Automatic: top line when idle, line 3 while navigating. Also on the banner",
                    last = !callOpen, onClick = { callOpen = !callOpen }) {
                    Text(callPlace.label, style = T.Body.copy(fontSize = 13.sp, color = C.Soft), maxLines = 1)
                }
                AnimatedVisibility(callOpen) {
                    Column(Modifier.padding(start = 16.dp, bottom = 8.dp)) {
                        for (p in DashText.CallPlace.entries) Choice(p.label, p == callPlace) {
                            callPlace = p; prefs.callPlace = p; changed()
                        }
                    }
                }
            }
        }

        Column {
            SectionLabel("Message banner")
            GlassColumn(petals) {
                GlassRow("Icon", "Beside the 16-character banner", onClick = { bannerOpen = !bannerOpen }) {
                    Text(bannerName(icon), style = T.Body.copy(fontSize = 13.sp, color = C.Soft), maxLines = 1)
                }
                AnimatedVisibility(bannerOpen) {
                    Column(Modifier.padding(start = 16.dp, bottom = 8.dp)) {
                        for (i in NotificationIcon.entries.filter { it != NotificationIcon.UNKNOWN }) Choice(bannerName(i), i == icon) {
                            icon = i; prefs.bannerIcon = i
                        }
                    }
                }
                Hairline()
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Shown for", style = T.Body.copy(fontSize = 15.sp))
                    GlassField(petals, if (bannerSeconds > 0) bannerSeconds.toString() else "", "Seconds, 1 to 600") { t ->
                        bannerSeconds = t.filter(Char::isDigit).take(3).toIntOrNull()?.coerceIn(0, 600) ?: 0
                        if (bannerSeconds > 0) prefs.bannerSeconds = bannerSeconds
                    }
                    Text("A call's name stays up for the whole call.", style = T.Sub.copy(color = C.Faint))
                }
            }
        }

        Text(
            "Colours, fonts and the dash background come from the bike's firmware and can't be changed " +
                "from a phone; day and night themes are set on the bike. Dimmed slots use the dash's half " +
                "visibility: check them with the symbol test on the pairing screen.",
            style = T.Sub.copy(color = C.Faint, lineHeight = 18.sp),
        )
    }
}

private enum class Mode { IDLE, NAV, CALL }

/** The five slot rows of one layout: pick any item, type own text, dim. */
@Composable
private fun <I> SlotRows(
    petals: Backdrop, mode: Mode, items: List<I>, label: (I) -> String, customItem: I,
    layout: Map<Slot, I>, dim: Set<Slot>, custom: Map<Slot, String>,
    open: Pair<Mode, Slot>?, onOpen: (Pair<Mode, Slot>?) -> Unit,
    onPick: (Slot, I) -> Unit, onDim: (Slot) -> Unit, onText: (Slot, String) -> Unit, last: Boolean = false,
    onMode: (Mode) -> Unit = {},
) {
    for (slot in Slot.ON_DASH) {
        val item = layout.getValue(slot)
        val isOpen = open == (mode to slot)
        val shown = if (item == customItem) custom[slot].orEmpty().ifEmpty { label(item) } else label(item)
        GlassRow(slot.where, "${slot.max} characters" + if (slot in dim) ", dimmed" else "",
            last = last && slot == Slot.ON_DASH.last() && !isOpen,
            onClick = { onOpen(if (isOpen) null else mode to slot); onMode(mode) }) {
            Text(shown, style = T.Body.copy(fontSize = 13.sp, color = C.Soft), maxLines = 1)
        }
        AnimatedVisibility(isOpen) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
                for (choice in items) Choice(label(choice), choice == item) { onPick(slot, choice) }
                if (item == customItem) GlassField(petals, custom[slot].orEmpty(), "Your text; past ${slot.max} characters it scrolls") { onText(slot, it) }
                Choice("Dim this slot", slot in dim, box = true) { onDim(slot) }
            }
        }
        if (!(last && slot == Slot.ON_DASH.last())) Hairline()
    }
}

private fun bannerName(i: NotificationIcon) = when (i) {
    NotificationIcon.INFORMATION -> "Info"
    NotificationIcon.WARNING -> "Warning"
    NotificationIcon.NOTIFICATION_WAYPOINT -> "Flag"
    NotificationIcon.SPEED -> "Speed"
    NotificationIcon.NOTIFICATION_REROUTING -> "Rerouting"
    NotificationIcon.TARGET_REACHED -> "Destination"
    NotificationIcon.GPS_LOST -> "GPS lost"
    NotificationIcon.UNKNOWN -> "None"
}

/** One option inside an opened slot row. */
@Composable
private fun Choice(label: String, selected: Boolean, box: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).liquidPress(role = if (box) Role.Checkbox else Role.RadioButton, onClick = onClick)
            .padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = T.Body.copy(fontSize = 14.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) C.Text else C.Soft), modifier = Modifier.weight(1f))
        Check(selected) { onClick() }
    }
}

/** Glass segmented control with the orange lens on the chosen option. */
@Composable
fun <T> Segmented(options: List<Pair<String, T>>, value: T, inGlass: Boolean = false, onPick: (T) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((label, v) in options) {
            val sel = v == value
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).liquidPress(role = Role.Tab) { onPick(v) }
                    .then(if (sel) Modifier.orangeGlass(10.dp) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, maxLines = 1, style = if (sel) T.Button.copy(fontSize = 13.sp) else T.Body.copy(fontSize = 13.sp, color = C.Soft))
            }
        }
    }
}
