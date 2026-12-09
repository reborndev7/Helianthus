package dev.ktmdash.ble

import java.util.UUID

/** The five text slots of the dash centre panel, with their protocol character limits. */
/** [where] names the slot by its place on the dash, for riders; [label] is KTM's own name. */
enum class Slot(val label: String, val max: Int, val where: String) {
    // Top to bottom beside the turn arrow, as a 250 Duke Gen 3 draws them (field photos 2026-12-09).
    DISTANCE("Distance", BccuProtocol.TURN_DISTANCE_MAX, "2. Big bold line"),
    INFO("Info", BccuProtocol.TURN_INFO_MAX, "3. Line under the big one"),
    ROAD("Road", BccuProtocol.TURN_ROAD_MAX, "1. Small top line"),
    ETA("ETA", BccuProtocol.ETA_MAX, "4. Flag line"),
    REMAINING("Remaining", BccuProtocol.REMAINING_DISTANCE_MAX, "5. Bottom line");

    companion object {
        /** Top to bottom on the dash. */
        val ON_DASH = listOf(ROAD, DISTANCE, INFO, ETA, REMAINING)
    }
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
            if (previous != null && previous.text(slot) == text(slot) && (slot in previous.dim) == (slot in dim)) continue
            // The dash ignores "off" on ETA and draws an "88:88" placeholder: a blank shows nothing instead.
            val t = if (slot == Slot.ETA && text(slot).isEmpty()) " " else text(slot)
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
