package dev.ktmdash

import dev.ktmdash.ble.DashFrame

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

    data class Idle(
        val hour: Int, val minute: Int,
        val name: String,
        val sinceLinkMs: Long = Long.MAX_VALUE,
        val tripKm: Int = 0,
        val track: String? = null,
        val greet: Boolean = true, val clock: Boolean = true,
        val nowPlaying: Boolean = true, val emotes: Boolean = true,
        val latinOnly: Boolean = true,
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

    /**
     * Idle card in the dash's slots: clock in the distance slot, trip in remaining, the
     * greeting (or track, or name) on the road line, the emote on the info line.
     */
    fun idle(i: Idle): DashFrame {
        val road = when {
            i.greet && i.sinceLinkMs < GREET_WINDOW_MS -> greeting(i.hour, i.name)
            i.nowPlaying && !i.track.isNullOrBlank() -> i.track
            else -> i.name.trim().ifEmpty { "Rider" }
        }
        return DashFrame(
            distance = if (i.clock) "%d:%02d".format(i.hour, i.minute) else "",
            remaining = if (i.clock && i.tripKm > 0) "${i.tripKm} km" else "",
            road = sanitize(road, i.latinOnly),
            info = if (i.emotes) emote(i.tripKm) else "",
        )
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
