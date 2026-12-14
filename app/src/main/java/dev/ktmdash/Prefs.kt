package dev.ktmdash

import android.content.Context
import dev.ktmdash.ble.BccuProtocol
import dev.ktmdash.ble.Slot
import dev.ktmdash.search.Place

/** The settings the screens edit, in private SharedPreferences. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("ktmdash", Context.MODE_PRIVATE)

    private fun bool(key: String, default: Boolean) = object {
        operator fun getValue(r: Any?, p: Any?) = sp.getBoolean(key, default)
        operator fun setValue(r: Any?, p: Any?, v: Boolean) = sp.edit().putBoolean(key, v).apply()
    }

    var name: String
        get() = sp.getString("name", "Rider") ?: "Rider"
        set(v) = sp.edit().putString("name", v.take(16)).apply()

    /** The rider's own emote; blank means the built-in (^_^), or \m/ past 100 km. */
    var emote: String
        get() = sp.getString("emote", "") ?: ""
        set(v) = sp.edit().putString("emote", v.take(16)).apply()

    /** Off: the service stays stopped (no Bluetooth, GPS or notification) until turned on. */
    var enabled by bool("enabled", true)
    /** The battery-saver exemption was asked for once; Android's answer is the rider's. */
    var askedBattery by bool("askedBattery", false)

    /** The picture on the idle card: any of the dash's built-in icons. */
    /**
     * The idle picture; null hides it, and with it the whole centre panel (the dash draws text only beside a picture).
     * "UNDEFINED" was the old "None", which the dash still draws as an arrow: it reads as the plain ring instead.
     */
    var idleIcon: BccuProtocol.TurnIcon?
        get() = when (val v = sp.getString("idleIcon", null)) {
            NO_PICTURE -> null
            null, "UNDEFINED", "UNKNOWN" -> if (v == null) BccuProtocol.TurnIcon.PASS_STATION else BccuProtocol.TurnIcon.END
            else -> runCatching { BccuProtocol.TurnIcon.valueOf(v) }.getOrDefault(BccuProtocol.TurnIcon.PASS_STATION)
        }
        set(v) = sp.edit().putString("idleIcon", v?.name ?: NO_PICTURE).apply()

    var latinOnly by bool("latinOnly", true)
    var senderOnlyMoving by bool("holdLong", true)
    var greet by bool("greet", true)
    /** Legacy guidance switches, read once into [navLayout]. */
    private val showEta by bool("showEta", true)
    private val showRemaining by bool("showRemaining", true)
    var twoWheeler by bool("twoWheeler", true)
    /** Google's spoken directions on a ride; the rider's last choice carries to the next ride. */
    var rideVoice by bool("rideVoice", true)
    /** Spoken directions only through a Bluetooth helmet; with none connected, the ride stays quiet. */
    var helmetOnly by bool("helmetOnly", false)
    /** The phone screen stays on while a route runs. */
    var rideScreenOn by bool("rideScreenOn", true)
    var avoidTolls by bool("avoidTolls", false)
    var avoidHighways by bool("avoidHighways", false)
    var avoidFerries by bool("avoidFerries", false)
    val avoid get() = dev.ktmdash.nav.Router.Avoid(avoidTolls, avoidHighways, avoidFerries)
    /** Map colours: [MAP_AUTO] (day and night by the clock), [MAP_DARK] or [MAP_LIGHT]. */
    var mapTheme: Int
        get() = sp.getInt("mapTheme", MAP_AUTO)
        set(v) = sp.edit().putInt("mapTheme", v).apply()
    /** Dash clock as 24-hour ("17:05") or 12-hour ("5:05 pm"). */
    var clock24 by bool("clock24", true)
    /** Greeting line rotates hello in other languages (Namaste, Hola...). */
    var hellos by bool("hellos", true)
    /** Ready-made idle cards rotated in after the rider's own layout; none means it stays put. */
    var cards: Set<DashText.Card>
        get() = sp.getStringSet("cards", emptySet())!!.mapNotNull { runCatching { DashText.Card.valueOf(it) }.getOrNull() }.toSet()
        set(v) = sp.edit().putStringSet("cards", v.map { it.name }.toSet()).apply()
    var cardSeconds: Int
        get() = sp.getInt("cardSeconds", 10)
        set(v) = sp.edit().putInt("cardSeconds", v).apply()
    var leftHandRoundabouts by bool("lhRoundabouts", true)
    var buttonsOn by bool("buttonsOn", true)

    /** The rider's name for their bike, set after the first connection. Null until then. */
    var bikeName: String?
        get() = sp.getString("bikeName", null)
        set(v) = sp.edit().putString("bikeName", v?.trim()?.take(24)?.ifEmpty { null }).apply()
    /** The Bluetooth address [bikeName] was given to; a link to any other device drops the name. */
    var bikeNameFor: String?
        get() = sp.getString("bikeNameFor", null)
        set(v) = sp.edit().putString("bikeNameFor", v).apply()

    /** Idle card: what each dash slot shows. */
    var layout: Map<Slot, DashText.Item>
        get() = Slot.entries.associateWith { slot ->
            sp.getString("slot_${slot.name}", null)?.let { runCatching { DashText.Item.valueOf(it) }.getOrNull() }
                ?: DashText.DEFAULT_LAYOUT.getValue(slot)
        }
        set(v) = sp.edit().apply { v.forEach { (k, item) -> putString("slot_${k.name}", item.name) } }.apply()

    /** The rider's own text per slot, idle card ([DashText.Item.CUSTOM]). */
    var custom: Map<Slot, String>
        get() = Slot.entries.associateWith { sp.getString("custom_${it.name}", "") ?: "" }
        set(v) = sp.edit().apply { v.forEach { (k, t) -> putString("custom_${k.name}", t.take(CUSTOM_MAX)) } }.apply()

    /** The rider's own text per slot, during guidance ([DashText.NavItem.CUSTOM]). */
    var navCustom: Map<Slot, String>
        get() = Slot.entries.associateWith { sp.getString("navCustom_${it.name}", "") ?: "" }
        set(v) = sp.edit().apply { v.forEach { (k, t) -> putString("navCustom_${k.name}", t.take(CUSTOM_MAX)) } }.apply()

    /** Slots sent at half visibility (dimmer on the dash). */
    var dim: Set<Slot>
        get() = sp.getStringSet("dim", emptySet())!!.mapNotNull { runCatching { Slot.valueOf(it) }.getOrNull() }.toSet()
        set(v) = sp.edit().putStringSet("dim", v.map { it.name }.toSet()).apply()

    /**
     * Guidance: what each dash slot shows. Riders from before per-slot guidance keep their
     * Info choice and their ETA / distance-left switches.
     */
    var navLayout: Map<Slot, DashText.NavItem>
        get() = Slot.entries.associateWith { slot ->
            sp.getString("nav_${slot.name}", null)?.let { runCatching { DashText.NavItem.valueOf(it) }.getOrNull() }
                ?: when (slot) {
                    Slot.INFO -> sp.getString("guidanceInfo", null)?.let { runCatching { DashText.NavItem.valueOf(it) }.getOrNull() }
                    Slot.ETA -> DashText.NavItem.OFF.takeIf { !showEta }
                    Slot.REMAINING -> DashText.NavItem.OFF.takeIf { !showRemaining }
                    else -> null
                }
                ?: DashText.DEFAULT_NAV.getValue(slot)
        }
        set(v) = sp.edit().apply { v.forEach { (k, item) -> putString("nav_${k.name}", item.name) } }.apply()

    /** Guidance slots sent at half visibility. */
    var navDim: Set<Slot>
        get() = sp.getStringSet("navDim", emptySet())!!.mapNotNull { runCatching { Slot.valueOf(it) }.getOrNull() }.toSet()
        set(v) = sp.edit().putStringSet("navDim", v.map { it.name }.toSet()).apply()

    /** Where the caller's name shows during a call. */
    var callPlace: DashText.CallPlace
        get() = runCatching { DashText.CallPlace.valueOf(sp.getString("callPlace", null)!!) }.getOrDefault(DashText.CallPlace.AUTO)
        set(v) = sp.edit().putString("callPlace", v.name).apply()

    /** How long a message banner stays up. */
    var bannerSeconds: Int
        get() = sp.getInt("bannerSeconds", 8)
        set(v) = sp.edit().putInt("bannerSeconds", v).apply()

    var bannerIcon: BccuProtocol.NotificationIcon
        get() = runCatching { BccuProtocol.NotificationIcon.valueOf(sp.getString("bannerIcon", null)!!) }
            .getOrDefault(BccuProtocol.NotificationIcon.INFORMATION)
        set(v) = sp.edit().putString("bannerIcon", v.name).apply()

    var allowed: Set<String>
        get() {
            val saved = sp.getStringSet("allowed", null) ?: return DEFAULT_ALLOWED
            // Teams arrived after the first builds: switch it on once for riders who saved a list before.
            if (!sp.getBoolean("teamsOffered", false)) {
                sp.edit().putBoolean("teamsOffered", true).putStringSet("allowed", saved + TEAMS).apply()
                return saved + TEAMS
            }
            return saved
        }
        set(v) = sp.edit().putStringSet("allowed", v).putBoolean("teamsOffered", true).apply()

    var home: Place?
        get() = decode(sp.getString("home", null))
        set(v) = sp.edit().putString("home", v?.let(::encode)).apply()
    var work: Place?
        get() = decode(sp.getString("work", null))
        set(v) = sp.edit().putString("work", v?.let(::encode)).apply()

    /** Where the dash was last linked, which is where the bike was switched off. */
    data class Parked(val lat: Double, val lon: Double, val atMs: Long)
    var parked: Parked?
        get() = sp.getString("parked", null)?.split(',')?.takeIf { it.size == 3 }?.let {
            Parked(it[0].toDoubleOrNull() ?: return null, it[1].toDoubleOrNull() ?: return null, it[2].toLongOrNull() ?: return null) }
        set(v) = sp.edit().putString("parked", v?.run { "$lat,$lon,$atMs" }).apply()

    /** A live location share in progress ([dev.ktmdash.ride.LiveShare.Session]), so it survives a restart. */
    var share: String?
        get() = sp.getString("share", null)
        set(v) = sp.edit().putString("share", v).apply()

    private fun encode(p: Place) = listOf(p.name, p.address, p.googleId.orEmpty(), p.lat?.toString().orEmpty(), p.lon?.toString().orEmpty())
        .joinToString("\u001f")

    private fun decode(s: String?): Place? = s?.split("\u001f")?.takeIf { it.size == 5 }?.let {
        Place(it[0], it[1], it[2].ifEmpty { null }, it[3].toDoubleOrNull(), it[4].toDoubleOrNull())
    }

    companion object {
        private const val NO_PICTURE = "NONE"
        const val MAP_AUTO = 0
        const val MAP_DARK = 1
        const val MAP_LIGHT = 2

        /** Night for the map's AUTO setting: Google's navigation switches about then too. */
        fun isNight(hour: Int) = hour !in 6..18
        /** Own text can be longer than a slot: it scrolls on the dash. */
        const val CUSTOM_MAX = 64
        const val TEAMS = "com.microsoft.teams"
        val DEFAULT_ALLOWED = setOf("com.whatsapp", "com.google.android.apps.messaging", "org.telegram.messenger", TEAMS)
        /** Apps offered on the Messages screen. */
        val APPS = linkedMapOf(
            "com.whatsapp" to "WhatsApp",
            "com.google.android.apps.messaging" to "Messages (SMS)",
            "org.telegram.messenger" to "Telegram",
            "org.thoughtcrime.securesms" to "Signal",
            TEAMS to "Microsoft Teams",
        )
    }
}
