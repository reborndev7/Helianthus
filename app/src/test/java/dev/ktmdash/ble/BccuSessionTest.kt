package dev.ktmdash.ble

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A simulated dash, written from the same protocol description, drives [BccuSession]
 * through pairing and reconnect. If either side's crypto drifts, these fail.
 */
class BccuSessionTest {

    /** Minimal dash side of the handshake. */
    private class FakeDash {
        val m1 = BccuCrypto.randomNonce()
        lateinit var iv: ByteArray
        lateinit var secret: ByteArray
        var pool: List<ByteArray>? = null
        lateinit var challenge: ByteArray

        fun receiveM2(m2: ByteArray) {
            val (i, s) = BccuCrypto.computeTempIvAndSecret(m1, m2); iv = i; secret = s
        }
        fun send(cmd: Int): ByteArray {
            // Dash -> phone control messages carry the command at byte 2.
            val msg = BccuCrypto.randomNonce().also { it[2] = cmd.toByte() }
            if (cmd == BccuProtocol.CMD_GENERATE_KEYS) {
                challenge = msg
                pool = BccuCrypto.deriveSessionKeys(msg, BccuCrypto.buildMirrored(msg), iv, secret)
            }
            return BccuCrypto.encryptControl(msg, secret, iv)
        }
        // Phone -> dash replies: 0xFF marker at byte 2, command at byte 4.
        fun readCmd(reply: ByteArray): Int {
            val plain = BccuCrypto.decryptControl(reply, secret, iv)
            check(plain[2] == 0xFF.toByte()) { "missing reply marker" }
            return plain[4].toInt() and 0xFF
        }
    }

    @Test fun repeatedM1GetsTheSameM2() {
        val dash = FakeDash()
        val phone = BccuSession()
        val m2 = phone.onAuthRequest(dash.m1)!!
        assertArrayEquals(m2, phone.onAuthRequest(dash.m1.copyOf()))
        assertEquals(BccuSession.M1_REPEAT, phone.lastCommand)
        dash.receiveM2(m2)
        assertEquals(BccuProtocol.CMD_HELLO, dash.readCmd(phone.onAuthRequest(dash.send(BccuProtocol.CMD_HELLO))!!))
    }

    @Test fun firstPairingAuthenticatesAndSealsPayloads() {
        val dash = FakeDash()
        val phone = BccuSession()

        dash.receiveM2(phone.onAuthRequest(dash.m1)!!)
        assertEquals(BccuProtocol.CMD_HELLO, dash.readCmd(phone.onAuthRequest(dash.send(BccuProtocol.CMD_HELLO))!!))
        assertEquals(2, dash.readCmd(phone.onAuthRequest(dash.send(BccuProtocol.CMD_GENERATE_KEYS))!!))
        assertNotNull(phone.newPool)

        assertFalse(phone.authenticated)
        assertEquals(BccuProtocol.CMD_KEY_ACK_BASE or 5, dash.readCmd(phone.onAuthRequest(dash.send(16 + 5))!!))
        assertTrue(phone.authenticated)

        // Dash decrypts what the phone sealed with key 5.
        val payload = BccuProtocol.buildTurnRoadPayload("Outer Ring Road")
        val opened = BccuCrypto.decryptData(phone.seal(payload)!!, dash.pool!![5], dash.iv)
        assertArrayEquals(payload, opened)
    }

    /** The link logs each step from lastCommand; a first pairing must report HELLO with no pool (dash prompt). */
    @Test fun lastCommandTracksHandshakeSteps() {
        val dash = FakeDash()
        val phone = BccuSession()
        dash.receiveM2(phone.onAuthRequest(dash.m1)!!)
        assertEquals(BccuSession.M1, phone.lastCommand)
        phone.onAuthRequest(dash.send(BccuProtocol.CMD_HELLO))
        assertEquals(BccuProtocol.CMD_HELLO, phone.lastCommand)
        assertEquals(null, phone.keyPool)
        phone.onAuthRequest(dash.send(BccuProtocol.CMD_GENERATE_KEYS))
        assertEquals(BccuProtocol.CMD_GENERATE_KEYS, phone.lastCommand)
    }

    @Test fun anotherAppAnsweringM1LeavesUsUnableToReadTheDash() {
        // KTMconnect answers the same m1 first; the dash then talks with its secret, not ours.
        val dash = FakeDash()
        val us = BccuSession(); val them = BccuSession()
        us.onAuthRequest(dash.m1)
        dash.receiveM2(them.onAuthRequest(dash.m1)!!)
        us.onAuthRequest(dash.send(BccuProtocol.CMD_HELLO))
        assertTrue(us.lastCommand != BccuProtocol.CMD_HELLO)
        assertNull(us.keyPool)
    }

    @Test fun knownBikeReconnectsSilentlyWithStoredPool() {
        // First pairing produces the pool the phone keeps.
        val first = FakeDash(); val phone1 = BccuSession()
        first.receiveM2(phone1.onAuthRequest(first.m1)!!)
        phone1.onAuthRequest(first.send(BccuProtocol.CMD_HELLO))
        phone1.onAuthRequest(first.send(BccuProtocol.CMD_GENERATE_KEYS))
        val stored = phone1.newPool!!

        // Next ignition: phone answers HELLO with GENERATE_KEYS, then the dash selects a key from the old pool.
        val dash = FakeDash().apply { pool = stored }
        val phone = BccuSession(storedPool = stored)
        dash.receiveM2(phone.onAuthRequest(dash.m1)!!)
        assertEquals(BccuProtocol.CMD_GENERATE_KEYS, dash.readCmd(phone.onAuthRequest(dash.send(BccuProtocol.CMD_HELLO))!!))
        phone.onAuthRequest(dash.send(16 + 9))
        assertTrue(phone.authenticated)
        assertNull(phone.newPool)
        val payload = byteArrayOf(3, 2)
        assertArrayEquals(payload, BccuCrypto.decryptData(phone.seal(payload)!!, stored[9], dash.iv))
    }

    @Test fun nothingIsSealedBeforeAuthentication() {
        assertNull(BccuSession().seal(byteArrayOf(1)))
    }

    @Test fun frameSendsOnlyChangedSlots() {
        val a = DashFrame(BccuProtocol.TurnIcon.QUITE_RIGHT, "400 m", "Turn right", "Outer Ring Road", "11:09", "12.4 km")
        assertEquals(6, a.writesSince(null).size)
        val b = a.copy(distance = "350 m")
        assertEquals(listOf(BccuProtocol.TURN_DISTANCE), b.writesSince(a).map { it.first })
        assertTrue(a.writesSince(a).isEmpty())
        // Dimming a slot resends just that slot.
        assertEquals(listOf(BccuProtocol.ETA), a.copy(dim = setOf(Slot.ETA)).writesSince(a).map { it.first })
    }

    @Test fun emptyEtaIsSentAsABlankNotHidden() {
        // The dash ignores "off" on ETA and draws 88:88, so an empty ETA goes out as a visible blank.
        val eta = DashFrame(road = "Dev").writesSince(null).first { it.first == BccuProtocol.ETA }.second
        assertArrayEquals(byteArrayOf(BccuProtocol.Visibility.FULL.binary.toByte(), ' '.code.toByte()), eta)
    }

    @Test fun slotTextIsCutToProtocolLimits() {
        // Road slot holds 32 characters; longer text ends in "..." (upstream behaviour).
        val p = BccuProtocol.buildTurnRoadPayload("A".repeat(40))
        val text = String(p, Charsets.UTF_8).filter { it == 'A' || it == '.' }
        assertEquals(32, text.length)
        assertTrue(text.endsWith("..."))
    }
}
