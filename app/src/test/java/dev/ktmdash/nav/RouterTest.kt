package dev.ktmdash.nav

import dev.ktmdash.ble.BccuProtocol.TurnIcon
import dev.ktmdash.search.PlaceSearch.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.roundToLong

/** Encodes points the way Valhalla and OSRM do, so tests can build canned responses. */
fun encode(points: List<LatLon>, precision: Double = 1e6): String {
    val sb = StringBuilder()
    var pLat = 0L; var pLon = 0L
    fun put(v: Long) {
        var x = if (v < 0) (v shl 1).inv() else v shl 1
        while (x >= 0x20) { sb.append(((0x20 or (x and 0x1f).toInt()) + 63).toChar()); x = x shr 5 }
        sb.append((x + 63).toInt().toChar())
    }
    for (p in points) {
        val lat = (p.lat * precision).roundToLong(); val lon = (p.lon * precision).roundToLong()
        put(lat - pLat); put(lon - pLon); pLat = lat; pLon = lon
    }
    return sb.toString()
}

class RouterTest {
    private val line = listOf(LatLon(12.0, 77.0), LatLon(12.0, 77.01), LatLon(12.01, 77.01))

    private val valhalla = """{"trip":{"summary":{"length":2.2,"time":300},"legs":[{"shape":"${encode(line)}","maneuvers":[
        {"type":1,"instruction":"Drive east on MG Road.","street_names":["MG Road"],"length":1.1,"begin_shape_index":0},
        {"type":15,"instruction":"Turn left onto Church Street.","street_names":["Church Street"],"length":1.1,"begin_shape_index":1},
        {"type":26,"instruction":"Enter the roundabout and take the 3rd exit.","roundabout_exit_count":3,"length":0,"begin_shape_index":2},
        {"type":4,"instruction":"You have arrived.","length":0,"begin_shape_index":2}]}]}}"""

    private val osrm = """{"routes":[{"distance":2200,"duration":300,"geometry":"${encode(line)}","legs":[{"steps":[
        {"name":"MG Road","distance":1100,"maneuver":{"type":"depart","location":[77.0,12.0]}},
        {"name":"Church Street","distance":1100,"maneuver":{"type":"turn","modifier":"sharp right","location":[77.01,12.0]}},
        {"name":"","distance":0,"maneuver":{"type":"roundabout","exit":2,"location":[77.01,12.01]}},
        {"name":"","distance":0,"maneuver":{"type":"arrive","location":[77.01,12.01]}}]}]}]}"""

    @Test fun polylineRoundTrips() {
        assertEquals(line, Router.decodePolyline(encode(line), 1e6))
        assertEquals(listOf(LatLon(38.5, -120.2), LatLon(40.7, -120.95), LatLon(43.252, -126.453)),
            Router.decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@", 1e5)) // Google's documented example
    }

    @Test fun parsesValhalla() {
        val r = Router.parseValhalla(valhalla, lh = true)
        assertEquals(3, r.points.size)
        assertEquals(listOf(TurnIcon.START, TurnIcon.QUITE_LEFT, TurnIcon.RAB_SECT_3_LH, TurnIcon.END), r.steps.map { it.icon })
        assertEquals("Church Street", r.steps[1].road)
        assertEquals(1, r.steps[1].pointIndex)
        assertEquals(2200.0, r.distanceM, 0.1)
    }

    @Test fun parsesOsrm() {
        val r = Router.parseOsrm(osrm, lh = false)
        assertEquals(listOf(TurnIcon.START, TurnIcon.HEAVY_RIGHT, TurnIcon.RAB_SECT_2_RH, TurnIcon.END), r.steps.map { it.icon })
        assertEquals("Sharp right onto Church Street", r.steps[1].instruction)
        assertEquals(listOf(0, 1, 2, 2), r.steps.map { it.pointIndex })
    }

    @Test fun valhallaDownFallsToOsrmThenBenches() {
        val calls = mutableListOf<String>()
        val router = Router("", http = { req ->
            calls += req.url.substringAfter("//").substringBefore('/')
            if (req.url.contains("valhalla")) Response(503, "") else Response(200, osrm)
        }, clock = { 0L })
        val a = LatLon(12.0, 77.0); val b = LatLon(12.01, 77.01)
        router.route(a, b, twoWheeler = true, leftHandTraffic = true)
        router.route(a, b, twoWheeler = true, leftHandTraffic = true)
        assertEquals(listOf("valhalla1.openstreetmap.de", "router.project-osrm.org", "router.project-osrm.org"), calls)
    }

    @Test fun keyedGoesToGoogleFirstAndAllDownIsNull() {
        val calls = mutableListOf<String>()
        val r = Router("k", http = { calls += it.url.substringAfter("//").substringBefore('/'); Response(500, "") })
            .route(LatLon(0.0, 0.0), LatLon(1.0, 1.0), twoWheeler = true, leftHandTraffic = true)
        assertNull(r)
        assertEquals("routes.googleapis.com", calls.first())
        assertEquals(3, calls.size)
    }
}
