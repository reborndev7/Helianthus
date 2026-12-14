package dev.ktmdash.ui.screens

import android.annotation.SuppressLint
import android.graphics.Color as AColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.JointType
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.maps.model.Polyline
import com.google.android.gms.maps.model.PolylineOptions
import com.google.android.gms.maps.model.RoundCap
import dev.ktmdash.nav.LatLon
import dev.ktmdash.nav.Route

/**
 * Google's own map, the same roads and places as the Google Maps app, drawn in the app.
 * Used whenever a Google key is built in (Maps SDK for Android is free); MapLibre otherwise.
 * Same contract as [RouteMap]: route in orange, chosen place as a pin, long-press reports where.
 */
@SuppressLint("MissingPermission") // the blue dot only shows once location is granted; the SDK checks
@Composable
internal fun GoogleRouteMap(
    route: Route?, rider: LatLon?, pin: LatLon?, follow: Boolean, recenter: Int, modifier: Modifier,
    panels: Boolean = true,
    onLongPress: (LatLon) -> Unit,
) {
    val ctx = LocalContext.current
    val longPress by rememberUpdatedState(onLongPress)
    val view = remember { MapView(ctx).apply { onCreate(null) } }
    var map by remember { mutableStateOf<GoogleMap?>(null) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> Unit
            }
        }
        // addObserver replays ON_START / ON_RESUME up to the current state; calling them again by hand
        // sends start after resume, which Google's navigation view rejects with a crash.
        owner.lifecycle.addObserver(obs)
        onDispose {
            owner.lifecycle.removeObserver(obs)
            // Undo only the steps the view went through, in order (the navigation view checks).
            val st = owner.lifecycle.currentState
            if (st.isAtLeast(Lifecycle.State.RESUMED)) view.onPause()
            if (st.isAtLeast(Lifecycle.State.STARTED)) view.onStop()
            view.onDestroy()
        }
    }
    LaunchedEffect(view) {
        view.getMapAsync { m ->
            // Dark by choice, or by the clock on Auto (as Google's ride screen does); light is Google's own look.
            val theme = dev.ktmdash.Prefs(view.context).mapTheme
            val dark = theme == dev.ktmdash.Prefs.MAP_DARK || (theme == dev.ktmdash.Prefs.MAP_AUTO &&
                dev.ktmdash.Prefs.isNight(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)))
            m.setMapStyle(if (dark) MapStyleOptions(NIGHT) else null)
            m.uiSettings.isMapToolbarEnabled = false
            m.uiSettings.isMyLocationButtonEnabled = false
            m.uiSettings.isCompassEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            runCatching { m.isMyLocationEnabled = true } // Google's own blue dot, with heading
            m.isTrafficEnabled = true
            m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(rider?.lat ?: 12.97, rider?.lon ?: 77.59), 14f))
            m.setOnMapLongClickListener { ll -> longPress(LatLon(ll.latitude, ll.longitude)) }
            map = m
        }
    }
    var line by remember { mutableStateOf<Polyline?>(null) }
    LaunchedEffect(map, route) {
        val m = map ?: return@LaunchedEffect
        val pts = route?.points.orEmpty().map { LatLng(it.lat, it.lon) }
        line?.remove()
        line = if (pts.size < 2) null else m.addPolyline(PolylineOptions().addAll(pts).color(AColor.parseColor("#FF6A00"))
            .width(14f).jointType(JointType.ROUND).startCap(RoundCap()).endCap(RoundCap()).zIndex(1f))
        // Padding keeps the route clear of the search on top and the panel below.
        if (!follow && pts.size >= 2) {
            // Fitting a route into a map not laid out yet throws.
            while (view.width == 0 || view.height == 0) kotlinx.coroutines.delay(50)
            if (panels) m.setPadding(80, 260, 80, 620) else m.setPadding(80, 80, 80, 80)
            m.animateCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.builder().apply { pts.forEach(::include) }.build(), 0))
        }
    }
    var marker by remember { mutableStateOf<Marker?>(null) }
    LaunchedEffect(map, pin) {
        val m = map ?: return@LaunchedEffect
        marker?.remove()
        val p = pin
        marker = p?.let { m.addMarker(MarkerOptions().position(LatLng(it.lat, it.lon)).icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_ORANGE))) }
        if (p != null && route == null) m.animateCamera(CameraUpdateFactory.newLatLng(LatLng(p.lat, p.lon)))
    }
    fun centre(m: GoogleMap, r: LatLon) { m.setPadding(0, 0, 0, 0); m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(r.lat, r.lon), 17f)) }
    LaunchedEffect(map, rider, follow) {
        val m = map ?: return@LaunchedEffect
        if (follow) rider?.let { centre(m, it) }
    }
    LaunchedEffect(recenter) {
        if (recenter == 0) return@LaunchedEffect
        val m = map ?: return@LaunchedEffect
        rider?.let { centre(m, it) }
    }
    AndroidView({ view }, modifier)
}

