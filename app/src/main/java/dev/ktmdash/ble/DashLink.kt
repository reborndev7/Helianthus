package dev.ktmdash.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/**
 * The Bluetooth LE link to the Gen 3 TFT. Owns one GATT connection, runs the handshake
 * through [BccuSession], and sends dash content. Every GATT call goes through one queue on
 * the main thread, because Android allows only one outstanding GATT operation.
 *
 * Callers need BLUETOOTH_SCAN and BLUETOOTH_CONNECT granted before [start].
 */
@SuppressLint("MissingPermission")
class DashLink(private val context: Context) {

    enum class State { IDLE, SCANNING, CONNECTING, HANDSHAKE, CONNECTED }

    private val _state = MutableStateFlow(State.IDLE)
    val state: StateFlow<State> = _state
    private val _bikeName = MutableStateFlow<String?>(null)
    val bikeName: StateFlow<String?> = _bikeName

    /** A Bluetooth device the rider can pick on the pairing screen. */
    data class Found(val name: String, val address: String, val bonded: Boolean, val likely: Boolean)

    private val _found = MutableStateFlow<List<Found>>(emptyList())
    /** Devices from the last discovery: paired ones and nearby ones, likely bikes first. */
    val found: StateFlow<List<Found>> = _found

    private val _problem = MutableStateFlow<String?>(null)
    /** Why the last pick failed, in words for the rider. Cleared on the next pick. */
    val problem: StateFlow<String?> = _problem

    /** Address of the bike this phone has linked with, if any. */
    val knownAddress: String? get() = keys.lastAddress()

    /** Handlebar buttons currently held, delivered on every change. */
    /** Diagnostic lines for the connection log. */
    var onLog: (String) -> Unit = {}

    var onButtons: (Set<BccuProtocol.HandlebarButton>) -> Unit = {}

    private val main = Handler(Looper.getMainLooper())
    private val adapter get() = context.getSystemService(BluetoothManager::class.java).adapter
    private val keys = KeyPoolStore(context)

    private var gatt: BluetoothGatt? = null
    private var session: BccuSession? = null
    private var address: String? = null
    private var lastFrame: DashFrame? = null
    private var reconnectDelayMs = RECONNECT_MIN_MS
    private var stopped = true

    // ---- lifecycle ----

    /** Reconnect to the bike linked before. With none, wait for the rider to pick one. */
    fun start() {
        stopped = false
        val known = keys.lastAddress() ?: return
        if (gatt == null) connect(adapter.getRemoteDevice(known))
    }

    fun stop() {
        stopped = true
        main.removeCallbacksAndMessages(null)
        stopScan()
        gatt?.disconnect(); gatt?.close(); gatt = null
        queue.clear(); busy = false
        _state.value = State.IDLE
    }

    /**
     * List bikes to pick from: devices already paired in Android, plus anything nearby with a
     * name. Any of them may be a compatible dash; the handshake is the real test. Names of
     * KTM-group dashes, or a device advertising the dash service, sort first.
     */
    fun discover() {
        stop(); stopped = false
        _problem.value = null
        _found.value = adapter.bondedDevices.orEmpty().mapNotNull { d ->
            d.name?.let { Found(it, d.address, bonded = true, likely = BIKE_NAME.containsMatchIn(it)) }
        }.sortedByDescending { it.likely }
        _state.value = State.SCANNING
        adapter.bluetoothLeScanner?.startScan(scanCallback)
        main.postDelayed({ if (_state.value == State.SCANNING) { stopScan(); _state.value = State.IDLE } }, SCAN_WINDOW_MS)
    }

    /** Link to the device the rider picked. A new bike starts a fresh pairing. */
    fun connectTo(address: String) {
        stop(); stopped = false
        _problem.value = null
        if (address != keys.lastAddress()) keys.forget(address)
        connect(adapter.getRemoteDevice(address))
    }

    /** Forget the linked bike and its keys (pairing screen). */
    fun forget() {
        keys.clear()
        stop()
        _bikeName.value = null
    }

