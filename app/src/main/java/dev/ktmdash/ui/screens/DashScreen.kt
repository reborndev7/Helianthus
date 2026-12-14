package dev.ktmdash.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ktmdash.DashService
import dev.ktmdash.DashText
import dev.ktmdash.Live
import dev.ktmdash.Prefs
import dev.ktmdash.Sub
import dev.ktmdash.ble.BccuProtocol.TurnIcon
import dev.ktmdash.ble.DashFrame
import dev.ktmdash.ble.DashLink
import dev.ktmdash.ble.Slot
import dev.ktmdash.ui.Badge
import dev.ktmdash.ui.C
import dev.ktmdash.ui.Card
import dev.ktmdash.ui.CardTitle
import dev.ktmdash.ui.Field
import dev.ktmdash.ui.Icons
import dev.ktmdash.ui.LineRow
import dev.ktmdash.ui.Note
import dev.ktmdash.ui.Pill
import dev.ktmdash.ui.SwitchRow
import dev.ktmdash.ui.T
import dev.ktmdash.ui.TitleBar
import dev.ktmdash.ui.TurnGlyph
import dev.ktmdash.ui.darkGlass
import dev.ktmdash.ui.inset
import dev.ktmdash.ui.liquidPress
import dev.ktmdash.ui.orangeGlass
import dev.ktmdash.ui.paleGlass
import java.util.Calendar

/**
 * Everything the rider can change on the dash: what each of the five centre lines shows parked and
 * while riding a route (any item, or their own text), dimmed lines, the parked picture and face, the
 * cards that take turns, and where a caller's name goes. Colours and fonts are drawn by the dash
 * firmware, so they are not offered.
 */
