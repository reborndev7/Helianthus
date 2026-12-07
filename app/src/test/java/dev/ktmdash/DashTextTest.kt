package dev.ktmdash

import org.junit.Assert.assertEquals
import org.junit.Test

class DashTextTest {

    @Test fun greetingByHour() {
        assertEquals("Good morning, Deb", DashText.greeting(8, "Deb"))
        assertEquals("Good evening, Rider", DashText.greeting(20, "  "))
        assertEquals("Ride safe, Deb", DashText.greeting(2, "Deb"))
    }

    @Test fun idleShowsGreetingRightAfterLinkThenName() {
        val i = DashText.Idle(hour = 20, minute = 5, name = "Deb", sinceLinkMs = 1_000, tripKm = 42)
        val f = DashText.idle(i)
        assertEquals("20:05", f.distance)
        assertEquals("42 km", f.remaining)
        assertEquals("Good evening, Deb", f.road)
        assertEquals("(^_^)", f.info)
        assertEquals("Deb", DashText.idle(i.copy(sinceLinkMs = 60_000)).road)
        assertEquals("Song - Artist", DashText.idle(i.copy(sinceLinkMs = 60_000, track = "Song - Artist")).road)
    }

    @Test fun idleTogglesBlankTheirSlots() {
        val f = DashText.idle(DashText.Idle(9, 0, "Deb", clock = false, emotes = false, greet = false))
        assertEquals("", f.distance); assertEquals("", f.remaining); assertEquals("", f.info)
        assertEquals("\\m/", DashText.emote(120))
    }

    @Test fun bannerCutsTo16AndHoldsLongTextWhileMoving() {
        assertEquals("Arjun: on my way", DashText.banner("Arjun", "on my way", 0, true, true))
        assertEquals("Arjun: on my way", DashText.banner("Arjun", "on my way home now", 0, true, true))
        assertEquals("Arjun", DashText.banner("Arjun", "on my way home now", 40, true, true))
        assertEquals("Maa: ?", DashText.banner("Maa", "\u2764", 0, true, true))
    }
}
