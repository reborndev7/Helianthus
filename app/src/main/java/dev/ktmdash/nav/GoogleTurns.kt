package dev.ktmdash.nav

import com.google.android.libraries.mapsplatform.turnbyturn.model.Maneuver as M
import dev.ktmdash.ble.BccuProtocol.TurnIcon
import dev.ktmdash.ble.DashFrame
import java.util.Calendar

/**
 * Google Navigation's turn feed in the dash's terms: its maneuver codes as dash arrows, and
 * one step plus the trip totals as a centre-panel frame. Pure, so it runs as a JVM test.
 */
object GoogleTurns {

    fun icon(maneuver: Int, roundaboutExit: Int?): TurnIcon = when (maneuver) {
        M.DEPART -> TurnIcon.START
        M.DESTINATION, M.DESTINATION_LEFT, M.DESTINATION_RIGHT -> TurnIcon.END
        M.TURN_LEFT -> TurnIcon.QUITE_LEFT
        M.TURN_RIGHT -> TurnIcon.QUITE_RIGHT
        M.TURN_SLIGHT_LEFT -> TurnIcon.LIGHT_LEFT
        M.TURN_SLIGHT_RIGHT -> TurnIcon.LIGHT_RIGHT
        M.TURN_SHARP_LEFT -> TurnIcon.HEAVY_LEFT
        M.TURN_SHARP_RIGHT -> TurnIcon.HEAVY_RIGHT
        M.TURN_KEEP_LEFT, M.FORK_LEFT, M.MERGE_LEFT -> TurnIcon.KEEP_LEFT
        M.TURN_KEEP_RIGHT, M.FORK_RIGHT, M.MERGE_RIGHT -> TurnIcon.KEEP_RIGHT
        // Clockwise is a right-hand U (left-hand traffic, as in India).
        M.TURN_U_TURN_CLOCKWISE, M.ON_RAMP_U_TURN_CLOCKWISE, M.OFF_RAMP_U_TURN_CLOCKWISE -> TurnIcon.UTURN_RIGHT
        M.TURN_U_TURN_COUNTERCLOCKWISE, M.ON_RAMP_U_TURN_COUNTERCLOCKWISE, M.OFF_RAMP_U_TURN_COUNTERCLOCKWISE -> TurnIcon.UTURN_LEFT
        M.ON_RAMP_LEFT, M.ON_RAMP_KEEP_LEFT, M.ON_RAMP_SLIGHT_LEFT, M.ON_RAMP_SHARP_LEFT, M.ON_RAMP_UNSPECIFIED -> TurnIcon.ENTER_HIGHWAY_LEFT_LANE
        M.ON_RAMP_RIGHT, M.ON_RAMP_KEEP_RIGHT, M.ON_RAMP_SLIGHT_RIGHT, M.ON_RAMP_SHARP_RIGHT -> TurnIcon.ENTER_HIGHWAY_RIGHT_LANE
        M.OFF_RAMP_LEFT, M.OFF_RAMP_KEEP_LEFT, M.OFF_RAMP_SLIGHT_LEFT, M.OFF_RAMP_SHARP_LEFT, M.OFF_RAMP_UNSPECIFIED -> TurnIcon.LEAVE_HIGHWAY_LEFT_LANE
        M.OFF_RAMP_RIGHT, M.OFF_RAMP_KEEP_RIGHT, M.OFF_RAMP_SLIGHT_RIGHT, M.OFF_RAMP_SHARP_RIGHT -> TurnIcon.LEAVE_HIGHWAY_RIGHT_LANE
        M.FERRY_BOAT, M.FERRY_TRAIN -> TurnIcon.FERRY
        in ROUNDABOUT_CW -> Router.rab(roundaboutExit ?: guessExit(maneuver, clockwise = true), lh = true)
        in ROUNDABOUT_CCW -> Router.rab(roundaboutExit ?: guessExit(maneuver, clockwise = false), lh = false)
        else -> TurnIcon.GO_STRAIGHT // straight, name change, merge, leaving a roundabout, unknown
    }

