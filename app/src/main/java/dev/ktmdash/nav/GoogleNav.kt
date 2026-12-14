package dev.ktmdash.nav

import android.app.Activity
import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Messenger
import com.google.android.libraries.mapsplatform.turnbyturn.TurnByTurnManager
import com.google.android.libraries.mapsplatform.turnbyturn.model.NavState
import com.google.android.libraries.navigation.NavigationApi
import com.google.android.libraries.navigation.Navigator
import com.google.android.libraries.navigation.RoutingOptions
import com.google.android.libraries.navigation.Waypoint
import dev.ktmdash.BuildConfig
import dev.ktmdash.DashService
import dev.ktmdash.Live

/**
 * Rides on Google's own navigation (Navigation SDK): Google's routing, voice in the helmet,
 * lane guidance and rerouting, shown in the app and mirrored to the dash through its
 * turn-by-turn feed. Needs a key with the Navigation SDK enabled; when Google refuses,
 * [start] hands back to the in-app router so a ride always starts.
 */
object GoogleNav {
    val available get() = BuildConfig.GOOGLE_PLACES_KEY.isNotBlank()

    var navigator: Navigator? = null; private set
    private var navigatorApp: android.content.Context? = null

    private const val NAVIGATOR_WAIT_MS = 20_000L
    /** The first ride waits on the rider reading Google's terms; only a dialog closed without an answer runs this out. */
    private const val TERMS_WAIT_MS = 180_000L

    /** A start is in flight: a second tap waits for it instead of racing it on the same navigator. */
    private var starting = false
    private var cleanupAt = 0L

    /**
     * Route to a place and start guidance. The first time, Google shows its terms, which the
     * rider must accept once. [fallback] runs when Google navigation can't be used at all.
     */
    fun start(act: Activity, lat: Double, lon: Double, title: String, placeId: String?, twoWheeler: Boolean, fallback: () -> Unit) {
        if (starting) return
        starting = true
        val app = act.application
        navigatorApp = app
        // First ride: Google shows its terms inside getNavigator (declining reports an error and
        // falls back). The wait for a silent Google only runs once they are accepted, never while reading.
        val termsFirst = !NavigationApi.areTermsAccepted(app)
        Live.routeNote.value = if (termsFirst) "Opening Google navigation" else "Finding a route"
        // Google can stay silent (a key it is still checking, no network): after a while the in-app router takes over.
        var settled = false
        fun giveUp(why: String) {
            if (settled) return
            settled = true
            starting = false
            Live.log("google navigation unavailable: $why")
            Live.routeNote.value = null
            fallback()
        }
        val wait = if (termsFirst) TERMS_WAIT_MS else NAVIGATOR_WAIT_MS
        Handler(Looper.getMainLooper()).postDelayed({ giveUp("no answer in ${wait / 1000} s") }, wait)
        withNavigator(act, onError = ::giveUp) { nav ->
            if (settled) return@withNavigator
            settled = true
            Live.routeNote.value = "Finding a route"
            // A place id lands on the entrance Google knows; a pin or an id it rejects goes by coordinates.
            val wp = runCatching { Waypoint.builder().setTitle(title).setPlaceIdString(placeId ?: error("no id")).build() }
                .getOrElse { Waypoint.builder().setTitle(title).setLatLng(lat, lon).build() }
            val avoid = dev.ktmdash.Prefs(app).avoid
            val opts = RoutingOptions().travelMode(if (twoWheeler) RoutingOptions.TravelMode.TWO_WHEELER else RoutingOptions.TravelMode.DRIVING)
                .avoidTolls(avoid.tolls).avoidHighways(avoid.highways).avoidFerries(avoid.ferries)
            var answered = false
            Handler(Looper.getMainLooper()).postDelayed({
                if (!answered) { answered = true; nav.clearDestinations(); settled = false; giveUp("no route answer in ${NAVIGATOR_WAIT_MS / 1000} s") }
            }, NAVIGATOR_WAIT_MS)
            again = { nav.setDestination(wp, opts) }
            nav.setDestination(wp, opts).setOnResultListener { status ->
                if (answered) return@setOnResultListener
                answered = true
                starting = false
                Live.log("google route: $status")
                when (status) {
                    Navigator.RouteStatus.OK -> {
                        voice(app, dev.ktmdash.Prefs(app).rideVoice)
                        watchHelmet(app)
                        nav.startGuidance()
                        nav.registerServiceForNavUpdates(app.packageName, Updates::class.java.name, 2) // two steps ahead: "left then right" works from the start too
                        Live.routeNote.value = null
                        Live.googleRide.value = true
                        DashService.start(app, DashService.ACTION_RELOAD)
                    }
                    Navigator.RouteStatus.NO_ROUTE_FOUND -> Live.routeNote.value = "No route to that place."
                    Navigator.RouteStatus.NETWORK_ERROR -> Live.routeNote.value = "No connection. Try again."
                    Navigator.RouteStatus.LOCATION_DISABLED, Navigator.RouteStatus.LOCATION_UNKNOWN -> Live.routeNote.value = "Waiting for GPS. Allow location and step outside."
                    Navigator.RouteStatus.ROUTE_CANCELED -> Live.routeNote.value = null
                    // Quota or key trouble: the in-app router still gets the rider there.
                    else -> { settled = false; giveUp("route $status") }
                }
            }
        }
    }

