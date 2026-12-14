package dev.ktmdash.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AColor
import android.graphics.Paint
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
import com.google.android.gms.maps.model.Dot
import com.google.android.gms.maps.model.Gap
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
    panels: Boolean = true, spot: LatLon? = null, bike: LatLon? = null, toBike: Boolean = false,
    onLongPress: (LatLon) -> Unit,
) {
    val ctx = LocalContext.current
    val longPress by rememberUpdatedState(onLongPress)
    val riderNow by rememberUpdatedState(rider) // the map can take longer to load than the first fix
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
            m.setMapStyle(if (dark(ctx)) MapStyleOptions(NIGHT) else null)
            m.uiSettings.isMapToolbarEnabled = false
            m.uiSettings.isMyLocationButtonEnabled = false
            m.uiSettings.isCompassEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            runCatching { m.isMyLocationEnabled = true } // Google's own blue dot, with heading
            m.isTrafficEnabled = true
            m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(riderNow?.lat ?: 12.97, riderNow?.lon ?: 77.59), 14f))
            m.setOnMapLongClickListener { ll -> longPress(LatLon(ll.latitude, ll.longitude)) }
            map = m
        }
    }
    // The sheet covers the lower part: the map (and Google's logo) keeps to what is left.
    suspend fun room(m: GoogleMap) {
        // Fitting a route into a map not laid out yet throws.
        while (view.width == 0 || view.height == 0) kotlinx.coroutines.delay(50)
        if (panels) m.setPadding(0, view.height * (if (follow) 25 else 12) / 100, 0, view.height * (if (follow) 36 else 55) / 100) else m.setPadding(0, 0, 0, 0)
    }
    LaunchedEffect(map, panels, follow) { map?.let { room(it) } }
    var line by remember { mutableStateOf<Polyline?>(null) }
    var walk by remember { mutableStateOf<Polyline?>(null) }
    var bikeMark by remember { mutableStateOf<Marker?>(null) }
    LaunchedEffect(map, route) {
        val m = map ?: return@LaunchedEffect
        val pts = route?.points.orEmpty().map { LatLng(it.lat, it.lon) }
        line?.remove()
        line = if (pts.size < 2) null else m.addPolyline(PolylineOptions().addAll(pts).color(AColor.parseColor("#F0683A"))
            .width(14f).jointType(JointType.ROUND).startCap(RoundCap()).endCap(RoundCap()).zIndex(1f))
        // A pin dropped where the rider stands: nothing to fit, and fitting a dot zooms in to a blank map.
        if (!follow && pts.size >= 2 && route!!.distanceM > 100) {
            room(m)
            m.animateCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.builder().apply { pts.forEach(::include) }.build(), 80))
        }
    }
    // The moment of a past ride being looked at.
    var spotMark by remember { mutableStateOf<Marker?>(null) }
    LaunchedEffect(map, spot) {
        val m = map ?: return@LaunchedEffect
        val p = spot?.let { LatLng(it.lat, it.lon) }
        if (p == null) { spotMark?.remove(); spotMark = null }
        else spotMark?.let { it.position = p } ?: run {
            spotMark = m.addMarker(MarkerOptions().position(p).icon(BitmapDescriptorFactory.fromBitmap(spotBitmap(ctx))).anchor(.5f, .5f).zIndex(2f))
        }
    }
    LaunchedEffect(map, bike) {
        val m = map ?: return@LaunchedEffect
        bikeMark?.remove()
        bikeMark = bike?.let { m.addMarker(MarkerOptions().position(LatLng(it.lat, it.lon)).title("Your bike")
            .icon(BitmapDescriptorFactory.fromBitmap(bikeBitmap(ctx))).anchor(.5f, .5f)) }
    }
    LaunchedEffect(map, bike, rider, toBike) {
        val m = map ?: return@LaunchedEffect
        walk?.remove()
        walk = if (!toBike || bike == null || rider == null) null else m.addPolyline(PolylineOptions().add(LatLng(rider.lat, rider.lon), LatLng(bike.lat, bike.lon))
            .color(if (dark(ctx)) AColor.WHITE else AColor.parseColor("#0E0F0F")).width(14f).pattern(listOf(Dot(), Gap(18f))))
    }
    LaunchedEffect(map, bike, toBike) {
        val m = map ?: return@LaunchedEffect
        if (!toBike || bike == null) return@LaunchedEffect
        room(m)
        val b = LatLng(bike.lat, bike.lon)
        // Both ends of a short walk; a bike left far off just shows its own spot.
        if (rider != null && dev.ktmdash.nav.Guide.meters(rider, bike) in 30.0..20_000.0)
            m.animateCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.builder().include(b).include(LatLng(rider.lat, rider.lon)).build(), 160))
        else m.animateCamera(CameraUpdateFactory.newLatLngZoom(b, 17f))
    }
    var marker by remember { mutableStateOf<Marker?>(null) }
    LaunchedEffect(map, pin) {
        val m = map ?: return@LaunchedEffect
        marker?.remove()
        val p = pin
        marker = p?.let { m.addMarker(MarkerOptions().position(LatLng(it.lat, it.lon)).icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_ORANGE))) }
        if (p != null && route == null) m.animateCamera(CameraUpdateFactory.newLatLng(LatLng(p.lat, p.lon)))
    }
    suspend fun centre(m: GoogleMap, r: LatLon) { room(m); m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(r.lat, r.lon), 17f)) }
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

