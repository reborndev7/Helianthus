package dev.ktmdash.nav

import dev.ktmdash.ble.DashFrame
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Follows the rider along a [Route]: where they are on it, the next turn and how far, and
 * when they have left it or arrived. Pure, fed one GPS fix at a time.
 */
class Guide(val route: Route) {
    data class State(
        val frame: DashFrame, val step: Int, val toTurnM: Double, val remainingM: Double,
        val offRoute: Boolean, val arrived: Boolean,
        /** Distance to what [frame] shows: the next turn, or a bend before it. */
        val shownM: Double = toTurnM,
    )

    private val pts = route.points
    /** Distance along the route to each point. */
    private val along = DoubleArray(pts.size).also { for (i in 1 until pts.size) it[i] = it[i - 1] + meters(pts[i - 1], pts[i]) }
    private val bends = Bends.find(pts, along)
    private var seg = 0
    private var misses = 0
    private var first = true
    /** Where the rider is along the route; null before the first fix, or while off the line. */
    var pos: Double? = null; private set

    private fun at(step: Step) = along[step.pointIndex.coerceIn(0, pts.size - 1)]

    /** The unannounced bend to show instead of [next], if one comes first. */
    fun bendBefore(next: Turn, prev: Turn?): Bend? = pos?.let { Bends.before(bends, it, next, prev) }

    /**
     * [aheadM]: metres ridden since the fix was taken, so a turn counts down to now and not to a second ago.
     * [course]: compass heading while moving; a missed turn shows in it long before the distance does.
     */
    fun update(here: LatLon, nowMs: Long = System.currentTimeMillis(), aheadM: Double = 0.0, course: Double? = null): State {
        // Looks a window ahead of the last segment, so a road ridden twice doesn't snap to the later pass.
        // Nowhere near that window on the first fix, or after being lost for a while: looks everywhere.
        // Router only returns routes of two or more points, so the loop runs at least once.
        var bestD = Double.MAX_VALUE
        var bestAlong = 0.0
        var bestSeg = seg
        fun search(segments: IntRange) {
            for (i in segments) {
                val (d, t) = toSegment(here, pts[i], pts[i + 1])
                if (d < bestD) {
                    bestD = d; bestSeg = i; bestAlong = along[i] + t * (along[i + 1] - along[i])
                }
            }
        }
        search(maxOf(0, seg - 2) until minOf(pts.size - 1, seg + 80))
        if (bestD > OFF_ROUTE_M && (first || misses >= OFF_ROUTE_FIXES)) search(0 until pts.size - 1)
        first = false
        seg = bestSeg
        val total = along.last()
        // Riding another way than the route goes from here: past the turn, or down a side road.
        val wrongWay = course != null && total - bestAlong > 25 &&
            abs(Bends.change(course, Bends.heading(pts, along, bestAlong))) > WRONG_WAY_DEG
        misses = if (bestD > OFF_ROUTE_M || (wrongWay && bestD > WRONG_WAY_M)) misses + 1 else 0

        val fixRemaining = (total - bestAlong).coerceAtLeast(0.0)
        bestAlong = (bestAlong + aheadM).coerceAtMost(total)
        pos = bestAlong.takeIf { misses == 0 }
        val remaining = total - bestAlong
        val nextIdx = route.steps.indexOfFirst { at(it) > bestAlong + 5 }.takeIf { it >= 0 } ?: route.steps.lastIndex
        val next = route.steps.getOrNull(nextIdx)
        val toTurn = next?.let { (at(it) - bestAlong).coerceAtLeast(0.0) } ?: remaining
        val etaMs = nowMs + (route.durationS * (if (total > 0) remaining / total else 0.0) * 1000).toLong()
        val cal = Calendar.getInstance().apply { timeInMillis = etaMs }
        val bend = next?.let { n ->
            bendBefore(Turn(at(n), n.icon), route.steps.getOrNull(nextIdx - 1)?.let { Turn(at(it), it.icon) })
        }
        val shown = bend?.let { it.atM - bestAlong } ?: toTurn
        val then = next?.let { n -> route.steps.drop(nextIdx + 1).firstOrNull { NavParse.side(it.icon) != null }
            ?.let { NavParse.chain(n.icon, it.icon, at(it) - at(n)) } }
        val frame = DashFrame(
            icon = bend?.icon ?: next?.icon,
            distance = distance(shown),
            info = bend?.words ?: then.orEmpty(),
            road = bend?.road ?: next?.road?.ifEmpty { next.instruction }.orEmpty().take(32),
            eta = "%d:%02d".format(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE)),
            remaining = distance(remaining),
        )
        val arrived = fixRemaining < ARRIVE_M || meters(here, pts.last()) < ARRIVE_M
        return State(frame, nextIdx, toTurn, remaining, misses >= OFF_ROUTE_FIXES, arrived, shown)
    }

    companion object {
        // Tuning knobs, for real rides: lower finds a detour sooner, but GPS between tall buildings wanders.
        const val OFF_ROUTE_M = 40.0
        const val WRONG_WAY_M = 18.0
        const val WRONG_WAY_DEG = 50.0
        const val OFF_ROUTE_FIXES = 3
        const val ARRIVE_M = 30.0

        /** "400 m", "1.2 km", "34 km": fits the 8-character slots. */
        fun distance(m: Double): String = when {
            m < 995 -> "${(m / 10).roundToInt() * 10} m"
            m < 9_950 -> "%.1f km".format(Locale.US, m / 1000)
            else -> "${(m / 1000).roundToInt()} km"
        }

        /** Equirectangular distance in metres: plenty for the short spans compared here. */
        fun meters(a: LatLon, b: LatLon): Double {
            val x = Math.toRadians(b.lon - a.lon) * cos(Math.toRadians((a.lat + b.lat) / 2))
            val y = Math.toRadians(b.lat - a.lat)
            return sqrt(x * x + y * y) * 6_371_000
        }

        /** Distance from [p] to segment a-b, and how far along it (0..1) the closest point is. */
        private fun toSegment(p: LatLon, a: LatLon, b: LatLon): Pair<Double, Double> {
            val k = cos(Math.toRadians(a.lat))
            val bx = (b.lon - a.lon) * k
            val by = b.lat - a.lat
            val px = (p.lon - a.lon) * k
            val py = p.lat - a.lat
            val len = bx * bx + by * by
            val t = if (len == 0.0) 0.0 else ((px * bx + py * by) / len).coerceIn(0.0, 1.0)
            return meters(p, LatLon(a.lat + t * by, a.lon + t * (b.lon - a.lon))) to t
        }
    }
}
