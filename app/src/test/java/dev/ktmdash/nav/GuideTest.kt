package dev.ktmdash.nav

import dev.ktmdash.ble.BccuProtocol.TurnIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideTest {
    // East about 1.09 km, then north about 1.11 km.
    private val route = Route(
        listOf(LatLon(12.0, 77.0), LatLon(12.0, 77.01), LatLon(12.01, 77.01)),
        listOf(
            Step(TurnIcon.START, "Head east", "MG Road", 1090.0, 0),
            Step(TurnIcon.QUITE_LEFT, "Turn left onto Church Street", "Church Street", 1110.0, 1),
            Step(TurnIcon.END, "Arrive", "", 0.0, 2),
        ),
        2200.0, 600.0,
    )

    @Test fun nextTurnDistanceAndFrame() {
        val g = Guide(route)
        val s = g.update(LatLon(12.0, 77.005), nowMs = 0)
        assertEquals(1, s.step)
        assertEquals(545.0, s.toTurnM, 15.0)
        assertEquals(TurnIcon.QUITE_LEFT, s.frame.icon)
        assertEquals("Church Street", s.frame.road)
        assertTrue(s.frame.distance, s.frame.distance in setOf("540 m", "550 m"))
        assertEquals("1.7 km", s.frame.remaining)
        assertFalse(s.offRoute); assertFalse(s.arrived)
    }

    @Test fun afterTheTurnPointsAtArrival() {
        val s = Guide(route).update(LatLon(12.005, 77.01))
        assertEquals(TurnIcon.END, s.frame.icon)
    }

    @Test fun offRouteAfterThreeFarFixes() {
        val g = Guide(route)
        val far = LatLon(12.002, 77.005) // about 220 m north of the first leg
        assertFalse(g.update(far).offRoute)
        assertFalse(g.update(far).offRoute)
        assertTrue(g.update(far).offRoute)
        assertFalse(g.update(LatLon(12.0, 77.006)).offRoute)
    }

    @Test fun arrives() {
        assertTrue(Guide(route).update(LatLon(12.0099, 77.01)).arrived)
    }

    @Test fun distanceText() {
        assertEquals("40 m", Guide.distance(42.0))
        assertEquals("1.0 km", Guide.distance(996.0))
        assertEquals("12 km", Guide.distance(12_400.0))
    }

    @Test fun aMissedTurnIsSeenByHeadingWithinSeconds() {
        val g = Guide(route)
        // Straight on east past the left turn, 8 m a second.
        val off = (1..10).first { g.update(LatLon(12.0, 77.01 + it * 8 / 108_800.0), course = 90.0).offRoute }
        assertTrue("$off s", off <= 5)
    }

    @Test fun theTurnItselfAndAWanderingFixAreNotADetour() {
        val g = Guide(route)
        for (m in listOf(-24, -16, -8, 0)) assertFalse(g.update(LatLon(12.0, 77.01 + m / 108_800.0), course = 90.0).offRoute)
        for (m in 1..6) assertFalse(g.update(LatLon(12.0 + m * 8 / 111_195.0, 77.01 + 12 / 108_800.0), course = 0.0).offRoute)
        // 30 m off on a wide road, still heading the route's way.
        for (m in 7..12) assertFalse(g.update(LatLon(12.0 + m * 8 / 111_195.0, 77.01 + 30 / 108_800.0), course = 5.0).offRoute)
    }
}
