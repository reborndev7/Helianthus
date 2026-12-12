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
        calls += if (req.url.contains("searchText")) "google-text" else if (isGoogle) "google" else "geoapify"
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
        assertEquals(listOf("google", "google-text", "geoapify", "geoapify"), calls) // Google not retried
        now += 25 * 3_600_000L
        s.search("next day")
        assertEquals("google", calls[4])
    }

    @Test fun timeoutCoolsDownThenRetries() {
        val s = search { throw IOException("timeout") }
        s.search("a"); s.search("b")
        assertEquals(listOf("google", "google-text", "geoapify", "geoapify"), calls)
        now += PlaceSearch.COOLDOWN_MS + 1
        s.search("c")
        assertEquals("google", calls[4])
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

    @Test fun emptyGoogleAsksTheNext() {
        val s = search { PlaceSearch.Response(200, """{"suggestions":[]}""") }
        assertEquals("Nandi Hills", s.search("sunny woods").single().name)
        assertEquals(listOf("google", "google-text", "geoapify"), calls)
    }

    @Test fun textSearchFindsWhatAutocompleteMissed() {
        val text = """{"places":[{"id":"ChIJ9","displayName":{"text":"KTM Service Centre"},"formattedAddress":"Whitefield, Bengaluru",
            "location":{"latitude":12.97,"longitude":77.75}}]}"""
        val s = PlaceSearch("g", "a", http = { req ->
            calls += req.url
            PlaceSearch.Response(200, if (req.url.contains("searchText")) text else """{"suggestions":[]}""")
        })
        val p = s.search("ktm service centre whitefield").single()
        assertEquals("KTM Service Centre", p.name)
        assertEquals(77.75, p.lon!!, 0.0)
        assertEquals(2, calls.size) // Geoapify never asked
    }

    @Test fun nearbyMergesGoogleAndOsm() {
        val nearby = """{"places":[{"id":"p1","displayName":{"text":"Sunny Woods"},"formattedAddress":"Sarjapur Rd, Bengaluru",
            "location":{"latitude":12.9,"longitude":77.6}}]}"""
        val geocode = """{"results":[{"place_id":"g1","formatted_address":"Sunny Woods, Sarjapur Rd, Bengaluru",
            "address_components":[{"long_name":"Sunny Woods","types":["premise"]}],"geometry":{"location":{"lat":12.9,"lng":77.6}}},
            {"place_id":"g2","formatted_address":"12, 3rd Cross, Bengaluru","address_components":[],"geometry":{"location":{"lat":12.9,"lng":77.6}}}]}"""
        val s = PlaceSearch("g", "", http = { req ->
            when {
                req.url.contains("searchNearby") -> PlaceSearch.Response(200, nearby)
                req.url.contains("geocode/json") -> PlaceSearch.Response(200, geocode)
                else -> PlaceSearch.Response(200, photonOk)
            }
        })
        assertEquals(listOf("Sunny Woods", "12, 3rd Cross", "Nandi Hills Road"), s.nearby(12.9, 77.6).map { it.name })
    }
}
