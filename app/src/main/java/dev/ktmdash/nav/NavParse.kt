/* Parsing ported from KTM-Nav-GEN3 ("Navigator Gen3"), https://github.com/Pavanayi1/KTM-Nav-GEN3
 * (NavFields, TurnIconHeuristic text layer, AppNotificationListener ETA parsing).
 * Copyright (c) 2026 OpenDash contributors. MIT License, see assets/licenses/KTM-Nav-GEN3.txt. */
package dev.ktmdash.nav

import dev.ktmdash.ble.BccuProtocol.TurnIcon
import dev.ktmdash.ble.DashFrame

/**
 * Turns one Google Maps (or OsmAnd) guidance notification into a [DashFrame].
 * Pure strings in, frame out, so it runs in JVM tests.
 *
 * Maps layouts seen in the wild:
 *  - classic: title "400 m", text "towards 1st Main Rd"
 *  - newer:   title "400 m · Turn left onto 1st Main Rd", text empty,
 *             bare distance in android.shortCriticalText
 *  - status row in subText: "22 min · 9.7 km · 2:12 pm ETA"
 */
object NavParse {

    const val EXTRA_SHORT_CRITICAL_TEXT = "android.shortCriticalText"

    // ponytail: text maneuver parsing only. Upstream also classifies the largeIcon bitmap
    // (TFLite + ink heuristic); add it if a ride shows notifications with no maneuver words.
    /** [leftHandTraffic]: roundabouts turn clockwise (India), so the dash gets its LH glyphs. */
    fun frame(title: String?, text: String?, shortCritical: String?, subText: String?, leftHandTraffic: Boolean = true): DashFrame {
        val (distance, road) = split(title, text, shortCritical)
        val (eta, remaining) = status(subText.orEmpty())
        val words = listOfNotNull(title, text).joinToString(" ") { withoutRoadName(it) }.lowercase()
        return DashFrame(
            icon = maneuver(words, leftHandTraffic),
            distance = distance.orEmpty(),
            road = road.orEmpty(),
            eta = eta.orEmpty(),
            remaining = remaining.orEmpty(),
        )
    }

    // ---- distance / road ----

    private val DISTANCE = Regex("""^\d+(?:[.,]\d+)?\s*(?:km|mi|ft|yd|m)$""", RegexOption.IGNORE_CASE)
    // No hyphens: they live inside Indian road names ("NH-44").
    private val SEPARATOR = Regex("""\s*[·•|]\s*""")

    private fun isDistance(s: String) = DISTANCE.matches(s.trim())

    internal fun split(title: String?, text: String?, shortCritical: String?): Pair<String?, String?> {
        val t = title?.trim().orEmpty()
        val x = text?.trim().orEmpty()
        val critical = shortCritical?.trim()?.takeIf { it.isNotEmpty() }
        if (x.isNotEmpty()) return t.ifEmpty { critical } to x
        if (t.isEmpty()) return critical to null
        val parts = t.split(SEPARATOR, limit = 2)
        if (parts.size == 2 && isDistance(parts[0])) return parts[0].trim() to parts[1].trim().ifEmpty { null }
        if (critical != null && t.startsWith(critical)) {
            return critical to t.removePrefix(critical).trimStart(' ', '·', '•', '|').trim().ifEmpty { null }
        }
        if (isDistance(t)) return t to null
        return critical to t
    }

    // ---- ETA / remaining ----

    private val CLOCK = Regex("""(\d{1,2}):(\d{2})\s*(am|pm)?""", RegexOption.IGNORE_CASE)
    private val TRIP_DISTANCE = Regex("""\d+(?:[.,]\d+)?\s*(?:km|mi|m)\b""", RegexOption.IGNORE_CASE)

    /** Dash wants strict "HH:MM", no am/pm. */
    internal fun status(subText: String): Pair<String?, String?> {
        var eta: String? = null
        var distance: String? = null
        for (seg in subText.split("·", "•", "-", "–", "—", "|").map { it.trim() }.filter { it.isNotEmpty() }) {
            if (eta == null) CLOCK.find(seg)?.let { m ->
                var h = m.groupValues[1].toInt()
                when (m.groupValues[3].lowercase()) { "pm" -> if (h < 12) h += 12; "am" -> if (h == 12) h = 0 }
                eta = "%02d:%s".format(h, m.groupValues[2])
            }
            if (distance == null && TRIP_DISTANCE.matches(seg)) distance = seg
        }
        return eta to distance
    }

    // ---- maneuver ----

    /** Road names are not maneuvers: "Turn left onto Harding Rd" must not read "hard". */
    private val ROAD_TAIL = Regex("""\b(?:onto|towards?|into)\b.*""", RegexOption.IGNORE_CASE)
    internal fun withoutRoadName(field: String) = ROAD_TAIL.replace(field, "")

