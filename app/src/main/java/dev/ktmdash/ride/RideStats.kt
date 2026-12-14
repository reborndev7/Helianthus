package dev.ktmdash.ride

import dev.ktmdash.nav.Guide
import dev.ktmdash.nav.LatLon
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos

/** One logged position; speed, height and course are null in rides recorded before they were logged. */
data class Fix(val t: Long, val at: LatLon, val kmh: Double? = null, val altM: Double? = null, val course: Double? = null)

/**
 * What a ride felt like, worked out from its GPS track: lean (right is +), stops, the quickest
 * 0 to 60, the hardest braking and the climb. The phone sits loose on the mount, so its own
 * tilt says nothing: a bike holding a corner leans by atan(speed x turn rate / g).
 */
class RideStats private constructor(
    val fixes: List<Fix>, val kmh: List<Double>, val lean: List<Double>,
    val stops: Int, val to60S: Double?, val brakeG: Double, val climbM: Double?,
) {
    val left = lean.minOrNull()?.let { maxOf(0.0, -it) } ?: 0.0
    val right = lean.maxOrNull()?.let { maxOf(0.0, it) } ?: 0.0
    /** What lists and Home need, without keeping every fix of every ride in memory. */
    data class Summary(val left: Double, val right: Double, val stops: Int, val shape: List<LatLon>) { val deepest get() = maxOf(left, right) }
    fun summary() = Summary(left, right, stops, fixes.filterIndexed { i, _ -> i % (fixes.size / 150 + 1) == 0 || i == fixes.size - 1 }.map { it.at })
    val deepest get() = maxOf(left, right)
    /** Where the ride leaned furthest. */
    val deepestAt = lean.indices.maxByOrNull { abs(lean[it]) } ?: 0

    companion object {
        private const val G = 9.81
        /** Fixes further apart than this can't tell a turn or a pull from what came between. */
        private const val JOINED_S = 4.0
        private const val STOP_S = 8.0
        private const val STOP_MPS = 1.5
        // ponytail: GPS at 1 Hz, so about +/-3 degrees; a fixed-mount gyro would be the way past that.
        private const val MAX_LEAN = 55.0
        /** GPS height wanders by a few metres standing still: only a rise past this counts. */
        private const val CLIMB_STEP_M = 8.0

        fun of(f: List<Fix>): RideStats {
            val n = f.size
            fun dt(a: Int, b: Int) = (f[b].t - f[a].t) / 1000.0
            fun mps(a: Int, b: Int) = dt(a, b).let { if (it > 0) Guide.meters(f[a].at, f[b].at) / it else 0.0 }
            val measured = smooth(f.indices.map { if (it == 0) (if (n > 1) mps(0, 1) else 0.0) else mps(it - 1, it) }, 1)
            val v = f.indices.map { f[it].kmh?.div(3.6) ?: measured[it] }

            // Course: GPS measures it directly; older rides get it from the line between their points.
            val course = f.indices.map { i -> f[i].course ?: if (n < 2) 0.0 else bearing(f[maxOf(0, i - 1)].at, f[minOf(n - 1, i + 1)].at) }
            val raw = f.indices.map { i ->
                val a = maxOf(0, i - 1); val b = minOf(n - 1, i + 1)
                val s = dt(a, b)
                if (s <= 0 || s > 2 * JOINED_S || v[i] < 4) 0.0
                else Math.toDegrees(atan(v[i] * Math.toRadians(turn(course[a], course[b])) / s / G)).coerceIn(-MAX_LEAN, MAX_LEAN)
            }

            // The log writes a point every few seconds while standing too: one wait is one stop.
            var stops = 0
            var still = 0.0
            for (i in 1 until n) {
                val before = still
                still = if (mps(i - 1, i) < STOP_MPS) still + dt(i - 1, i) else 0.0
                if (before < STOP_S && still >= STOP_S) stops++
            }

            // Quickest 0 to 60: from the last fix near standstill, its few km/h head start added back.
            var best: Double? = null
            var from = -1
            for (i in 0 until n) {
                if (v[i] * 3.6 <= 12) from = i
                else if (v[i] * 3.6 >= 60 && from >= 0) {
                    val over = (v[i] * 3.6 - 60) / (v[i] - v[i - 1]).times(3.6).coerceAtLeast(.1) * dt(i - 1, i)
                    val s = (dt(from, i) - over.coerceAtMost(dt(i - 1, i))) * 60 / (60 - v[from] * 3.6)
                    if (s in 1.5..40.0) best = minOf(best ?: s, s)
                    from = -1
                }
            }

            // Braking over at least 1.5 s, so one jumpy fix is no emergency stop.
            var brake = 0.0
            for (i in 0 until n) for (k in i + 1 until n) {
                val s = dt(i, k)
                if (s > JOINED_S) break
                if (s >= 1.5) brake = maxOf(brake, (v[i] - v[k]) / s / G)
            }

            val alt = f.mapNotNull { it.altM }.let { if (it.size > n / 2 && it.size > 5) smooth(it, 3) else emptyList() }
            var climb = 0.0
            var low = alt.firstOrNull() ?: 0.0
            for (a in alt) if (a < low) low = a else if (a - low >= CLIMB_STEP_M) { climb += a - low; low = a }

            return RideStats(f, v.map { it * 3.6 }, smooth(raw, 1), stops, best, brake.coerceIn(0.0, 1.2), climb.takeIf { alt.isNotEmpty() })
        }

        private fun smooth(x: List<Double>, r: Int) = x.indices.map { i -> x.subList(maxOf(0, i - r), minOf(x.size, i + r + 1)).average() }

        /** Degrees from course [a] to [b] the short way round, right +. */
        private fun turn(a: Double, b: Double) = ((b - a + 540) % 360 + 360) % 360 - 180

        private fun bearing(a: LatLon, b: LatLon) = atan2((b.lon - a.lon) * cos(a.lat * PI / 180), b.lat - a.lat) * 180 / PI
    }
}

/** The pills above the rides list. */
enum class RideKind(val label: String) {
    ALL("All"), TWISTY("Twisty"), LONG("Long"), CITY("City");

    fun fits(r: Ride, s: RideStats.Summary?) = when (this) {
        ALL -> true
        TWISTY -> s != null && s.deepest >= 25
        LONG -> r.meters >= 50_000
        CITY -> s != null && r.avgKmh < 32 && s.stops >= r.meters / 4_000
    }
}
