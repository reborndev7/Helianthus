package dev.ktmdash

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ktmdash.ui.Backdrop
import dev.ktmdash.ui.C
import dev.ktmdash.ui.Ease
import dev.ktmdash.ui.Glass
import dev.ktmdash.ui.HelianthusTheme
import dev.ktmdash.ui.Ico
import dev.ktmdash.ui.Icons
import dev.ktmdash.ui.LocalReducedMotion
import dev.ktmdash.ui.Mist
import dev.ktmdash.ui.T
import dev.ktmdash.ui.backdropSource
import dev.ktmdash.ui.rememberBackdrop
import dev.ktmdash.ui.screens.DashScreen
import dev.ktmdash.ui.screens.HandlebarScreen
import dev.ktmdash.ui.screens.HomeScreen
import dev.ktmdash.ui.screens.LicencesScreen
import dev.ktmdash.ui.screens.MessagesScreen
import dev.ktmdash.ui.screens.NavigateScreen
import dev.ktmdash.ui.screens.PairingScreen
import dev.ktmdash.ui.screens.RidesScreen
import dev.ktmdash.ui.screens.SettingsScreen
import dev.ktmdash.ui.screens.ShareSheet
import dev.ktmdash.ui.screens.WelcomeScreen
import dev.ktmdash.vlog.VlogScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.floor

class MainActivity : ComponentActivity() {

    private val askPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        DashService.start(this, DashService.ACTION_RELOAD)
        // Battery saver is the usual reason a ride's link stops halfway: ask once to be left running.
        val prefs = Prefs(this)
        if (!prefs.askedBattery && !getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) runCatching {
            prefs.askedBattery = true
            startActivity(android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                android.net.Uri.parse("package:$packageName")))
        }
    }

    override fun onResume() {
        super.onResume()
        if (!DashNotificationListener.connected && DashNotificationListener.granted(this)) DashNotificationListener.rebind(this)
        BikePresence.watch(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(Color.Transparent.toArgb()), SystemBarStyle.dark(Color.Transparent.toArgb()))
        super.onCreate(savedInstanceState)
        Live.bikeLabel.value = Prefs(this).bikeName
        // Bluetooth to reach the dash, location for speed and trip, notifications for the service notice.
        askPermissions.launch(arrayOf(
            Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.POST_NOTIFICATIONS,
        ))
        setContent { HelianthusTheme { App() } }
    }
}

enum class Tab(val label: String) { Home("Home"), Navigate("Navigate"), Vlog("Vlog"), Dash("Dash"), Settings("Settings") }

/** Screens opened from a tab; Back returns to the tab. */
enum class Sub { Pairing, Messages, Handlebar, Licences, Rides }

@Composable
fun App() {
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    var sub by rememberSaveable { mutableStateOf<Sub?>(null) }
    // The greeting, once per start; never in the way of a ride already under way.
    var welcome by rememberSaveable { mutableStateOf(!Live.googleRide.value && Live.route.value == null) }
    var share by rememberSaveable { mutableStateOf(false) }
    /** The Navigate map is showing the way back to the parked bike. */
    var findBike by rememberSaveable { mutableStateOf(false) }
    val mapFull by Live.mapFullscreen.collectAsState()
    val immersive = mapFull && tab == Tab.Navigate && sub == null
    BackHandler(sub != null || tab != Tab.Home || immersive || welcome) {
        when {
            welcome -> welcome = false
            immersive -> Live.mapFullscreen.value = false
            sub != null -> sub = null
            else -> tab = Tab.Home
        }
    }

    val scene = rememberBackdrop()
    // Coming back to a tab finds it as it was left: scroll, chosen mode, typed text.
    val kept = rememberSaveableStateHolder()
    LaunchedEffect(Unit) { Live.update.value = withContext(Dispatchers.IO) { Updater.check() } }

    Box(Modifier.fillMaxSize().background(C.Bg)) {
        Box(Modifier.fillMaxSize().backdropSource(scene)) {
            Mist()
            AnimatedContent(
                Triple(welcome, sub, tab),
                transitionSpec = { fadeIn(tween(220, easing = Ease)) togetherWith fadeOut(tween(120)) },
                label = "screen",
            ) { (w, s, t) ->
                val open: (Sub) -> Unit = { sub = it }
                val back: () -> Unit = { sub = null }
                if (w) WelcomeScreen { welcome = false }
                else kept.SaveableStateProvider(s?.name ?: t.name) { when (s) {
                    Sub.Pairing -> PairingScreen(back)
                    Sub.Messages -> MessagesScreen(back, open)
                    Sub.Handlebar -> HandlebarScreen(back)
                    Sub.Licences -> LicencesScreen(back)
                    Sub.Rides -> RidesScreen(back)
                    null -> when (t) {
                        Tab.Home -> HomeScreen(open, onNavigate = { bike -> findBike = bike; tab = Tab.Navigate }, onDash = { tab = Tab.Dash }, onShare = { share = true })
                        Tab.Navigate -> NavigateScreen(findBike, { findBike = it }, onShare = { share = true })
                        Tab.Vlog -> VlogScreen()
                        Tab.Dash -> DashScreen(open)
                        Tab.Settings -> SettingsScreen(open)
                    }
                } }
            }
        }
        // Full-screen map: no tab bar, Back or the map button brings it back.
        AnimatedVisibility(!immersive && !welcome, Modifier.align(Alignment.BottomCenter), enter = fadeIn(tween(200)), exit = fadeOut(tween(150))) {
            NavPill(tab, scene) { tab = it; sub = null }
        }
        ShareSheet(share) { share = false }
    }
}

