package dev.ktmdash

import dev.ktmdash.ble.Slot
import org.junit.Assert.assertEquals
import org.junit.Test

class DashTextTest {

    @Test fun greetingByHour() {
        assertEquals("Good morning, Deb", DashText.greeting(8, "Deb"))
        assertEquals("Good evening, Rider", DashText.greeting(20, "  "))
        assertEquals("Ride safe, Deb", DashText.greeting(2, "Deb"))
    }

    @Test fun defaultLayoutMatchesCanvas() {
        val i = DashText.Idle(hour = 20, minute = 5, name = "Deb", sinceLinkMs = 1_000, tripKm = 42)
        val f = DashText.idle(i)
        assertEquals("20:05", f.distance)
        assertEquals("Trip 42 km", f.info)
        assertEquals("Good evening, Deb", f.road)
        assertEquals("", f.eta)
        assertEquals("(^_^)", f.remaining)
        assertEquals("Deb", DashText.idle(i.copy(sinceLinkMs = 60_000)).road)
        assertEquals("Song - Artist", DashText.idle(i.copy(sinceLinkMs = 60_000, track = "Song - Artist")).road)
    }

    @Test fun anySlotTakesAnyItemAndFitsItsLimit() {
        val i = DashText.Idle(hour = 9, minute = 0, name = "Deb", day = 7, month = 11, tripKm = 142, speedKmh = 63, batteryPct = 87,
            layout = mapOf(Slot.DISTANCE to DashText.Item.SPEED, Slot.ETA to DashText.Item.TRIP, Slot.REMAINING to DashText.Item.DATE,
                Slot.INFO to DashText.Item.BATTERY),
            dim = setOf(Slot.ETA))
        val f = DashText.idle(i)
        assertEquals("63 km/h", f.distance)
        assertEquals("142 km", f.eta)          // "Trip 142 km" won't fit 8, so no label
        assertEquals("07 Dec", f.remaining)
        assertEquals("Phone 87%", f.info)
        assertEquals("", f.road)                // unassigned slot is off
        assertEquals(setOf(Slot.ETA), f.dim)
        assertEquals("\\m/", DashText.emote(120))
    }

    @Test fun guidanceOptions() {
        val f = dev.ktmdash.ble.DashFrame(dev.ktmdash.ble.BccuProtocol.TurnIcon.QUITE_RIGHT, "400 m", "", "Outer Ring Rd", "11:09", "12.4 km")
        val g = DashText.guided(f, DashText.Guidance.MANEUVER, showEta = true, showRemaining = false, track = null, latinOnly = true)
        assertEquals("Turn right", g.info)
        assertEquals("11:09", g.eta)
        assertEquals("", g.remaining)
        assertEquals("Song", DashText.guided(f, DashText.Guidance.MUSIC, true, true, "Song", true).info)
    }

    @Test fun bannerCutsTo16AndHoldsLongTextWhileMoving() {
        assertEquals("Arjun: on my way", DashText.banner("Arjun", "on my way", 0, true, true))
        assertEquals("Arjun: on my way", DashText.banner("Arjun", "on my way home now", 0, true, true))
        assertEquals("Arjun", DashText.banner("Arjun", "on my way home now", 40, true, true))
        assertEquals("Maa: ?", DashText.banner("Maa", "\u2764", 0, true, true))
    }

    @Test fun songAboveArtistNotTwice() {
        val layout = DashText.DEFAULT_LAYOUT + (Slot.DISTANCE to DashText.Item.MUSIC)
        val f = DashText.idle(DashText.Idle(hour = 20, minute = 5, name = "Deb", track = "Kesariya - Arijit Singh",
            title = "Kesariya", artist = "Arijit Singh", layout = layout))
        assertEquals("Kesariya", f.distance)
        assertEquals("Arijit Singh", f.road)
    }

    @Test fun slotsCutLikeTheDash() {
        val layout = DashText.DEFAULT_LAYOUT + (Slot.DISTANCE to DashText.Item.SONG)
        val f = DashText.idle(DashText.Idle(hour = 9, minute = 0, name = "Deb", title = "Tum Hi Ho", artist = "Arijit", layout = layout))
        assertEquals("Tum H...", f.distance)
    }

    @Test fun phoneDetailsWhileNavigating() {
        val f = dev.ktmdash.ble.DashFrame(dev.ktmdash.ble.BccuProtocol.TurnIcon.QUITE_RIGHT, "400 m", "", "ORR", "11:09", "12 km")
        val phone = DashText.Phone(batteryPct = 64, unread = 3, clock = "10:41", trafficDelayS = 420.0)
        assertEquals("Phone 64%", DashText.guided(f, DashText.Guidance.BATTERY, true, true, null, true, phone).info)
        assertEquals("3 unread", DashText.guided(f, DashText.Guidance.MESSAGES, true, true, null, true, phone).info)
        assertEquals("Traffic +7 min", DashText.guided(f, DashText.Guidance.TRAFFIC, true, true, null, true, phone).info)
        assertEquals("Turn right", DashText.guided(f, DashText.Guidance.TRAFFIC, true, true, null, true, DashText.Phone()).info)
    }

    @Test fun unreadFitsNarrowSlots() {
        assertEquals("", DashText.unread(0))
        assertEquals("12 msgs", DashText.unread(12, 8))
    }
}