/** Dark map with bright roads, so twisting ghat roads read at a glance on the bike mount. */
private const val NIGHT = """[
{"elementType":"geometry","stylers":[{"color":"#16171a"}]},
{"elementType":"labels.text.fill","stylers":[{"color":"#c9cbd1"}]},
{"elementType":"labels.text.stroke","stylers":[{"color":"#16171a"}]},
{"featureType":"poi","elementType":"geometry","stylers":[{"color":"#1f2125"}]},
{"featureType":"poi.park","elementType":"geometry","stylers":[{"color":"#1a2a1f"}]},
{"featureType":"road","elementType":"geometry.fill","stylers":[{"color":"#5d6068"}]},
{"featureType":"road","elementType":"geometry.stroke","stylers":[{"color":"#0e0f11"}]},
{"featureType":"road.arterial","elementType":"geometry.fill","stylers":[{"color":"#8a8d96"}]},
{"featureType":"road.highway","elementType":"geometry.fill","stylers":[{"color":"#c7a15a"}]},
{"featureType":"road.local","elementType":"geometry.fill","stylers":[{"color":"#4c4f56"}]},
{"featureType":"water","elementType":"geometry","stylers":[{"color":"#0b2236"}]},
{"featureType":"transit","stylers":[{"visibility":"off"}]}
]"""

/** Google's navigation screen for the ride in progress; the navigator is already guiding. */
@Composable
internal fun GoogleNavView(modifier: Modifier) {
    val ctx = LocalContext.current
    val view = remember {
        com.google.android.libraries.navigation.NavigationView(ctx).apply {
            onCreate(null)
            setForceNightMode(when (dev.ktmdash.Prefs(ctx).mapTheme) {
                dev.ktmdash.Prefs.MAP_DARK -> com.google.android.libraries.navigation.ForceNightMode.FORCE_NIGHT
                dev.ktmdash.Prefs.MAP_LIGHT -> com.google.android.libraries.navigation.ForceNightMode.FORCE_DAY
                else -> com.google.android.libraries.navigation.ForceNightMode.AUTO
            })
        }
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> Unit
            }
        }
        // addObserver replays ON_START / ON_RESUME up to the current state; calling them again by hand
        // sends start after resume, which Google's navigation view rejects with a crash.
        owner.lifecycle.addObserver(obs)
        // Closing the view leaves guidance (and the dash feed) running; only End route stops it.
        onDispose {
            owner.lifecycle.removeObserver(obs)
            // Undo only the steps the view went through, in order (the navigation view checks).
            val st = owner.lifecycle.currentState
            if (st.isAtLeast(Lifecycle.State.RESUMED)) view.onPause()
            if (st.isAtLeast(Lifecycle.State.STARTED)) view.onStop()
            view.onDestroy()
        }
    }
    AndroidView({ view }, modifier)
}
