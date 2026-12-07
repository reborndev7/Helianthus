package dev.ktmdash

import dev.ktmdash.ble.BccuProtocol
import dev.ktmdash.ble.DashFrame
import dev.ktmdash.ble.Slot
import dev.ktmdash.nav.NavParse

/**
 * What the dash shows when no route is running, and the 16-character message banner.
 * Pure logic, no Android, so it runs as a JVM unit test.
 */
object DashText {
    const val BANNER_MAX = 16

    /** Above this speed (km/h) a long message shows its sender only. */
    const val MOVING_KMH = 5

    /** Greeting holds for this long after the dash links. */
    const val GREET_WINDOW_MS = 5_000L

    /** What an idle-card slot can show. */
    enum class Item(val label: String) {
        OFF("Nothing"), CLOCK("Clock"), DATE("Date"), TRIP("Trip distance"), SPEED("Speed"),
        BATTERY("Phone battery"), MESSAGES("Unread messages"), RIDER("Greeting, then music, then name"), NAME("Your name"),
        MUSIC("Now playing"), SONG("Song title"), ARTIST("Artist"), EMOTE("Emote"),
    }

    /**
     * Emotes the dash can draw. Its font has plain keyboard characters only (emoji arrive as
     * "?"), so these are text faces. All fit the 8-character ETA and Remaining slots.
     */
    val EMOTES = listOf("(^_^)", "\\m/", "\\o/", "(-_-)", "<3", ":)", ";)", "B-)", "(o_O)", ">:)", "^_^v", "(>_<)")

    /** True when [s] has characters the dash can't draw (emoji, accents) while Latin-only is on. */
    fun hasUndrawable(s: String) = s.any { it.code !in 32..126 }

    /** The canvas layout: clock, trip, greeting line, spare, emote. */
    val DEFAULT_LAYOUT = mapOf(
        Slot.DISTANCE to Item.CLOCK, Slot.INFO to Item.TRIP, Slot.ROAD to Item.RIDER,
        Slot.ETA to Item.OFF, Slot.REMAINING to Item.EMOTE,
    )

    data class Idle(
        val hour: Int, val minute: Int,
        val name: String,
        val day: Int = 1, val month: Int = 0,
        val sinceLinkMs: Long = Long.MAX_VALUE,
        val tripKm: Int = 0,
        val speedKmh: Int = 0,
        val batteryPct: Int? = null,
        val unread: Int = 0,
        val track: String? = null,
        /** The playing song split in two; [track] is "title - artist". */
        val title: String? = null,
        val artist: String? = null,
        val greet: Boolean = true,
        val latinOnly: Boolean = true,
        val layout: Map<Slot, Item> = DEFAULT_LAYOUT,
        val dim: Set<Slot> = emptySet(),
        val emote: String = "",
        val icon: BccuProtocol.TurnIcon = BccuProtocol.TurnIcon.PASS_STATION,
    )

    fun greeting(hour: Int, name: String): String {
        val part = when (hour) {
            in 0..4 -> "Ride safe"
            in 5..11 -> "Good morning"
            in 12..16 -> "Good afternoon"
            else -> "Good evening"
        }
        return "$part, ${name.trim().ifEmpty { "Rider" }}"
    }

    fun emote(tripKm: Int) = if (tripKm >= 100) "\\m/" else "(^_^)"

    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    /** The text [item] puts in a slot holding [max] characters; a label is added when it fits. */
    fun value(item: Item, i: Idle, max: Int): String {
        fun labelled(label: String, v: String) = "$label $v".takeIf { it.length <= max } ?: v
        val name = i.name.trim().ifEmpty { "Rider" }
        return when (item) {
            Item.OFF -> ""
            Item.CLOCK -> "%d:%02d".format(i.hour, i.minute)
            Item.DATE -> "%02d %s".format(i.day, MONTHS[i.month.coerceIn(0, 11)])
            Item.TRIP -> labelled("Trip", "${i.tripKm} km")
            Item.SPEED -> "${i.speedKmh} km/h"
            Item.BATTERY -> i.batteryPct?.let { labelled("Phone", "$it%") }.orEmpty()
            Item.MESSAGES -> unread(i.unread, max)
            Item.RIDER -> when {
                i.greet && i.sinceLinkMs < GREET_WINDOW_MS -> greeting(i.hour, name)
                // Another slot already has the song: this one carries the artist instead of repeating it.
                splitMusic(i) && !i.artist.isNullOrBlank() -> i.artist
                !i.track.isNullOrBlank() -> i.track
                else -> name
            }
            Item.NAME -> name
            Item.MUSIC -> (if (splitMusic(i)) i.title?.ifBlank { null } else null) ?: i.track.orEmpty()
            Item.SONG -> i.title?.ifBlank { null } ?: i.track.orEmpty()
            Item.ARTIST -> i.artist.orEmpty()
            Item.EMOTE -> i.emote.trim().ifEmpty { emote(i.tripKm) }
        }
    }

    /** Song in one slot and the greeting line (or Artist) in another: title above, artist below, never twice. */
    private fun splitMusic(i: Idle): Boolean {
        val items = i.layout.values
        return (Item.MUSIC in items || Item.SONG in items) && (Item.RIDER in items || Item.ARTIST in items)
    }

    /** Exactly what the dash keeps of [text] in a [max]-character slot (its own "..." cut). */
    fun fit(text: String, max: Int): String = when {
        text.length <= max -> text
        max <= 3 -> text.take(max)
        else -> text.take(max - 3) + "..."
    }

