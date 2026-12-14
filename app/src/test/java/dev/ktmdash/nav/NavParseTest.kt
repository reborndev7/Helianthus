package dev.ktmdash.nav

import dev.ktmdash.ble.BccuProtocol.TurnIcon
import org.junit.Assert.assertEquals
import org.junit.Test

class NavParseTest {

    @Test fun classicLayout() {
        val f = NavParse.frame("400 m", "Turn left towards Outer Ring Rd", null, "22 min · 9.7 km · 2:12 pm ETA")
        assertEquals("400 m", f.distance)
        assertEquals("Turn left towards Outer Ring Rd", f.road)
        assertEquals(TurnIcon.QUITE_LEFT, f.icon)
        assertEquals("14:12", f.eta)
        assertEquals("9.7 km", f.remaining)
    }

    @Test fun newerTitleOnlyLayout() {
        val f = NavParse.frame("1.2 km · Slight right onto NH-44", null, "1.2 km", null)
        assertEquals("1.2 km", f.distance)
        assertEquals("Slight right onto NH-44", f.road)
        assertEquals(TurnIcon.LIGHT_RIGHT, f.icon)
    }

    @Test fun roadNamesDoNotFakeManeuvers() {
        assertEquals(TurnIcon.QUITE_LEFT, NavParse.frame("200 m", "Turn left onto Harding Rd", null, null).icon)
        assertEquals(TurnIcon.GO_STRAIGHT, NavParse.frame("2 km", "Continue onto Right Bank Rd", null, null).icon)
    }

    @Test fun roundaboutUturnArrival() {
        assertEquals(TurnIcon.RAB_SECT_3_LH, NavParse.maneuver("at the roundabout, take the 3rd exit"))
        assertEquals(TurnIcon.RAB_SECT_3_RH, NavParse.maneuver("at the roundabout, take the 3rd exit", leftHandTraffic = false))
        assertEquals(TurnIcon.UTURN_RIGHT, NavParse.maneuver("make a u-turn right"))
        assertEquals(TurnIcon.END, NavParse.maneuver("arrive at koramangala"))
        // An ETA line is not an arrival.
        assertEquals(null, NavParse.maneuver("arrive at 16:51"))
    }

    @Test fun twelveAmEta() {
        assertEquals("00:05" to null, NavParse.status("12:05 am ETA"))
    }

    @Test fun aLandmarksSideIsNotTheTurn() {
        assertEquals(TurnIcon.QUITE_RIGHT, NavParse.maneuver("turn right at hp petrol pump (on the left)"))
        assertEquals(TurnIcon.LIGHT_RIGHT, NavParse.maneuver("slight right after the temple on your left"))
        assertEquals(TurnIcon.QUITE_LEFT, NavParse.maneuver("turn left at right lane cafe"))
        assertEquals(TurnIcon.KEEP_LEFT, NavParse.maneuver("keep to the left"))
        assertEquals(TurnIcon.END, NavParse.maneuver("your destination will be on the right"))
    }
}
