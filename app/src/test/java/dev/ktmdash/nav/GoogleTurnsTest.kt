package dev.ktmdash.nav

import com.google.android.libraries.mapsplatform.turnbyturn.model.Maneuver as M
import dev.ktmdash.ble.BccuProtocol.TurnIcon
import org.junit.Assert.assertEquals
import org.junit.Test

class GoogleTurnsTest {

    @Test fun turns() {
        assertEquals(TurnIcon.QUITE_LEFT, GoogleTurns.icon(M.TURN_LEFT, null))
        assertEquals(TurnIcon.LIGHT_RIGHT, GoogleTurns.icon(M.TURN_SLIGHT_RIGHT, null))
        assertEquals(TurnIcon.UTURN_RIGHT, GoogleTurns.icon(M.TURN_U_TURN_CLOCKWISE, null))
        assertEquals(TurnIcon.END, GoogleTurns.icon(M.DESTINATION_LEFT, null))
        assertEquals(TurnIcon.GO_STRAIGHT, GoogleTurns.icon(M.NAME_CHANGE, null))
        assertEquals(TurnIcon.LEAVE_HIGHWAY_LEFT_LANE, GoogleTurns.icon(M.OFF_RAMP_KEEP_LEFT, null))
    }

    @Test fun roundaboutsUseGooglesExitElseTheDirection() {
        // India drives on the left: roundabouts run clockwise.
        assertEquals(TurnIcon.RAB_SECT_3_LH, GoogleTurns.icon(M.ROUNDABOUT_STRAIGHT_CLOCKWISE, 3))
        assertEquals(TurnIcon.RAB_SECT_1_LH, GoogleTurns.icon(M.ROUNDABOUT_LEFT_CLOCKWISE, null))
        assertEquals(TurnIcon.RAB_SECT_3_LH, GoogleTurns.icon(M.ROUNDABOUT_RIGHT_CLOCKWISE, null))
        assertEquals(TurnIcon.RAB_SECT_1_RH, GoogleTurns.icon(M.ROUNDABOUT_RIGHT_COUNTERCLOCKWISE, null))
        assertEquals(TurnIcon.GO_STRAIGHT, GoogleTurns.icon(M.ROUNDABOUT_EXIT_CLOCKWISE, null))
    }

    @Test fun frameFitsTheDash() {
        val f = GoogleTurns.frame(M.TURN_RIGHT, null, "", "Turn right onto Old Airport Road towards Whitefield", 240, 1_800, 12_400, nowMs = 0)
        assertEquals(TurnIcon.QUITE_RIGHT, f.icon)
        assertEquals("240 m", f.distance)
        assertEquals("12 km", f.remaining)
        assertEquals(32, f.road.length) // no road name: the instruction, cut to the slot
    }

    @Test fun settingOffShowsTheFirstTurn() {
        assertEquals(1, GoogleTurns.shownStep(listOf(M.DEPART, M.TURN_LEFT, M.TURN_RIGHT)))
        assertEquals(0, GoogleTurns.shownStep(listOf(M.TURN_LEFT, M.TURN_RIGHT)))
        assertEquals(0, GoogleTurns.shownStep(listOf(M.DEPART))) // nothing after it: the start arrow stays
        assertEquals(0, GoogleTurns.shownStep(emptyList()))
    }
}
