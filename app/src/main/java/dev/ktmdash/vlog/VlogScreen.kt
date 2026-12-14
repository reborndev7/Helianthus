package dev.ktmdash.vlog

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.ktmdash.ui.Badge
import dev.ktmdash.ui.C
import dev.ktmdash.ui.Icons
import dev.ktmdash.ui.RoundButton
import dev.ktmdash.ui.darkGlass
import dev.ktmdash.ui.paleGlass
import dev.ktmdash.ui.twoTone
import dev.ktmdash.ui.white
import dev.ktmdash.ui.OrangeButton
import dev.ktmdash.ui.T
import dev.ktmdash.ui.liquidPress
import kotlinx.coroutines.delay

/** Record a vlog: helmet mic when one is connected, stabilizer, ultra-wide or main lens. Saves to Movies/Helianthus. */
@Composable
fun VlogScreen() {
    val ctx = LocalContext.current
    val needed = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
    fun granted() = needed.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    var allowed by remember { mutableStateOf(granted()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { allowed = granted() }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(needed) }

    if (!allowed) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
            Text(twoTone("Film the", "ride"), style = T.Hero)
            Text("The recorder needs the camera and the microphone.", style = T.Body, modifier = Modifier.padding(top = 14.dp))
            OrangeButton("Allow", Modifier.padding(top = 20.dp)) { ask.launch(needed) }
        }
        return
    }

    val cam = remember { VlogCamera.get(ctx) }
    // Locking the phone or leaving this screen frees the camera, unless a take is running: that goes on.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_START) cam.show() else if (e == Lifecycle.Event.ON_STOP) cam.hide()
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs); cam.hide() }
    }
    val recording by cam.recording.collectAsState()
    val problem by cam.problem.collectAsState()
    val zoom by cam.zoom.collectAsState()
    var front by remember { mutableStateOf(cam.isFront) }
    var stabilize by remember { mutableStateOf(cam.stabilize) }
    var helmet by remember { mutableStateOf(if (cam.recording.value) cam.helmetMic else cam.helmetAvailable()) }
    var seconds by remember { mutableStateOf(0) }
    LaunchedEffect(recording) { while (recording) { seconds = ((System.currentTimeMillis() - cam.startedAt) / 1000).toInt(); delay(1_000) } }
    // A helmet can join or drop while the screen is open.
    LaunchedEffect(recording) { while (!recording) { if (!cam.helmetAvailable()) helmet = false; delay(2_000) } }
    val photos by cam.photos.collectAsState()
    var photoNote by remember { mutableStateOf(false) }
    val photosBefore = remember { cam.photos.value }
    LaunchedEffect(photos) { if (photos > photosBefore) { photoNote = true; delay(1_500); photoNote = false } }

    Box(Modifier.fillMaxSize().background(C.Bg)) {
        // The picture fills the screen; its sides (or ends) run past the edges, the video keeps them.
        BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
            val fill = if (maxWidth / maxHeight > cam.aspect) Modifier.requiredWidth(maxWidth).requiredHeight(maxWidth / cam.aspect)
                else Modifier.requiredHeight(maxHeight).requiredWidth(maxHeight * cam.aspect)
        AndroidView(
                factory = { c ->
                    TextureView(c).apply {
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            // The camera writes to its own texture, which outlives this view.
                            override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) = setSurfaceTexture(cam.texture)
                            override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) = Unit
                            override fun onSurfaceTextureDestroyed(t: SurfaceTexture) = t !== cam.texture
                            override fun onSurfaceTextureUpdated(t: SurfaceTexture) = Unit
                        }
                    }
                },
                modifier = fill,
            )
        }
        // Words and buttons stay readable over a bright road.
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.verticalGradient(0f to Color(0x99000000), .22f to Color.Transparent, .55f to Color.Transparent, 1f to Color(0xD9000000)))
            if (recording) drawRect(C.Route, style = Stroke(3.dp.toPx()))
        }
        // Pinch anywhere on the picture to zoom.
        Box(Modifier.matchParentSize().pointerInput(Unit) {
            detectTransformGestures { _, _, scale, _ -> if (scale != 1f) cam.zoomTo(cam.zoom.value * scale) }
        })

        val haveHelmet = cam.helmetAvailable()
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (recording) Row(Modifier.darkGlass(24.dp).heightIn(min = 46.dp).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Canvas(Modifier.size(10.dp)) { drawCircle(C.Route) }
                Text("%d:%02d".format(seconds / 60, seconds % 60), style = T.Heading)
            } else Text(twoTone("Film the", "ride"), style = T.Title)
            Text(when {
                photoNote -> "Photo saved"
                problem != null -> problem!!
                recording -> "Lock your phone, it keeps recording"
                helmet && haveHelmet -> "Helmet sound is call quality, and music in the helmet pauses while recording"
                else -> "Videos save to Movies/Helianthus, photos to Pictures/Helianthus"
            }, style = T.Sub.copy(color = if (problem != null && !photoNote) C.OrangeText else C.Text), textAlign = TextAlign.Center,
                modifier = Modifier.darkGlass(18.dp).padding(horizontal = 16.dp, vertical = 8.dp))
        }

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 104.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
                Chip(Icons.Mic, if (helmet && haveHelmet) "Helmet mic" else "Phone mic", helmet && haveHelmet, enabled = !recording) {
                    if (!haveHelmet) cam.problem.value = "No Bluetooth helmet connected. Connect it, then tap again."
                    else { helmet = !helmet; cam.problem.value = null }
                }
                if (cam.canStabilize()) Chip(Icons.Steady, if (stabilize) "Steady" else "Not steady", stabilize) { stabilize = !stabilize; cam.stabilizer(stabilize) }
            }
            // Quick zooms: the ultra-wide when the phone lets us reach it, the main lens, and 2x.
            val stops = if (front) listOf(1f) else listOfNotNull(cam.wideLabel()?.removeSuffix("x")?.toFloatOrNull(), 1f, 2f.takeIf { cam.maxZoom >= 2f })
            Row(Modifier.darkGlass(27.dp).padding(5.dp), verticalAlignment = Alignment.CenterVertically) {
                for (z in stops) {
                    val on = kotlin.math.abs(zoom - z) < .05f
                    Box(Modifier.size(46.dp).liquidPress(corner = 23.dp) { if (!cam.zoomTo(z)) cam.problem.value = "Stop recording to switch to the ultra-wide." }
                        .then(if (on) Modifier.white(23.dp) else Modifier), contentAlignment = Alignment.Center) {
                        Text((if (z % 1f == 0f) "${z.toInt()}" else "%.1f".format(z).removePrefix("0")) + if (on) "x" else "", style = T.Label.copy(color = if (on) C.Ink else C.Text))
                    }
                }
                // Pinched to somewhere in between: say where.
                if (stops.none { kotlin.math.abs(zoom - it) < .05f }) Text("%.1fx".format(zoom), style = T.Label, modifier = Modifier.padding(horizontal = 12.dp))
            }
            Row(Modifier.fillMaxWidth().paleGlass(50.dp).padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                RoundButton(Icons.Photo, "Take a photo", size = 62.dp, dark = true) { cam.problem.value = null; cam.photo() }
                Box(
                    Modifier.size(84.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape)
                        .liquidPress(corner = 42.dp) { cam.problem.value = null; if (recording) cam.stop() else cam.start(helmet && cam.helmetAvailable()) }
                        .semantics { contentDescription = if (recording) "Stop recording" else "Start recording" },
                    contentAlignment = Alignment.Center,
                ) { Box(Modifier.size(if (recording) 32.dp else 64.dp).clip(if (recording) RoundedCornerShape(8.dp) else CircleShape).background(C.Route)) }
                if (cam.hasFront) RoundButton(Icons.Flip, if (front) "Back camera" else "Selfie", size = 62.dp, dark = true, enabled = !recording) {
                    if (cam.flip()) { front = cam.isFront; cam.problem.value = null }
                } else Spacer(Modifier.size(62.dp))
            }
        }
    }
}

@Composable
private fun Chip(icon: ImageVector, text: String, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) = Row(
    Modifier.liquidPress(enabled, corner = 27.dp, onClick = onClick).darkGlass(27.dp).padding(start = 6.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
) { Badge(icon, hot = on); Text(text, style = T.Body.copy(fontSize = 15.sp)) }
