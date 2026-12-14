package dev.ktmdash.ride

import dev.ktmdash.nav.Guide
import dev.ktmdash.nav.LatLon
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

/** One past ride, read from the last line of its file. */
data class Ride(val file: File, val startMs: Long, val endMs: Long, val meters: Double, val movingS: Double, val topKmh: Double) {
    /** Over the time spent moving: lights and tea stops don't count. */
    val avgKmh get() = if (movingS > 0) meters / movingS * 3.6 else 0.0
}

/**
 * Ride history, on the phone only. One text file per ride, named by its start time, one line per
 * few metres: time, lat, lon, the totals so far (metres, seconds moving, top km/h), then speed (km/h),
 * height and compass course, the last two blank when GPS has none; files from before have only the first six. Totals
 * on every line mean a ride cut short by a flat battery is still complete up to its last line,
 * and a ride can carry on after a fuel stop. Fed moving fixes only.
 */
class RideLog(private val dir: File) {
    private var file: File? = null
    private var t = 0L
    private var at = LatLon(0.0, 0.0)
    private var meters = 0.0
    private var movingS = 0.0
    private var topKmh = 0.0
    private var kmh = 0.0
    private var alt: Double? = null
    private var course: Double? = null
    private var savedT = 0L
    private var savedM = 0.0

    fun add(timeMs: Long, here: LatLon, mps: Double, altM: Double? = null, courseDeg: Double? = null) {
        if (file == null) resume()
        if (file == null || kotlin.math.abs(timeMs - t) > NEW_RIDE_MS) {
            kmh = mps * 3.6; alt = altM; course = courseDeg
            return begin(timeMs, here, mps)
        }
        val s = (timeMs - t) / 1000.0
        if (s <= 0) return
        val m = Guide.meters(at, here)
        if (m / s > IMPOSSIBLE_MPS) return // a GPS jump, not riding
        meters += m
        // Slow on average since the last moving fix: that was a stop.
        if (m / s > MOVING_MPS) movingS += s
        topKmh = maxOf(topKmh, mps * 3.6)
        t = timeMs; at = here; kmh = mps * 3.6; alt = altM; course = courseDeg
        if (meters - savedM >= SAVE_M || timeMs - savedT >= SAVE_MS) save()
    }

    private fun begin(timeMs: Long, here: LatLon, mps: Double) {
        dir.mkdirs()
        file = File(dir, "$timeMs.csv")
        t = timeMs; at = here; meters = 0.0; movingS = 0.0; topKmh = mps * 3.6
        save()
    }

    private fun save() {
        file?.appendText(String.format(Locale.US, "%d,%.6f,%.6f,%.0f,%.0f,%.1f,%.1f,%s,%s\n", t, at.lat, at.lon, meters, movingS, topKmh, kmh,
            alt?.let { "%.0f".format(Locale.US, it) }.orEmpty(), course?.let { "%.1f".format(Locale.US, it) }.orEmpty()))
        savedT = t; savedM = meters
    }

    /** Helianthus restarts between rides and at fuel stops: pick the latest ride up where it stopped. */
    private fun resume() {
        val f = files(dir).firstOrNull() ?: return
        val l = lastLine(f) ?: return
        // A line cut off by a dead battery: close it, so the next one starts clean.
        if (RandomAccessFile(f, "r").use { it.seek(it.length() - 1); it.read() } != '\n'.code) f.appendText("\n")
        file = f; t = l.t; at = l.at; meters = l.meters; movingS = l.movingS; topKmh = l.topKmh; savedT = t; savedM = meters
    }

    private class Line(val t: Long, val at: LatLon, val meters: Double, val movingS: Double, val topKmh: Double,
        val kmh: Double? = null, val alt: Double? = null, val course: Double? = null)

    companion object {
        /** A stop longer than this ends the ride; the next move starts a new one. */
        private const val NEW_RIDE_MS = 30 * 60_000L
        private const val IMPOSSIBLE_MPS = 90.0
        private const val MOVING_MPS = 1.5
        private const val SAVE_M = 10.0
        private const val SAVE_MS = 10_000L
        /** Shorter ones are the bike being moved about, not rides. */
        private const val MIN_RIDE_M = 500.0

        private fun files(dir: File) = dir.listFiles { f -> f.extension == "csv" && f.nameWithoutExtension.toLongOrNull() != null }
            .orEmpty().sortedByDescending { it.nameWithoutExtension.toLong() }

        private fun parse(s: String): Line? {
            val p = s.split(',')
            if (p.size != 6 && p.size != 9) return null
            return Line(p[0].toLongOrNull() ?: return null, LatLon(p[1].toDoubleOrNull() ?: return null, p[2].toDoubleOrNull() ?: return null),
                p[3].toDoubleOrNull() ?: return null, p[4].toDoubleOrNull() ?: return null, p[5].toDoubleOrNull() ?: return null,
                p.getOrNull(6)?.toDoubleOrNull(), p.getOrNull(7)?.toDoubleOrNull(), p.getOrNull(8)?.toDoubleOrNull())
        }

        /** The last whole line, without reading the ride before it. */
        private fun lastLine(f: File): Line? = RandomAccessFile(f, "r").use { r ->
            val from = maxOf(0L, r.length() - 300)
            r.seek(from)
            val text = ByteArray((r.length() - from).toInt()).also(r::readFully).decodeToString()
            // Whatever follows the last line break was cut off mid-write.
            text.substringBeforeLast('\n', "").lines().let { if (from > 0) it.drop(1) else it }.asReversed().firstNotNullOfOrNull(::parse)
        }

        /** Newest first. */
        fun list(dir: File): List<Ride> = files(dir).mapNotNull { f ->
            val l = runCatching { lastLine(f) }.getOrNull() ?: return@mapNotNull null
            Ride(f, f.nameWithoutExtension.toLong(), l.t, l.meters, l.movingS, l.topKmh).takeIf { it.meters >= MIN_RIDE_M }
        }

        /** The line ridden, for the map. */
        fun points(ride: Ride): List<LatLon> = ride.file.useLines { ls -> ls.mapNotNull { parse(it)?.at }.toList() }

        /** Every logged fix, for [RideStats]. */
        fun fixes(ride: Ride): List<Fix> = ride.file.useLines { ls -> ls.mapNotNull { s -> parse(s)?.let { Fix(it.t, it.at, it.kmh, it.alt, it.course) } }.toList() }

        fun dir(ctx: android.content.Context) = File(ctx.filesDir, "rides")
    }
}
