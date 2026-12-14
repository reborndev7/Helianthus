package dev.ktmdash.ride

import dev.ktmdash.nav.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RideLogTest {
    @get:Rule val tmp = TemporaryFolder()
    private val dir get() = tmp.root
    private val t0 = 1_700_000_000_000L

    /** North at 10 m/s, one fix a second, from second [from]. */
    private fun RideLog.ride(from: Int, seconds: Int, startM: Int = from * 10) {
        for (i in 0..seconds) add(t0 + (from + i) * 1000L, LatLon(12.0 + (startM + i * 10) / 111_195.0, 77.0), 10.0)
    }

    @Test fun totals() {
        RideLog(dir).ride(0, 200)
        val r = RideLog.list(dir).single()
        assertEquals(t0, r.startMs)
        assertEquals(2000.0, r.meters, 15.0)
        assertEquals(200.0, r.movingS, 2.0)
        assertEquals(36.0, r.avgKmh, .5)
        assertEquals(36.0, r.topKmh, .1)
        assertTrue(RideLog.points(r).size > 90) // a point every 10 to 20 m
    }

    @Test fun aFuelStopWithARestartIsTheSameRide() {
        RideLog(dir).ride(0, 100)
        RideLog(dir).ride(100 + 600, 100, startM = 1000) // ten minutes later, the app started again
        val r = RideLog.list(dir).single()
        assertEquals(2000.0, r.meters, 30.0)
        assertEquals(200.0, r.movingS, 4.0) // the stop isn't riding time
    }

    @Test fun aLongStopStartsANewRide() {
        val log = RideLog(dir)
        log.ride(0, 100); log.ride(100 + 3600, 80, startM = 1000)
        assertEquals(listOf(800.0, 1000.0), RideLog.list(dir).map { Math.round(it.meters / 100) * 100.0 })
    }

    @Test fun jumpsAndShufflesAreNotRides() {
        val log = RideLog(dir)
        log.ride(0, 100)
        log.add(t0 + 101_000, LatLon(13.0, 77.0), 10.0) // 110 km in a second
        assertEquals(1000.0, RideLog.list(dir).single().meters, 15.0)
        tmp.root.listFiles()!!.forEach { it.delete() }
        RideLog(dir).ride(0, 10)
        assertTrue(RideLog.list(dir).isEmpty())
    }

    @Test fun aLineCutOffByADeadBatteryIsIgnored() {
        RideLog(dir).ride(0, 100)
        val f = dir.listFiles()!!.single()
        f.appendText("1700000101000,12.0")
        assertEquals(1000.0, RideLog.list(dir).single().meters, 15.0)
        RideLog(dir).ride(101, 100)
        assertEquals(2000.0, RideLog.list(dir).single().meters, 40.0)
    }
}
