package dev.ktmdash.vlog

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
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
import dev.ktmdash.ui.C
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
            Text("The recorder needs the camera and the microphone.", style = T.Body)
            OrangeButton("Allow", Modifier.padding(top = 16.dp)) { ask.launch(needed) }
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

    Column(Modifier.fillMaxSize().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 108.dp)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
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
                // The camera's frame, upright on a phone held upright.
                modifier = Modifier.aspectRatio(cam.aspect).clip(RoundedCornerShape(16.dp))
                    .then(if (recording) Modifier.border(2.dp, Color(0xFFE5484D), RoundedCornerShape(16.dp)) else Modifier),
            )
            // Pinch anywhere on the picture to zoom.
            Box(Modifier.matchParentSize().pointerInput(Unit) {
                detectTransformGestures { _, _, scale, _ -> if (scale != 1f) cam.zoomTo(cam.zoom.value * scale) }
            })
            Text("%.1fx".format(zoom), style = T.Body.copy(color = Color.White, fontSize = 13.sp),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)
                    .background(Color(0x99000000), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
            Box(
                Modifier.align(Alignment.BottomEnd).padding(12.dp).size(64.dp).clip(CircleShape)
                    .background(Color(0x99000000)).border(3.dp, Color.White, CircleShape)
                    .liquidPress(corner = 32.dp) { cam.problem.value = null; cam.photo() }
                    .semantics { contentDescription = "Take a photo" },
                contentAlignment = Alignment.Center,
            ) { Text("Photo", style = T.Body.copy(color = Color.White, fontSize = 14.sp)) }
            if (photoNote) Text("Photo saved", style = T.Body.copy(color = Color.White, fontSize = 13.sp),
                modifier = Modifier.align(Alignment.BottomStart).padding(12.dp)
                    .background(Color(0x99000000), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
            if (recording) Text("● %d:%02d".format(seconds / 60, seconds % 60),
                style = T.Body.copy(color = Color.White, fontSize = 15.sp),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp)
                    .background(Color(0x99000000), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 4.dp))
        }
        problem?.let { Text(it, style = T.Sub.copy(color = C.OrangeText), modifier = Modifier.padding(top = 8.dp)) }

        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            // Quick zooms: the ultra-wide when the phone lets us reach it, the main lens, and 2x.
            val stops = if (front) listOf(1f) else listOfNotNull(cam.wideLabel()?.removeSuffix("x")?.toFloatOrNull(), 1f, 2f.takeIf { cam.maxZoom >= 2f })
            for (z in stops) Chip(if (z % 1f == 0f) "${z.toInt()}x" else "%.1fx".format(z), kotlin.math.abs(zoom - z) < .05f) {
                if (!cam.zoomTo(z)) cam.problem.value = "Stop recording to switch to the ultra-wide."
            }
            if (cam.hasFront) Chip(if (front) "Back camera" else "Selfie", false, enabled = !recording) {
                if (cam.flip()) { front = cam.isFront; cam.problem.value = null }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val haveHelmet = cam.helmetAvailable()
            Chip(if (helmet && haveHelmet) "Helmet mic" else "Phone mic", helmet && haveHelmet, enabled = !recording) {
                if (!haveHelmet) cam.problem.value = "No Bluetooth helmet connected. Connect it, then tap again."
                else { helmet = !helmet; cam.problem.value = null }
            }
            if (cam.canStabilize()) Chip(if (stabilize) "Stabilizer" else "No stabilizer", stabilize) {
                stabilize = !stabilize; cam.stabilizer(stabilize)
            }
            Box(Modifier.weight(1f))
            // Record / stop.
            Box(
                Modifier.size(64.dp).clip(CircleShape).border(3.dp, Color.White, CircleShape)
                    .liquidPress(corner = 32.dp) { cam.problem.value = null; if (recording) cam.stop() else cam.start(helmet && cam.helmetAvailable()) }
                    .semantics { contentDescription = if (recording) "Stop recording" else "Start recording" },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(if (recording) 24.dp else 48.dp).clip(if (recording) RoundedCornerShape(4.dp) else CircleShape).background(Color(0xFFE5484D)))
            }
        }
        Text(if (helmet && cam.helmetAvailable()) "Helmet sound comes over the call link: clear speech, phone-call quality. Music in the helmet pauses while recording."
            else "You can lock the phone: recording goes on until you stop it. Videos save to Movies/Helianthus, photos to Pictures/Helianthus.",
            style = T.Sub.copy(color = C.Faint, lineHeight = 17.sp), modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun Chip(text: String, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) = Box(
    Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(20.dp))
        .background(if (on) C.Orange.copy(alpha = .22f) else Color.White.copy(alpha = .07f))
        .border(1.dp, if (on) C.Orange else Color.White.copy(alpha = .16f), RoundedCornerShape(20.dp))
        .liquidPress(enabled, corner = 20.dp, onClick = onClick).padding(horizontal = 14.dp),
    contentAlignment = Alignment.Center,
) { Text(text, style = T.Body.copy(fontSize = 14.sp, color = if (on) C.OrangeText else C.Soft)) }