    /** Asks for the ride's route once more; null when no ride runs. */
    private var again: (() -> com.google.android.libraries.navigation.ListenableResultFuture<Navigator.RouteStatus>)? = null

    /**
     * The rider left the line and Google hasn't noticed: ask for a fresh route from here.
     * Only with internet, so a failed request can't cost the rider the route they have.
     */
    fun reroute() {
        val ask = again ?: return
        val cm = navigatorApp?.getSystemService(android.net.ConnectivityManager::class.java) ?: return
        if (cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) != true) return
        Live.log("off the line, asking google for a new route")
        runCatching {
            ask().setOnResultListener { status ->
                Live.log("google reroute: $status")
                if (status == Navigator.RouteStatus.OK && Live.googleRide.value) navigator?.startGuidance()
            }
        }.onFailure { Live.log("google reroute: $it") }
    }

    /** Spoken directions on or off (helmet or speaker); takes effect at once and is kept for the next ride. */
    fun voice(ctx: android.content.Context, on: Boolean) {
        val helmetOnly = dev.ktmdash.Prefs(ctx).helmetOnly
        val speak = on && (!helmetOnly || helmet(ctx))
        navigator?.setAudioGuidance(if (speak) Navigator.AudioGuidance.VOICE_ALERTS_AND_GUIDANCE or Navigator.AudioGuidance.BLUETOOTH_AUDIO
            else Navigator.AudioGuidance.SILENT)
    }

    /** A Bluetooth headset or helmet that can play speech is connected. */
    private fun helmet(ctx: android.content.Context) = ctx.getSystemService(android.media.AudioManager::class.java)
        .getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type in setOf(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                android.media.AudioDeviceInfo.TYPE_BLE_HEADSET, android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER)
        }

    private var helmetWatch: android.media.AudioDeviceCallback? = null

    /** "Helmet only": a helmet joining or dropping mid-ride turns the voice on or off with it. */
    private fun watchHelmet(ctx: android.content.Context) {
        if (helmetWatch != null) return
        val app = ctx.applicationContext
        helmetWatch = object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(d: Array<out android.media.AudioDeviceInfo>?) = voice(app, dev.ktmdash.Prefs(app).rideVoice)
            override fun onAudioDevicesRemoved(d: Array<out android.media.AudioDeviceInfo>?) = voice(app, dev.ktmdash.Prefs(app).rideVoice)
        }.also { app.getSystemService(android.media.AudioManager::class.java).registerAudioDeviceCallback(it, Handler(Looper.getMainLooper())) }
    }

    /** End the ride: guidance, the route on the map, the dash feed. Safe when nothing runs. */
    fun stop() {
        again = null
        navigator?.run {
            runCatching { unregisterServiceForNavUpdates() }
            stopGuidance()
            clearDestinations()
        }
        Live.googleRide.value = false
        Live.stepsAhead.value = emptyList()
        DashService.instance?.onGoogleNav(null, rerouting = false)
        helmetWatch?.let { w -> navigatorApp?.getSystemService(android.media.AudioManager::class.java)?.unregisterAudioDeviceCallback(w) }
        helmetWatch = null
        // Release Google's navigator (its location and session) once its screen has closed.
        // A new ride in the meantime keeps it.
        val at = System.currentTimeMillis().also { cleanupAt = it }
        Handler(Looper.getMainLooper()).postDelayed({
            if (cleanupAt != at || Live.googleRide.value || starting) return@postDelayed
            navigator?.let { runCatching { it.cleanup() }.onFailure { e -> Live.log("google cleanup: $e") } }
            navigator = null
        }, 5_000)
    }

    /** The line of the route being ridden, for the bends Google doesn't announce. */
    fun routePoints(): List<LatLon> = navigator?.routeSegments.orEmpty().flatMap { it.latLngs }.map { LatLon(it.latitude, it.longitude) }

    private fun withNavigator(act: Activity, onError: (String) -> Unit, then: (Navigator) -> Unit) {
        navigator?.let { return then(it) }
        NavigationApi.getNavigator(act, object : NavigationApi.NavigatorListener {
            override fun onNavigatorReady(n: Navigator) {
                navigator = n
                n.addRouteChangedListener { DashService.instance?.onGoogleRouteChanged() }
                n.addArrivalListener { e ->
                    if (!e.isFinalDestination) return@addArrivalListener
                    stop()
                    DashService.instance?.onArrived()
                }
                then(n)
            }

            override fun onError(code: Int) = onError(when (code) {
                NavigationApi.ErrorCode.NOT_AUTHORIZED -> "key not allowed (enable Navigation SDK)"
                NavigationApi.ErrorCode.TERMS_NOT_ACCEPTED -> "terms not accepted"
                NavigationApi.ErrorCode.NETWORK_ERROR -> "network"
                NavigationApi.ErrorCode.LOCATION_PERMISSION_MISSING -> "no location permission"
                else -> "error $code"
            })
        })
    }

    /** Google binds this and sends a [NavInfo] about once a second while guidance runs. */
    class Updates : Service() {
        private val tbt = TurnByTurnManager.createInstance()
        private val messenger = Messenger(Handler(Looper.getMainLooper()) { msg ->
            if (msg.what == TurnByTurnManager.MSG_NAV_INFO) runCatching {
                val info = tbt.readNavInfoFromBundle(msg.data)
                // Google holds the "head north" step until it is sure the rider has left. The first
                // real turn is more use on the dash, so it shows from the start.
                val steps = listOfNotNull(info.currentStep) + info.remainingSteps.orEmpty().filter { it.stepNumber != info.currentStep?.stepNumber }
                val i = GoogleTurns.shownStep(steps.map { it.maneuver })
                val step = steps.getOrNull(i)
                val next = steps.getOrNull(i + 1)
                val fromStart = if (i > 0) step?.distanceFromPrevStepMeters else null
                val toStep = if (i > 0) fromStart else info.distanceToCurrentStepMeters
                val frame = step?.let {
                    GoogleTurns.frame(it.maneuver, it.roundaboutTurnNumber, it.simpleRoadName ?: it.fullRoadName, it.fullInstructionText,
                        toStep, info.timeToDestinationSeconds, info.distanceToDestinationMeters,
                        nextManeuver = next?.maneuver, nextExit = next?.roundaboutTurnNumber, nextGapM = next?.distanceFromPrevStepMeters)
                }
                Live.stepsAhead.value = if (info.navState == NavState.STOPPED) emptyList() else steps.drop(i).mapIndexed { k, s ->
                    Step(GoogleTurns.icon(s.maneuver, s.roundaboutTurnNumber), s.fullInstructionText.orEmpty(), s.simpleRoadName ?: s.fullRoadName.orEmpty(),
                        (if (k == 0) toStep else s.distanceFromPrevStepMeters)?.toDouble() ?: 0.0, 0)
                }
                // Guidance ended outside the app (Google's own notification, a missed arrival): end the ride here too.
                if (info.navState == NavState.STOPPED) { if (Live.googleRide.value) stop() }
                else DashService.instance?.onGoogleNav(frame, info.navState == NavState.REROUTING,
                    toStep, step?.stepNumber, departing = fromStart != null) ?: restart()
            }.onFailure { Live.log("google feed error: $it") }
            true
        })

        private var restartAt = 0L

        /** The dash link died mid-ride: ask it back, at most every 30 s. */
        private fun restart() {
            if (System.currentTimeMillis() - restartAt < 30_000) return
            restartAt = System.currentTimeMillis()
            DashService.start(application)
        }

        override fun onBind(intent: Intent?) = messenger.binder
    }
}
