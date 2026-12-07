package dev.ktmdash.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class PlaceSearchTest {

    private val googleOk = """{"suggestions":[{"placePrediction":{"placeId":"ChIJ1","text":{"text":"Nandi Hills, Karnataka"},
        "structuredFormat":{"mainText":{"text":"Nandi Hills"},"secondaryText":{"text":"Karnataka"}}}}]}"""
    private val geoOk = """{"results":[{"name":"Nandi Hills","address_line2":"Chikkaballapur, Karnataka","lat":13.37,"lon":77.68}]}"""

    private var now = 1_000_000L
    private val calls = mutableListOf<String>()

    private val photonOk = """{"features":[{"properties":{"name":"Nandi Hills Road","city":"Devanahalli","state":"Karnataka"},
        "geometry":{"coordinates":[77.69,13.25]}}]}"""

    private fun search(google: () -> PlaceSearch.Response) = PlaceSearch("g", "a", http = { req ->
        val isGoogle = req.url.contains("googleapis")
        calls += if (isGoogle) "google" else "geoapify"
        if (isGoogle) google() else PlaceSearch.Response(200, geoOk)
    }, clock = { now })

    @Test fun googleFirstWhenHealthy() {
        val r = search { PlaceSearch.Response(200, googleOk) }.search("nandi")
        assertEquals(listOf(Place("Nandi Hills", "Karnataka", googleId = "ChIJ1")), r)
        assertEquals(listOf("google"), calls)
    }

    @Test fun quotaBenchesGoogleUntilMidnight() {
        val s = search { PlaceSearch.Response(429, "{}") }
        assertEquals(13.37, s.search("nandi").single().lat!!, 0.0)
        s.search("nandi again")
        assertEquals(listOf("google", "geoapify", "geoapify"), calls) // Google not retried
        now += 25 * 3_600_000L
        s.search("next day")
        assertEquals("google", calls[3])
    }

    @Test fun timeoutCoolsDownThenRetries() {
        val s = search { throw IOException("timeout") }
        s.search("a"); s.search("b")
        assertEquals(listOf("google", "geoapify", "geoapify"), calls)
        now += PlaceSearch.COOLDOWN_MS + 1
        s.search("c")
        assertEquals("google", calls[3])
    }

    @Test fun noKeysStillSearchesWithPhoton() {
        val s = PlaceSearch("", "", http = { calls += it.url; PlaceSearch.Response(200, photonOk) })
        val p = s.search("nandi").single()
        assertEquals("Nandi Hills Road", p.name)
        assertEquals("Devanahalli, Karnataka", p.address)
        assertEquals(77.69, p.lon!!, 0.0)
        assertTrue(calls.single().contains("photon.komoot.io"))
    }

    @Test fun geoapifyDownFallsToPhoton() {
        val s = PlaceSearch("", "a", http = {
            calls += it.url
            if (it.url.contains("geoapify")) PlaceSearch.Response(503, "") else PlaceSearch.Response(200, photonOk)
        })
        assertEquals("Nandi Hills Road", s.search("nandi").single().name)
    }

    @Test fun missingKeySkipsProvider() {
        val s = PlaceSearch("", "a", http = { calls += it.url; PlaceSearch.Response(200, geoOk) })
        assertTrue(s.search("x").isNotEmpty())
        assertTrue(calls.single().contains("geoapify"))
    }
}