    private val ARRIVAL = listOf(
        "you have arrived", "you've arrived", "you are arriving", "you're arriving",
        "arriving at your destination", "arrive at your destination", "reached your destination",
        "destination reached", "your destination is", "destination is on", "destination will be on",
        "destination ahead", "destination on the",
    )
    // "Arrive at <place>" is arrival; "Arrive at 16:51" is an ETA.
    private val ARRIVE_AT_PLACE = Regex("""\barrive\s+(?:at|in|on)\s+(?!\d{1,2}\s*[:.]\s*\d{2})""")
    private val LANDMARK_SIDE = Regex("""\([^)]*\)|\b(?:on|to) (?:the|your) (?:left|right)\b""")
    private val SIDE = Regex("""\b(?:left|right)\b""")
    private val wordCache = HashMap<String, Regex>()
    private fun String.has(word: String) = wordCache.getOrPut(word) { Regex("""\b${Regex.escape(word)}\b""") }.containsMatchIn(this)

    /** Most specific phrases first, so "sharp left" isn't swallowed by "left". */
    internal fun maneuver(words: String, leftHandTraffic: Boolean = true): TurnIcon? {
        // Landmarks have sides of their own: "Turn right at the petrol pump (on the left)" is a right turn.
        val t = words.replace(LANDMARK_SIDE, " ").takeIf { SIDE.containsMatchIn(it) } ?: words
        if (t.isBlank()) return null
        // Both named: the first one is the turn.
        val side = SIDE.find(t)?.value
        val left = side == "left"; val right = side == "right"
        fun lr(l: TurnIcon, r: TurnIcon) = if (left) l else r
        return when {
            t.has("roundabout") || t.has("rotary") -> {
                val exit = roundaboutExit(t)?.coerceIn(1, 16) ?: 2
                TurnIcon.entries.first { it.name == "RAB_SECT_${exit}_${if (leftHandTraffic) "LH" else "RH"}" }
            }
            listOf("u-turn", "u turn", "uturn", "make a u").any { t.contains(it) } ->
                if (right) TurnIcon.UTURN_RIGHT else TurnIcon.UTURN_LEFT
            (t.has("sharp") || t.has("hard")) && (left || right) -> lr(TurnIcon.HEAVY_LEFT, TurnIcon.HEAVY_RIGHT)
            (t.has("slight") || t.has("soft") || t.has("bear")) && (left || right) -> lr(TurnIcon.LIGHT_LEFT, TurnIcon.LIGHT_RIGHT)
            (t.has("keep") || t.has("stay")) && (left || right) -> lr(TurnIcon.KEEP_LEFT, TurnIcon.KEEP_RIGHT)
            t.has("merge") -> lr(TurnIcon.ENTER_HIGHWAY_LEFT_LANE, TurnIcon.ENTER_HIGHWAY_RIGHT_LANE)
            (t.has("exit") || t.has("ramp")) && (left || right) -> lr(TurnIcon.LEAVE_HIGHWAY_LEFT_LANE, TurnIcon.LEAVE_HIGHWAY_RIGHT_LANE)
            ARRIVAL.any { words.contains(it) } || t.has("arrived") || ARRIVE_AT_PLACE.containsMatchIn(t) -> TurnIcon.END
            // Plain "turn left" is a normal 90° turn.
            left && t.has("turn") -> TurnIcon.QUITE_LEFT
            right && t.has("turn") -> TurnIcon.QUITE_RIGHT
            t.has("straight") || t.has("continue") || t.has("head") || t.has("proceed") -> TurnIcon.GO_STRAIGHT
            left -> TurnIcon.QUITE_LEFT
            right -> TurnIcon.QUITE_RIGHT
            else -> null
        }
    }

    /** "left", "right" or "exit 2"; null for anything that isn't a turn. */
    internal fun side(i: TurnIcon): String? = when {
        i.name.startsWith("RAB_SECT_") -> label(i).lowercase()
        "LEFT" in i.name -> "left"
        "RIGHT" in i.name -> "right"
        else -> null
    }

    /** Two turns close together, told at once for the Info slot: "Left then right". Null when [gapM] gives time for each. */
    fun chain(first: TurnIcon, then: TurnIcon, gapM: Double): String? {
        if (gapM > CHAIN_M) return null
        return "${side(first) ?: return null} then ${side(then) ?: return null}".replaceFirstChar { it.uppercase() }
    }
    private const val CHAIN_M = 150.0

    /** Short words for a turn, for the Info slot (16 characters) and the phone preview. */
    fun label(i: TurnIcon): String = when {
        i.name.startsWith("RAB_SECT_") -> "Exit ${i.name.removePrefix("RAB_SECT_").substringBefore('_')}"
        i == TurnIcon.QUITE_LEFT -> "Turn left"
        i == TurnIcon.QUITE_RIGHT -> "Turn right"
        i == TurnIcon.END -> "Arrive"
        i == TurnIcon.GO_STRAIGHT -> "Straight on"
        else -> i.name.lowercase().replace('_', ' ').replace("light ", "slight ").replace("heavy ", "sharp ")
            .replace("uturn", "U-turn").replaceFirstChar { it.uppercase() }
    }.take(16)

    private fun roundaboutExit(t: String): Int? {
        Regex("""(\d+)(?:st|nd|rd|th)?\s+exit""").find(t)?.let { return it.groupValues[1].toIntOrNull() }
        Regex("""exit\s+(\d+)""").find(t)?.let { return it.groupValues[1].toIntOrNull() }
        return listOf("first", "second", "third", "fourth", "fifth").indexOfFirst { t.contains("$it exit") }.takeIf { it >= 0 }?.plus(1)
    }
}
