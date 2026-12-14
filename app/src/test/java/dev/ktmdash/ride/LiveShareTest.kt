package dev.ktmdash.ride

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class LiveShareTest {
    private val key = "AAECAwQFBgcICQoLDA0ODw"

    @Test fun sealedPositionOpensOnlyWithTheKey() {
        val sealed = LiveShare.seal(key, """{"lat":12.9}""")
        val b = Base64.getUrlDecoder().decode(sealed)
        fun open(k: String) = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(Base64.getUrlDecoder().decode(k), "AES"), GCMParameterSpec(128, b, 0, 12))
            String(doFinal(b, 12, b.size - 12))
        }
        assertEquals("""{"lat":12.9}""", open(key))
        assertNull(runCatching { open("AAECAwQFBgcICQoLDA0OEA") }.getOrNull())
        assertNotEquals(sealed, LiveShare.seal(key, """{"lat":12.9}""")) // a fresh nonce each time
    }

    @Test fun aShareSurvivesARestart() {
        val s = LiveShare.Session("id", "key", "secret", 5)
        assertEquals(s, LiveShare.Session.decode(s.encode()))
        assertNull(LiveShare.Session.decode(null))
        assertNull(LiveShare.Session.decode("a,b"))
    }
}
