package dev.ktmdash

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.IBinder
import android.os.SystemClock
import android.view.KeyEvent
import dev.ktmdash.ble.BccuProtocol
import dev.ktmdash.ble.BccuProtocol.HandlebarButton
import dev.ktmdash.nav.Guide
import dev.ktmdash.nav.LatLon
import dev.ktmdash.nav.Route
import dev.ktmdash.nav.Router
import dev.ktmdash.nav.Turn
import dev.ktmdash.ride.LiveShare
import dev.ktmdash.ride.RideLog
import dev.ktmdash.search.Navigate
import org.json.JSONObject
import kotlinx.coroutines.withContext
import dev.ktmdash.ble.BccuProtocol.TurnIcon
import dev.ktmdash.ble.DashFrame
import dev.ktmdash.ble.DashLink
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * Foreground service that owns the Bluetooth link to the dash and decides what the centre
 * panel shows: live guidance while a route runs, the idle card otherwise. Messages and
 * calls pop the 16-character banner over either. Publishes everything to [Live].
 */
class DashService : Service() {

    // A bug in one task is logged, never allowed to take the whole service (and the ride) down.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate +
        CoroutineExceptionHandler { _, e -> Live.log("error: ${e.stackTraceToString().take(600)}") })
    private lateinit var prefs: Prefs
    private var link: DashLink? = null
    private var nav: DashFrame? = null
    private var bannerUntil = 0L
    private var linkedAt = 0L
    private var call: Call? = null
    private var held = emptySet<HandlebarButton>()
    private var pendingTap: Job? = null
    private var lastTap: HandlebarButton? = null
    private var symbolTest: Job? = null
    private var track: String? = null
    private var song: Pair<String?, String?>? = null
    private var lastFix: Location? = null
    private var tripMeters = 0.0
    private var wasLinked = false
    private val rides by lazy { RideLog(RideLog.dir(this)) }

    /** A dropout mid-ride saves a spot too; the next one, at the real stop, replaces it. */
    private fun saveParked() {
        val p = Live.here.value
        if (p == null || now() - hereAt > PARKED_FIX_MS) { Live.log("bike off, no recent GPS: parking spot not saved"); return }
        prefs.parked = Prefs.Parked(p.lat, p.lon, now())
    }

    // ---- live location sharing ----

    private var shareJob: Job? = null
    private var shareTriedAt = 0L
    private var sharedFixAt = 0L
    private var movedAt = now()

    private fun shareTick() {
        val s = LiveShare.session.value ?: return
        // Forgotten after the ride: stop by itself.
        if (now() - maxOf(movedAt, s.startedMs) > SHARE_IDLE_MS) { Live.log("sharing: an hour without moving"); LiveShare.stop(this); return }
        val here = Live.here.value ?: return
        val every = if (now() - movedAt < 60_000) SHARE_MOVING_MS else SHARE_STILL_MS
        if (hereAt <= maxOf(sharedFixAt, s.startedMs) || now() - shareTriedAt < every || shareJob?.isActive == true) return
        shareTriedAt = now()
        val fix = hereAt
        val position = JSONObject().put("t", fix).put("lat", here.lat).put("lon", here.lon).put("kmh", Live.speedKmh.value)
            .put("name", prefs.name).apply { nav?.eta?.ifBlank { null }?.let { put("eta", it) } }
        shareJob = scope.launch { if (withContext(Dispatchers.IO) { LiveShare.send(s, position) }) sharedFixAt = fix }
    }

    /** A ringing or live call, with the dialer's own Answer / Decline (or Hang up) intents. */
    data class Call(val name: String, val answer: PendingIntent?, val end: PendingIntent?)

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        // Off means off: Android restarting a killed service (START_STICKY) lands here too.
        if (!promote() || !prefs.enabled) { stopSelf(); return }
        instance = this
        LiveShare.restore(this)
        startLink()

        pendingCall?.let { pendingCall = null; onCall(it) }
        Exits.log(this)

        // Once a second: expire the banner, refresh the idle card (clock, greeting, track).
        scope.launch {
            var tick = 0L
            var idleSince = now()
            while (true) { runCatching {
                tick++
                // Only alive for the bike: no link, no ride, no pairing for a while means stop.
                // Android brings it back when the bike shows up again (BikePresence).
                if (busy()) idleSince = now()
                else if (now() - idleSince > IDLE_STOP_MS) {
                    Live.log("no bike for ${IDLE_STOP_MS / 60_000} min: stopping until it is back")
                    stopSelf(); return@launch
                }
                updateGps()
                shareTick()
                if (bannerUntil != 0L && now() > bannerUntil) { bannerUntil = 0L; link?.banner("") }
                // Every 15 s: a listener Android unbound gets asked back, or calls and music stay blank.
                if (tick % 15 == 0L && !DashNotificationListener.connected && DashNotificationListener.granted(this@DashService))
                    DashNotificationListener.rebind(this@DashService)
                // Music only matters on the dash; no link, no reading players every second.
                song = if (Live.link.value == DashLink.State.CONNECTED) nowPlaying() else null
                track = song?.let { (t, a) -> listOfNotNull(t, a).joinToString(" - ").ifEmpty { null } }
                // A new song pops the banner once, so it shows during guidance too.
                // A new song pops the banner once. Pause, resume or a voice prompt bringing the same song back don't.
                song?.first?.let { t -> if (t != bannered && call == null) { bannered = t; banner(DashText.sanitize(t, prefs.latinOnly).take(DashText.BANNER_MAX).trimEnd(),
                    now() + prefs.bannerSeconds * 1000L, BccuProtocol.NotificationIcon.INFORMATION) } }
                // Fresh traffic and ETA on a long ride: quietly re-route from here every few minutes.
                // Only Google routes carry traffic; without a key this would just load the free servers.
                if (BuildConfig.GOOGLE_PLACES_KEY.isNotBlank() && guide != null && routing?.isActive != true && now() - lastRouteAt > TRAFFIC_REFRESH_MS) dest?.let { route(it, quiet = true) }
                if (symbolTest == null) show(nav?.let(::guided) ?: idleFrame())
            }.onFailure { Live.log("tick error: $it") }
                delay(1_000)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Off, or onCreate already gave up (switched off, foreground refused): nothing to do.
        if (!prefs.enabled || instance !== this) { stopSelf(); return START_NOT_STICKY }
        when (intent?.action) {
            ACTION_RELOAD -> { promote(); startLink(); if (symbolTest == null) show(nav?.let(::guided) ?: idleFrame()) }
            ACTION_DISCOVER -> { startLink(); link?.discover() }
            ACTION_CONNECT -> { startLink(); intent.getStringExtra(EXTRA_ADDRESS)?.let { link?.connectTo(it) } }
            ACTION_SYMBOL_TEST -> runSymbolTest()
            ACTION_OFF -> setEnabled(this, false)
            ACTION_SHARE_END -> LiveShare.stop(this)
            ACTION_ROUTE_START -> route(LatLon(intent.getDoubleExtra(EXTRA_LAT, 0.0), intent.getDoubleExtra(EXTRA_LON, 0.0)))
            ACTION_ROUTE_END -> endRoute()
        }
        return START_STICKY
    }

    private fun startLink() {
        if (link != null || !hasBluetooth(this)) return
        val l = DashLink(this)
        l.onLog = { Live.log(it) }
        l.onButtons = { now -> onPressed(now - held); held = now }
        link = l
        scope.launch {
            l.state.collect {
                Live.link.value = it
                Live.log("link ${it.name.lowercase()}")
                // The dash goes off with the ignition: this is where the bike stands.
                if (wasLinked && it != DashLink.State.CONNECTED) saveParked()
                wasLinked = it == DashLink.State.CONNECTED
                if (it == DashLink.State.CONNECTED) {
                    linkedAt = now(); Live.frame.value.let { f -> l.show(f) }
                    // A name saved for another device (a test dash, an earlier bike) doesn't carry over.
                    val here = l.knownAddress
                    if (prefs.bikeName != null && here != null && !here.equals(prefs.bikeNameFor, ignoreCase = true)) {
                        Live.log("saved name \"${prefs.bikeName}\" was for another device; dropped")
                        prefs.bikeName = null
                    }
                    Live.bikeLabel.value = prefs.bikeName ?: l.bikeName.value
                }
            }
        }
        scope.launch { l.bikeName.collect { Live.bike.value = it } }
        scope.launch { l.found.collect { Live.found.value = it } }
        scope.launch { l.target.collect { Live.target.value = it } }
        scope.launch { l.awaitingDash.collect { Live.awaitingDash.value = it } }
        scope.launch { l.problem.collect { p -> Live.problem.value = p; p?.let { Live.log(it) } } }
        l.start()
    }

    /** The frame before any call overlay, so the panel comes back when the call ends. */
    private var base: DashFrame? = null

    private fun show(f: DashFrame) {
        base = f
        // During a call the dash draws its own call bar over our banner, and a WhatsApp call
        // gives it no caller ID: the caller also goes in the centre panel, which stays visible.
        val out = DashText.withCaller(f, call?.name?.let { DashText.sanitize(it, prefs.latinOnly) },
            guiding = nav != null || guide != null, place = prefs.callPlace)
        Live.frame.value = out
        link?.show(out)
    }

    /** Guidance update from Maps; null when guidance ended. Ignored while the app routes. */
    fun onNav(frame: DashFrame?) {
        if (guide == null && !Live.googleRide.value) setNav(frame, null)
    }

    private var rerouting = false

    // Google announces junctions only. Its route line, followed with our own GPS, adds the bends in between.
    private var googleGuide: Guide? = null
    private var googleLine: Job? = null
    private var googleFixAt = 0L
    private var googleFrame: DashFrame? = null
    private var googleM: Double? = null
    private var googleAt = 0L
    private var googleStep: Int? = null
    private var googleTurn: Turn? = null
    private var googlePrev: Turn? = null
    /** Google still counts us as at the start: the turn distance comes from our own position on its line. */
    private var googleDeparting = false

    /** A new route, or the ride ended: distances along the old line mean nothing now. */
    fun onGoogleRouteChanged() {
        googleLine?.cancel(); googleLine = null
        googleGuide = null; googleTurn = null; googlePrev = null
        offLineAt = 0L
        if (Live.googleRide.value) loadGoogleLine() // at once, not on the next feed message: a reroute is when it matters
    }

    private fun loadGoogleLine() {
        val pts = dev.ktmdash.nav.GoogleNav.routePoints()
        if (pts.size >= 2) googleLine = scope.launch {
            // A long route has thousands of points; off the main thread.
            googleGuide = withContext(Dispatchers.Default) { Guide(Route(pts, emptyList(), 0.0, 0.0)) }
        }
    }

    /** Since when the rider is off Google's line by our own reckoning; 0 while on it. */
    private var offLineAt = 0L
    private var googleAskedAt = 0L

    /** Google can take long to see a detour. When it stays silent, ask it for a new route ourselves. */
    private fun watchGoogleLine(off: Boolean) {
        if (!off || rerouting) { offLineAt = 0L; return }
        if (offLineAt == 0L) offLineAt = now()
        if (now() - offLineAt < GOOGLE_NOTICE_MS || now() - googleAskedAt < GOOGLE_ASK_MS) return
        googleAskedAt = now()
        banner("Rerouting", now() + 4_000, BccuProtocol.NotificationIcon.NOTIFICATION_REROUTING)
        dev.ktmdash.nav.GoogleNav.reroute()
    }

    /** Position along Google's line, only while our own fixes are fresh. */
    private fun googlePos() = googleGuide?.pos?.takeIf { now() - googleFixAt < MAX_AGE_MS }

    private fun showGoogle() {
        val f = googleFrame ?: return
        val pos = googlePos()
        val bend = if (pos == null) null else googleTurn?.let { googleGuide?.bendBefore(it, googlePrev) }
        val turn = googleTurn
        if (pos != null && bend == null && googleDeparting && turn != null) setNav(f, (turn.atM - pos).coerceAtLeast(0.0), googleFixAt)
        else if (pos == null || bend == null) setNav(f, googleM, googleAt)
        else setNav(f.copy(icon = bend.icon, info = bend.words, road = bend.road), bend.atM - pos, googleFixAt)
    }

    /**
     * Google Navigation's turn feed, about once a second; null for no current step, or the ride ended.
     * [toTurnM] and [step] are the distance to the step shown and its number on the route;
     * while [departing], the distance is from the start of the route, not from the rider.
     */
    fun onGoogleNav(frame: DashFrame?, rerouting: Boolean, toTurnM: Int? = null, step: Int? = null, departing: Boolean = false) {
        // A feed message still queued after the ride ended must not put its arrow back.
        if (frame != null && !Live.googleRide.value) return
        if (rerouting && !this.rerouting) banner("Rerouting", now() + 4_000, BccuProtocol.NotificationIcon.NOTIFICATION_REROUTING)
        this.rerouting = rerouting
        // During a ride a message without a step (rerouting, starting) keeps the arrow that is up;
        // null clears only once the ride ended.
        if (frame == null) {
            if (Live.googleRide.value) return
            onGoogleRouteChanged(); googleFrame = null; googleStep = null
            if (nav != null) setNav(null, null)
            return
        }
        if (googleGuide == null && googleLine?.isActive != true) loadGoogleLine()
        if (step != googleStep) { googleStep = step; googlePrev = googleTurn; googleTurn = null }
        googleFrame = frame
        googleDeparting = departing
        googleAt = now()
        googleM = toTurnM?.let { if (departing) it.toDouble() else (it - speedMps * GOOGLE_LAG_MS / 1000).coerceAtLeast(0.0) }
        val pos = googlePos(); val m = googleM
        if (departing) googleTurn = m?.let { Turn(it, frame.icon) }
        else if (pos != null && m != null) googleTurn = Turn(pos + speedMps * (now() - googleFixAt) / 1000 + m, frame.icon)
        showGoogle()
    }

    fun onArrived() = banner("Arrived", now() + prefs.bannerSeconds * 1000L, BccuProtocol.NotificationIcon.TARGET_REACHED)

    /** Distance to the turn on [nav] as measured at [navAt]; null when the source gives only text. */
    private var navM: Double? = null
    private var navAt = 0L
    private var speedMps = 0.0
    /** Compass heading, only while riding fast enough for GPS to know it. */
    private var course: Double? = null

    private fun setNav(frame: DashFrame?, toTurnM: Double?, at: Long = now()) {
        nav = frame; navM = toTurnM; navAt = at
        Live.navigating.value = frame != null
        Live.nav.value = frame
        if (symbolTest == null) show(frame?.let(::guided) ?: idleFrame())
    }

    fun onMessage(sender: String, text: String) {
        Live.lastMessage.value = sender to text
        if (call != null) return // the caller's name keeps the banner
        banner(DashText.banner(sender, text, Live.speedKmh.value, prefs.senderOnlyMoving, prefs.latinOnly), now() + prefs.bannerSeconds * 1000L)
    }

    /** Call notification posted (or updated); null when it went away. */
    fun onCall(c: Call?) {
        call = c
        Live.log(if (c == null) "call ended" else "call: ${c.name}")
        base?.let(::show)
        if (c == null) banner("", 0L)
        else banner(DashText.sanitize(c.name, prefs.latinOnly).take(DashText.BANNER_MAX), Long.MAX_VALUE)
    }

    private fun banner(text: String, until: Long, icon: BccuProtocol.NotificationIcon = prefs.bannerIcon) {
        bannerUntil = until
        link?.banner(text, icon)
    }

    // ---- in-app routing ----

    private var guide: Guide? = null
    private var dest: LatLon? = null
    private var routing: Job? = null
    private var lastRouteAt = 0L
    /** When [Live.here] was last fixed; it outlives a ride, so it can be an old place. */
    private var hereAt = 0L
    private val router by lazy {
        Router(BuildConfig.GOOGLE_PLACES_KEY, Navigate::http).also { it.androidHeaders = Navigate.androidHeaders(this) }
    }

    /** Fetch a route from where the rider is to [to]; also used to reroute. */
    private fun route(to: LatLon, quiet: Boolean = false) {
        dest = to
        if (routing?.isActive == true) return
        lastRouteAt = now()
        if (!quiet) Live.routeNote.value = "Finding a route"
        routing = scope.launch {
            val from = Live.here.value ?: lastKnown()
            // Starting from an old position: the first real fixes may reroute at once, without the usual wait.
            if (now() - hereAt > STALE_FIX_MS) lastRouteAt = now() - REROUTE_MS
            val r = from?.let { withContext(Dispatchers.IO) { router.route(it, to, prefs.twoWheeler, prefs.leftHandRoundabouts, prefs.avoid, course?.toInt()) } }
            if (dest != to) return@launch // ended meanwhile
            if (r == null) {
                if (quiet && guide != null) return@launch // keep riding the old route
                Live.routeNote.value = if (from == null) "Waiting for GPS" else "No route found. Check the connection."
                if (guide == null) endRoute()
                return@launch
            }
            Live.routeNote.value = null
            val g = withContext(Dispatchers.Default) { Guide(r) }
            if (dest != to) return@launch
            guide = g
            Live.route.value = r
            from?.let(::follow)
        }
    }

    private fun endRoute() {
        routing?.cancel()
        guide = null; dest = null
        Live.route.value = null; Live.guide.value = null
        setNav(null, null)
    }

    /** [aheadM]: metres ridden since the fix was taken. */
    private fun follow(here: LatLon, aheadM: Double = 0.0, course: Double? = null) {
        if (Live.googleRide.value) googleGuide?.let {
            val off = it.update(here, aheadM = aheadM, course = course).offRoute
            googleFixAt = now(); showGoogle(); watchGoogleLine(off)
        }
        val g = guide ?: return
        val s = g.update(here, aheadM = aheadM, course = course)
        Live.guide.value = s
        when {
            s.arrived -> { endRoute(); onArrived() }
            s.offRoute && routing?.isActive != true && now() - lastRouteAt > REROUTE_MS -> {
                banner("Rerouting", now() + 4_000, BccuProtocol.NotificationIcon.NOTIFICATION_REROUTING)
                dest?.let { route(it) }
            }
            else -> setNav(s.frame, s.shownM)
        }
    }

    @Suppress("MissingPermission") // only called once location is granted
    private fun lastKnown(): LatLon? = runCatching {
        val lm = getSystemService(LocationManager::class.java)
        (lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER))
            ?.let { LatLon(it.latitude, it.longitude) }
    }.getOrNull()

    private fun guided(f: DashFrame) = DashText.guided(
        // Between updates the distance keeps counting down at the speed ridden.
        navM?.let { f.copy(distance = Guide.distance((it - speedMps * (now() - navAt).coerceIn(0, MAX_AGE_MS) / 1000).coerceAtLeast(0.0))) } ?: f,
        prefs.navLayout, track, prefs.latinOnly,
        DashText.Phone(battery(), Live.unread.value, Calendar.getInstance().let { "%d:%02d".format(it.get(Calendar.HOUR_OF_DAY), it.get(Calendar.MINUTE)) },
            guide?.route?.trafficDelayS, Live.speedKmh.value),
        prefs.navDim, prefs.navCustom, now() / 1000,
    )

    private fun battery() = getSystemService(BatteryManager::class.java)
        .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 }

    // ---- handlebar buttons ----

    /** Presses, not releases. A call takes SET (answer) and BACK (decline or hang up) whatever the mode. */
    private fun onPressed(pressed: Set<HandlebarButton>) {
        for (b in pressed) {
            Live.log("button ${b.name}")
            val c = call
            if (c != null) {
                when (b) {
                    HandlebarButton.SET -> c.answer?.let { runCatching { it.send() } }
                    HandlebarButton.BACK -> c.end?.let { runCatching { it.send() } }
                    else -> Unit
                }
                continue
            }
            if (!prefs.buttonsOn) continue
            when (b) {
                HandlebarButton.SET -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                HandlebarButton.BACK -> banner("", 0L)
                // UP and DOWN wait a moment for a second press: double tap is volume.
                HandlebarButton.UP, HandlebarButton.DOWN -> if (pendingTap?.isActive == true && lastTap == b) {
                    pendingTap?.cancel()
                    volume(if (b == HandlebarButton.UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER)
                } else {
                    pendingTap?.cancel()
                    lastTap = b
                    pendingTap = scope.launch {
                        delay(DOUBLE_TAP_MS)
                        mediaKey(if (b == HandlebarButton.UP) KeyEvent.KEYCODE_MEDIA_NEXT else KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                    }
                }
            }
        }
    }

    private fun mediaKey(code: Int) {
        val audio = getSystemService(AudioManager::class.java)
        val t = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
    }

    private fun volume(direction: Int) =
        getSystemService(AudioManager::class.java).adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)

    // ---- idle card inputs ----

    private fun idleFrame(): DashFrame {
        val cal = Calendar.getInstance()
        val since = if (linkedAt == 0L) Long.MAX_VALUE else now() - linkedAt
        val card = DashText.card(prefs.cards, prefs.cardSeconds, now() / 1000, song != null, since)
        return DashText.idle(DashText.Idle(
            hour = cal.get(Calendar.HOUR_OF_DAY), minute = cal.get(Calendar.MINUTE),
            day = cal.get(Calendar.DAY_OF_MONTH), month = cal.get(Calendar.MONTH),
            name = prefs.name,
            sinceLinkMs = since,
            tripKm = Live.tripKm.value, speedKmh = Live.speedKmh.value,
            batteryPct = battery(), unread = Live.unread.value,
            track = track, title = song?.first, artist = song?.second, greet = prefs.greet, latinOnly = prefs.latinOnly,
            layout = card.layout ?: prefs.layout, dim = if (card.layout == null) prefs.dim else emptySet(),
            emote = prefs.emote, icon = prefs.idleIcon, custom = prefs.custom,
            tick = now() / 1000, clock24 = prefs.clock24, hellos = prefs.hellos,
        ))
    }

    private var musicSeen = ""
    /** The last song shown in a banner. */
    private var bannered: String? = null

    /** Title and artist of whatever is playing. Readable because the notification listener is enabled. */
    private fun nowPlaying(): Pair<String?, String?>? = runCatching {
        val sessions = getSystemService(MediaSessionManager::class.java)
            .getActiveSessions(ComponentName(this, DashNotificationListener::class.java))
        // What the phone reports, logged when it changes: a player that never says "playing" shows here.
        val seen = sessions.joinToString { "${it.packageName} state ${it.playbackState?.state}" }.ifEmpty { "no media sessions" }
        if (seen != musicSeen) { musicSeen = seen; Live.log("music: $seen") }
        val audioOn = getSystemService(AudioManager::class.java).isMusicActive
        (sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_BUFFERING }
            // Some players never report "playing"; music on the speaker and one session with a song will do.
            // Not on a Google ride: its voice prompts also count as music and would pick a paused player.
            ?: sessions.firstOrNull { audioOn && !Live.googleRide.value && it.metadata != null })
            ?.metadata?.let { m ->
                val title = (m.getString(MediaMetadata.METADATA_KEY_TITLE) ?: m.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE))?.trim()?.ifEmpty { null }
                val artist = (m.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST))?.trim()?.ifEmpty { null }
                if (title == null && artist == null) null else title to artist
            }
    }.onFailure { if (musicSeen != "refused") { musicSeen = "refused"; Live.log("music: Android refused access ($it)") } }.getOrNull()

    private var gpsOn = false
    /** The foreground service carries the location type, so GPS may run. */
    private var gpsAllowed = false

    /**
     * Something worth staying awake for: the bike linked, a pairing scan, a ride, a symbol test, a call.
     * Not an attempt to connect: a bike that never answers must not keep the phone busy forever.
     */
    private fun busy() = Live.link.value == DashLink.State.CONNECTED || Live.link.value == DashLink.State.SCANNING || guide != null || routing?.isActive == true ||
        Live.googleRide.value || LiveShare.session.value != null || symbolTest?.isActive == true || call != null

    /**
     * GPS only while it is used: a linked dash, a ride, or a shared location. Off otherwise,
     * the biggest battery cost there is.
     */
    @Suppress("MissingPermission") // gpsAllowed implies the permission
    private fun updateGps() {
        val want = gpsAllowed && (Live.link.value == DashLink.State.CONNECTED || guide != null || routing?.isActive == true ||
            Live.googleRide.value || LiveShare.session.value != null)
        if (want == gpsOn) return
        val lm = getSystemService(LocationManager::class.java)
        if (want) lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000L, 0f, gpsListener, mainLooper)
        else { lm.removeUpdates(gpsListener); lastFix = null; Live.speedKmh.value = 0; speedMps = 0.0; course = null }
        gpsOn = want
        Live.log(if (want) "gps on" else "gps off")
    }

    /**
     * Run in the foreground, with GPS when allowed. Android refuses location from the
     * background (a restart after reboot, or a start from a notification) and would crash
     * the service, so it falls back to Bluetooth only; opening the app calls this again
     * (ACTION_RELOAD) and adds GPS then.
     */
    private fun promote(): Boolean {
        val bt = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        val withGps = has(this, Manifest.permission.ACCESS_FINE_LOCATION) && runCatching {
            startForeground(NOTIF_ID, notice(), bt or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        }.isSuccess
        if (!withGps) runCatching { startForeground(NOTIF_ID, notice(), bt) }
            .onFailure { Live.log("can't run in the background yet: open Helianthus once"); stopSelf(); return false }
        gpsAllowed = gpsAllowed || withGps
        return true
    }

    // Trip counts only good fixes while moving, so GPS jitter at a standstill adds nothing.
    private val gpsListener = LocationListener { loc ->
        Live.speedKmh.value = (loc.speed * 3.6f).toInt()
        speedMps = loc.speed.toDouble()
        course = if (loc.hasBearing() && loc.speed > 3f) loc.bearing.toDouble() else null // GPS heading is noise when slow
        val prev = lastFix
        if (loc.accuracy <= 25f && loc.speed > 1.5f) {
            if (prev != null) tripMeters += prev.distanceTo(loc)
            movedAt = now()
            // Sharing alone is not a ride: it may be a bus.
            if (Live.link.value == DashLink.State.CONNECTED || guide != null || Live.googleRide.value)
                runCatching { rides.add(loc.time, LatLon(loc.latitude, loc.longitude), loc.speed.toDouble(),
                    loc.altitude.takeIf { loc.hasAltitude() }, loc.bearing.toDouble().takeIf { loc.hasBearing() }) }.onFailure { Live.log("ride log: $it") }
            lastFix = loc
        }
        Live.tripKm.value = (tripMeters / 1000).toInt()
        val here = LatLon(loc.latitude, loc.longitude)
        Live.here.value = here
        hereAt = now()
        if (loc.accuracy <= 50f) {
            // The fix is already a little old here, and the dash needs a moment to draw.
            val ageMs = ((SystemClock.elapsedRealtimeNanos() - loc.elapsedRealtimeNanos) / 1_000_000).coerceIn(0, MAX_AGE_MS) + DRAW_LAG_MS
            runCatching { follow(here, speedMps * ageMs / 1000, course) }.onFailure { Live.log("guide error: $it") }
        }
    }

    // ---- symbol test (Pairing screen): every arrow, 1.2 s each ----

    private fun runSymbolTest() {
        if (symbolTest?.isActive == true) return
        symbolTest = scope.launch {
            for (icon in TurnIcon.entries.drop(2)) {
                show(DashFrame(icon, "888 m", icon.name.take(16), "Symbol test: ${icon.name}", "88:88", "888 km"))
                delay(1_200)
            }
            symbolTest = null
            show(nav ?: idleFrame())
        }
    }

    private fun notice(): Notification {
        val mgr = getSystemService(NotificationManager::class.java)
        if (mgr.getNotificationChannel(CHANNEL) == null)
            mgr.createNotificationChannel(NotificationChannel(CHANNEL, "Dash link", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(if (LiveShare.session.value != null) "Sharing your live location" else "Keeping your dash linked")
            .setSmallIcon(R.drawable.ic_notify)
            .addAction(Notification.Action.Builder(null, "Turn off",
                PendingIntent.getService(this, 1, Intent(this, DashService::class.java).setAction(ACTION_OFF), PendingIntent.FLAG_IMMUTABLE)).build())
            .apply { if (LiveShare.session.value != null) addAction(Notification.Action.Builder(null, "Stop sharing",
                PendingIntent.getService(this@DashService, 2, Intent(this@DashService, DashService::class.java).setAction(ACTION_SHARE_END), PendingIntent.FLAG_IMMUTABLE)).build()) }
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    private fun now() = System.currentTimeMillis()

    override fun onDestroy() {
        instance = null
        scope.cancel()
        link?.stop()
        runCatching { getSystemService(LocationManager::class.java).removeUpdates(gpsListener) }
        Live.link.value = DashLink.State.IDLE
        Live.route.value = null; Live.guide.value = null; Live.nav.value = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        /** Live service, for the notification listener. Main thread only. */
        var instance: DashService? = null; private set

        /** A call that rang while the service was stopped; shown as soon as it starts. */
        var pendingCall: Call? = null

        const val CHANNEL = "dash.link"
        const val NOTIF_ID = 1
        const val DOUBLE_TAP_MS = 350L
        const val ACTION_RELOAD = "dev.ktmdash.RELOAD"
        const val ACTION_DISCOVER = "dev.ktmdash.DISCOVER"
        const val ACTION_CONNECT = "dev.ktmdash.CONNECT"
        const val EXTRA_ADDRESS = "address"
        const val ACTION_SYMBOL_TEST = "dev.ktmdash.SYMBOL_TEST"
        const val ACTION_SHARE_END = "dev.ktmdash.SHARE_END"
        const val ACTION_OFF = "dev.ktmdash.OFF"
        const val ACTION_ROUTE_START = "dev.ktmdash.ROUTE_START"
        const val ACTION_ROUTE_END = "dev.ktmdash.ROUTE_END"
        const val EXTRA_LAT = "lat"
        const val EXTRA_LON = "lon"
        /** Sealing, sending and drawing one dash update. Estimates; raise if turns still show late on the bike. */
        const val DRAW_LAG_MS = 300L
        /** How old Google's distance is by the time the dash draws it: its fix, its feed, our sending. */
        const val GOOGLE_LAG_MS = 1_000L
        /** Never count down further than this on an old position (a tunnel, GPS lost). */
        const val MAX_AGE_MS = 3_000L
        const val PARKED_FIX_MS = 2 * 60_000L
        const val SHARE_MOVING_MS = 10_000L
        const val SHARE_STILL_MS = 30_000L
        const val SHARE_IDLE_MS = 60 * 60_000L
        const val STALE_FIX_MS = 10_000L
        /** Least time between two route requests; each one counts against the quota. */
        const val REROUTE_MS = 6_000L
        /** How long Google gets to notice a detour before we ask, and the least time between asking. */
        const val GOOGLE_NOTICE_MS = 5_000L
        const val GOOGLE_ASK_MS = 30_000L
        const val TRAFFIC_REFRESH_MS = 5 * 60_000L
        /** Without the bike (and no ride), the service stops after this long. */
        const val IDLE_STOP_MS = 3 * 60_000L

        fun startRoute(ctx: Context, to: LatLon) = start(ctx, ACTION_ROUTE_START) {
            it.putExtra(EXTRA_LAT, to.lat).putExtra(EXTRA_LON, to.lon) }

        private fun has(ctx: Context, p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

        fun hasBluetooth(ctx: Context) =
            has(ctx, Manifest.permission.BLUETOOTH_CONNECT) && has(ctx, Manifest.permission.BLUETOOTH_SCAN)

        /** Delivers [action] only to a service already running; never starts one (screen tweaks, not rides). */
        fun poke(ctx: Context, action: String) {
            if (instance != null) ctx.startService(Intent(ctx, DashService::class.java).setAction(action))
        }

        /**
         * Starts the service unless the rider turned Helianthus off. Android may refuse a start
         * from the background; that is logged, never a crash.
         */
        fun start(ctx: Context, action: String? = null, extras: (Intent) -> Unit = {}) {
            if (!Prefs(ctx).enabled) return
            runCatching { ctx.startForegroundService(Intent(ctx, DashService::class.java).setAction(action).also(extras)) }
                .onFailure { Live.log("Android refused to start the link: ${it.message}") }
        }

        /** Forget the bike: its keys, its name and Android's watch for it. Works with Helianthus off too. */
        fun forget(ctx: Context) {
            instance?.link?.forget()
            DashLink.clearKeys(ctx)
            Prefs(ctx).run { bikeName = null; bikeNameFor = null }
            BikePresence.forget(ctx)
        }

        fun setEnabled(ctx: Context, on: Boolean) {
            Prefs(ctx).enabled = on
            if (on) return start(ctx, ACTION_RELOAD)
            // Off means everything: Google's guidance runs its own GPS and voice, so it ends too.
            dev.ktmdash.nav.GoogleNav.stop()
            LiveShare.stop(ctx)
            ctx.stopService(Intent(ctx, DashService::class.java))
        }
    }
}