@Composable
fun DashScreen(open: (Sub) -> Unit) {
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
    val link by Live.link.collectAsState()
    val live by Live.frame.collectAsState()
    val navigating by Live.navigating.collectAsState()
    var mode by rememberSaveable { mutableStateOf(if (link == DashLink.State.CONNECTED) Mode.NOW else Mode.NAV) }
    var idleIcon by remember { mutableStateOf(prefs.idleIcon) }
    var clock24 by remember { mutableStateOf(prefs.clock24) }
    var hellos by remember { mutableStateOf(prefs.hellos) }
    var cards by remember { mutableStateOf(prefs.cards) }
    var cardSeconds by remember { mutableStateOf(prefs.cardSeconds) }
    var iconOpen by remember { mutableStateOf(false) }
    var emote by remember { mutableStateOf(prefs.emote) }
    /** The line being changed; outlined on the picture. */
    var slot by remember { mutableStateOf(Slot.DISTANCE) }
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
        Mode.NOW -> live
        Mode.IDLE -> idle
        Mode.NAV -> DashText.guided(
            DashFrame(TurnIcon.QUITE_RIGHT, "400 m", "", "Outer Ring Road", "11:09", "12.4 km"),
            navLayout, sampleTrack, prefs.latinOnly,
            DashText.Phone(batteryPct = 87, unread = 2, clock = clock, trafficDelayS = 360.0, speedKmh = speed), navDim, navCustom,
        )
        Mode.CALL -> DashText.withCaller(idle, "Asha Rao", guiding = false, place = callPlace)
    }

    ScreenColumn {
        TitleBar("Your", "dash") {
            Row(Modifier.heightIn(min = 46.dp).liquidPress(corner = 23.dp) { open(Sub.Pairing) }.paleGlass(23.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Canvas(Modifier.size(8.dp)) { drawCircle(Color.White.copy(alpha = if (link == DashLink.State.CONNECTED) 1f else .45f)) }
                Text(linkLabel(link), style = T.Body.copy(fontSize = 15.sp))
            }
        }
        DashBezel(preview, highlight = slot.takeIf { mode == Mode.NAV || mode == Mode.IDLE })
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (m in Mode.entries) Pill(m.label, m == mode, role = Role.Tab) { mode = m }
        }

        when (mode) {
            Mode.NOW -> Card {
                LineRow(Icons.Dash, when {
                    link != DashLink.State.CONNECTED -> "Not linked"
                    navigating -> "Guiding you"
                    else -> "Parked layout"
                }, "This exact text is what the dash shows right now.", hot = link == DashLink.State.CONNECTED)
            }
            Mode.NAV -> {
                Lines(slot, { slot = it }, DashText.NavItem.entries, { it.label }, DashText.NavItem.CUSTOM, navLayout, navDim, navCustom,
                    onPick = { item -> navLayout = navLayout + (slot to item); prefs.navLayout = navLayout; changed() },
                    onDim = { navDim = if (slot in navDim) navDim - slot else navDim + slot; prefs.navDim = navDim; changed() },
                    onText = { t -> navCustom = navCustom + (slot to t.take(Prefs.CUSTOM_MAX)); prefs.navCustom = navCustom; changed() })
                Note("Sample road, music and traffic. Traffic comes from routes started in Helianthus; with guidance from another app it shows the turn instead.")
            }
            Mode.IDLE -> {
                Lines(slot, { slot = it }, DashText.Item.entries, { it.label }, DashText.Item.CUSTOM, layout, dim, custom,
                    onPick = { item -> layout = layout + (slot to item); prefs.layout = layout; changed() },
                    onDim = { dim = if (slot in dim) dim - slot else dim + slot; prefs.dim = dim; changed() },
                    onText = { t -> custom = custom + (slot to t.take(Prefs.CUSTOM_MAX)); prefs.custom = custom; changed() })
                Card(gap = 10.dp) {
                    CardTitle("Picture")
                    val more = TurnIcon.entries.drop(2).filter { it !in DashText.CALM_ICONS }
                    Pictures(DashText.CALM_ICONS + (idleIcon?.takeIf { it in more } ?: TurnIcon.GO_STRAIGHT), idleIcon, none = true) { idleIcon = it; prefs.idleIcon = it; changed() }
                    LineRow(null, idleIcon?.let(DashText::iconName) ?: "No picture", if (idleIcon == null) "The dash shows the centre lines only beside a picture: the panel stays empty."
                        else "Any of the dash's ${TurnIcon.entries.size - 2} pictures, beside the text", value = if (iconOpen) "Hide" else "All of them", onClick = { iconOpen = !iconOpen })
                    AnimatedVisibility(iconOpen) { Pictures(more, idleIcon, none = false) { idleIcon = it; prefs.idleIcon = it; changed() } }
                }
                Card(gap = 10.dp) {
                    CardTitle("Face on the dash")
                    Choices(DashText.EMOTES, emote.ifEmpty { "(^_^)" }, { it }) { emote = if (it == "(^_^)") "" else it; prefs.emote = emote; changed() }
                    Field(emote, "Or type your own, 8 characters") { emote = it.take(8); prefs.emote = emote; changed() }
                    val cant = prefs.latinOnly && DashText.hasUndrawable(emote)
                    Text(when {
                        cant -> "The dash font has keyboard characters only, so emoji show as \"?\". Use a text face instead."
                        DashText.Item.EMOTE !in layout.values -> "Not on the dash yet: set a line above to Emote."
                        else -> "Keyboard characters only: the dash font can't draw emoji. The default (^_^) turns to \\m/ past 100 km."
                    }, style = T.Sub.copy(color = if (cant) C.OrangeText else C.Soft), modifier = Modifier.padding(horizontal = 4.dp))
                }
                Card {
                    CardTitle(if (cards.isEmpty()) "Cards that take turns" else "Cards that take turns, $cardSeconds s each")
                    LineRow(null, "Your layout", "Always in the mix, and first after linking")
                    for (c in DashText.Card.entries.drop(1)) SwitchRow(c.label.substringBefore(", while"), when (c) {
                        DashText.Card.CLOCK -> "Big clock, greeting on top"
                        DashText.Card.MUSIC -> "Only while music plays"
                        else -> "Speed, trip, battery, unread"
                    }, c in cards) { on -> cards = if (on) cards + c else cards - c; prefs.cards = cards; changed() }
                    Text("Each shows for", style = T.Sub, modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 8.dp))
                    Choices(listOf(5, 10, 20, 30), cardSeconds, { "$it s" }) { cardSeconds = it; prefs.cardSeconds = it; changed() }
                }
                Card {
                    CardTitle("Hello and clock")
                    SwitchRow("Greeting on connect", "\"${DashText.greeting(19, prefs.name)}\" for 5 s, on the greeting line", greet) { greet = it; prefs.greet = it; changed() }
                    SwitchRow("Hello in many languages", if (prefs.latinOnly) "Hello, Hola, Bonjour... ${DashText.HELLO_SECONDS} s each. Hindi and Bengali join with Plain letters off"
                        else "Hello, नमस्ते, নমস্কার, Hola... ${DashText.HELLO_SECONDS} s each, on the greeting line", hellos) { hellos = it; prefs.hellos = it; changed() }
                    SwitchRow("24-hour clock", if (clock24) "19:42" else "7:42 pm", clock24) { clock24 = it; prefs.clock24 = it; changed() }
                }
            }
            Mode.CALL -> Card(gap = 10.dp) {
                CardTitle("Caller's name goes on")
                Choices(DashText.CallPlace.entries, callPlace, { it.label }) { callPlace = it; prefs.callPlace = it; changed() }
                Text("Automatic: the top line when parked, line 3 while riding a route. It is always on the banner too.", style = T.Sub, modifier = Modifier.padding(horizontal = 4.dp))
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Door(Icons.Messages, "Messages, calls", "${prefs.allowed.size} apps", Modifier.weight(1f)) { open(Sub.Messages) }
            Door(Icons.Buttons, "Handlebar", if (prefs.buttonsOn) "Music" else "Off", Modifier.weight(1f)) { open(Sub.Handlebar) }
        }
        Note("Colours, fonts and the dash background come from the bike's firmware and can't be changed from a phone; day and night themes are set on the bike. " +
            "Dimmed lines use the dash's half visibility: check them with the symbol test in Settings.")
    }
}

