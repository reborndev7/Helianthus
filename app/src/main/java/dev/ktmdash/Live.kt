package dev.ktmdash

import dev.ktmdash.ble.DashFrame
import dev.ktmdash.ble.DashLink
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Live state the service publishes and the screens read. Main thread writes. */
object Live {
    val link = MutableStateFlow(DashLink.State.IDLE)
    val bike = MutableStateFlow<String?>(null)
    val found = MutableStateFlow<List<DashLink.Found>>(emptyList())
    val problem = MutableStateFlow<String?>(null)
    /** Address being connected to now (pairing list shows it). */
    val target = MutableStateFlow<String?>(null)
    /** A first pairing is waiting for the rider to accept on the dash. */
    val awaitingDash = MutableStateFlow(false)
    /** The rider's name for the linked bike; null until they name it. */
    val bikeLabel = MutableStateFlow<String?>(null)
    val update = MutableStateFlow<Updater.Update?>(null)
    /** Exactly what the dash centre panel shows now. */
    val frame = MutableStateFlow(DashFrame())
    val navigating = MutableStateFlow(false)
    val speedKmh = MutableStateFlow(0)
    val tripKm = MutableStateFlow(0)
    val lastMessage = MutableStateFlow<Pair<String, String>?>(null)
    /** Messages from forwarded apps still in the notification shade. */
    val unread = MutableStateFlow(0)
    /** In-app route being ridden, its live progress, and the rider's last GPS fix. */
    val route = MutableStateFlow<dev.ktmdash.nav.Route?>(null)
    val guide = MutableStateFlow<dev.ktmdash.nav.Guide.State?>(null)
    val here = MutableStateFlow<dev.ktmdash.nav.LatLon?>(null)
    /** Set while a route is being fetched or re-fetched; a short reason when it failed. */
    val routeNote = MutableStateFlow<String?>(null)
    /** Google Navigation is guiding the ride (its own map and voice); [route] stays null then. */
    val googleRide = MutableStateFlow(false)
    /** The running route before the rider's dash layout is applied: next turn, arrival, distance left. */
    val nav = MutableStateFlow<DashFrame?>(null)
    /** Turns still ahead on a Google ride, the next one first; in-app routes carry their own in [route]. */
    val stepsAhead = MutableStateFlow<List<dev.ktmdash.nav.Step>>(emptyList())
    /** The Navigate map fills the whole screen, title and tab bar hidden. */
    val mapFullscreen = MutableStateFlow(false)

    private val lines = ArrayDeque<String>()
    private val time = SimpleDateFormat("HH:mm:ss", Locale.US)

    /** Connection log for the Pairing screen's export; last 300 lines, memory only. */
    @Synchronized fun log(s: String) {
        lines.addLast("${time.format(Date())} $s")
        while (lines.size > 300) lines.removeFirst()
    }

    @Synchronized fun logText() = lines.joinToString("\n")
}
