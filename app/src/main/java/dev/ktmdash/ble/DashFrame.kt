package dev.ktmdash.ble

import java.util.UUID

/**
 * Everything the centre panel of the dash can show, as one value. The link only sends the
 * slots that changed since the last frame, so a ticking distance doesn't resend the road.
 * Empty text hides a slot.
 */
data class DashFrame(
    val icon: BccuProtocol.TurnIcon? = null,
    val distance: String = "",
    val info: String = "",
    val road: String = "",
    val eta: String = "",
    val remaining: String = "",
) {
    /** (characteristic, plain payload) pairs needed to go from [previous] to this frame. */
    fun writesSince(previous: DashFrame?): List<Pair<UUID, ByteArray>> {
        val out = mutableListOf<Pair<UUID, ByteArray>>()
        fun vis(text: String) = if (text.isEmpty()) BccuProtocol.Visibility.OFF else BccuProtocol.Visibility.FULL
        if (previous == null || previous.icon != icon) out += BccuProtocol.TURN_ICON to BccuProtocol.buildTurnIconPayload(
            icon ?: BccuProtocol.TurnIcon.UNDEFINED,
            if (icon == null) BccuProtocol.Visibility.OFF else BccuProtocol.Visibility.FULL,
        )
        if (previous == null || previous.distance != distance)
            out += BccuProtocol.TURN_DISTANCE to BccuProtocol.buildTurnDistancePayload(distance, vis(distance))
        if (previous == null || previous.info != info)
            out += BccuProtocol.TURN_INFO to BccuProtocol.buildTurnInfoPayload(info, vis(info))
        if (previous == null || previous.road != road)
            out += BccuProtocol.TURN_ROAD to BccuProtocol.buildTurnRoadPayload(road, vis(road))
        if (previous == null || previous.eta != eta)
            out += BccuProtocol.ETA to BccuProtocol.buildEtaPayload(eta, vis(eta))
        if (previous == null || previous.remaining != remaining)
            out += BccuProtocol.REMAINING_DISTANCE to BccuProtocol.buildRemainingDistancePayload(remaining, vis(remaining))
        return out
    }
}