    /** The idle card: each slot filled from the rider's layout, cut the way the dash cuts it. */
    fun idle(i: Idle): DashFrame = DashFrame.of(
        Slot.entries.associateWith { slot -> fit(sanitize(value(i.layout[slot] ?: Item.OFF, i, slot.max), i.latinOnly), slot.max) },
        // The dash draws the centre text only while a turn icon shows (field-tested in KTM-Nav-GEN3).
        icon = i.icon,
        dim = i.dim,
    )

    /** A readable name for a dash icon, for pickers. */
    fun iconName(i: BccuProtocol.TurnIcon): String {
        val n = i.name
        if (n.startsWith("RAB_SECT_")) {
            val (exit, side) = n.removePrefix("RAB_SECT_").split('_')
            return "Roundabout exit $exit, ${if (side == "LH") "left-hand" else "right-hand"}"
        }
        return ICON_NAMES[i] ?: NavParse.label(i)
    }

    private val ICON_NAMES = mapOf(
        BccuProtocol.TurnIcon.QUITE_RIGHT to "Turn right", BccuProtocol.TurnIcon.QUITE_LEFT to "Turn left",
        BccuProtocol.TurnIcon.LIGHT_RIGHT to "Slight right", BccuProtocol.TurnIcon.LIGHT_LEFT to "Slight left",
        BccuProtocol.TurnIcon.HEAVY_RIGHT to "Sharp right", BccuProtocol.TurnIcon.HEAVY_LEFT to "Sharp left",
        BccuProtocol.TurnIcon.UTURN_RIGHT to "U-turn right", BccuProtocol.TurnIcon.UTURN_LEFT to "U-turn left",
        BccuProtocol.TurnIcon.ENTER_HIGHWAY_RIGHT_LANE to "Join highway, right", BccuProtocol.TurnIcon.ENTER_HIGHWAY_LEFT_LANE to "Join highway, left",
        BccuProtocol.TurnIcon.LEAVE_HIGHWAY_RIGHT_LANE to "Exit highway, right", BccuProtocol.TurnIcon.LEAVE_HIGHWAY_LEFT_LANE to "Exit highway, left",
        BccuProtocol.TurnIcon.HIGHWAY_KEEP_RIGHT to "Highway, keep right", BccuProtocol.TurnIcon.HIGHWAY_KEEP_LEFT to "Highway, keep left",
        BccuProtocol.TurnIcon.PASS_STATION to "Waypoint", BccuProtocol.TurnIcon.HEAD_TO to "Head to",
        BccuProtocol.TurnIcon.CHANGE_LINE to "Change line", BccuProtocol.TurnIcon.START to "Start", BccuProtocol.TurnIcon.END to "Destination",
    )

    /** "3 unread" or, in a narrow slot, "3 msgs"; empty when there are none. */
    fun unread(n: Int, max: Int = 16): String = when {
        n <= 0 -> ""
        "$n unread".length <= max -> "$n unread"
        else -> "$n msgs".take(max)
    }

    /** Traffic on the route as Google times it against an empty road; null when unknown. */
    fun traffic(delayS: Double?): String? = when {
        delayS == null -> null
        delayS < 120 -> "Traffic clear"
        else -> "Traffic +${(delayS / 60).toInt()} min"
    }

    /** During guidance, what the Info slot shows. */
    enum class Guidance(val label: String) {
        MANEUVER("Turn, in words"), TRAFFIC("Traffic, then the turn"), MUSIC("Now playing"), BATTERY("Phone battery"),
        MESSAGES("Unread messages"), CLOCK("Clock"), OFF("Nothing"),
    }

    /** Phone details a guidance frame can carry in its Info slot. */
    data class Phone(val batteryPct: Int? = null, val unread: Int = 0, val clock: String = "", val trafficDelayS: Double? = null)

    /** A guidance frame as the rider set it up: Info content, and whether ETA and remaining show. */
    fun guided(
        f: DashFrame, info: Guidance, showEta: Boolean, showRemaining: Boolean, track: String?, latinOnly: Boolean,
        phone: Phone = Phone(),
    ) = f.copy(
        info = when (info) {
            Guidance.MANEUVER -> f.icon?.let(NavParse::label).orEmpty()
            // Traffic needs an in-app route with Google; Maps guidance doesn't say, so the turn shows.
            Guidance.TRAFFIC -> traffic(phone.trafficDelayS) ?: f.icon?.let(NavParse::label).orEmpty()
            Guidance.MUSIC -> sanitize(track.orEmpty(), latinOnly)
            Guidance.BATTERY -> phone.batteryPct?.let { "Phone $it%" }.orEmpty()
            Guidance.MESSAGES -> unread(phone.unread)
            Guidance.CLOCK -> phone.clock
            Guidance.OFF -> ""
        },
        eta = if (showEta) f.eta else "",
        remaining = if (showRemaining) f.remaining else "",
    )

    /** "Sender: text" cut to 16; sender only when moving and the line would be cut. */
    fun banner(sender: String, text: String, speedKmh: Int, senderOnlyMoving: Boolean, latinOnly: Boolean): String {
        val s = sender.trim(); val t = text.trim()
        val body = if (t.isEmpty()) s else "$s: $t"
        val line = if (senderOnlyMoving && speedKmh > MOVING_KMH && body.length > BANNER_MAX) s else body
        return sanitize(line, latinOnly).take(BANNER_MAX).trimEnd()
    }

    /** Replace anything outside printable ASCII with '?' when latinOnly. */
    fun sanitize(text: String, latinOnly: Boolean): String {
        if (!latinOnly) return text
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            sb.append(if (cp in 32..126) cp.toChar() else '?')
            i += Character.charCount(cp)
        }
        return sb.toString()
    }
}
