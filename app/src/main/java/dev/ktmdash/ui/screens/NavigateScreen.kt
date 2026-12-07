package dev.ktmdash.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.ktmdash.BuildConfig
import dev.ktmdash.Prefs
import dev.ktmdash.search.Navigate
import dev.ktmdash.search.Place
import dev.ktmdash.search.PlaceSearch
import dev.ktmdash.ui.Backdrop
import dev.ktmdash.ui.C
import dev.ktmdash.ui.CheckRow
import dev.ktmdash.ui.GlassColumn
import dev.ktmdash.ui.GlassRow
import dev.ktmdash.ui.Ico
import dev.ktmdash.ui.Icons
import dev.ktmdash.ui.OrangeButton
import dev.ktmdash.ui.SectionLabel
import dev.ktmdash.ui.T
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun NavigateScreen(petals: Backdrop) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val search = remember {
        PlaceSearch(BuildConfig.GOOGLE_PLACES_KEY, BuildConfig.GEOAPIFY_KEY, Navigate::http)
            .also { it.androidHeaders = Navigate.androidHeaders(ctx) }
    }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<Place>()) }
    var picked by remember { mutableStateOf<Place?>(null) }
    var home by remember { mutableStateOf(prefs.home) }
    var work by remember { mutableStateOf(prefs.work) }
    var twoWheeler by remember { mutableStateOf(prefs.twoWheeler) }
    var lhRoundabouts by remember { mutableStateOf(prefs.leftHandRoundabouts) }
    var failed by remember { mutableStateOf(false) }
    val isLink = query.trim().startsWith("http")
    // Bias results to where the rider is; last known fix is enough and costs no battery.
    val here = remember {
        if (ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) null
        else runCatching {
            ctx.getSystemService(android.location.LocationManager::class.java).let { lm ->
                lm.getLastKnownLocation(android.location.LocationManager.GPS_PROVIDER)
                    ?: lm.getLastKnownLocation(android.location.LocationManager.NETWORK_PROVIDER)
            }
        }.getOrNull()
    }

    // Search 300 ms after the last keystroke; picking a result fills the field without searching.
    LaunchedEffect(query) {
        if (query.isBlank() || isLink || query == picked?.name) { results = emptyList(); return@LaunchedEffect }
        delay(300)
        results = withContext(Dispatchers.IO) { search.search(query, here?.latitude, here?.longitude) }
    }

    fun start() {
        val p = picked
        failed = when {
            isLink -> runCatching {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(query.trim())).setPackage(Navigate.GOOGLE_MAPS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isFailure
            p != null -> { search.endSession(); !Navigate.go(ctx, p, twoWheeler) }
            else -> false
        }
    }

    ScreenColumn(18) {
        Column {
            SectionLabel("Where to")
            GlassField(petals, query, "Place, address or Maps link") { query = it; picked = null }
            if (results.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                GlassColumn(petals) {
                    results.forEachIndexed { i, r ->
                        GlassRow(r.name, r.address.ifEmpty { null }, last = i == results.size - 1, minHeight = 56.dp,
                            leading = { Ico(Icons.Pin, C.OrangeText) },
                            onClick = { picked = r; query = r.name; results = emptyList() })
                    }
                }
            }
        }

        Column {
            SectionLabel("Favourites")
            GlassColumn(petals) {
                Favourite("Home", Icons.Home, home, picked, last = false) { p -> if (home == null) { prefs.home = p; home = p } else pick(p) { picked = it; query = it.name } }
                Favourite("Work", Icons.Work, work, picked, last = true) { p -> if (work == null) { prefs.work = p; work = p } else pick(p) { picked = it; query = it.name } }
            }
        }

        GlassColumn(petals) {
            CheckRow("Two-wheeler routing", "Bike-friendly roads in Google Maps", twoWheeler) { twoWheeler = it; prefs.twoWheeler = it }
            CheckRow("Left-hand traffic roundabouts", "On for India", lhRoundabouts, last = true) { lhRoundabouts = it; prefs.leftHandRoundabouts = it }
        }

        OrangeButton("Start route", enabled = picked != null || isLink) { start() }
        if (failed) Text("Google Maps isn't installed. Install it, or OsmAnd, to start a route.", style = T.Sub.copy(color = C.OrangeText))
    }
}

private inline fun pick(p: Place?, set: (Place) -> Unit) { if (p != null) set(p) }

/**
 * A saved place. Empty: tapping saves the current pick into it. Saved: tapping picks it.
 * [onTap] gets the place to save (the pick) or the saved place.
 */
@Composable
private fun Favourite(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, saved: Place?, picked: Place?, last: Boolean, onTap: (Place?) -> Unit) {
    val sub = saved?.let { listOf(it.name, it.address).filter(String::isNotBlank).joinToString(", ") }
        ?: if (picked != null) "Tap to save ${picked.name}" else "Search, then tap here to save"
    GlassRow(label, sub, last = last, minHeight = 60.dp, leading = { Ico(icon, C.OrangeText) },
        onClick = { onTap(saved ?: picked) })
}
