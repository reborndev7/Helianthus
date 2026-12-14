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
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
import dev.ktmdash.ui.Logo
import dev.ktmdash.ui.PetalBackdrop
import dev.ktmdash.ui.T
import dev.ktmdash.ui.backdropSource
import dev.ktmdash.ui.liquidPress
import dev.ktmdash.ui.rememberBackdrop
import dev.ktmdash.ui.screens.HandlebarScreen
import dev.ktmdash.ui.screens.HomeScreen
import dev.ktmdash.ui.screens.LayoutScreen
import dev.ktmdash.ui.screens.LicencesScreen
import dev.ktmdash.ui.screens.MessagesScreen
import dev.ktmdash.ui.screens.NavigateScreen
import dev.ktmdash.ui.screens.PairingScreen
import dev.ktmdash.ui.screens.SettingsScreen
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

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
        enableEdgeToEdge(SystemBarStyle.dark(C.Bg.toArgb()), SystemBarStyle.dark(Color.Transparent.toArgb()))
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

enum class Tab(val title: String, val label: String) {
    Home("Helianthus", "Home"), Navigate("Navigate", "Navigate"), Messages("Messages & calls", "Messages"),
    Handlebar("Handlebar buttons", "Handlebar buttons"), Settings("Settings", "Settings"),
}

/** Sub-screens opened from a tab; Back returns to the tab. */
enum class Sub(val title: String) { Pairing("Bike & pairing"), Layout("Dash layout"), Licences("Open-source licences"), Vlog("Vlog recorder"),
    Rides("Rides"), Parked("Where I parked"), Share("Share live location") }

@Composable
fun App() {
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    var sub by rememberSaveable { mutableStateOf<Sub?>(null) }
    val mapFull by Live.mapFullscreen.collectAsState()
    val immersive = mapFull && tab == Tab.Navigate && sub == null
    BackHandler(sub != null || tab != Tab.Home || immersive) {
        when {
            immersive -> Live.mapFullscreen.value = false
            sub != null -> sub = null
            else -> tab = Tab.Home
        }
    }

    val petals = rememberBackdrop()
    val scene = rememberBackdrop()
    val reduced = LocalReducedMotion.current
    LaunchedEffect(Unit) { Live.update.value = withContext(Dispatchers.IO) { Updater.check() } }

    Box(Modifier.fillMaxSize().background(C.Bg)) {
        Box(Modifier.fillMaxSize().backdropSource(scene)) {
            PetalBackdrop(Modifier.backdropSource(petals))
            Column(Modifier.fillMaxSize().then(if (immersive) Modifier else Modifier.statusBarsPadding())) {
                // Full-screen map: no title bar or tab bar, Back or the map button brings them back.
                androidx.compose.animation.AnimatedVisibility(!immersive) { Header(sub?.title ?: tab.title, petals) { sub = Sub.Pairing } }
                AnimatedContent(
                    sub to tab,
                    transitionSpec = { fadeIn(tween(if (reduced) 200 else 220, easing = Ease)) togetherWith fadeOut(tween(120)) },
                    label = "screen",
                ) { (s, t) ->
                    val go: (Tab) -> Unit = { tab = it; sub = null }
                    val open: (Sub) -> Unit = { sub = it }
                    when (s) {
                        Sub.Pairing -> PairingScreen(petals)
                        Sub.Layout -> LayoutScreen(petals)
                        Sub.Licences -> LicencesScreen(petals)
                        Sub.Vlog -> dev.ktmdash.vlog.VlogScreen()
                        Sub.Rides -> dev.ktmdash.ui.screens.RidesScreen(petals)
                        Sub.Parked -> dev.ktmdash.ui.screens.ParkedScreen(petals)
                        Sub.Share -> dev.ktmdash.ui.screens.ShareScreen(petals)
                        null -> when (t) {
                            Tab.Home -> HomeScreen(petals, go, open)
                            Tab.Navigate -> NavigateScreen(petals)
                            Tab.Messages -> MessagesScreen(petals, go)
                            Tab.Handlebar -> HandlebarScreen(petals)
                            Tab.Settings -> SettingsScreen(petals, open)
                        }
                    }
                }
            }
        }
        androidx.compose.animation.AnimatedVisibility(!immersive, Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(200)), exit = fadeOut(tween(150))) {
            NavPill(tab, scene, Modifier) { tab = it; sub = null }
        }
    }
}

@Composable
private fun Header(title: String, petals: Backdrop, onBike: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Logo()
        Text(title, style = T.Title, modifier = Modifier.padding(start = 10.dp).weight(1f), maxLines = 1)
        Glass(petals, Modifier.liquidPress(onClick = onBike), corner = 22.dp) {
            Box(Modifier.heightIn(min = 44.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                val bike by Live.bikeLabel.collectAsState()
                Text(bike ?: "Add bike", style = T.Body.copy(fontSize = 13.sp, color = if (bike == null) C.OrangeText else C.Text), maxLines = 1)
            }
        }
    }
}

