package dev.ktmdash.ui.screens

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
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.ktmdash.BuildConfig
import dev.ktmdash.nav.LatLon
import dev.ktmdash.nav.Route
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private const val MAP_STYLE = "https://tiles.openfreemap.org/styles/dark"

/**
 * MapLibre over OpenFreeMap's dark style: the route in orange, the rider as a dot, a
 * dropped or chosen place as an orange pin. Long-press reports where.
 */
@Composable
internal fun RouteMap(
    route: Route?, rider: LatLon?, pin: LatLon?, follow: Boolean, recenter: Int, modifier: Modifier,
    /** Search and panels cover part of the map: fit routes into what is left. */
    panels: Boolean = true,
    /** The moment of a past ride being looked at; where the bike is parked; and the way to it drawn. */
    spot: LatLon? = null, bike: LatLon? = null, toBike: Boolean = false,
    onLongPress: (LatLon) -> Unit,
) {
    // Constant per build, so the branch never flips between compositions.
    if (BuildConfig.GOOGLE_PLACES_KEY.isNotBlank()) return GoogleRouteMap(route, rider, pin, follow, recenter, modifier, panels, spot, bike, toBike, onLongPress)
    val ctx = LocalContext.current
    val longPress by rememberUpdatedState(onLongPress)
    val riderNow by rememberUpdatedState(rider) // the map can take longer to load than the first fix
    val view = remember {
        MapLibre.getInstance(ctx)
        MapView(ctx, MapLibreMapOptions.createFromAttributes(ctx).textureMode(true)).apply { onCreate(null) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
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
            m.uiSettings.isRotateGesturesEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            // The attribution stays (OpenFreeMap / OSM require it); the logo and compass make room for the panels.
            m.uiSettings.isLogoEnabled = false
            m.uiSettings.isCompassEnabled = false
            m.cameraPosition = CameraPosition.Builder().target(LatLng(riderNow?.lat ?: 12.97, riderNow?.lon ?: 77.59)).zoom(14.0).build()
            m.addOnMapLongClickListener { ll -> longPress(LatLon(ll.latitude, ll.longitude)); true }
            m.setStyle(Style.Builder().fromUri(MAP_STYLE)) { s ->
                s.addSource(GeoJsonSource("route"))
                s.addSource(GeoJsonSource("rider"))
                s.addSource(GeoJsonSource("pin"))
                s.addSource(GeoJsonSource("bike"))
                s.addSource(GeoJsonSource("walk"))
                s.addLayer(LineLayer("walk", "walk").withProperties(
                    PropertyFactory.lineColor(AColor.WHITE), PropertyFactory.lineWidth(4f), PropertyFactory.lineDasharray(arrayOf(.1f, 2f)),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND)))
                s.addLayer(CircleLayer("bike", "bike").withProperties(
                    PropertyFactory.circleColor(AColor.WHITE), PropertyFactory.circleRadius(11f),
                    PropertyFactory.circleStrokeColor(AColor.parseColor("#D14A1F")), PropertyFactory.circleStrokeWidth(5f)))
                s.addLayer(LineLayer("route", "route").withProperties(
                    PropertyFactory.lineColor(AColor.parseColor("#F0683A")), PropertyFactory.lineWidth(5f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)))
                s.addLayer(CircleLayer("pin", "pin").withProperties(
                    PropertyFactory.circleColor(AColor.parseColor("#F0683A")), PropertyFactory.circleRadius(9f),
                    PropertyFactory.circleStrokeColor(AColor.parseColor("#111214")), PropertyFactory.circleStrokeWidth(3f)))
                s.addLayer(CircleLayer("rider", "rider").withProperties(
                    PropertyFactory.circleColor(AColor.parseColor("#F4F4F5")), PropertyFactory.circleRadius(7f),
                    PropertyFactory.circleStrokeColor(AColor.parseColor("#F0683A")), PropertyFactory.circleStrokeWidth(3f)))
                style = s
            }
            map = m
        }
    }
    // The sheet covers the lower part: everything the map centres or fits goes in what is left.
    LaunchedEffect(map, panels, follow) {
        val m = map ?: return@LaunchedEffect
        while (view.height == 0) kotlinx.coroutines.delay(50)
        @Suppress("DEPRECATION") if (panels) m.setPadding(0, view.height * (if (follow) 25 else 12) / 100, 0, view.height * (if (follow) 36 else 55) / 100) else m.setPadding(0, 0, 0, 0)
    }
    LaunchedEffect(style, route) {
        val s = style ?: return@LaunchedEffect
        val pts = route?.points.orEmpty()
        (s.getSource("route") as? GeoJsonSource)?.setGeoJson(LineString.fromLngLats(pts.map { Point.fromLngLat(it.lon, it.lat) }))
        // A pin dropped where the rider stands: nothing to fit, and fitting a dot zooms in to a blank map.
        if (!follow && pts.size >= 2 && route!!.distanceM > 100) map?.easeCamera(CameraUpdateFactory.newLatLngBounds(
            LatLngBounds.Builder().includes(pts.map { LatLng(it.lat, it.lon) }).build(), 80))
    }
    LaunchedEffect(style, pin) {
        val s = style ?: return@LaunchedEffect
        val src = s.getSource("pin") as? GeoJsonSource ?: return@LaunchedEffect
        val p = pin
        if (p == null) src.setGeoJson(org.maplibre.geojson.FeatureCollection.fromFeatures(emptyList()))
        else {
            src.setGeoJson(Point.fromLngLat(p.lon, p.lat))
            if (route == null) map?.easeCamera(CameraUpdateFactory.newLatLng(LatLng(p.lat, p.lon)))
        }
    }
    LaunchedEffect(style, bike, rider, toBike) {
        val s = style ?: return@LaunchedEffect
        val none = org.maplibre.geojson.FeatureCollection.fromFeatures(emptyList())
        (s.getSource("bike") as? GeoJsonSource)?.run { if (bike == null) setGeoJson(none) else setGeoJson(Point.fromLngLat(bike.lon, bike.lat)) }
        (s.getSource("walk") as? GeoJsonSource)?.run {
            if (!toBike || bike == null || rider == null) setGeoJson(none)
            else setGeoJson(LineString.fromLngLats(listOf(Point.fromLngLat(rider.lon, rider.lat), Point.fromLngLat(bike.lon, bike.lat))))
        }
    }
    LaunchedEffect(style, toBike) {
        if (toBike && bike != null) map?.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(bike.lat, bike.lon), 16.0))
    }
    LaunchedEffect(style, rider, follow, recenter) {
        val s = style ?: return@LaunchedEffect
        val r = rider ?: return@LaunchedEffect
        (s.getSource("rider") as? GeoJsonSource)?.setGeoJson(Point.fromLngLat(r.lon, r.lat))
        if (follow) map?.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(r.lat, r.lon), 16.0))
    }
    LaunchedEffect(recenter) {
        if (recenter == 0) return@LaunchedEffect
        rider?.let { r -> map?.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(r.lat, r.lon), 16.0)) }
    }
    AndroidView({ view }, modifier)
}
