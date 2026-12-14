package dev.ktmdash.nav

import dev.ktmdash.ble.BccuProtocol.TurnIcon
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos

/** A turn the router announces: how far along the route, and its arrow. */
data class Turn(val atM: Double, val icon: TurnIcon?)

/** A bend in the road itself. Routers stay silent on these, so a rider without the map can miss one. */
data class Bend(val atM: Double, val icon: TurnIcon) {
    private val side get() = if (icon.name.endsWith("LEFT")) "left" else "right"
    /** For the 16-character Info slot. */
    val words get() = when (icon) {
        TurnIcon.LIGHT_LEFT, TurnIcon.LIGHT_RIGHT -> "Slight bend $side".take(16)
        TurnIcon.HEAVY_LEFT, TurnIcon.HEAVY_RIGHT -> "Sharp bend $side"
        else -> "Bend $side"
    }
    /** For the Road slot: says it is the route's shape, not an announced junction. */
    val road get() = "Route bends $side"
}

/** Finds bends in a route's line and decides when one should show ahead of the next announced turn. */
object Bends {
    // Tuning knobs, for real rides. A bend is MIN_DEG or more between the 25 m before a point and the
    // 25 m after it: a kink at a small junction, or a curve tighter than about 48 m radius.
    private const val ARM_M = 25.0
    private const val MIN_DEG = 30.0
    private const val SAMPLE_M = 5.0
    /** A bend shows from this far out; further away the announced turn keeps the panel. */
    const val SHOW_M = 300.0
    /** The line always bends at an announced turn; that bend is the turn itself. */
    private const val SAME_PLACE_M = 30.0
    /** Riding round a roundabout is all bends. */
    private const val ROUNDABOUT_M = 120.0

    private fun at(pts: List<LatLon>, along: DoubleArray, m: Double): LatLon {
        val i = along.binarySearch(m)
        if (i >= 0) return pts[i]
        val k = -i - 1
        if (k <= 0) return pts.first()
        if (k >= pts.size) return pts.last()
        val t = (m - along[k - 1]) / (along[k] - along[k - 1])
        return LatLon(pts[k - 1].lat + t * (pts[k].lat - pts[k - 1].lat), pts[k - 1].lon + t * (pts[k].lon - pts[k - 1].lon))
    }

    /** Compass heading of the line over the ARM_M that start at [m]. */
    internal fun heading(pts: List<LatLon>, along: DoubleArray, m: Double): Double {
        val a = at(pts, along, m); val b = at(pts, along, m + ARM_M)
        return Math.toDegrees(atan2((b.lon - a.lon) * cos(Math.toRadians(a.lat)), b.lat - a.lat))
    }

    /** Right is positive, left negative, -180..180. */
    internal fun change(from: Double, to: Double) = ((to - from) % 360 + 540) % 360 - 180

    fun find(pts: List<LatLon>, along: DoubleArray): List<Bend> {
        val total = along.last()
        fun heading(m: Double) = heading(pts, along, m)

        val out = mutableListOf<Bend>()
        // Samples in a row that turn the same way are one bend.
        val run = mutableListOf<Pair<Double, Double>>()
        fun close() {
            if (run.isEmpty()) return
            val peak = run.maxOf { abs(it.second) }
            // The whole bend, summed in small pieces so a hairpin past 180 degrees doesn't wrap round.
            var whole = 0.0
            var m = run.first().first - ARM_M
            while (m < run.last().first) { whole += change(heading(m), heading(m + SAMPLE_M)); m += SAMPLE_M }
            val right = run.first().second > 0
            val deg = maxOf(peak, if (right) whole else -whole)
            out += Bend(run.first { abs(it.second) >= peak - 3 }.first, when {
                deg < 60 -> if (right) TurnIcon.LIGHT_RIGHT else TurnIcon.LIGHT_LEFT
                deg < 120 -> if (right) TurnIcon.QUITE_RIGHT else TurnIcon.QUITE_LEFT
                else -> if (right) TurnIcon.HEAVY_RIGHT else TurnIcon.HEAVY_LEFT
            })
            run.clear()
        }
        var m = ARM_M
        while (m <= total - ARM_M) {
            val c = change(heading(m - ARM_M), heading(m))
            if (run.isNotEmpty() && (abs(c) < MIN_DEG || (c > 0) != (run.last().second > 0))) close()
            if (abs(c) >= MIN_DEG) run += m to c
            m += SAMPLE_M
        }
        close()
        return out
    }

    private fun straight(i: TurnIcon?) = i == null || i == TurnIcon.GO_STRAIGHT || i == TurnIcon.START

    private fun isPartOf(b: Bend, t: Turn) = !straight(t.icon) &&
        b.atM >= t.atM - SAME_PLACE_M &&
        b.atM <= t.atM + if (t.icon!!.name.startsWith("RAB_")) ROUNDABOUT_M else SAME_PLACE_M

    /**
     * The bend to show instead of the [next] announced turn for a rider at [pos], if one comes
     * first. "Straight on" where the road bends is no help, so there the bend wins too.
     * A real turn within SHOW_M always keeps the panel: a road that swings left just before
     * a right turn must never put a left arrow up.
     */
    fun before(bends: List<Bend>, pos: Double, next: Turn, prev: Turn?): Bend? {
        val plain = straight(next.icon) || next.icon == TurnIcon.END
        if (!plain && next.atM - pos <= SHOW_M) return null
        return bends
            .firstOrNull { it.atM > pos + 5 && !isPartOf(it, next) && (prev == null || !isPartOf(it, prev)) }
            ?.takeIf { it.atM - pos <= SHOW_M && it.atM < next.atM + if (straight(next.icon)) SAME_PLACE_M else 0.0 }
    }
}