    private val ROUNDABOUT_CW = setOf(
        M.ROUNDABOUT_CLOCKWISE, M.ROUNDABOUT_STRAIGHT_CLOCKWISE, M.ROUNDABOUT_LEFT_CLOCKWISE, M.ROUNDABOUT_RIGHT_CLOCKWISE,
        M.ROUNDABOUT_SLIGHT_LEFT_CLOCKWISE, M.ROUNDABOUT_SLIGHT_RIGHT_CLOCKWISE, M.ROUNDABOUT_SHARP_LEFT_CLOCKWISE,
        M.ROUNDABOUT_SHARP_RIGHT_CLOCKWISE, M.ROUNDABOUT_U_TURN_CLOCKWISE,
    )
    private val ROUNDABOUT_CCW = setOf(
        M.ROUNDABOUT_COUNTERCLOCKWISE, M.ROUNDABOUT_STRAIGHT_COUNTERCLOCKWISE, M.ROUNDABOUT_LEFT_COUNTERCLOCKWISE,
        M.ROUNDABOUT_RIGHT_COUNTERCLOCKWISE, M.ROUNDABOUT_SLIGHT_LEFT_COUNTERCLOCKWISE, M.ROUNDABOUT_SLIGHT_RIGHT_COUNTERCLOCKWISE,
        M.ROUNDABOUT_SHARP_LEFT_COUNTERCLOCKWISE, M.ROUNDABOUT_SHARP_RIGHT_COUNTERCLOCKWISE, M.ROUNDABOUT_U_TURN_COUNTERCLOCKWISE,
    )

    /** Exit count when Google gives none: the near-side turn is first, straight second, far side third, U fourth. */
    private fun guessExit(m: Int, clockwise: Boolean): Int {
        val left = m in setOf(M.ROUNDABOUT_LEFT_CLOCKWISE, M.ROUNDABOUT_SLIGHT_LEFT_CLOCKWISE, M.ROUNDABOUT_SHARP_LEFT_CLOCKWISE,
            M.ROUNDABOUT_LEFT_COUNTERCLOCKWISE, M.ROUNDABOUT_SLIGHT_LEFT_COUNTERCLOCKWISE, M.ROUNDABOUT_SHARP_LEFT_COUNTERCLOCKWISE)
        val right = m in setOf(M.ROUNDABOUT_RIGHT_CLOCKWISE, M.ROUNDABOUT_SLIGHT_RIGHT_CLOCKWISE, M.ROUNDABOUT_SHARP_RIGHT_CLOCKWISE,
            M.ROUNDABOUT_RIGHT_COUNTERCLOCKWISE, M.ROUNDABOUT_SLIGHT_RIGHT_COUNTERCLOCKWISE, M.ROUNDABOUT_SHARP_RIGHT_COUNTERCLOCKWISE)
        return when {
            m == M.ROUNDABOUT_U_TURN_CLOCKWISE || m == M.ROUNDABOUT_U_TURN_COUNTERCLOCKWISE -> 4
            left -> if (clockwise) 1 else 3
            right -> if (clockwise) 3 else 1
            else -> 2
        }
    }

    /** Which of the steps ahead to show: the current one, or the first turn while still setting off. */
    fun shownStep(maneuvers: List<Int>): Int = if (maneuvers.size > 1 && maneuvers[0] == M.DEPART) 1 else 0

    /** The centre panel for one feed update; null without a current step. */
    fun frame(
        maneuver: Int, roundaboutExit: Int?, road: String?, instruction: String?,
        toStepM: Int?, toDestS: Int?, toDestM: Int?, nowMs: Long = System.currentTimeMillis(),
        nextManeuver: Int? = null, nextExit: Int? = null, nextGapM: Int? = null,
    ): DashFrame {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs + (toDestS ?: 0) * 1000L }
        return DashFrame(
            icon = icon(maneuver, roundaboutExit),
            distance = toStepM?.let { Guide.distance(it.toDouble()) }.orEmpty(),
            info = if (nextManeuver == null || nextGapM == null) "" else
                NavParse.chain(icon(maneuver, roundaboutExit), icon(nextManeuver, nextExit), nextGapM.toDouble()).orEmpty(),
            road = (road?.ifBlank { null } ?: instruction.orEmpty()).take(32),
            eta = if (toDestS == null) "" else "%d:%02d".format(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE)),
            remaining = toDestM?.let { Guide.distance(it.toDouble()) }.orEmpty(),
        )
    }
}