private enum class Mode(val label: String) { NOW("Now"), NAV("Riding"), IDLE("Parked"), CALL("On a call") }

/** The five lines of one layout; under them, everything the chosen line can show. */
@Composable
private fun <I> Lines(
    slot: Slot, onSlot: (Slot) -> Unit, items: List<I>, label: (I) -> String, customItem: I,
    layout: Map<Slot, I>, dim: Set<Slot>, custom: Map<Slot, String>,
    onPick: (I) -> Unit, onDim: () -> Unit, onText: (String) -> Unit,
) {
    Card {
        CardTitle("Tap a line to change it")
        for (s in Slot.ON_DASH) {
            val item = layout.getValue(s)
            val on = s == slot
            Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).liquidPress(role = Role.RadioButton, corner = 25.dp) { onSlot(s) }.semantics { selected = on }
                .then(if (on) Modifier.inset(25.dp) else Modifier).padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val w = if (on) FontWeight.SemiBold else FontWeight.Normal
                Text(s.where.substringAfter(". ") + if (s in dim) ", dimmed" else "", style = T.Body.copy(fontSize = 16.sp, fontWeight = w))
                Text(if (item == customItem) custom[s].orEmpty().ifEmpty { label(item) } else label(item), style = T.Body.copy(fontSize = 16.sp, fontWeight = w), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f))
            }
        }
    }
    val item = layout.getValue(slot)
    Card(gap = 10.dp) {
        CardTitle("This line shows")
        Choices(items, item, label, onPick)
        if (item == customItem) Field(custom[slot].orEmpty(), "Your text; past ${slot.max} characters it scrolls", onChange = onText)
        SwitchRow("Dim this line", "Holds ${slot.max} characters", slot in dim) { onDim() }
    }
}

/** Every option as a pill, the chosen one white. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <I> Choices(items: List<I>, value: I, label: (I) -> String, onPick: (I) -> Unit) =
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (i in items) Pill(label(i), i == value, role = Role.RadioButton) { onPick(i) }
    }

/** The dash's own pictures as tiles. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Pictures(icons: List<TurnIcon>, value: TurnIcon?, none: Boolean, onPick: (TurnIcon?) -> Unit) =
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        for (i in icons + if (none) listOf(null) else emptyList()) Box(
            Modifier.size(60.dp).liquidPress(role = Role.RadioButton, corner = 20.dp) { onPick(i) }.then(if (i == value) Modifier.orangeGlass(20.dp) else Modifier.inset(20.dp))
                .semantics { selected = i == value; contentDescription = i?.let(DashText::iconName) ?: "No picture" },
            contentAlignment = Alignment.Center,
        ) { if (i != null) TurnGlyph(i, C.Text, 34.dp) else Text("None", style = T.Sub.copy(color = C.Text)) }
    }

@Composable
private fun Door(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, value: String, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier.heightIn(min = 124.dp).liquidPress(corner = 30.dp, onClick = onClick).darkGlass(30.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
) {
    Badge(icon, hot = true)
    Column { Text(title, style = T.Body); Text(value, style = T.Sub) }
}
