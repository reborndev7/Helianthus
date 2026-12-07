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
 * What the rider can change on the dash: which item fills each of the five slots on the
 * idle card, which slots are dimmed, what guidance shows, and the banner icon. Colours and
 * fonts are drawn by the dash firmware, so they are not offered.
 */
@Composable
fun LayoutScreen(petals: Backdrop) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var layout by remember { mutableStateOf(prefs.layout) }
    var dim by remember { mutableStateOf(prefs.dim) }
    var greet by remember { mutableStateOf(prefs.greet) }
    var info by remember { mutableStateOf(prefs.guidanceInfo) }
    var showEta by remember { mutableStateOf(prefs.showEta) }
    var showRemaining by remember { mutableStateOf(prefs.showRemaining) }
    var icon by remember { mutableStateOf(prefs.bannerIcon) }
    var navPreview by remember { mutableStateOf(false) }
    var idleIcon by remember { mutableStateOf(prefs.idleIcon) }
    var iconOpen by remember { mutableStateOf(false) }
    var emote by remember { mutableStateOf(prefs.emote) }
    var emoteOpen by remember { mutableStateOf(false) }
    var infoOpen by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<Slot?>(null) }
    val trip by Live.tripKm.collectAsState()
    val speed by Live.speedKmh.collectAsState()

    /** Save, and let the service redraw the dash now. */
    fun changed() = DashService.start(ctx, DashService.ACTION_RELOAD)

    val sampleTrack = "Kesariya - Arijit Singh"
    val cal = Calendar.getInstance()
    val clock = "%d:%02d".format(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
    val preview = if (navPreview) DashText.guided(
        DashFrame(TurnIcon.QUITE_RIGHT, "400 m", "", "Outer Ring Road", "11:09", "12.4 km"),
        info, showEta, showRemaining, sampleTrack, prefs.latinOnly,
        DashText.Phone(batteryPct = 87, unread = 2, clock = clock, trafficDelayS = 360.0),
    ) else DashText.idle(DashText.Idle(
        hour = cal.get(Calendar.HOUR_OF_DAY), minute = cal.get(Calendar.MINUTE),
        day = cal.get(Calendar.DAY_OF_MONTH), month = cal.get(Calendar.MONTH),
        name = prefs.name, tripKm = trip, speedKmh = speed, batteryPct = 87, unread = 2, track = sampleTrack,
        title = "Kesariya", artist = "Arijit Singh",
        greet = greet, latinOnly = prefs.latinOnly, layout = layout, dim = dim, emote = emote, icon = idleIcon,
    ))

    ScreenColumn {
        Glass(petals, Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Segmented(listOf("Idle" to false, "Navigating" to true), navPreview) { navPreview = it }
                DashPreview(preview, guidance = navPreview)
                Text("Sample music, battery, messages and traffic in the preview.", style = T.Sub.copy(color = C.Faint))
            }
        }

        Column {
            SectionLabel("Idle screen, when no route is running")
            GlassColumn(petals) {
                for (slot in Slot.entries) {
                    val item = layout.getValue(slot)
                    GlassRow(slot.label, "${slot.max} characters" + if (slot in dim) ", dimmed" else "",
                        onClick = { open = if (open == slot) null else slot }) {
                        Text(item.label, style = T.Body.copy(fontSize = 13.sp, color = C.Soft), maxLines = 1)
                    }
                    AnimatedVisibility(open == slot) {
                        Column(Modifier.padding(start = 16.dp, bottom = 8.dp)) {
                            for (choice in DashText.Item.entries) Choice(choice.label, choice == item) {
                                layout = layout + (slot to choice); prefs.layout = layout; changed()
                            }
                            Choice("Dim this slot", slot in dim, box = true) {
                                dim = if (slot in dim) dim - slot else dim + slot; prefs.dim = dim; changed()
                            }
                        }
                    }
                    Hairline()
                }
                GlassRow("Dash picture", "Any of the dash's ${TurnIcon.entries.size - 2} built-in icons, beside the text",
                    onClick = { iconOpen = !iconOpen }) {
                    Text(DashText.iconName(idleIcon), style = T.Body.copy(fontSize = 13.sp, color = C.Soft), maxLines = 1)
                }
                AnimatedVisibility(iconOpen) {
                    Column(Modifier.padding(start = 16.dp, bottom = 8.dp)) {
                        for (i in TurnIcon.entries.drop(2)) Choice(DashText.iconName(i), i == idleIcon) {
                            idleIcon = i; prefs.idleIcon = i; changed()
                        }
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
                CheckRow("Greeting on connect", "\"${DashText.greeting(19, prefs.name)}\" for 5 s, where the greeting line is", greet, last = true) {
                    greet = it; prefs.greet = it; changed()
                }
            }
        }

        Column {
            SectionLabel("While navigating")
            GlassColumn(petals) {
                GlassRow("Info slot", "Beside the distance to the turn", onClick = { infoOpen = !infoOpen }) {
                    Text(info.label, style = T.Body.copy(fontSize = 13.sp, color = C.Soft), maxLines = 1)
                }
                AnimatedVisibility(infoOpen) {
                    Column(Modifier.padding(start = 16.dp, bottom = 8.dp)) {
                        for (g in DashText.Guidance.entries) Choice(g.label, g == info) { info = g; prefs.guidanceInfo = g; changed() }
                        Text("Traffic comes from routes started in Helianthus. With Google Maps guidance it shows the turn instead.",
                            style = T.Sub.copy(color = C.Faint, lineHeight = 17.sp), modifier = Modifier.padding(end = 16.dp, top = 4.dp))
                    }
                }
                Hairline()
                CheckRow("Arrival time", "ETA slot", showEta) { showEta = it; prefs.showEta = it; changed() }
                CheckRow("Distance left", "Remaining slot", showRemaining, last = true) { showRemaining = it; prefs.showRemaining = it; changed() }
            }
        }

        Column {
            SectionLabel("Message banner icon")
            Glass(petals, Modifier.fillMaxWidth(), corner = 14.dp) {
                Box(Modifier.padding(4.dp)) {
                    Segmented(BANNER_ICONS, icon, inGlass = true) { icon = it; prefs.bannerIcon = it }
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

private val BANNER_ICONS = listOf(
    "Info" to NotificationIcon.INFORMATION, "Warning" to NotificationIcon.WARNING,
    "Flag" to NotificationIcon.NOTIFICATION_WAYPOINT, "Speed" to NotificationIcon.SPEED,
)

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
