package dev.ktmdash.ble

import java.util.UUID

/** The five text slots of the dash centre panel, with their protocol character limits. */
enum class Slot(val label: String, val max: Int) {
    DISTANCE("Distance", BccuProtocol.TURN_DISTANCE_MAX),
    INFO("Info", BccuProtocol.TURN_INFO_MAX),
    ROAD("Road", BccuProtocol.TURN_ROAD_MAX),
    ETA("ETA", BccuProtocol.ETA_MAX),
    REMAINING("Remaining", BccuProtocol.REMAINING_DISTANCE_MAX),
}

/**
 * Everything the centre panel of the dash can show, as one value. The link only sends the
 * slots that changed since the last frame, so a ticking distance doesn't resend the road.
 * Empty text hides a slot; a slot in [dim] is sent at half visibility.
 */
data class DashFrame(
    val icon: BccuProtocol.TurnIcon? = null,
    val distance: String = "",
    val info: String = "",
    val road: String = "",
    val eta: String = "",
    val remaining: String = "",
    val dim: Set<Slot> = emptySet(),
) {
    fun text(slot: Slot) = when (slot) {
        Slot.DISTANCE -> distance; Slot.INFO -> info; Slot.ROAD -> road; Slot.ETA -> eta; Slot.REMAINING -> remaining
    }

    /** (characteristic, plain payload) pairs needed to go from [previous] to this frame. */
    fun writesSince(previous: DashFrame?): List<Pair<UUID, ByteArray>> {
        val out = mutableListOf<Pair<UUID, ByteArray>>()
        if (previous == null || previous.icon != icon) out += BccuProtocol.TURN_ICON to BccuProtocol.buildTurnIconPayload(
            icon ?: BccuProtocol.TurnIcon.UNDEFINED,
            if (icon == null) BccuProtocol.Visibility.OFF else BccuProtocol.Visibility.FULL,
        )
        for (slot in Slot.entries) {
            val t = text(slot)
            if (previous != null && previous.text(slot) == t && (slot in previous.dim) == (slot in dim)) continue
            val vis = when {
                t.isEmpty() -> BccuProtocol.Visibility.OFF
                slot in dim -> BccuProtocol.Visibility.HALF
                else -> BccuProtocol.Visibility.FULL
            }
            out += when (slot) {
                Slot.DISTANCE -> BccuProtocol.TURN_DISTANCE to BccuProtocol.buildTurnDistancePayload(t, vis)
                Slot.INFO -> BccuProtocol.TURN_INFO to BccuProtocol.buildTurnInfoPayload(t, vis)
                Slot.ROAD -> BccuProtocol.TURN_ROAD to BccuProtocol.buildTurnRoadPayload(t, vis)
                Slot.ETA -> BccuProtocol.ETA to BccuProtocol.buildEtaPayload(t, vis)
                Slot.REMAINING -> BccuProtocol.REMAINING_DISTANCE to BccuProtocol.buildRemainingDistancePayload(t, vis)
            }
        }
        return out
    }

    companion object {
        fun of(texts: Map<Slot, String>, icon: BccuProtocol.TurnIcon? = null, dim: Set<Slot> = emptySet()) = DashFrame(
            icon, texts[Slot.DISTANCE].orEmpty(), texts[Slot.INFO].orEmpty(), texts[Slot.ROAD].orEmpty(),
            texts[Slot.ETA].orEmpty(), texts[Slot.REMAINING].orEmpty(), dim,
        )
    }
}
