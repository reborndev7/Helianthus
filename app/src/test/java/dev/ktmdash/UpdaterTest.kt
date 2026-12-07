package dev.ktmdash

import org.junit.Assert.assertEquals
import org.junit.Test

class UpdaterTest {
    @Test fun parsesVersionFile() {
        val u = Updater.parse("""{"versionCode":207,"notes":"- Bike list\n- Dash layout","apk":""}""")
        assertEquals(207, u.versionCode)
        assertEquals("- Bike list\n- Dash layout", u.notes)
        assertEquals("${Updater.RELEASE}/helianthus.apk", u.apk)
    }
}
