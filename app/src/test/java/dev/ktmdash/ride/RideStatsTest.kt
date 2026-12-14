package dev.ktmdash.ride

import dev.ktmdash.nav.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.cos
import kotlin.math.sin

class RideStatsTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun at(x: Double, y: Double) = LatLon(12.0 + y / 111_195, 77.0 + x / (111_195 * cos(Math.toRadians(12.0))))

    /** A 50 m circle at 15 m/s is 24.6 degrees of lean, whichever way the course is known. */
    private fun circle(right: Boolean, logged: Boolean) = (0..20).map { s ->
        val a = s * 15.0 / 50
        val x = 50 - 50 * cos(a); val y = 50 * sin(a)
        Fix(s * 1000L, at(if (right) x else -x, y), if (logged) 54.0 else null, null,
            if (logged) (Math.toDegrees(if (right) a else -a) + 360) % 360 else null)
    }

    @Test fun lean() {
        for (logged in listOf(true, false)) {
            val r = RideStats.of(circle(true, logged)); val l = RideStats.of(circle(false, logged))
            assertEquals(24.6, r.right, 1.5); assertEquals(0.0, r.left, .1)
            assertEquals(24.6, l.left, 1.5); assertEquals(0.0, l.right, .1)
        }
    }

    @Test fun launchBrakingAndStops() {
        var y = 0.0
        val f = mutableListOf<Fix>()
        // 0 to 72 km/h at 2 m/s2, cruise, brake at 4 m/s2, wait 30 s, pull away gently.
        fun go(t: Int, v: Double) { y += v; if (v > 1.5) f += Fix(t * 1000L, at(0.0, y), v * 3.6) }
        for (t in 0..10) go(t, 2.0 * t)
        for (t in 11..20) go(t, 20.0)
        for (t in 21..24) go(t, 20 - 4.0 * (t - 20))
        for (t in 55..60) go(t, 5.0)
        val s = RideStats.of(f)
        assertEquals(1, s.stops)
        assertEquals(8.3, s.to60S!!, .5)
        assertEquals(4 / 9.81, s.brakeG, .03)
        assertNull(s.climbM)
    }

    @Test fun oneWaitIsOneStop() {
        fun ride(every: Int) = (0..20).map { Fix(it * 1000L, at(0.0, it * 10.0), 36.0) } +
            (20 + every..110 step every).map { Fix(it * 1000L, at(0.0, 200.0), 0.0) } + (111..130).map { Fix(it * 1000L, at(0.0, 200 + (it - 110) * 10.0), 36.0) }
        assertEquals(1, RideStats.of(ride(10)).stops)
        assertEquals(1, RideStats.of(ride(3)).stops)
    }

    @Test fun climbIgnoresWobble() {
        val f = (0..200).map { Fix(it * 1000L, at(0.0, it * 10.0), 36.0, 900 + it + (if (it % 2 == 0) 3.0 else -3.0)) }
        assertEquals(200.0, RideStats.of(f).climbM!!, 15.0)
        val flat = (0..200).map { Fix(it * 1000L, at(0.0, it * 10.0), 36.0, 900 + (if (it % 2 == 0) 3.0 else -3.0)) }
        assertEquals(0.0, RideStats.of(flat).climbM!!, .1)
    }

    @Test fun readsOldAndNewFiles() {
        val old = tmp.newFile("1700000000000.csv").apply { writeText((0..60).joinToString("") {
            "${1700000000000 + it * 1000L},${12.0 + it * 10 / 111195.0},77.000000,${it * 10},$it,36.0\n" }) }
        RideLog(tmp.root).apply {
            for (i in 61..120) add(1700000000000 + i * 1000L, LatLon(12.0 + i * 10 / 111195.0, 77.0), 10.0, 910.0, 0.0)
        }
        val r = RideLog.list(tmp.root).single()
        assertEquals(old, r.file); assertEquals(1200.0, r.meters, 15.0)
        val f = RideLog.fixes(r)
        assertNull(f.first().kmh); assertEquals(36.0, f.last().kmh!!, .1); assertEquals(910.0, f.last().altM!!, .1)
        assertTrue(RideStats.of(f).deepest < 2)
        RideStats.of(emptyList()); RideStats.of(f.take(1))
    }
}
