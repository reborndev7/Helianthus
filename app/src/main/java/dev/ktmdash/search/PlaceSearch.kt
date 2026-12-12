package dev.ktmdash.search

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Calendar
import java.util.UUID

/** One search suggestion. Google gives an id but no coordinates; Geoapify gives coordinates. */
data class Place(
    val name: String,
    val address: String,
    val googleId: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
)

/**
 * Destination autocomplete for India. Google Places first, then Geoapify, then Photon
 * (OpenStreetMap, no key) so search always works. Each is skipped when out of quota,
 * erroring or slow. The rider never sees which one answered.
 *
 * A provider that hits its quota (429, or 403 for billing) sits out until local midnight,
 * when free allowances reset; one that errors or times out sits out [COOLDOWN_MS].
 * [http] is the transport, swapped in tests.
 */
class PlaceSearch(
    private val googleKey: String,
    private val geoapifyKey: String,
    private val http: (Request) -> Response,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    data class Request(val url: String, val headers: Map<String, String> = emptyMap(), val body: String? = null, val timeoutMs: Int = TIMEOUT_MS)
    data class Response(val code: Int, val body: String)

    private val benchedUntil = mutableMapOf<String, Long>()

    /** Google bills autocomplete per session; one token per destination search. */
    private var session = UUID.randomUUID().toString()

    /** Call once the rider picks a result, so the next search starts a new billing session. */
    fun endSession() { session = UUID.randomUUID().toString() }

    fun search(query: String, nearLat: Double? = null, nearLon: Double? = null): List<Place> {
        if (query.isBlank()) return emptyList()
        val providers = listOfNotNull(
            if (googleKey.isNotBlank()) GOOGLE to { google(query, nearLat, nearLon) } else null,
            // Autocomplete wants a name's start; Text Search reads a whole phrase ("ktm service centre whitefield").
            if (googleKey.isNotBlank()) GOOGLE_TEXT to { googleText(query, nearLat, nearLon) } else null,
            if (geoapifyKey.isNotBlank()) GEOAPIFY to { geoapify(query, nearLat, nearLon) } else null,
            PHOTON to { photon(query, nearLat, nearLon) },
        )
        for ((name, call) in providers) {
            if (clock() < (benchedUntil[name] ?: 0L)) continue
            val res = runCatching(call).getOrNull()
            when {
                res == null || res.code >= 500 -> benchedUntil[name] = clock() + COOLDOWN_MS
                res.code == 429 || res.code == 403 -> benchedUntil[name] = nextMidnight()
                res.code in 200..299 -> {
                    val found = runCatching {
                        when (name) { GOOGLE -> parseGoogle(res.body); GOOGLE_TEXT -> parseGoogleNearby(res.body); GEOAPIFY -> parseGeoapify(res.body); else -> parsePhoton(res.body) }
                    }.getOrElse { benchedUntil[name] = clock() + COOLDOWN_MS; null }
                    // Nothing from one provider: ask the next, it may know the place (OSM names houses Google lacks, and back).
                    if (!found.isNullOrEmpty()) return found
                }
                else -> benchedUntil[name] = clock() + COOLDOWN_MS
            }
        }
        return emptyList()
    }

    private fun google(q: String, lat: Double?, lon: Double?): Response {
        val body = JSONObject()
            .put("input", q)
            .put("includedRegionCodes", JSONArray().put("in"))
            .put("sessionToken", session)
        if (lat != null && lon != null) body.put("locationBias", JSONObject().put("circle", JSONObject()
            .put("center", JSONObject().put("latitude", lat).put("longitude", lon))
            .put("radius", 50_000.0)))
        return http(Request(
            "https://places.googleapis.com/v1/places:autocomplete",
            mapOf("X-Goog-Api-Key" to googleKey, "Content-Type" to "application/json") + androidHeaders,
            body.toString(),
        ))
    }

    private fun googleText(q: String, lat: Double?, lon: Double?): Response {
        val body = JSONObject().put("textQuery", q).put("regionCode", "in").put("pageSize", 8)
        if (lat != null && lon != null) body.put("locationBias", JSONObject().put("circle", JSONObject()
            .put("center", JSONObject().put("latitude", lat).put("longitude", lon))
            .put("radius", 50_000.0)))
        return http(Request(
            "https://places.googleapis.com/v1/places:searchText",
            mapOf("X-Goog-Api-Key" to googleKey, "Content-Type" to "application/json",
                "X-Goog-FieldMask" to "places.id,places.displayName,places.formattedAddress,places.location") + androidHeaders,
            body.toString(),
        ))
    }

    /** Coordinates for a Google suggestion (Place Details, location only). Null when it can't. */
    fun locate(p: Place): Place? {
        if (p.lat != null) return p
        val id = p.googleId ?: return null
        if (googleKey.isBlank()) return null
        val res = runCatching {
            http(Request("https://places.googleapis.com/v1/places/$id",
                mapOf("X-Goog-Api-Key" to googleKey, "X-Goog-FieldMask" to "location") + androidHeaders))
        }.getOrNull() ?: return null
        if (res.code !in 200..299) return null
        val loc = runCatching { JSONObject(res.body).getJSONObject("location") }.getOrNull() ?: return null
        return p.copy(lat = loc.getDouble("latitude"), lon = loc.getDouble("longitude"))
    }

    /**
     * Named places at a dropped pin, nearest first: Google's places and the address there,
     * then OpenStreetMap's. Best effort; each source that fails is skipped. Blocking.
     */
    fun nearby(lat: Double, lon: Double): List<Place> {
        val out = mutableListOf<Place>()
        if (googleKey.isNotBlank()) {
            val body = JSONObject()
                .put("locationRestriction", JSONObject().put("circle", JSONObject()
                    .put("center", JSONObject().put("latitude", lat).put("longitude", lon)).put("radius", NEARBY_M)))
                .put("maxResultCount", 10).put("rankPreference", "DISTANCE")
            runCatching {
                http(Request("https://places.googleapis.com/v1/places:searchNearby",
                    mapOf("X-Goog-Api-Key" to googleKey, "Content-Type" to "application/json",
                        "X-Goog-FieldMask" to "places.id,places.displayName,places.formattedAddress,places.location") + androidHeaders,
                    body.toString(), PIN_TIMEOUT_MS))
            }.getOrNull()?.takeIf { it.code in 200..299 }?.let { out += runCatching { parseGoogleNearby(it.body) }.getOrDefault(emptyList()) }
            runCatching {
                http(Request("https://maps.googleapis.com/maps/api/geocode/json?latlng=$lat,$lon&key=$googleKey", androidHeaders, timeoutMs = PIN_TIMEOUT_MS))
            }.getOrNull()?.takeIf { it.code in 200..299 }?.let { out += runCatching { parseGoogleGeocode(it.body) }.getOrDefault(emptyList()) }
        }
        if (geoapifyKey.isNotBlank()) runCatching {
            http(Request("https://api.geoapify.com/v1/geocode/reverse?lat=$lat&lon=$lon&format=json&limit=5&apiKey=$geoapifyKey", timeoutMs = PIN_TIMEOUT_MS))
        }.getOrNull()?.takeIf { it.code in 200..299 }?.let { out += runCatching { parseGeoapify(it.body) }.getOrDefault(emptyList()) }
        runCatching {
            http(Request("https://photon.komoot.io/reverse?lat=$lat&lon=$lon&limit=5&lang=en&radius=0.3", mapOf("User-Agent" to "Helianthus-Android"), timeoutMs = PIN_TIMEOUT_MS))
        }.getOrNull()?.takeIf { it.code in 200..299 }?.let { out += runCatching { parsePhoton(it.body) }.getOrDefault(emptyList()) }
        return out.distinctBy { it.name.lowercase() }
    }

    private fun geoapify(q: String, lat: Double?, lon: Double?): Response {
        val bias = if (lat != null && lon != null) "&bias=proximity:$lon,$lat" else ""
        return http(Request(
            "https://api.geoapify.com/v1/geocode/autocomplete?text=${URLEncoder.encode(q, "UTF-8")}" +
                "&filter=countrycode:in$bias&format=json&limit=8&apiKey=$geoapifyKey",
        ))
    }

    // Photon is a free community server: fair use only, so it is the last resort.
    private fun photon(q: String, lat: Double?, lon: Double?): Response {
        val bias = if (lat != null && lon != null) "&lat=$lat&lon=$lon" else ""
        return http(Request(
            "https://photon.komoot.io/api/?q=${URLEncoder.encode(q, "UTF-8")}&limit=8&lang=en&bbox=$INDIA_BBOX$bias",
            mapOf("User-Agent" to "Helianthus-Android"),
        ))
    }

    /**
     * Sent with Google calls so a key restricted to this Android app is accepted.
     * Set by the app at start: package name and signing certificate SHA-1.
     */
    var androidHeaders: Map<String, String> = emptyMap()

    private fun nextMidnight(): Long = Calendar.getInstance().apply {
        timeInMillis = clock(); add(Calendar.DAY_OF_YEAR, 1)
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    companion object {
        const val GOOGLE = "google"
        const val GOOGLE_TEXT = "google-text"
        const val GEOAPIFY = "geoapify"
        const val PHOTON = "photon"
        private const val INDIA_BBOX = "68.1,6.5,97.4,35.7"
        const val COOLDOWN_MS = 5 * 60_000L
        // Mobile data on a ride is slow; a too-short wait benches Google and drops to weaker search.
        const val TIMEOUT_MS = 5_000
        /** Naming a dropped pin isn't typed live, so it can wait longer on a slow connection. */
        const val PIN_TIMEOUT_MS = 6_000
        /** How far from a dropped pin a place may be to be offered as its name. */
        const val NEARBY_M = 80.0

        internal fun parseGoogleNearby(json: String): List<Place> {
            val arr = JSONObject(json).optJSONArray("places") ?: return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val p = arr.getJSONObject(i)
                val name = p.optJSONObject("displayName")?.optString("text").orEmpty()
                val loc = p.optJSONObject("location") ?: return@mapNotNull null
                if (name.isEmpty()) return@mapNotNull null
                Place(name, p.optString("formattedAddress"), p.optString("id").ifEmpty { null }, loc.getDouble("latitude"), loc.getDouble("longitude"))
            }
        }

        /** Reverse geocode: the building or premise name when Google has one, else the street address. */
        internal fun parseGoogleGeocode(json: String): List<Place> {
            val arr = JSONObject(json).optJSONArray("results") ?: return emptyList()
            return (0 until minOf(arr.length(), 3)).mapNotNull { i ->
                val r = arr.getJSONObject(i)
                val comps = r.optJSONArray("address_components") ?: JSONArray()
                fun comp(type: String) = (0 until comps.length()).map { comps.getJSONObject(it) }
                    .firstOrNull { c -> c.optJSONArray("types")?.let { t -> (0 until t.length()).any { t.getString(it) == type } } == true }
                    ?.optString("long_name")
                val addr = r.optString("formatted_address")
                val name = comp("premise") ?: comp("establishment") ?: comp("point_of_interest") ?: addr.split(", ").take(2).joinToString(", ")
                val loc = r.optJSONObject("geometry")?.optJSONObject("location") ?: return@mapNotNull null
                if (name.isBlank()) null else Place(name, addr, r.optString("place_id").ifEmpty { null }, loc.getDouble("lat"), loc.getDouble("lng"))
            }
        }

        internal fun parseGoogle(json: String): List<Place> {
            val arr = JSONObject(json).optJSONArray("suggestions") ?: return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val p = arr.getJSONObject(i).optJSONObject("placePrediction") ?: return@mapNotNull null
                val fmt = p.optJSONObject("structuredFormat")
                Place(
                    name = fmt?.optJSONObject("mainText")?.optString("text") ?: p.getJSONObject("text").getString("text"),
                    address = fmt?.optJSONObject("secondaryText")?.optString("text").orEmpty(),
                    googleId = p.getString("placeId"),
                )
            }
        }

        internal fun parsePhoton(json: String): List<Place> {
            val arr = JSONObject(json).optJSONArray("features") ?: return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val f = arr.getJSONObject(i)
                val p = f.getJSONObject("properties")
                val c = f.getJSONObject("geometry").getJSONArray("coordinates")
                val name = p.optString("name").ifEmpty { listOf(p.optString("housenumber"), p.optString("street")).filter(String::isNotEmpty).joinToString(" ") }
                if (name.isEmpty()) return@mapNotNull null
                val area = listOf("street", "district", "city", "state").map { p.optString(it) }
                    .filter { it.isNotEmpty() && it != name }.distinct().joinToString(", ")
                Place(name, area, lat = c.getDouble(1), lon = c.getDouble(0))
            }
        }

        internal fun parseGeoapify(json: String): List<Place> {
            val arr = JSONObject(json).optJSONArray("results") ?: return emptyList()
            return (0 until arr.length()).map { i ->
                val r = arr.getJSONObject(i)
                Place(
                    name = r.optString("name").ifEmpty { r.optString("address_line1") },
                    address = r.optString("address_line2"),
                    lat = r.getDouble("lat"), lon = r.getDouble("lon"),
                )
            }
        }
    }
}
