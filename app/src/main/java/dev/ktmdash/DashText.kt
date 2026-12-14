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
        BATTERY("Phone battery"), MESSAGES("Unread messages"), RIDER("Music, else good morning / evening"), NAME("Your name"),
        GREETING("Greeting by time of day"),
        MUSIC("Now playing"), SONG("Song title"), ARTIST("Artist"), EMOTE("Emote"), CUSTOM("Your own text"),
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

    /** Idle cards the dash can rotate through. [YOURS] is the layout set slot by slot; the others are ready-made. */
    enum class Card(val label: String, val layout: Map<Slot, Item>?) {
        YOURS("Your layout", null),
        CLOCK("Clock and date", mapOf(Slot.DISTANCE to Item.CLOCK, Slot.INFO to Item.DATE, Slot.ROAD to Item.GREETING)),
        MUSIC("Now playing, while music plays", mapOf(Slot.DISTANCE to Item.CLOCK, Slot.ROAD to Item.SONG, Slot.INFO to Item.ARTIST)),
        RIDE("Speed, trip and phone", mapOf(Slot.DISTANCE to Item.SPEED, Slot.INFO to Item.TRIP, Slot.ROAD to Item.BATTERY, Slot.REMAINING to Item.MESSAGES)),
    }

    /**
     * The card up now: [YOURS] plus the [extra] cards, each for [seconds], in order. The music card
     * waits for a song, and right after linking it stays on [YOURS] so the greeting shows.
     */
    fun card(extra: Set<Card>, seconds: Int, nowS: Long, hasSong: Boolean, sinceLinkMs: Long): Card {
        val up = listOf(Card.YOURS) + Card.entries.filter { it != Card.YOURS && it in extra && (it != Card.MUSIC || hasSong) }
        if (up.size == 1 || sinceLinkMs < GREET_WINDOW_MS) return Card.YOURS
        return up[((nowS / seconds.coerceAtLeast(1)) % up.size).toInt()]
    }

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
        val icon: BccuProtocol.TurnIcon? = BccuProtocol.TurnIcon.PASS_STATION,
        /** The rider's own text for slots set to [Item.CUSTOM]; longer than the slot, it scrolls. */
        val custom: Map<Slot, String> = emptyMap(),
        /** Seconds counter that drives scrolling. */
        val tick: Long = 0,
        val clock24: Boolean = true,
        /** The greeting line takes turns with hello in other languages. */
        val hellos: Boolean = false,
    )

    /** Hello in languages written in plain letters, which the dash font draws. */
    val HELLOS = listOf("Hello", "Hola", "Bonjour", "Ciao", "Konnichiwa")
    /**
     * Hindi and Bengali, in their own script only, and only with Basic Latin off: whether the
     * dash font has these scripts is untested, and Latin-only exists because it lacks some.
     */
    val HELLOS_NATIVE = listOf("नमस्ते", "নমস্কার")
    const val HELLO_SECONDS = 4L

    /** The greeting for the line now: by time of day, or with [Idle.hellos] one language after another. */
    fun greetingNow(i: Idle, max: Int): String {
        val time = timeGreeting(i.hour, max)
        if (!i.hellos) return time
        val all = (listOf(time) + HELLOS + if (i.latinOnly) emptyList() else HELLOS_NATIVE).filter { it.length <= max }
        return all[((i.tick / HELLO_SECONDS) % all.size).toInt()]
    }

    fun greeting(hour: Int, name: String): String {
        val part = when (hour) {
            in 0..4 -> "Ride safe"
            in 5..11 -> "Good morning"
            in 12..16 -> "Good afternoon"
            else -> "Good evening"
        }
        return "$part, ${name.trim().ifEmpty { "Rider" }}"
    }

    /** "Good afternoon" where it fits, else a short form for the 8-character slots ("Good day"). */
    fun timeGreeting(hour: Int, max: Int): String {
        val (full, short) = when (hour) {
            in 0..4 -> "Ride safe" to "Ride on"
            in 5..11 -> "Good morning" to "Morning"
            in 12..16 -> "Good afternoon" to "Good day"
            else -> "Good evening" to "Evening"
        }
        return if (full.length <= max) full else short
    }

    fun emote(tripKm: Int) = if (tripKm >= 100) "\\m/" else "(^_^)"

    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    /** The text [item] puts in a slot holding [max] characters; a label is added when it fits. */
    fun value(item: Item, i: Idle, max: Int): String {
        fun labelled(label: String, v: String) = "$label $v".takeIf { it.length <= max } ?: v
        val name = i.name.trim().ifEmpty { "Rider" }
        return when (item) {
            Item.OFF -> ""
            Item.CLOCK -> if (i.clock24) "%d:%02d".format(i.hour, i.minute)
                else "%d:%02d %s".format((i.hour % 12).let { if (it == 0) 12 else it }, i.minute, if (i.hour < 12) "am" else "pm")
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
                // Nothing playing: "Good evening", not the name, which the big line often carries already.
                else -> greetingNow(i, max)
            }
            Item.NAME -> name
            Item.GREETING -> greetingNow(i, max)
            Item.MUSIC -> (if (splitMusic(i)) i.title?.ifBlank { null } else null) ?: i.track.orEmpty()
            Item.SONG -> i.title?.ifBlank { null } ?: i.track.orEmpty()
            Item.ARTIST -> i.artist.orEmpty()
            Item.EMOTE -> i.emote.trim().ifEmpty { emote(i.tripKm) }
            Item.CUSTOM -> "" // per slot, filled in idle()
        }
    }

    /** Song in one slot and the greeting line (or Artist) in another: title above, artist below, never twice. */
    private fun splitMusic(i: Idle): Boolean {
        val items = i.layout.values
        return (Item.MUSIC in items || Item.SONG in items) && (Item.RIDER in items || Item.ARTIST in items)
    }

    /** Exactly what the dash keeps of [text] in a [max]-character slot (its own "..." cut). */
    /** Text longer than its slot slides through it, one character per [tick]; short text stays put. */
    fun scroll(text: String, max: Int, tick: Long): String {
        if (text.length <= max) return text
        val loop = "$text   "
        val start = (tick % loop.length).toInt()
        return (loop + loop).substring(start, start + max)
    }

    fun fit(text: String, max: Int): String = when {
        text.length <= max -> text
        max <= 3 -> text.take(max)
        else -> text.take(max - 3) + "..."
    }

    /** The idle card: each slot filled from the rider's layout, cut the way the dash cuts it. */
    fun idle(i: Idle): DashFrame {
        val texts = Slot.entries.associateWith { slot ->
            val item = i.layout[slot] ?: Item.OFF
            if (item == Item.CUSTOM) scroll(sanitize(i.custom[slot].orEmpty(), i.latinOnly), slot.max, i.tick)
            else fit(sanitize(value(item, i, slot.max), i.latinOnly), slot.max)
        }
        // The same text in two slots (e.g. the name as Distance and Road) shows once, in the bigger slot.
        val keep = texts.entries.filter { it.value.isNotEmpty() }.groupBy { it.value }.values.map { same -> same.maxBy { it.key.max }.key }.toSet()
        return DashFrame.of(texts.mapValues { (slot, t) -> if (slot in keep) t else "" },
        // The dash draws the centre text only while a turn icon shows (field-tested in KTM-Nav-GEN3).
        icon = i.icon,
        dim = i.dim,
    )
    }

    /** Where the caller's name goes while a call is on. The banner always carries it too. */
    enum class CallPlace(val label: String) {
        AUTO("Automatic"), DISTANCE(Slot.DISTANCE.where), INFO(Slot.INFO.where),
        ROAD(Slot.ROAD.where), ETA(Slot.ETA.where), REMAINING(Slot.REMAINING.where), BANNER("Banner only"),
    }

    /**
     * The caller in the centre panel. The dash draws its own call bar over the banner during a
     * Bluetooth call, and a WhatsApp call gives it no caller ID, so the panel is where it's seen.
     */
    fun withCaller(f: DashFrame, caller: String?, guiding: Boolean, place: CallPlace = CallPlace.AUTO): DashFrame {
        if (caller.isNullOrBlank()) return f
        val slot = when (place) {
            CallPlace.AUTO -> if (guiding) Slot.INFO else Slot.ROAD
            CallPlace.ROAD -> Slot.ROAD
            CallPlace.INFO -> Slot.INFO
            CallPlace.DISTANCE -> Slot.DISTANCE
            CallPlace.ETA -> Slot.ETA
            CallPlace.REMAINING -> Slot.REMAINING
            CallPlace.BANNER -> return f
        }
        val t = fit(caller, slot.max)
        return when (slot) {
            Slot.DISTANCE -> f.copy(distance = t); Slot.INFO -> f.copy(info = t); Slot.ROAD -> f.copy(road = t)
            Slot.ETA -> f.copy(eta = t); Slot.REMAINING -> f.copy(remaining = t)
        }
    }

    /** A readable name for a dash icon, for pickers. */
    fun iconName(i: BccuProtocol.TurnIcon): String {
        if (i == BccuProtocol.TurnIcon.UNDEFINED) return "No picture"
        val n = i.name
        if (n.startsWith("RAB_SECT_")) {
            val (exit, side) = n.removePrefix("RAB_SECT_").split('_')
            return "Roundabout exit $exit, ${if (side == "LH") "left-hand" else "right-hand"}"
        }
        return ICON_NAMES[i] ?: NavParse.label(i)
    }

    /** Idle pictures that aren't arrows, first in the picker: a ring, a station dot, waves. */
    val CALM_ICONS = listOf(BccuProtocol.TurnIcon.END, BccuProtocol.TurnIcon.PASS_STATION, BccuProtocol.TurnIcon.FERRY)

    private val ICON_NAMES = mapOf(
        BccuProtocol.TurnIcon.QUITE_RIGHT to "Turn right", BccuProtocol.TurnIcon.QUITE_LEFT to "Turn left",
        BccuProtocol.TurnIcon.LIGHT_RIGHT to "Slight right", BccuProtocol.TurnIcon.LIGHT_LEFT to "Slight left",
        BccuProtocol.TurnIcon.HEAVY_RIGHT to "Sharp right", BccuProtocol.TurnIcon.HEAVY_LEFT to "Sharp left",
        BccuProtocol.TurnIcon.UTURN_RIGHT to "U-turn right", BccuProtocol.TurnIcon.UTURN_LEFT to "U-turn left",
        BccuProtocol.TurnIcon.ENTER_HIGHWAY_RIGHT_LANE to "Join highway, right", BccuProtocol.TurnIcon.ENTER_HIGHWAY_LEFT_LANE to "Join highway, left",
        BccuProtocol.TurnIcon.LEAVE_HIGHWAY_RIGHT_LANE to "Exit highway, right", BccuProtocol.TurnIcon.LEAVE_HIGHWAY_LEFT_LANE to "Exit highway, left",
        BccuProtocol.TurnIcon.HIGHWAY_KEEP_RIGHT to "Highway, keep right", BccuProtocol.TurnIcon.HIGHWAY_KEEP_LEFT to "Highway, keep left",
        BccuProtocol.TurnIcon.PASS_STATION to "Waypoint", BccuProtocol.TurnIcon.HEAD_TO to "Head to",
        BccuProtocol.TurnIcon.CHANGE_LINE to "Change line", BccuProtocol.TurnIcon.START to "Start", BccuProtocol.TurnIcon.END to "Destination ring", BccuProtocol.TurnIcon.FERRY to "Ferry waves",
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

    /** What a slot can show during guidance: the route's own parts, or phone details. */
    enum class NavItem(val label: String) {
        TURN_DISTANCE("Distance to the turn"), ROAD("Road name"), MANEUVER("Turn, in words"),
        TRAFFIC("Traffic, then the turn"), ETA("Arrival time"), REMAINING("Distance left"),
        MUSIC("Now playing"), BATTERY("Phone battery"), MESSAGES("Unread messages"), CLOCK("Clock"),
        SPEED("Speed"), CUSTOM("Your own text"), OFF("Nothing"),
    }

    /** The guidance layout KTM's own app uses. */
    val DEFAULT_NAV = mapOf(
        Slot.DISTANCE to NavItem.TURN_DISTANCE, Slot.INFO to NavItem.MANEUVER, Slot.ROAD to NavItem.ROAD,
        Slot.ETA to NavItem.ETA, Slot.REMAINING to NavItem.REMAINING,
    )

    /** Phone details a guidance frame can carry. */
    data class Phone(
        val batteryPct: Int? = null, val unread: Int = 0, val clock: String = "", val trafficDelayS: Double? = null,
        val speedKmh: Int = 0,
    )

    /** A guidance frame laid out the way the rider set it up, slot by slot. */
    fun guided(
        f: DashFrame, layout: Map<Slot, NavItem>, track: String?, latinOnly: Boolean,
        phone: Phone = Phone(), dim: Set<Slot> = emptySet(), custom: Map<Slot, String> = emptyMap(), tick: Long = 0,
    ): DashFrame {
        fun value(item: NavItem, slot: Slot): String = when (item) {
            NavItem.TURN_DISTANCE -> f.distance
            NavItem.ROAD -> f.road
            NavItem.ETA -> f.eta
            NavItem.REMAINING -> f.remaining
            // A frame may bring its own words: a bend, or two turns close together.
            NavItem.MANEUVER -> f.info.ifEmpty { f.icon?.let(NavParse::label).orEmpty() }
            // Traffic needs an in-app route with Google; Maps guidance doesn't say, so the turn shows.
            NavItem.TRAFFIC -> traffic(phone.trafficDelayS) ?: f.info.ifEmpty { f.icon?.let(NavParse::label).orEmpty() }
            NavItem.MUSIC -> sanitize(track.orEmpty(), latinOnly)
            NavItem.BATTERY -> phone.batteryPct?.let { "Phone $it%".takeIf { s -> s.length <= slot.max } ?: "$it%" }.orEmpty()
            NavItem.MESSAGES -> unread(phone.unread, slot.max)
            NavItem.CLOCK -> phone.clock
            NavItem.SPEED -> "${phone.speedKmh} km/h"
            NavItem.CUSTOM -> scroll(sanitize(custom[slot].orEmpty(), latinOnly), slot.max, tick)
            NavItem.OFF -> ""
        }
        return DashFrame.of(Slot.entries.associateWith { fit(value(layout[it] ?: NavItem.OFF, it), it.max) }, f.icon, dim)
    }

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
