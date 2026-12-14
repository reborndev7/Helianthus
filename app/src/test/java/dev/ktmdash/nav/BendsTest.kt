package dev.ktmdash.nav

import dev.ktmdash.ble.BccuProtocol.TurnIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class BendsTest {
    /** Metres east and north of a point in Bengaluru. */
    private fun p(x: Double, y: Double) = LatLon(12.0 + y / 111_195, 77.0 + x / (111_195 * cos(Math.toRadians(12.0))))

    private fun find(pts: List<LatLon>): List<Bend> {
        val along = DoubleArray(pts.size).also { for (i in 1 until pts.size) it[i] = it[i - 1] + Guide.meters(pts[i - 1], pts[i]) }
        return Bends.find(pts, along)
    }

    // 400 m north, then left, right, left every 60 m, then 600 m on: a zig-zag with no junctions.
    private val zigzag = listOf(p(0.0, 0.0), p(0.0, 400.0), p(-60.0, 400.0), p(-60.0, 460.0), p(-120.0, 460.0), p(-120.0, 1060.0))

    @Test fun zigzagGivesEveryTurnInOrder() {
        val b = find(zigzag)
        assertEquals(listOf(TurnIcon.QUITE_LEFT, TurnIcon.QUITE_RIGHT, TurnIcon.QUITE_LEFT, TurnIcon.QUITE_RIGHT), b.map { it.icon })
        listOf(400.0, 460.0, 520.0, 580.0).zip(b).forEach { (want, got) -> assertEquals(want, got.atM, 10.0) }
    }

    @Test fun straightAndSweepingRoadsStayQuiet() {
        assertTrue(find(listOf(p(0.0, 0.0), p(0.0, 1000.0))).isEmpty())
        // A highway curve: 90 degrees on a 200 m radius.
        assertTrue(find((0..45).map { p(200 - 200 * cos(it * PI / 90), 200 * sin(it * PI / 90)) }).isEmpty())
        // Shorter than one bend can be.
        assertTrue(find(listOf(p(0.0, 0.0), p(0.0, 10.0))).isEmpty())
    }

    @Test fun hairpinIsOneSharpBend() {
        // 200 m up, 200 degrees round to the right on a 15 m radius, and back down.
        val arc = (0..20).map { val a = it * 10 * PI / 180; p(15 - 15 * cos(a), 200 + 15 * sin(a)) }
        val end = p(29.0 - 68, 195.0 - 188)
        assertEquals(listOf(TurnIcon.HEAVY_RIGHT), find(listOf(p(0.0, 0.0)) + arc + end).map { it.icon })
    }

    private fun ride(vararg steps: Step) = Guide(Route(zigzag, steps.toList(), 1240.0, 100.0))
    private val start = Step(TurnIcon.START, "Head north", "", 0.0, 0)
    private val end = Step(TurnIcon.END, "Arrive", "", 0.0, 5)

    @Test fun bendsShowBeforeAFarTurnButOnlyWhenNear() {
        val g = ride(start, end)
        assertEquals(TurnIcon.END, g.update(p(0.0, 50.0)).frame.icon) // 350 m away: too early
        val s = g.update(p(0.0, 200.0))
        assertEquals(TurnIcon.QUITE_LEFT, s.frame.icon)
        assertEquals("200 m", s.frame.distance)
        assertEquals("Bend left", s.frame.info)
        assertEquals("Route bends left", s.frame.road)
        assertEquals(1, s.step) // the directions list still points at the real step
        assertEquals(TurnIcon.QUITE_RIGHT, g.update(p(-30.0, 400.0)).frame.icon)
    }

    @Test fun anAnnouncedTurnIsNotRepeatedAsABend() {
        val g = ride(start, Step(TurnIcon.QUITE_LEFT, "Turn left onto MG Road", "MG Road", 60.0, 1), end)
        assertEquals("MG Road", g.update(p(0.0, 300.0)).frame.road)
        // Just past it, the next bend shows, not the turn already taken.
        assertEquals(TurnIcon.QUITE_RIGHT, g.update(p(-10.0, 400.0)).frame.icon)
    }

    @Test fun straightOnWhereTheRoadBendsShowsTheBend() {
        val g = ride(start, Step(TurnIcon.GO_STRAIGHT, "Continue", "MG Road", 60.0, 1), end)
        assertEquals(TurnIcon.QUITE_LEFT, g.update(p(0.0, 300.0)).frame.icon)
    }

    @Test fun offTheLineNoBends() {
        val g = ride(start, end)
        g.update(p(0.0, 200.0))
        assertEquals(TurnIcon.END, g.update(p(200.0, 250.0)).frame.icon)
        assertNull(g.pos)
    }

    @Test fun countsDownToNowNotToTheFix() {
        assertEquals("180 m", ride(start, end).update(p(0.0, 200.0), aheadM = 20.0).frame.distance)
    }

    @Test fun picksUpMidRouteOnTheFirstFix() {
        // Google may hand over the line with the part already ridden.
        val pts = (0..300).map { p(0.0, it * 10.0) }
        val s = Guide(Route(pts, listOf(Step(TurnIcon.END, "", "", 0.0, 300)), 3000.0, 100.0)).update(p(0.0, 2500.0))
        assertEquals(500.0, s.toTurnM, 5.0)
    }

    @Test fun closeTurnsAreToldTogether() {
        assertEquals("Left then right", NavParse.chain(TurnIcon.QUITE_LEFT, TurnIcon.LIGHT_RIGHT, 80.0))
        assertEquals("Left then exit 2", NavParse.chain(TurnIcon.QUITE_LEFT, TurnIcon.RAB_SECT_2_LH, 80.0))
        assertNull(NavParse.chain(TurnIcon.QUITE_LEFT, TurnIcon.QUITE_RIGHT, 400.0))
        assertNull(NavParse.chain(TurnIcon.GO_STRAIGHT, TurnIcon.QUITE_RIGHT, 80.0))
    }

    @Test fun aLeftBendNeverHidesANearRightTurn() {
        // The road swings left at 520 m, 60 m before the announced right turn at 580 m.
        val g = ride(start, Step(TurnIcon.QUITE_RIGHT, "Turn right onto MG Road", "MG Road", 600.0, 4), end)
        g.update(p(0.0, 390.0))
        val s = g.update(p(-60.0, 440.0))
        assertEquals(TurnIcon.QUITE_RIGHT, s.frame.icon)
        assertEquals("MG Road", s.frame.road)
    }
}
