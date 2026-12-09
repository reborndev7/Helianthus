package dev.ktmdash.ble

/**
 * The dash handshake as a pure state machine: bytes in from AUTH_REQUEST, bytes out to
 * AUTH_REPLY. No Android here, so the whole handshake runs in a JVM unit test against a
 * simulated dash. Sequence (from KTM-Nav-GEN3, MIT):
 *
 *   dash: m1 (16 random bytes)       -> we: m2, then derive temp IV + secret
 *   dash: HELLO                      -> we: HELLO (first pairing) or GENERATE_KEYS (known pool)
 *   dash: GENERATE_KEYS + challenge  -> we derive 16 session keys, reply 2
 *   dash: key select (16..31)        -> we ACK, pick that key: authenticated
 *
 * After that every data write is frame() + AES-CBC with the active key and the temp IV.
 */
class BccuSession(
    /** Key pool saved from an earlier pairing with this bike, or null on first pairing. */
    private val storedPool: List<ByteArray>? = null,
) {
    var tempIv: ByteArray? = null; private set
    private var tempSecret: ByteArray? = null
    private var m1: ByteArray? = null
    private var m2: ByteArray? = null
    var keyPool: List<ByteArray>? = storedPool; private set
    private var activeKey: ByteArray? = null

    val authenticated get() = activeKey != null

    /** Set when this session derived a fresh pool that the caller should persist. */
    var newPool: List<ByteArray>? = null; private set

    /** The last step the dash took: [M1], or the control command it sent. For the log. */
    var lastCommand: Int? = null; private set

    /** Feed one AUTH_REQUEST value. Returns what to write to AUTH_REPLY, if anything. */
    fun onAuthRequest(value: ByteArray): ByteArray? {
        lastCommand = null
        val iv = tempIv
        val secret = tempSecret
        if (iv == null || secret == null) {
            if (value.size < 16) return null
            val nonce = BccuCrypto.randomNonce()
            val (newIv, newSecret) = BccuCrypto.computeTempIvAndSecret(value.copyOfRange(0, 16), nonce)
            tempIv = newIv; tempSecret = newSecret
            m1 = value.copyOf(); m2 = nonce
            lastCommand = M1
            return nonce
        }
        // The dash resends m1 every ~5 s until our m2 lands: send the same m2 again.
        if (m1?.contentEquals(value) == true) { lastCommand = M1_REPEAT; return m2 }
        val decrypted = runCatching { BccuCrypto.decryptControl(value, secret, iv) }.getOrNull()
        if (decrypted == null || decrypted.size < 3) { lastCommand = UNREADABLE; return null }
        val cmd = decrypted[2].toInt() and 0xFF
        lastCommand = cmd
        return when (cmd) {
            BccuProtocol.CMD_HELLO ->
                control(if (keyPool != null) BccuProtocol.CMD_GENERATE_KEYS else BccuProtocol.CMD_HELLO)
            BccuProtocol.CMD_GENERATE_KEYS -> {
                val keys = BccuCrypto.deriveSessionKeys(decrypted, BccuCrypto.buildMirrored(decrypted), iv, secret)
                keyPool = keys; newPool = keys
                control(2)
            }
            in 16..31 -> {
                val keys = keyPool ?: return null
                val index = cmd and 0x0F
                if (index >= keys.size) return null
                activeKey = keys[index]
                control(BccuProtocol.CMD_KEY_ACK_BASE or index)
            }
            else -> null
        }
    }

    /** Encrypt a data-plane payload for any dash characteristic. Null until authenticated. */
    fun seal(payload: ByteArray): ByteArray? {
        val key = activeKey ?: return null
        val iv = tempIv ?: return null
        return BccuCrypto.encryptData(payload, key, iv)
    }

    /** Decrypt a data-plane notification from the dash (handlebar buttons, nav requests). */
    fun open(message: ByteArray): ByteArray? {
        val key = activeKey ?: return null
        val iv = tempIv ?: return null
        return runCatching { BccuCrypto.decryptData(message, key, iv) }.getOrNull()
    }

    /** A stored pool that stalls the handshake is stale (dash was reset): retry as a first pairing. */
    fun forgetStoredPool() { keyPool = null }

    companion object {
        const val M1 = -1
        /** The dash repeated m1: it never got our m2. */
        const val M1_REPEAT = -3
        /** A message our temp secret can't read: usually another app answered the dash's m1. */
        const val UNREADABLE = -2
    }

    private fun control(command: Int): ByteArray =
        BccuCrypto.encryptControl(BccuCrypto.buildControlMessage(command), tempSecret!!, tempIv!!)
}