/**
 * Floating glass pill. The orange lens slides to the chosen tab and stretches while it
 * travels; the chosen icon plays its own short move. Reduced motion: the lens jumps.
 */
@Composable
private fun NavPill(current: Tab, scene: Backdrop, modifier: Modifier, onSelect: (Tab) -> Unit) {
    val reduced = LocalReducedMotion.current
    val pos = remember { Animatable(current.ordinal.toFloat()) }
    LaunchedEffect(current) {
        if (reduced) pos.snapTo(current.ordinal.toFloat())
        else pos.animateTo(current.ordinal.toFloat(), tween(460, easing = Ease))
    }
    Glass(
        scene,
        modifier.navigationBarsPadding().padding(start = 18.dp, end = 18.dp, bottom = 22.dp).fillMaxWidth(),
        corner = 22.dp, refraction = 16.dp, blur = 7.dp, body = Color(0xFF1C1D1F).copy(alpha = .52f),
    ) {
        Box(Modifier.padding(6.dp)) {
            val n = Tab.entries.size
            val gap = 4.dp
            Canvas(Modifier.matchParentSize()) {
                val cell = (size.width - gap.toPx() * (n - 1)) / n
                val travel = min(1f, abs(pos.value - current.ordinal))
                val stretch = sin(travel * PI / 2).toFloat()
                val w = cell * (1.04f + .40f * stretch)
                val h = size.height * (1.04f - .30f * stretch)
                val cx = pos.value * (cell + gap.toPx()) + cell / 2
                val tl = Offset(cx - w / 2, (size.height - h) / 2)
                val cr = CornerRadius(16.dp.toPx())
                drawRoundRect(C.Orange.copy(alpha = .16f), tl, Size(w, h), cr)
                drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = .28f), Color.Transparent), tl.y, tl.y + 2.dp.toPx()), tl, Size(w, h), cr)
                drawRoundRect(Color.White.copy(alpha = .14f), tl, Size(w, h), cr, style = Stroke(1.dp.toPx()))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                for (t in Tab.entries) TabButton(t, t == current, Modifier.weight(1f)) { onSelect(t) }
            }
        }
    }
}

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

    Box(
        modifier
            .heightIn(min = 52.dp)
            .scale(press.value)
            .clickable(source, null) { view.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); onClick() }
            .semantics { contentDescription = tab.label; selected = active },
        contentAlignment = Alignment.Center,
    ) {
        val icon = when (tab) {
            Tab.Home -> Icons.Home; Tab.Navigate -> Icons.Navigate; Tab.Messages -> Icons.Messages
            Tab.Handlebar -> Icons.Buttons; Tab.Settings -> Icons.Settings
        }
        Ico(icon, if (active) Color(0xFFFF9A55) else C.Icon, 25.dp, Modifier.graphicsLayer {
            transformOrigin = TransformOrigin(.5f, .6f)
            iconMove(tab, move.value)
        })
    }
}

/** Per-icon micro-animations from the canvas keyframes; p runs 0 to 1. */
private fun androidx.compose.ui.graphics.GraphicsLayerScope.iconMove(tab: Tab, p: Float) {
    fun bump(peak: Float) = if (p < peak) p / peak else (1 - p) / (1 - peak) // 0 -> 1 at peak -> 0
    when (tab) {
        Tab.Home -> { val b = bump(.4f); translationY = -3.dp.toPx() * b; scaleY = 1 + .06f * b }
        Tab.Navigate -> { val b = bump(.45f); translationX = 2.dp.toPx() * b; translationY = -4.dp.toPx() * b; rotationZ = 10 * b }
        Tab.Messages -> {
            rotationZ = when { p < .3f -> -12 * p / .3f; p < .65f -> -12 + 18 * (p - .3f) / .35f; else -> 6 * (1 - p) / .35f }
            val b = bump(.3f); scaleX = 1 + .08f * b; scaleY = scaleX
        }
        Tab.Handlebar -> when {
            p < .35f -> { val k = p / .35f; scaleX = 1 - .2f * k; scaleY = 1 + .1f * k }
            p < .7f -> { val k = (p - .35f) / .35f; scaleX = .8f + .26f * k; scaleY = 1.1f - .14f * k }
            else -> { val k = (p - .7f) / .3f; scaleX = 1.06f - .06f * k; scaleY = .96f + .04f * k }
        }
        // Spin about the gear's own centre: the shared origin sits lower and would swing it down.
        Tab.Settings -> { transformOrigin = TransformOrigin.Center; rotationZ = if (p < 1f) 120 * p else 0f }
    }
}