/**
 * Floating smoked-glass bar. The orange pill slides to the chosen tab, which opens up to show its
 * name; the chosen icon plays its own short move. Reduced motion: it all jumps.
 */
@Composable
private fun NavPill(current: Tab, scene: Backdrop, onSelect: (Tab) -> Unit) {
    val reduced = LocalReducedMotion.current
    val pos = remember { Animatable(current.ordinal.toFloat()) }
    LaunchedEffect(current) {
        if (reduced) pos.snapTo(current.ordinal.toFloat())
        else pos.animateTo(current.ordinal.toFloat(), tween(460, easing = Ease))
    }
    val wide = Tab.entries.map { t ->
        animateFloatAsState(if (t == current) OPEN else 1f, tween(if (reduced) 0 else 460, easing = Ease), label = "tab").value
    }
    Glass(
        scene,
        Modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 18.dp).fillMaxWidth().height(72.dp),
        corner = 36.dp, refraction = 16.dp, blur = 10.dp, body = Color(0xFF1E2021).copy(alpha = .72f),
    ) {
        Row(
            Modifier.padding(8.dp).fillMaxSize().drawBehind {
                val unit = size.width / wide.sum()
                val i = floor(pos.value).toInt().coerceIn(0, wide.size - 1)
                val k = pos.value - i
                val x = (wide.take(i).sum() + k * wide[i]) * unit
                val w = (wide[i] + k * ((wide.getOrNull(i + 1) ?: wide[i]) - wide[i])) * unit
                val r = CornerRadius(size.height / 2)
                drawRoundRect(Brush.linearGradient(listOf(C.OrangeTop, C.OrangeDeep), Offset(x, 0f), Offset(x + w * .4f, size.height)), Offset(x, 0f), Size(w, size.height), r)
                drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = .42f), Color.Transparent), 0f, 3.dp.toPx()), Offset(x, 0f), Size(w, size.height), r,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
            },
        ) {
            for (t in Tab.entries) TabButton(t, t == current, Modifier.weight(wide[t.ordinal])) { onSelect(t) }
        }
    }
}

/** How much wider the open tab is than the others. */
private const val OPEN = 2.35f

@Composable
private fun TabButton(tab: Tab, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val reduced = LocalReducedMotion.current
    val view = androidx.compose.ui.platform.LocalView.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val press = remember { Animatable(1f) }
    LaunchedEffect(pressed) { if (!reduced) press.animateTo(if (pressed) .86f else 1f, tween(260, easing = Ease)) }
    val move = remember { Animatable(1f) }
    LaunchedEffect(active) { if (active && !reduced) { move.snapTo(0f); move.animateTo(1f, tween(550, easing = Ease)) } }

    Row(
        modifier
            .fillMaxHeight()
            .scale(press.value)
            .clickable(source, null) { view.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); onClick() }
            .semantics { contentDescription = tab.label; selected = active },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        val icon = when (tab) {
            Tab.Home -> Icons.Home; Tab.Navigate -> Icons.Navigate; Tab.Vlog -> Icons.Vlog; Tab.Dash -> Icons.Dash; Tab.Settings -> Icons.Settings
        }
        Ico(icon, C.Text, 23.dp, Modifier.graphicsLayer {
            transformOrigin = TransformOrigin(.5f, .6f)
            iconMove(tab, move.value)
        })
        if (active) Text(tab.label, style = T.Label.copy(fontSize = 15.sp), maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
            modifier = Modifier.clearAndSetSemantics { })
    }
}

/** A short move of its own for each icon; p runs 0 to 1. */
private fun androidx.compose.ui.graphics.GraphicsLayerScope.iconMove(tab: Tab, p: Float) {
    fun bump(peak: Float) = if (p < peak) p / peak else (1 - p) / (1 - peak) // 0 -> 1 at peak -> 0
    when (tab) {
        Tab.Home -> { val b = bump(.4f); translationY = -3.dp.toPx() * b; scaleY = 1 + .06f * b }
        Tab.Navigate -> { val b = bump(.45f); translationX = 2.dp.toPx() * b; translationY = -4.dp.toPx() * b; rotationZ = 10 * b }
        Tab.Vlog -> { val b = bump(.35f); scaleX = 1 + .12f * b; scaleY = scaleX }
        Tab.Dash -> rotationZ = when { p < .3f -> -18 * p / .3f; p < .65f -> -18 + 28 * (p - .3f) / .35f; else -> 10 * (1 - p) / .35f }
        Tab.Settings -> { val b = bump(.4f); translationX = 3.dp.toPx() * b }
    }
}
