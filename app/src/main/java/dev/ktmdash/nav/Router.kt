package dev.ktmdash.nav

import dev.ktmdash.ble.BccuProtocol.TurnIcon
import dev.ktmdash.search.PlaceSearch.Request
import dev.ktmdash.search.PlaceSearch.Response
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

data class LatLon(val lat: Double, val lon: Double)

/** One turn: what to show, the words for the directions list, and where on [Route.points] it happens. */
data class Step(val icon: TurnIcon, val instruction: String, val road: String, val distanceM: Double, val pointIndex: Int)

/** [trafficDelayS]: how much longer than on an empty road (Google only; null when unknown). */
data class Route(val points: List<LatLon>, val steps: List<Step>, val distanceM: Double, val durationS: Double, val trafficDelayS: Double? = null)

/**
 * Turn-by-turn routes, inside the app. Google Routes first when a key is set, then Valhalla
 * (OpenStreetMap, motorcycle profile), then the OSRM demo server. Same health rules as
 * place search: quota benches a provider until midnight, errors and timeouts for five minutes.
 */
class Router(
    private val googleKey: String,
    private val http: (Request) -> Response,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    var androidHeaders: Map<String, String> = emptyMap()
    private val benchedUntil = mutableMapOf<String, Long>()

    /** Roads the rider wants to stay off. The router may still use one when there is no other way. */
    data class Avoid(val tolls: Boolean = false, val highways: Boolean = false, val ferries: Boolean = false)

    /** [heading]: compass course of a moving rider, so a new route carries on ahead instead of asking for a U-turn. */
    fun route(from: LatLon, to: LatLon, twoWheeler: Boolean, leftHandTraffic: Boolean, avoid: Avoid = Avoid(), heading: Int? = null): Route? {
        val providers = listOfNotNull(
            if (googleKey.isNotBlank()) GOOGLE to { google(from, to, twoWheeler, avoid, heading) } else null,
            VALHALLA to { valhalla(from, to, twoWheeler, avoid, heading) },
            OSRM to { osrm(from, to) },
        )
        for ((name, call) in providers) {
            if (clock() < (benchedUntil[name] ?: 0L)) continue
            val res = runCatching(call).getOrNull()
            when {
                res == null || res.code >= 500 -> benchedUntil[name] = clock() + COOLDOWN_MS
                res.code == 429 || res.code == 403 -> benchedUntil[name] = nextMidnight()
                res.code in 200..299 -> {
                    val r = runCatching {
                        when (name) {
                            GOOGLE -> parseGoogle(res.body, leftHandTraffic)
                            VALHALLA -> parseValhalla(res.body, leftHandTraffic)
                            else -> parseOsrm(res.body, leftHandTraffic)
                        }
                    }.getOrNull()
                    if (r != null && r.points.size >= 2) return r
                    benchedUntil[name] = clock() + COOLDOWN_MS
                }
                else -> benchedUntil[name] = clock() + COOLDOWN_MS
            }
        }
        return null
    }

    private fun google(from: LatLon, to: LatLon, twoWheeler: Boolean, avoid: Avoid, heading: Int?): Response {
        fun wp(p: LatLon) = JSONObject().put("location", JSONObject().put("latLng", JSONObject().put("latitude", p.lat).put("longitude", p.lon)))
        val origin = wp(from).apply { heading?.let { getJSONObject("location").put("heading", it) } }
        val body = JSONObject().put("origin", origin).put("destination", wp(to))
            .put("travelMode", if (twoWheeler) "TWO_WHEELER" else "DRIVE").put("languageCode", "en-IN").put("units", "METRIC")
            .put("routingPreference", "TRAFFIC_AWARE")
            // The overview line cuts corners: false bends, and a rider on the road looks off it.
            .put("polylineQuality", "HIGH_QUALITY")
            .put("routeModifiers", JSONObject().put("avoidTolls", avoid.tolls).put("avoidHighways", avoid.highways).put("avoidFerries", avoid.ferries))
        return http(Request(
            "https://routes.googleapis.com/directions/v2:computeRoutes",
            mapOf(
                "X-Goog-Api-Key" to googleKey, "Content-Type" to "application/json",
                "X-Goog-FieldMask" to "routes.distanceMeters,routes.duration,routes.staticDuration,routes.polyline.encodedPolyline," +
                    "routes.legs.steps.distanceMeters,routes.legs.steps.startLocation,routes.legs.steps.navigationInstruction",
            ) + androidHeaders,
            body.toString(), TIMEOUT_MS,
        ))
    }

    private fun valhalla(from: LatLon, to: LatLon, twoWheeler: Boolean, avoid: Avoid, heading: Int?): Response {
        val costing = if (twoWheeler) "motorcycle" else "auto"
        // Valhalla weighs roads 0 (avoid) to 1 (prefer); 0.5 is its default.
        fun w(off: Boolean) = if (off) 0.0 else 0.5
        val body = JSONObject()
            .put("locations", JSONArray().put(JSONObject().put("lat", from.lat).put("lon", from.lon).apply { heading?.let { put("heading", it) } }).put(JSONObject().put("lat", to.lat).put("lon", to.lon)))
            .put("costing", costing)
            .put("costing_options", JSONObject().put(costing, JSONObject()
                .put("use_tolls", w(avoid.tolls)).put("use_highways", w(avoid.highways)).put("use_ferry", w(avoid.ferries))))
            .put("units", "kilometers").put("language", "en-US")
        return http(Request("https://valhalla1.openstreetmap.de/route", mapOf("User-Agent" to UA, "Content-Type" to "application/json"), body.toString(), TIMEOUT_MS))
    }

    private fun osrm(from: LatLon, to: LatLon) = http(Request(
        "https://router.project-osrm.org/route/v1/driving/${from.lon},${from.lat};${to.lon},${to.lat}?overview=full&geometries=polyline6&steps=true",
        mapOf("User-Agent" to UA), null, TIMEOUT_MS,
    ))

    private fun nextMidnight(): Long = Calendar.getInstance().apply {
        timeInMillis = clock(); add(Calendar.DAY_OF_YEAR, 1)
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    companion object {
        const val GOOGLE = "google"
        const val VALHALLA = "valhalla"
        const val OSRM = "osrm"
        const val COOLDOWN_MS = 5 * 60_000L
        const val TIMEOUT_MS = 10_000
        private const val UA = "Helianthus-Android"

        internal fun rab(exit: Int, lh: Boolean) =
            TurnIcon.entries.first { it.name == "RAB_SECT_${exit.coerceIn(1, 16)}_${if (lh) "LH" else "RH"}" }

        /** Valhalla maneuver types, from its API reference. */
        internal fun valhallaIcon(type: Int, exit: Int, lh: Boolean): TurnIcon = when (type) {
            1, 2, 3 -> TurnIcon.START
            4, 5, 6 -> TurnIcon.END
            9 -> TurnIcon.LIGHT_RIGHT
            10 -> TurnIcon.QUITE_RIGHT
            11 -> TurnIcon.HEAVY_RIGHT
            12 -> TurnIcon.UTURN_RIGHT
            13 -> TurnIcon.UTURN_LEFT
            14 -> TurnIcon.HEAVY_LEFT
            15 -> TurnIcon.QUITE_LEFT
            16 -> TurnIcon.LIGHT_LEFT
            18 -> TurnIcon.ENTER_HIGHWAY_RIGHT_LANE
            19 -> TurnIcon.ENTER_HIGHWAY_LEFT_LANE
            20 -> TurnIcon.LEAVE_HIGHWAY_RIGHT_LANE
            21 -> TurnIcon.LEAVE_HIGHWAY_LEFT_LANE
            23 -> TurnIcon.KEEP_RIGHT
            24 -> TurnIcon.KEEP_LEFT
            25 -> TurnIcon.KEEP_MIDDLE
            37 -> TurnIcon.HIGHWAY_KEEP_RIGHT
            38 -> TurnIcon.HIGHWAY_KEEP_LEFT
            26 -> rab(if (exit > 0) exit else 2, lh)
            28 -> TurnIcon.FERRY
            else -> TurnIcon.GO_STRAIGHT // continue, becomes, ramp straight, stay straight, leave roundabout
        }

        internal fun parseValhalla(json: String, lh: Boolean): Route {
            val trip = JSONObject(json).getJSONObject("trip")
            val legs = trip.getJSONArray("legs")
            val points = mutableListOf<LatLon>()
            val steps = mutableListOf<Step>()
            for (l in 0 until legs.length()) {
                val leg = legs.getJSONObject(l)
                val offset = points.size
                points += decodePolyline(leg.getString("shape"), 1e6)
                val ms = leg.getJSONArray("maneuvers")
                for (i in 0 until ms.length()) {
                    val m = ms.getJSONObject(i)
                    steps += Step(
                        valhallaIcon(m.getInt("type"), m.optInt("roundabout_exit_count"), lh),
                        m.optString("instruction"),
                        m.optJSONArray("street_names")?.optString(0).orEmpty(),
                        m.optDouble("length", 0.0) * 1000,
                        offset + m.optInt("begin_shape_index"),
                    )
                }
            }
            val s = trip.getJSONObject("summary")
            return Route(points, steps, s.getDouble("length") * 1000, s.getDouble("time"))
        }

        internal fun parseOsrm(json: String, lh: Boolean): Route {
            val r = JSONObject(json).getJSONArray("routes").getJSONObject(0)
            val points = decodePolyline(r.getString("geometry"), 1e6)
            val steps = mutableListOf<Step>()
            var from = 0
            val legs = r.getJSONArray("legs")
            for (l in 0 until legs.length()) {
                val ss = legs.getJSONObject(l).getJSONArray("steps")
                for (i in 0 until ss.length()) {
                    val s = ss.getJSONObject(i)
                    val m = s.getJSONObject("maneuver")
                    val type = m.getString("type")
                    val mod = m.optString("modifier")
                    val loc = m.getJSONArray("location").let { LatLon(it.getDouble(1), it.getDouble(0)) }
                    from = nearest(points, loc, from)
                    val icon = when (type) {
                        "depart" -> TurnIcon.START
                        "arrive" -> TurnIcon.END
                        "roundabout", "rotary", "roundabout turn" -> rab(m.optInt("exit", 2), lh)
                        "exit roundabout", "exit rotary" -> TurnIcon.GO_STRAIGHT
                        else -> NavParse.maneuver("${if (type == "fork") "keep" else type} $mod".lowercase(), lh) ?: TurnIcon.GO_STRAIGHT
                    }
                    val road = s.optString("name")
                    val words = NavParse.label(icon)
                    val text = if (road.isNotEmpty() && icon != TurnIcon.END) "$words onto $road" else words
                    steps += Step(icon, text, road, s.optDouble("distance", 0.0), from)
                }
            }
            return Route(points, steps, r.getDouble("distance"), r.getDouble("duration"))
        }

        internal fun parseGoogle(json: String, lh: Boolean): Route {
            val r = JSONObject(json).getJSONArray("routes").getJSONObject(0)
            val points = decodePolyline(r.getJSONObject("polyline").getString("encodedPolyline"), 1e5)
            val steps = mutableListOf<Step>()
            var from = 0
            val legs = r.getJSONArray("legs")
            for (l in 0 until legs.length()) {
                val ss = legs.getJSONObject(l).optJSONArray("steps") ?: continue
                for (i in 0 until ss.length()) {
                    val s = ss.getJSONObject(i)
                    val ni = s.optJSONObject("navigationInstruction")
                    val words = ni?.optString("instructions").orEmpty().lineSequence().first()
                    val man = ni?.optString("maneuver").orEmpty()
                    val ll = s.getJSONObject("startLocation").getJSONObject("latLng")
                    from = nearest(points, LatLon(ll.getDouble("latitude"), ll.getDouble("longitude")), from)
                    // The words say more ("keep", "3rd exit"), but on left or right Google's own code decides.
                    val said = NavParse.maneuver(words.lowercase(), lh)
                    val coded = NavParse.maneuver(man.lowercase().replace('_', ' '), lh)
                    fun opposite(a: TurnIcon?, b: TurnIcon?) = a != null && b != null &&
                        setOf(NavParse.side(a), NavParse.side(b)) == setOf("left", "right")
                    val icon = if (man == "DEPART") TurnIcon.START
                    else (if (opposite(said, coded)) coded else said ?: coded) ?: TurnIcon.GO_STRAIGHT
                    val road = ROAD.find(words)?.groupValues?.get(1).orEmpty()
                    steps += Step(icon, words, road, s.optDouble("distanceMeters", 0.0), from)
                }
            }
            if (points.isNotEmpty()) steps += Step(TurnIcon.END, "Arrive", "", 0.0, points.size - 1)
            val secs = r.optString("duration").removeSuffix("s").toDoubleOrNull() ?: 0.0
            val empty = r.optString("staticDuration").removeSuffix("s").toDoubleOrNull()
            return Route(points, steps, r.optDouble("distanceMeters", 0.0), secs, empty?.let { (secs - it).coerceAtLeast(0.0) })
        }

        private val ROAD = Regex("""\b(?:onto|toward|towards|on)\s+(.+)""")

        /** Index of the point nearest [p], searching from [from] on, so loops don't snap backwards. */
        internal fun nearest(points: List<LatLon>, p: LatLon, from: Int): Int {
            var best = from
            var bd = Double.MAX_VALUE
            for (i in from until points.size) {
                val d = Guide.meters(points[i], p)
                if (d < bd) { bd = d; best = i }
            }
            return best
        }

        /** Encoded polyline; precision 1e5 (Google) or 1e6 (Valhalla, OSRM polyline6). */
        internal fun decodePolyline(s: String, precision: Double): List<LatLon> {
            val out = ArrayList<LatLon>()
            var i = 0
            var lat = 0L
            var lon = 0L
            fun next(): Long {
                var shift = 0
                var result = 0L
                while (true) {
                    val b = s[i++].code - 63
                    result = result or ((b and 0x1f).toLong() shl shift)
                    shift += 5
                    if (b < 0x20) break
                }
                return if (result and 1L != 0L) (result shr 1).inv() else result shr 1
            }
            while (i < s.length) { lat += next(); lon += next(); out += LatLon(lat / precision, lon / precision) }
            return out
        }
    }
}