    private fun stopScan() = runCatching { adapter.bluetoothLeScanner?.stopScan(scanCallback) }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = result.device.name ?: result.scanRecord?.deviceName ?: return
            val advertisesDash = result.scanRecord?.serviceUuids?.any { it.uuid == BccuProtocol.MAIN_SERVICE } == true
            val list = _found.value
            if (list.any { it.address == result.device.address }) return
            _found.value = (list + Found(name, result.device.address, bonded = false,
                likely = advertisesDash || BIKE_NAME.containsMatchIn(name))).sortedByDescending { it.likely }
        }
    }

    private fun connect(device: BluetoothDevice) {
        _state.value = State.CONNECTING
        address = device.address
        _bikeName.value = device.name
        session = BccuSession(storedPool = keys.load(device.address))
        lastFrame = null
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
    }

    private fun retryLater() {
        if (stopped) return
        // Retry the device last tried (a fresh pick, or the linked bike).
        main.postDelayed({
            if (!stopped && gatt == null) (address ?: keys.lastAddress())?.let { connect(adapter.getRemoteDevice(it)) }
        }, reconnectDelayMs)
        reconnectDelayMs = (reconnectDelayMs * 2).coerceAtMost(RECONNECT_MAX_MS)
    }

    // ---- what the app sends ----

    /** Show a frame in the centre panel. Only changed slots go over the air. */
    fun show(frame: DashFrame) {
        val s = session?.takeIf { it.authenticated } ?: return
        for ((uuid, payload) in frame.writesSince(lastFrame)) s.seal(payload)?.let { write(uuid, it, coalesce = true) }
        lastFrame = frame
    }

    /** Pop the banner (16 characters) over the panel. Empty text hides it. */
    fun banner(text: String, icon: BccuProtocol.NotificationIcon = BccuProtocol.NotificationIcon.INFORMATION) {
        val s = session?.takeIf { it.authenticated } ?: return
        val vis = if (text.isEmpty()) BccuProtocol.Visibility.OFF else BccuProtocol.Visibility.FULL
        s.seal(BccuProtocol.buildNotificationPayload(icon, text, vis))?.let { write(BccuProtocol.NOTIFICATION, it, coalesce = true) }
    }

    // ---- GATT ----

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) = main.post {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                _state.value = State.HANDSHAKE
                g.discoverServices()
                main.postDelayed(stallCheck, HANDSHAKE_TIMEOUT_MS)
            } else {
                g.close(); if (gatt === g) gatt = null
                queue.clear(); busy = false
                main.removeCallbacksAndMessages(null)
                _state.value = State.IDLE
                retryLater()
            }
        }.let {}

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = main.post {
            reportCapabilities(g)
            if (g.getService(BccuProtocol.MAIN_SERVICE) == null) {
                // Not a compatible dash: say so, and don't keep retrying it.
                _problem.value = "${g.device.name ?: "That device"} isn't a compatible dash"
                if (keys.lastAddress() == g.device.address) keys.clear()
                stopped = true
                g.disconnect(); return@post
            }
            g.requestMtu(517)
        }.let {}

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) = main.post {
            g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
            subscribe(BccuProtocol.MAIN_SERVICE, BccuProtocol.AUTH_REQUEST, indicate = true)
        }.let {}

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = main.post { next() }.let {}
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = main.post { next() }.let {}

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) =
            main.post { incoming(c.uuid, value) }.let {}

        @Deprecated("Android 12 delivers values here")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) { val v = c.value ?: return; main.post { incoming(c.uuid, v) } }
        }
    }

    private fun incoming(uuid: UUID, value: ByteArray) {
        val s = session ?: return
        when (uuid) {
            BccuProtocol.AUTH_REQUEST -> {
                val wasAuthenticated = s.authenticated
                s.onAuthRequest(value)?.let { write(BccuProtocol.AUTH_REPLY, it) }
                if (!wasAuthenticated && s.authenticated) onAuthenticated(s)
            }
            BccuProtocol.RCM_REMOTE_CONTROL -> {
                val plain = s.open(value) ?: return
                val rcm = BccuProtocol.parseRcmValue(plain)
                onButtons(rcm.pressed.filterValues { it }.keys)
            }
        }
    }

    private fun onAuthenticated(s: BccuSession) {
        main.removeCallbacks(stallCheck)
        reconnectDelayMs = RECONNECT_MIN_MS
        address?.let { a -> s.newPool?.let { keys.save(a, it) }; keys.rememberAddress(a) }
        subscribe(BccuProtocol.RCM_SERVICE, BccuProtocol.RCM_REMOTE_CONTROL, indicate = true)
        // The dash renders the centre panel only while guidance is on.
        s.seal(BccuProtocol.buildNavigationStatePayload(guidanceOn = true, gpsIconOn = true))
            ?.let { write(BccuProtocol.NAVIGATION_STATE, it) }
        _state.value = State.CONNECTED
    }

    private val stallCheck = Runnable { handshakeStalled() }

    /** A stored pool that never reaches key select means the dash forgot us: pair from scratch. */
    private fun handshakeStalled() {
        if (_state.value != State.HANDSHAKE) return
        session?.forgetStoredPool()
        address?.let { keys.forget(it) }
        gatt?.disconnect()
    }

    // ---- one-at-a-time GATT queue ----

    private sealed class Op(val uuid: UUID) {
        class Write(uuid: UUID, val value: ByteArray, val coalesce: Boolean) : Op(uuid)
        class Subscribe(val service: UUID, uuid: UUID, val indicate: Boolean) : Op(uuid)
    }
    private val queue = ArrayDeque<Op>()
    private var busy = false

    private fun write(uuid: UUID, value: ByteArray, coalesce: Boolean = false) {
        // Coalesce: a newer value for the same slot replaces one still waiting.
        if (coalesce) queue.removeAll { it is Op.Write && it.coalesce && it.uuid == uuid }
        queue.addLast(Op.Write(uuid, value, coalesce)); pump()
    }

    private fun subscribe(service: UUID, uuid: UUID, indicate: Boolean) { queue.addLast(Op.Subscribe(service, uuid, indicate)); pump() }

    private fun next() { busy = false; pump() }

    private fun pump() {
        if (busy) return
        val g = gatt ?: return
        val op = queue.removeFirstOrNull() ?: return
        busy = true
        val ok = when (op) {
            is Op.Write -> {
                val c = g.findCharacteristic(op.uuid)
                if (c == null) false
                else if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(c, op.value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS
                else @Suppress("DEPRECATION") run {
                    c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT; c.value = op.value; g.writeCharacteristic(c)
                }
            }
            is Op.Subscribe -> {
                val c = g.getService(op.service)?.getCharacteristic(op.uuid)
                val d = c?.getDescriptor(BccuProtocol.CCCD)
                if (c == null || d == null || !g.setCharacteristicNotification(c, true)) false
                else {
                    val v = if (op.indicate) BluetoothGattDescriptor.ENABLE_INDICATION_VALUE else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, v) == BluetoothStatusCodes.SUCCESS
                    else @Suppress("DEPRECATION") run { d.value = v; g.writeDescriptor(d) }
                }
            }
        }
        if (!ok) { busy = false; main.post(::pump) }
    }

    private fun BluetoothGatt.findCharacteristic(uuid: UUID) =
        services.firstNotNullOfOrNull { it.getCharacteristic(uuid) }

    companion object {
        /** Dash names seen on KTM-group bikes (KTM, Husqvarna, GASGAS); a hint for sorting only. */
        private val BIKE_NAME = Regex("^(KTM|HQV|HUSQ|GASGAS|GG)", RegexOption.IGNORE_CASE)
        private const val SCAN_WINDOW_MS = 20_000L
        private const val HANDSHAKE_TIMEOUT_MS = 15_000L
        private const val RECONNECT_MIN_MS = 2_000L
        private const val RECONNECT_MAX_MS = 30_000L
    }
    /**
     * Read-only probe for the log: every GATT service and characteristic the dash exposes, and
     * the Classic Bluetooth profiles it advertised. Bigger KTM TFTs stream map images on an RFCOMM
     * channel (ccca1fb3); if this dash lists it, pictures may be possible.
     */
    private fun reportCapabilities(g: BluetoothGatt) {
        for (s in g.services) onLog("service ${s.uuid.toString().take(8)}: " +
            s.characteristics.joinToString(" ") { "${it.uuid.toString().take(8)}/${it.properties}" })
        val classic = g.device.uuids.orEmpty().map { it.uuid.toString().take(8) }
        onLog("classic profiles: ${classic.ifEmpty { listOf("none") }.joinToString(" ")}")
        if (classic.any { it == "ccca1fb3" || it == "ccc01fb3" }) onLog("map image channel advertised")
    }
}

/**
 * The 16 session keys from the first pairing, per bike. Kept in app-private storage.
 * ponytail: plain private SharedPreferences (app sandbox only); move to Keystore-wrapped
 * storage if the phone is shared or rooted.
 */
private class KeyPoolStore(context: Context) {
    private val sp = context.getSharedPreferences("dash_keys", Context.MODE_PRIVATE)

    fun load(address: String): List<ByteArray>? =
        sp.getString("pool_$address", null)?.split(',')?.map { Base64.decode(it, Base64.NO_WRAP) }?.takeIf { it.size == 16 }

    fun save(address: String, pool: List<ByteArray>) =
        sp.edit().putString("pool_$address", pool.joinToString(",") { Base64.encodeToString(it, Base64.NO_WRAP) }).apply()

    fun forget(address: String) = sp.edit().remove("pool_$address").apply()
    fun rememberAddress(address: String) = sp.edit().putString("last", address).apply()
    fun lastAddress(): String? = sp.getString("last", null)
    fun clear() = sp.edit().clear().apply()
}
