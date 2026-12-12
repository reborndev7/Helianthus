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

    private const val NAVIGATOR_WAIT_MS = 20_000L

    /**
     * Route to a place and start guidance. The first time, Google shows its terms, which the
     * rider must accept once. [fallback] runs when Google navigation can't be used at all.
     */
    fun start(act: Activity, lat: Double, lon: Double, title: String, placeId: String?, twoWheeler: Boolean, fallback: () -> Unit) {
        val app = act.application
        // First ride: Google shows its terms inside getNavigator (declining reports an error and
        // falls back). The wait for a silent Google only runs once they are accepted, never while reading.
        val termsFirst = !NavigationApi.areTermsAccepted(app)
        Live.routeNote.value = if (termsFirst) "Opening Google navigation" else "Finding a route"
        // Google can stay silent (a key it is still checking, no network): after a while the in-app router takes over.
        var settled = false
        fun giveUp(why: String) {
            if (settled) return
            settled = true
            Live.log("google navigation unavailable: $why")
            Live.routeNote.value = null
            fallback()
        }
        if (!termsFirst) Handler(Looper.getMainLooper()).postDelayed({ giveUp("no answer in ${NAVIGATOR_WAIT_MS / 1000} s") }, NAVIGATOR_WAIT_MS)
        withNavigator(act, onError = ::giveUp) { nav ->
            if (settled) return@withNavigator
            settled = true
            Live.routeNote.value = "Finding a route"
            // A place id lands on the entrance Google knows; a pin or an id it rejects goes by coordinates.
            val wp = runCatching { Waypoint.builder().setTitle(title).setPlaceIdString(placeId ?: error("no id")).build() }
                .getOrElse { Waypoint.builder().setTitle(title).setLatLng(lat, lon).build() }
            val opts = RoutingOptions().travelMode(if (twoWheeler) RoutingOptions.TravelMode.TWO_WHEELER else RoutingOptions.TravelMode.DRIVING)
            var answered = false
            Handler(Looper.getMainLooper()).postDelayed({
                if (!answered) { answered = true; nav.clearDestinations(); settled = false; giveUp("no route answer in ${NAVIGATOR_WAIT_MS / 1000} s") }
            }, NAVIGATOR_WAIT_MS)
            nav.setDestination(wp, opts).setOnResultListener { status ->
                if (answered) return@setOnResultListener
                answered = true
                Live.log("google route: $status")
                when (status) {
                    Navigator.RouteStatus.OK -> {
                        nav.setAudioGuidance(Navigator.AudioGuidance.VOICE_ALERTS_AND_GUIDANCE or Navigator.AudioGuidance.BLUETOOTH_AUDIO)
                        nav.startGuidance()
                        nav.registerServiceForNavUpdates(app.packageName, Updates::class.java.name, 1)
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

    /** End the ride: guidance, the route on the map, the dash feed. Safe when nothing runs. */
    fun stop() {
        navigator?.run {
            runCatching { unregisterServiceForNavUpdates() }
            stopGuidance()
            clearDestinations()
        }
        Live.googleRide.value = false
        DashService.instance?.onGoogleNav(null, rerouting = false)
    }

    private fun withNavigator(act: Activity, onError: (String) -> Unit, then: (Navigator) -> Unit) {
        navigator?.let { return then(it) }
        NavigationApi.getNavigator(act, object : NavigationApi.NavigatorListener {
            override fun onNavigatorReady(n: Navigator) {
                navigator = n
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
                val step = info.currentStep
                val frame = step?.let {
                    GoogleTurns.frame(it.maneuver, it.roundaboutTurnNumber, it.simpleRoadName ?: it.fullRoadName, it.fullInstructionText,
                        info.distanceToCurrentStepMeters, info.timeToDestinationSeconds, info.distanceToDestinationMeters)
                }
                if (info.navState != NavState.STOPPED) DashService.instance?.onGoogleNav(frame, info.navState == NavState.REROUTING)
                    ?: DashService.start(application)
            }.onFailure { Live.log("google feed error: $it") }
            true
        })

        override fun onBind(intent: Intent?) = messenger.binder
    }
}