/** Dark by choice, or by the clock on Auto (as Google's ride screen does); light is Google's own look. */
private fun dark(ctx: android.content.Context): Boolean {
    val theme = dev.ktmdash.Prefs(ctx).mapTheme
    return theme == dev.ktmdash.Prefs.MAP_DARK || (theme == dev.ktmdash.Prefs.MAP_AUTO &&
        dev.ktmdash.Prefs.isNight(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)))
}

/** White ring, orange middle. */
private fun spotBitmap(ctx: android.content.Context): Bitmap {
    val d = ctx.resources.displayMetrics.density
    return Bitmap.createBitmap((26 * d).toInt(), (26 * d).toInt(), Bitmap.Config.ARGB_8888).also { b ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG); val c = Canvas(b)
        p.color = AColor.WHITE; c.drawCircle(13 * d, 13 * d, 12 * d, p)
        p.color = AColor.parseColor("#D14A1F"); c.drawCircle(13 * d, 13 * d, 7 * d, p)
    }
}

/** The rider's bike in a round white-rimmed bubble. */
private fun bikeBitmap(ctx: android.content.Context): Bitmap {
    val d = ctx.resources.displayMetrics.density
    val s = (64 * d).toInt()
    return Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888).also { b ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG); val c = Canvas(b)
        p.color = AColor.WHITE; c.drawCircle(s / 2f, s / 2f, s / 2f, p)
        p.color = AColor.parseColor("#7F877C"); c.drawCircle(s / 2f, s / 2f, s / 2f - 2.5f * d, p)
        ctx.getDrawable(dev.ktmdash.R.drawable.duke)?.run {
            val w = s * .8f; val h = w * 1009 / 1450
            setBounds(((s - w) / 2).toInt(), ((s - h) / 2).toInt(), ((s + w) / 2).toInt(), ((s + h) / 2).toInt()); draw(c)
        }
    }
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
internal fun GoogleNavView(overview: Int, modifier: Modifier) {
    val ctx = LocalContext.current
    val view = remember {
        com.google.android.libraries.navigation.NavigationView(ctx).apply {
            onCreate(null)
            setForceNightMode(when (dev.ktmdash.Prefs(ctx).mapTheme) {
                dev.ktmdash.Prefs.MAP_DARK -> com.google.android.libraries.navigation.ForceNightMode.FORCE_NIGHT
                dev.ktmdash.Prefs.MAP_LIGHT -> com.google.android.libraries.navigation.ForceNightMode.FORCE_DAY
                else -> com.google.android.libraries.navigation.ForceNightMode.AUTO
            })
            // Google's turn card stays, for its lanes, in our colours; arrival and distance are in the sheet below.
            val top = AColor.parseColor("#2C2F30"); val under = AColor.parseColor("#1B1D1E")
            setStylingOptions(com.google.android.libraries.navigation.StylingOptions()
                .primaryDayModeThemeColor(top).primaryNightModeThemeColor(top)
                .secondaryDayModeThemeColor(under).secondaryNightModeThemeColor(under)
                .headerLargeManeuverIconColor(AColor.parseColor("#F0683A")).headerGuidanceRecommendedLaneColor(AColor.parseColor("#F0683A")))
            setEtaCardEnabled(false)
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
    // The whole route; Google's own recentre button brings the rider back.
    LaunchedEffect(overview) { if (overview > 0) runCatching { view.showRouteOverview() } }
    AndroidView({ view }, modifier)
}
