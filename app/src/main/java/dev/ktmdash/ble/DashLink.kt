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
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanSettings
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import androidx.core.content.ContextCompat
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

    private val _target = MutableStateFlow<String?>(null)
    /** The device a connection is being made to right now, for the pairing list. */
    val target: StateFlow<String?> = _target

    private val _awaitingDash = MutableStateFlow(false)
    /** True while a first pairing waits for the rider to accept Helianthus on the dash. */
    val awaitingDash: StateFlow<Boolean> = _awaitingDash

    /** Address of the bike this phone has linked with, if any. */
    val knownAddress: String? get() = keys.lastAddress()

    /** Handlebar buttons currently held, delivered on every change. */
    /** Diagnostic lines for the connection log. */
    var onLog: (String) -> Unit = {}

    var onButtons: (Set<BccuProtocol.HandlebarButton>) -> Unit = {}

    private val main = Handler(Looper.getMainLooper())
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val keys = KeyPoolStore(context)

    private var gatt: BluetoothGatt? = null
    private var session: BccuSession? = null
    private var address: String? = null
    private var lastFrame: DashFrame? = null
    private var stopped = true
    /** Handshakes that stalled since the last success; past the first, a stored pool is distrusted. */
    private var recoveries = 0
    private var connectingSince = 0L

    /** Android pairing events for the bike, for the log: the dash wants an encrypted (paired) link. */
    private val pairingEvents = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            @Suppress("DEPRECATION") val d = i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
            if (d.address != address) return
            when (i.action) {
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> log("Android pairing: ${bondName(i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1))}")
                BluetoothDevice.ACTION_PAIRING_REQUEST -> log("Android asks to pair (type ${i.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, -1)}): accept the prompt on the phone and on the dash")
            }
        }
    }

    init {
        // ponytail: registered for the app's lifetime (one DashLink per service); unregister if links multiply.
        ContextCompat.registerReceiver(context, pairingEvents,
            IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED).apply { addAction(BluetoothDevice.ACTION_PAIRING_REQUEST) },
            ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun bondName(state: Int) = when (state) {
        BluetoothDevice.BOND_BONDED -> "paired"
        BluetoothDevice.BOND_BONDING -> "pairing…"
        BluetoothDevice.BOND_NONE -> "not paired"
        else -> "unknown ($state)"
    }

    // ---- lifecycle ----

    /**
     * Reconnect to the bike linked before. With none yet, link to the one KTM-group dash
     * already paired in Android, so a bike paired on the dash needs no extra step here.
     */
    fun start() {
        stopped = false
        main.removeCallbacks(watchdog); main.postDelayed(watchdog, WATCHDOG_MS)
        if (gatt != null || scanning) return
        val known = keys.lastAddress() ?: bondedBike()?.also { log("auto-linking ${it.name}, already paired in Android") }?.address ?: run {
            log("no bike linked yet: scan and pick one"); return
        }
        connect(known)
    }

    /** The single KTM-group dash in Android's paired list, if exactly one. */
    private fun bondedBike(): BluetoothDevice? =
        adapter?.bondedDevices.orEmpty().filter { d -> d.name?.let { BIKE_NAME.containsMatchIn(it) } == true }.singleOrNull()

    fun stop() {
        stopped = true
        main.removeCallbacksAndMessages(null)
        stopScan(); stopHunt()
        dropGatt()
        _target.value = null; _awaitingDash.value = false
        _state.value = State.IDLE
    }

    private fun dropGatt() {
        gatt?.let { runCatching { it.disconnect() }; runCatching { it.close() } }
        gatt = null; session = null
        queue.clear(); busy = false; main.removeCallbacks(opTimeout)
    }

    /**
     * List bikes to pick from: devices already paired in Android, plus anything nearby with a
     * name. Any of them may be a compatible dash; the handshake is the real test. Names of
     * KTM-group dashes, or a device advertising the dash service, sort first.
     */
    fun discover() {
        // Never tear down a link that is connecting or up: the list is just for picking.
        val busyLink = gatt != null
        if (!busyLink) { stop(); stopped = false } else stopScan()
        if (adapter?.isEnabled != true) { _problem.value = "Bluetooth is off. Turn it on, then scan again."; return }
        if (!busyLink) _problem.value = null
        _found.value = adapter?.bondedDevices.orEmpty().mapNotNull { d ->
            d.name?.let { Found(it, d.address, bonded = true, likely = BIKE_NAME.containsMatchIn(it)) }
        }.sortedByDescending { it.likely }
        if (!busyLink) _state.value = State.SCANNING
        log("scanning for bikes")
        runCatching { adapter?.bluetoothLeScanner?.startScan(scanCallback) }
        main.postDelayed({ stopScan(); if (_state.value == State.SCANNING) _state.value = State.IDLE }, SCAN_WINDOW_MS)
    }

    /** Link to the device the rider picked, right away. A new bike starts a fresh pairing. */
    fun connectTo(address: String) {
        stop(); stopped = false
        _problem.value = null
        recoveries = 0
        if (address != keys.lastAddress()) keys.forget(address)
        main.postDelayed(watchdog, WATCHDOG_MS)
        connect(address)
    }

    /** Forget the linked bike and its keys (pairing screen). */
    fun forget() {
        keys.clear()
        stop()
        _bikeName.value = null
    }

    private fun stopScan() = runCatching { adapter?.bluetoothLeScanner?.stopScan(scanCallback) }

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

    private fun connect(addr: String) {
        if (stopped || gatt != null) return
        val a = adapter
        if (a == null || !a.isEnabled) { log("Bluetooth is off; waiting"); _state.value = State.IDLE; return }
        stopHunt()
        val device = a.getRemoteDevice(addr)
        address = addr
        _target.value = addr
        _bikeName.value = device.name
        // Past one stalled attempt a stored pool is likely stale (dash reset): ask the dash to pair afresh.
        session = BccuSession(storedPool = keys.load(addr).takeIf { recoveries == 0 })
        authStarted = false
        otherApp = false; staleBond = false
        lastFrame = null
        _state.value = State.CONNECTING
        connectingSince = System.currentTimeMillis()
        log("connecting to ${device.name ?: addr} (Android: ${bondName(device.bondState)})")
        if (ktmAppInstalled()) log("KTMconnect is installed: force stop it, or it may answer the dash before us")
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
    }

    // ---- reconnect by scanning ----
    //
    // A blind connect to a bike that is off fails (status 133/255) and churns the radio; a
    // link that is retried too fast can catch the dash still booting and stall. So reconnects
    // scan for this one bike and connect once it advertises, after a short settle.

    private var scanning = false

    private val huntCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (!scanning) return
            log("bike in range, linking in ${SETTLE_MS / 1000} s")
            stopHunt()
            main.postDelayed({ address?.let(::connect) }, SETTLE_MS)
        }
        override fun onScanFailed(errorCode: Int) { log("scan failed ($errorCode)"); scanning = false }
    }

    private fun hunt(addr: String, afterMs: Long) {
        if (stopped) return
        address = addr
        main.postDelayed({
            if (stopped || gatt != null || scanning) return@postDelayed
            val scanner = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: run { log("Bluetooth is off; waiting"); return@postDelayed }
            runCatching {
                scanner.startScan(listOf(ScanFilter.Builder().setDeviceAddress(addr).build()),
                    ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), huntCallback)
                scanning = true
                log("waiting for the bike to come in range")
            }.onFailure { log("scan could not start: ${it.message}") }
        }, afterMs)
    }

    private fun stopHunt() {
        if (!scanning) return
        scanning = false
        runCatching { adapter?.bluetoothLeScanner?.stopScan(huntCallback) }
    }

    /** Every 20 s: not linked and nothing in flight means hunt; a connect stuck for 45 s is recycled. */
    private val watchdog: Runnable = Runnable {
        if (stopped) return@Runnable
        val addr = address ?: keys.lastAddress()
        when {
            addr == null -> {}
            _state.value == State.CONNECTING && System.currentTimeMillis() - connectingSince > STUCK_CONNECTING_MS -> {
                log("connect stuck, retrying"); dropGatt(); _state.value = State.IDLE; hunt(addr, 0)
            }
            gatt == null && !scanning && _state.value != State.SCANNING -> hunt(addr, 0)
        }
        main.postDelayed(watchdog, WATCHDOG_MS)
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
            // A late callback from a connection already dropped must not touch the current one.
            if (g !== gatt) { runCatching { g.close() }; return@post }
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                log("linked, starting handshake")
                _state.value = State.HANDSHAKE
                g.discoverServices()
                // Short budget until the dash says HELLO; it grows once we ask the rider to accept.
                main.removeCallbacks(stallCheck)
                main.postDelayed(stallCheck, KNOWN_TIMEOUT_MS)
            } else {
                val was = _state.value
                log("link closed (status $status)")
                main.removeCallbacks(stallCheck)
                runCatching { g.close() }
                gatt = null; session = null; queue.clear(); busy = false
                _awaitingDash.value = false
                _state.value = State.IDLE
                if (was == State.CONNECTED) recoveries = 0
                address?.let { hunt(it, RECONNECT_GRACE_MS) }
            }
        }.let {}

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = main.post {
            if (g !== gatt) return@post
            reportCapabilities(g)
            if (g.getService(BccuProtocol.MAIN_SERVICE) == null) {
                // Not a compatible dash: say so, and don't keep retrying it.
                _problem.value = "${g.device.name ?: "That device"} isn't a compatible dash"
                if (keys.lastAddress() == g.device.address) keys.clear()
                stopped = true; _target.value = null
                g.disconnect(); return@post
            }
            if (!g.requestMtu(517)) beginAuth(g)
            else main.postDelayed({ if (gatt === g && !authStarted) beginAuth(g) }, MTU_WAIT_MS) // some phones never answer
        }.let {}

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) = main.post {
            // MTU can race ahead of service discovery on a reused link; discovery calls back again.
            if (g !== gatt || g.getService(BccuProtocol.MAIN_SERVICE) == null) return@post
            beginAuth(g)
        }.let {}

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = main.post {
            if (g === gatt) writeDone(d.characteristic.uuid, status)
        }.let {}
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = main.post {
            if (g === gatt) writeDone(c.uuid, status)
        }.let {}

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) =
            main.post { incoming(c.uuid, value) }.let {}

        @Deprecated("Android 12 delivers values here")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) { val v = c.value ?: return; main.post { incoming(c.uuid, v) } }
        }
    }

    private var authStarted = false
    private var otherApp = false
    private var staleBond = false

    /** KTMconnect keeps its own link to the dash and can answer its handshake before we do. */
    private fun ktmAppInstalled() = KTM_APPS.any { pkg ->
        runCatching { context.packageManager.getApplicationInfo(pkg, 0) }.isSuccess
    }

    /** Listen on the auth channel; the dash then opens the handshake with m1. Once per link. */
    private fun beginAuth(g: BluetoothGatt) {
        if (authStarted && gatt === g) return
        authStarted = true
        g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
        subscribe(BccuProtocol.MAIN_SERVICE, BccuProtocol.AUTH_REQUEST, indicate = true)
    }

    private fun incoming(uuid: UUID, value: ByteArray) {
        val s = session ?: return
        when (uuid) {
            BccuProtocol.AUTH_REQUEST -> {
                val wasAuthenticated = s.authenticated
                s.onAuthRequest(value)?.let { write(BccuProtocol.AUTH_REPLY, it) }
                when (val cmd = s.lastCommand) {
                    BccuSession.M1 -> log("dash opened the handshake, answering")
                    BccuSession.M1_REPEAT -> log("dash asked again: our answer didn't reach it, resending")
                    BccuProtocol.CMD_HELLO -> if (s.keyPool == null) {
                        _awaitingDash.value = true
                        // The rider now has to accept on the dash (about 30 s in the field).
                        main.removeCallbacks(stallCheck)
                        main.postDelayed(stallCheck, FIRST_PAIR_TIMEOUT_MS)
                        log("dash said hello; asking it to pair: accept Helianthus on the dash")
                    } else log("dash said hello; reconnecting with saved keys")
                    BccuProtocol.CMD_GENERATE_KEYS -> log("pairing accepted, keys made")
                    BccuSession.UNREADABLE -> { otherApp = true; log("dash sent a message we can't read (${value.size} bytes): another app on this phone answered it") }
                    null -> {}
                    else -> if (cmd !in 16..31) log("dash sent step $cmd, not expected (${value.size} bytes ${value.take(4).joinToString("") { "%02x".format(it) }}…)")
                }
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
        recoveries = 0
        _awaitingDash.value = false
        _target.value = null
        _problem.value = null
        log("connected")
        address?.let { a -> s.newPool?.let { keys.save(a, it) }; keys.rememberAddress(a) }
        subscribe(BccuProtocol.RCM_SERVICE, BccuProtocol.RCM_REMOTE_CONTROL, indicate = true)
        // The dash renders the centre panel only while guidance is on.
        s.seal(BccuProtocol.buildNavigationStatePayload(guidanceOn = true, gpsIconOn = true))
            ?.let { write(BccuProtocol.NAVIGATION_STATE, it) }
        _state.value = State.CONNECTED
    }

    private val stallCheck = Runnable { handshakeStalled() }

    /**
     * The handshake didn't finish in time. Drop the link and hunt again after a cooldown; the
     * saved keys stay (the dash owns the pairing decision), but the next try asks it to pair
     * afresh in case it forgot us. Retrying fast against a booting dash makes it worse.
     */
    private fun handshakeStalled() {
        if (_state.value != State.HANDSHAKE) return
        recoveries++
        val name = _bikeName.value ?: "the bike"
        _problem.value = when {
            adapter?.bondedDevices.orEmpty().none { it.address == address } ->
                "The phone isn't paired with $name. On the dash open Phone pairing > New Pairing, then tap Connect and accept the pairing prompts on the phone and the dash."
            staleBond -> "Android's pairing with $name is out of date. In phone Settings > Bluetooth, forget $name, then tap Connect again."
            otherApp || ktmAppInstalled() -> "The KTMconnect app is answering the dash first. Settings > Apps > KTMconnect > Force stop (or uninstall it), then tap Connect again."
            _awaitingDash.value -> "The dash didn't confirm. On the dash open Phone pairing > New Pairing, then tap your bike again."
            else -> "The dash didn't answer. Turn the ignition off and on; retrying."
        }
        val cooldown = if (recoveries <= 1) RETRY_FIRST_MS else RETRY_LATER_MS
        log("handshake timed out, retrying in ${cooldown / 1000} s")
        dropGatt()
        _awaitingDash.value = false
        _state.value = State.IDLE
        address?.let { hunt(it, cooldown) }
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

    private fun next() { main.removeCallbacks(opTimeout); busy = false; pump() }

    /** Some phones never call back for a write; don't let one lost callback block the handshake. */
    private val opTimeout = Runnable {
        log("no reply to last write, moving on")
        // The dash holds writes on a link that isn't encrypted; encryption needs an Android pairing.
        val d = gatt?.device
        if (_state.value == State.HANDSHAKE && d != null && d.bondState == BluetoothDevice.BOND_NONE)
            log("not paired in Android: asking to pair (${if (d.createBond()) "started" else "refused"})")
        next()
    }

    private fun writeDone(uuid: UUID, status: Int) {
        if (uuid == BccuProtocol.AUTH_REPLY || uuid == BccuProtocol.AUTH_REQUEST) log("write to ${uuid.toString().take(8)}: status $status")
        if (status != BluetoothGatt.GATT_SUCCESS) {
            log("dash rejected write to ${uuid.toString().take(8)} (status $status)")
            // 5/8/15/137: encryption failed, so Android's pairing with the dash is stale.
            if (_state.value == State.HANDSHAKE && status in STALE_BOND) staleBond = true
        }
        next()
    }

    private fun pump() {
        if (busy) return
        val g = gatt ?: return
        val op = queue.removeFirstOrNull() ?: return
        busy = true
        val ok = when (op) {
            is Op.Write -> {
                val c = g.findCharacteristic(op.uuid)
                // This dash never acknowledges write requests (field log 2026-12-09), which leaves
                // Android waiting and refusing every later write. Skip the acknowledgement where allowed.
                val type = if (c != null && (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0)
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                if (c == null) false
                else if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(c, op.value, type).let { code ->
                    if (code != BluetoothStatusCodes.SUCCESS) log("write code $code"); code == BluetoothStatusCodes.SUCCESS
                }
                else @Suppress("DEPRECATION") run {
                    c.writeType = type; c.value = op.value; g.writeCharacteristic(c)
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
        if (!ok) { busy = false; log("write to ${op.uuid.toString().take(8)} refused"); main.post(::pump) }
        else main.postDelayed(opTimeout, OP_TIMEOUT_MS)
    }

    private fun BluetoothGatt.findCharacteristic(uuid: UUID) =
        services.firstNotNullOfOrNull { it.getCharacteristic(uuid) }

    companion object {
        /** Dash names seen on KTM-group bikes (KTM, Husqvarna, GASGAS); a hint for sorting only. */
        private val BIKE_NAME = Regex("^(KTM|HQV|HUSQ|GASGAS|GG)", RegexOption.IGNORE_CASE)
        private const val SCAN_WINDOW_MS = 20_000L
        private val STALE_BOND = setOf(5, 8, 15, 137)
        private val KTM_APPS = listOf("com.ktm.bikeapp.ktm")
        // Timings from KTM-Nav-GEN3 field logs: a known dash authenticates in ~3 s and drops
        // silent links at ~15 s; a first pairing waits on the rider at the dash (~30 s).
        private const val KNOWN_TIMEOUT_MS = 25_000L
        private const val FIRST_PAIR_TIMEOUT_MS = 75_000L
        private const val SETTLE_MS = 10_000L
        private const val RECONNECT_GRACE_MS = 1_500L
        private const val RETRY_FIRST_MS = 15_000L
        private const val RETRY_LATER_MS = 45_000L
        private const val WATCHDOG_MS = 20_000L
        private const val STUCK_CONNECTING_MS = 45_000L
        private const val MTU_WAIT_MS = 3_000L
        private const val OP_TIMEOUT_MS = 3_000L
    }

    private fun log(s: String) = onLog(s)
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
