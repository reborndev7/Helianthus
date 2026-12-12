package dev.ktmdash

import dev.ktmdash.ble.DashFrame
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
        assertEquals("Good evening", DashText.idle(i.copy(sinceLinkMs = 60_000)).road)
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
        val g = DashText.guided(f, nav(Slot.REMAINING to DashText.NavItem.OFF), track = null, latinOnly = true)
        assertEquals("400 m", g.distance)
        assertEquals("Turn right", g.info)
        assertEquals("Outer Ring Rd", g.road)
        assertEquals("11:09", g.eta)
        assertEquals("", g.remaining)
        assertEquals("Song", DashText.guided(f, nav(Slot.INFO to DashText.NavItem.MUSIC), "Song", true).info)
        // Any slot takes any item: the clock where the road was, the road in Info.
        val swapped = DashText.guided(f, nav(Slot.ROAD to DashText.NavItem.CLOCK, Slot.INFO to DashText.NavItem.ROAD), null, true,
            DashText.Phone(clock = "10:41"), dim = setOf(Slot.INFO))
        assertEquals("10:41", swapped.road)
        assertEquals("Outer Ring Rd", swapped.info)
        assertEquals(setOf(Slot.INFO), swapped.dim)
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
        assertEquals("Phone 64%", DashText.guided(f, nav(Slot.INFO to DashText.NavItem.BATTERY), null, true, phone).info)
        assertEquals("64%", DashText.guided(f, nav(Slot.ETA to DashText.NavItem.BATTERY), null, true, phone).eta) // 8 wide
        assertEquals("3 unread", DashText.guided(f, nav(Slot.INFO to DashText.NavItem.MESSAGES), null, true, phone).info)
        assertEquals("Traffic +7 min", DashText.guided(f, nav(Slot.INFO to DashText.NavItem.TRAFFIC), null, true, phone).info)
        assertEquals("Turn right", DashText.guided(f, nav(Slot.INFO to DashText.NavItem.TRAFFIC), null, true, DashText.Phone()).info)
    }

    @Test fun unreadFitsNarrowSlots() {
        assertEquals("", DashText.unread(0))
        assertEquals("12 msgs", DashText.unread(12, 8))
    }

    @Test fun sameTextShowsOnceInTheBiggerSlot() {
        val f = DashText.idle(DashText.Idle(hour = 20, minute = 0, name = "Dev",
            layout = mapOf(Slot.DISTANCE to DashText.Item.NAME, Slot.ROAD to DashText.Item.NAME)))
        assertEquals("", f.distance)
        assertEquals("Dev", f.road)
    }

    @Test fun callerTakesRoadWhenIdleAndInfoWhileGuiding() {
        val idle = DashFrame(road = "Dev", info = "Trip 0 km")
        assertEquals("Asha Rao", DashText.withCaller(idle, "Asha Rao", guiding = false).road)
        val nav = DashFrame(road = "Outer Ring Road", info = "Turn right")
        val g = DashText.withCaller(nav, "Asha Rao", guiding = true)
        assertEquals("Outer Ring Road", g.road)
        assertEquals("Asha Rao", g.info)
        assertEquals(idle, DashText.withCaller(idle, null, guiding = false))
        assertEquals("Asha Rao", DashText.withCaller(nav, "Asha Rao", guiding = true, place = DashText.CallPlace.ROAD).road)
        assertEquals("Ashwi...", DashText.withCaller(idle, "Ashwini Rao", guiding = false, place = DashText.CallPlace.DISTANCE).distance)
        assertEquals(idle, DashText.withCaller(idle, "Asha Rao", guiding = false, place = DashText.CallPlace.BANNER))
    }

    private fun nav(vararg change: Pair<Slot, DashText.NavItem>) = DashText.DEFAULT_NAV + change

    @Test fun ownTextInAnySlot() {
        val idle = DashText.idle(DashText.Idle(hour = 9, minute = 0, name = "Deb",
            layout = DashText.DEFAULT_LAYOUT + (Slot.ETA to DashText.Item.CUSTOM), custom = mapOf(Slot.ETA to "Duke 250")))
        assertEquals("Duke 250", idle.eta)
        val f = DashFrame(dev.ktmdash.ble.BccuProtocol.TurnIcon.QUITE_RIGHT, "400 m", "", "ORR", "11:09", "12 km")
        val g = DashText.guided(f, DashText.DEFAULT_NAV + (Slot.INFO to DashText.NavItem.CUSTOM), null, true,
            custom = mapOf(Slot.INFO to "Ride to Nandi"))
        assertEquals("Ride to Nandi", g.info)
        assertEquals("Asha", DashText.withCaller(DashFrame(eta = "11:09"), "Asha", false, DashText.CallPlace.ETA).eta)
        assertEquals("Asha", DashText.withCaller(DashFrame(), "Asha", false, DashText.CallPlace.REMAINING).remaining)
    }

    @Test fun greetingByTimeFitsTheSlot() {
        val f = DashText.idle(DashText.Idle(hour = 14, minute = 0, name = "Dev",
            layout = DashText.DEFAULT_LAYOUT + (Slot.DISTANCE to DashText.Item.GREETING) + (Slot.INFO to DashText.Item.GREETING) + (Slot.ROAD to DashText.Item.OFF)))
        assertEquals("Good day", f.distance)       // 8 characters
        assertEquals("Good afternoon", f.info)     // 16 characters
        assertEquals("Morning", DashText.timeGreeting(9, 8))
        assertEquals("Evening", DashText.timeGreeting(19, 8))
    }

    @Test fun longOwnTextScrollsThroughTheSlot() {
        assertEquals("Hi", DashText.scroll("Hi", 8, 5))
        assertEquals("Ride to ", DashText.scroll("Ride to Nandi Hills", 8, 0))
        assertEquals("ide to N", DashText.scroll("Ride to Nandi Hills", 8, 1))
        assertEquals("ls   Rid", DashText.scroll("Ride to Nandi Hills", 8, 17))
    }

    @Test fun noPictureHidesTheIconInsteadOfSendingAnArrow() {
        val icon = dev.ktmdash.ble.BccuProtocol.TURN_ICON
        val hidden = DashText.idle(DashText.Idle(hour = 9, minute = 0, name = "Deb", icon = null)).writesSince(null).first { it.first == icon }.second
        assertEquals(dev.ktmdash.ble.BccuProtocol.Visibility.OFF.binary.toByte(), hidden[0])
        val ring = DashText.idle(DashText.Idle(hour = 9, minute = 0, name = "Deb", icon = dev.ktmdash.ble.BccuProtocol.TurnIcon.END)).writesSince(null).first { it.first == icon }.second
        assertEquals(dev.ktmdash.ble.BccuProtocol.TurnIcon.END.binary.toByte(), ring[1])
    }

    @Test fun cardsRotateAndMusicWaitsForASong() {
        val extra = setOf(DashText.Card.CLOCK, DashText.Card.MUSIC)
        assertEquals(DashText.Card.YOURS, DashText.card(extra, 10, 0, hasSong = false, sinceLinkMs = 60_000))
        assertEquals(DashText.Card.CLOCK, DashText.card(extra, 10, 10, hasSong = false, sinceLinkMs = 60_000))
        assertEquals(DashText.Card.YOURS, DashText.card(extra, 10, 20, hasSong = false, sinceLinkMs = 60_000))
        assertEquals(DashText.Card.MUSIC, DashText.card(extra, 10, 20, hasSong = true, sinceLinkMs = 60_000))
        // Just linked: the greeting card stays up whatever the clock says.
        assertEquals(DashText.Card.YOURS, DashText.card(extra, 10, 10, hasSong = true, sinceLinkMs = 1_000))
        assertEquals(DashText.Card.YOURS, DashText.card(emptySet(), 10, 10, hasSong = true, sinceLinkMs = 60_000))
    }

    @Test fun twelveHourClockFitsTheSlot() {
        val i = DashText.Idle(hour = 0, minute = 5, name = "Deb", clock24 = false)
        assertEquals("12:05 am", DashText.value(DashText.Item.CLOCK, i, 8))
        assertEquals("5:05 pm", DashText.value(DashText.Item.CLOCK, i.copy(hour = 17), 8))
        assertEquals("17:05", DashText.value(DashText.Item.CLOCK, i.copy(hour = 17, clock24 = true), 8))
    }

    @Test fun hindiAndBengaliOnlyWithLatinOff() {
        val i = DashText.Idle(hour = 19, minute = 0, name = "Deb", hellos = true)
        val latin = (0L until 40L step DashText.HELLO_SECONDS).map { DashText.greetingNow(i.copy(tick = it), 16) }.toSet()
        assertEquals(false, latin.any { DashText.hasUndrawable(it) })
        assertEquals(true, "Hola" in latin && "Good evening" in latin)
        val all = (0L until 40L step DashText.HELLO_SECONDS).map { DashText.greetingNow(i.copy(tick = it, latinOnly = false), 16) }.toSet()
        assertEquals(true, "नमस्ते" in all && "নমস্কার" in all)
        assertEquals("Good evening", DashText.greetingNow(i.copy(hellos = false, tick = 4), 16))
    }
}
