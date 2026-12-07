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
        BATTERY("Phone battery"), RIDER("Greeting, then music, then name"), NAME("Your name"),
        MUSIC("Now playing"), EMOTE("Emote"),
    }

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
        val track: String? = null,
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
            Item.RIDER -> when {
                i.greet && i.sinceLinkMs < GREET_WINDOW_MS -> greeting(i.hour, name)
                !i.track.isNullOrBlank() -> i.track
                else -> name
            }
            Item.NAME -> name
            Item.MUSIC -> i.track.orEmpty()
            Item.EMOTE -> i.emote.trim().ifEmpty { emote(i.tripKm) }
        }
    }

    /** The idle card: each slot filled from the rider's layout. */
    fun idle(i: Idle): DashFrame = DashFrame.of(
        Slot.entries.associateWith { slot -> sanitize(value(i.layout[slot] ?: Item.OFF, i, slot.max), i.latinOnly) },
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
        return n.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    /** During guidance, what the Info slot shows. */
    enum class Guidance(val label: String) { MANEUVER("Turn, in words"), MUSIC("Now playing"), OFF("Nothing") }

    /** A guidance frame as the rider set it up: Info content, and whether ETA and remaining show. */
    fun guided(f: DashFrame, info: Guidance, showEta: Boolean, showRemaining: Boolean, track: String?, latinOnly: Boolean) = f.copy(
        info = when (info) {
            Guidance.MANEUVER -> f.icon?.let(NavParse::label).orEmpty()
            Guidance.MUSIC -> sanitize(track.orEmpty(), latinOnly)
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
