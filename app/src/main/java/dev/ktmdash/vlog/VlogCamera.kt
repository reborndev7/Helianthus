package dev.ktmdash.vlog

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaCodec
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import dev.ktmdash.Live
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Video for vlogs: Camera2 straight to MediaRecorder, so the sound can come from a Bluetooth
 * helmet. Helmet mics only work over the call link (SCO), and Android sends that link only to
 * the plain "mic" source, never to the camcorder source that CameraX records from.
 */
class VlogCamera(private val ctx: Context) {

    /**
     * Something the camera can show: camera [id], or one [physical] lens inside it (how some phones
     * keep their ultra-wide from other apps), with the zoom it allows. [wideness] is its view
     * against the main back lens: 0.6 for an ultra-wide.
     */
    data class Cam(val id: String, val physical: String?, val front: Boolean, val zoomMin: Float, val zoomMax: Float, val wideness: Float)

    val recording = MutableStateFlow(false)
    val problem = MutableStateFlow<String?>(null)
    /** Zoom as the rider sees it: 0.6 on the ultra-wide, 1 on the main lens, 2 zoomed in. */
    val zoom = MutableStateFlow(1f)

    private val cm = ctx.getSystemService(CameraManager::class.java)
    private val am = ctx.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val size: Size

    private val back: Cam?
    private val frontCam: Cam?
    /** The ultra-wide when it is a camera of its own (not reached by zooming the main one). */
    private val wideCam: Cam?
    private var cam: Cam
    private var stabilize = true
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var preview: Surface? = null
    private val persistent: Surface = MediaCodec.createPersistentInputSurface()
    private var recorder: MediaRecorder? = null
    private var file: Uri? = null
    private var pfd: ParcelFileDescriptor? = null
    private var deviceDegrees = 0
    private val orientation = object : OrientationEventListener(ctx) {
        override fun onOrientationChanged(d: Int) { if (d != ORIENTATION_UNKNOWN) deviceDegrees = (d + 45) / 90 * 90 % 360 }
    }

    private fun chars(id: String) = cm.getCameraCharacteristics(id)
    private fun focal(id: String) = chars(id).get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.minOrNull() ?: 0f
    private fun zoomRange(id: String): Pair<Float, Float> {
        val c = chars(id)
        val r = if (Build.VERSION.SDK_INT >= 30) c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) else null
        return (r?.lower ?: 1f) to (r?.upper ?: c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f)
    }
    private fun facing(id: String) = chars(id).get(CameraCharacteristics.LENS_FACING)

    init {
        val ids = cm.cameraIdList.toList()
        val backIds = ids.filter { facing(it) == CameraCharacteristics.LENS_FACING_BACK }
        val frontIds = ids.filter { facing(it) == CameraCharacteristics.LENS_FACING_FRONT }
        // What the phone shows other apps, for the connection log when a lens is missing.
        Live.log("vlog cameras: " + ids.joinToString { id ->
            val (lo, hi) = zoomRange(id)
            "$id ${if (facing(id) == CameraCharacteristics.LENS_FACING_FRONT) "front" else "back"} f${"%.1f".format(focal(id))} zoom ${"%.2f".format(lo)}-${"%.0f".format(hi)}" +
                chars(id).physicalCameraIds.takeIf { it.isNotEmpty() }?.let { " lenses $it" }.orEmpty()
        })
        val mainId = backIds.firstOrNull()
        val mainFocal = mainId?.let(::focal) ?: 0f
        back = mainId?.let { val (lo, hi) = zoomRange(it); Cam(it, null, false, lo, hi, 1f) }
        frontCam = frontIds.firstOrNull()?.let { val (lo, hi) = zoomRange(it); Cam(it, null, true, lo, hi, 1f) }
        fun shorter(f: Float) = f > 0f && mainFocal > 0f && f < mainFocal * .9f
        wideCam = when {
            back == null || back.zoomMin < .95f -> null // zooming the main camera below 1x reaches it
            else -> backIds.filter { it != mainId && shorter(focal(it)) }.minByOrNull(::focal)
                ?.let { Cam(it, null, false, 1f, zoomRange(it).second, focal(it) / mainFocal) }
                ?: chars(mainId!!).physicalCameraIds.filter { shorter(focal(it)) }.minByOrNull(::focal)
                    ?.let { Cam(mainId, it, false, 1f, 1f, focal(it) / mainFocal) }
        }
        cam = back ?: frontCam ?: Cam(ids.first(), null, false, 1f, 1f, 1f)
        // One size every camera here can record: 1080p where all can, else the biggest 16:9 they share.
        val all = listOfNotNull(back, frontCam, wideCam)
        val sizes = all.map { c ->
            chars(c.physical ?: c.id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(MediaRecorder::class.java).orEmpty().filter { it.width <= 1920 && it.height <= 1080 }.toSet()
        }.reduceOrNull { a, b -> a intersect b }.orEmpty()
        size = sizes.firstOrNull { it.width == 1920 && it.height == 1080 }
            ?: sizes.filter { it.width * 9 == it.height * 16 }.maxByOrNull { it.width * it.height }
            ?: sizes.maxByOrNull { it.width * it.height } ?: Size(1280, 720)
        Live.log("vlog: ${size.width}x${size.height}, ultra-wide ${wideLabel() ?: "none"}, front ${if (frontCam != null) "yes" else "no"}")
        // A dry run gives the persistent surface its size and format before the camera writes to it.
        newRecorder(dryRun = true).release()
    }

    /** "0.6x" when the phone lets us reach an ultra-wide, else null. */
    fun wideLabel(): String? = when {
        back != null && back.zoomMin < .95f -> "%.1fx".format(back.zoomMin)
        wideCam != null -> "%.1fx".format(wideCam.wideness)
        else -> null
    }
    val hasFront get() = frontCam != null
    val isFront get() = cam.front
    /** The most the current camera zooms in. */
    val maxZoom get() = cam.zoomMax * cam.wideness

    /** True when a Bluetooth headset that can carry a mic (call link) is connected. */
    fun helmetAvailable() = helmetOut() != null

    private fun helmetOut() = am.availableCommunicationDevices.firstOrNull {
        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
    }

    @SuppressLint("MissingPermission") // the screen asks for the camera first
    fun open(texture: SurfaceTexture) {
        texture.setDefaultBufferSize(size.width, size.height)
        preview = Surface(texture)
        startCamera()
        orientation.enable()
    }

    @SuppressLint("MissingPermission")
    private fun startCamera() {
        closeCamera()
        runCatching {
            cm.openCamera(cam.id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) { camera = d; startSession(d) }
                override fun onDisconnected(d: CameraDevice) { d.close(); if (camera === d) camera = null }
                override fun onError(d: CameraDevice, e: Int) { d.close(); if (camera === d) camera = null; problem.value = "Camera unavailable ($e). Close other camera apps." }
            }, main)
        }.onFailure { problem.value = "Camera unavailable: ${it.message}" }
    }

    private fun startSession(d: CameraDevice) {
        val p = preview ?: return
        val tried = cam
        val outs = listOf(p, persistent).map { s -> android.hardware.camera2.params.OutputConfiguration(s).apply { tried.physical?.let(::setPhysicalCameraId) } }
        val cb = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) { session = s; repeat() }
            override fun onConfigureFailed(s: CameraCaptureSession) {
                // A hidden ultra-wide some phones won't stream to apps: back to the main lens.
                if (tried.physical != null && back != null) {
                    problem.value = "This phone keeps its ultra-wide for its own camera app."
                    Live.log("vlog: ultra-wide lens ${tried.physical} refused")
                    cam = back; zoom.value = 1f; startCamera()
                } else problem.value = "This camera can't record ${size.height}p video."
            }
        }
        runCatching {
            d.createCaptureSession(android.hardware.camera2.params.SessionConfiguration(
                android.hardware.camera2.params.SessionConfiguration.SESSION_REGULAR, outs, { main.post(it) }, cb))
        }.onFailure {
            Live.log("vlog: session refused: ${it.message}")
            if (tried.physical != null && back != null) { problem.value = "This phone keeps its ultra-wide for its own camera app."; cam = back; zoom.value = 1f; startCamera() }
            else problem.value = "Camera stopped: ${it.message}"
        }
    }

    /** Push the zoom, stabilizer and recording state to the camera. */
    private fun repeat() {
        val s = session ?: return
        val d = camera ?: return
        val c = chars(cam.id)
        val r = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
            addTarget(preview ?: return)
            if (recording.value) addTarget(persistent)
            if (Build.VERSION.SDK_INT >= 30 && cam.physical == null)
                set(CaptureRequest.CONTROL_ZOOM_RATIO, (zoom.value / cam.wideness).coerceIn(cam.zoomMin, cam.zoomMax))
            val eis = c.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.toList().orEmpty()
            // Preview stabilization (Android 13+) steadies what's recorded and what's shown alike; plain EIS otherwise.
            val on = if (Build.VERSION.SDK_INT >= 33 && CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION in eis)
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION else CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
            set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                if (stabilize && on in eis) on else CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            val ois = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.toList().orEmpty()
            if (CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON in ois)
                set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                    if (stabilize) CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON else CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF)
        }.build()
        runCatching { s.setRepeatingRequest(r, null, main) }.onFailure { problem.value = "Camera stopped: ${it.message}" }
    }

    /** Whether the stabilizer can be used on this camera at all. */
    fun canStabilize(): Boolean {
        val c = chars(cam.id)
        val eis = c.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.any { it != CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF } == true
        val ois = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.any { it != CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF } == true
        return eis || ois
    }

    fun stabilizer(on: Boolean) { stabilize = on; repeat() }

    /**
     * Zoom to [z] as the rider sees it (0.6 ultra-wide, 1 main, 2 in). Within one camera it is smooth
     * and works mid-take; crossing to a separate ultra-wide camera reopens it, so only between takes.
     * Returns false when that switch has to wait.
     */
    fun zoomTo(z: Float): Boolean {
        if (cam.front) { zoom.value = z.coerceIn(cam.zoomMin, cam.zoomMax); repeat(); return true }
        val b = back ?: return false
        val target = when {
            wideCam != null && z < .95f -> wideCam
            else -> b
        }
        if (target != cam) {
            if (recording.value) return false
            cam = target
            zoom.value = if (target === wideCam) target.wideness else z.coerceIn(1f, b.zoomMax)
            startCamera()
            return true
        }
        zoom.value = z.coerceIn(cam.zoomMin * cam.wideness, cam.zoomMax * cam.wideness)
        repeat()
        return true
    }

    /** Front or back camera; between takes only. */
    fun flip(): Boolean {
        if (recording.value) return false
        cam = (if (cam.front) back else frontCam) ?: return false
        zoom.value = 1f
        startCamera()
        return true
    }

    /** Width over height of the picture on a phone held upright. */
    val aspect get() = size.height.toFloat() / size.width

    private fun newRecorder(dryRun: Boolean = false, helmet: AudioDeviceInfo? = null): MediaRecorder = MediaRecorder(ctx).apply {
        if (!dryRun) setAudioSource(MediaRecorder.AudioSource.MIC)
        setVideoSource(MediaRecorder.VideoSource.SURFACE)
        setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        val fd = pfd?.fileDescriptor
        if (fd != null) setOutputFile(fd) else setOutputFile(java.io.File(ctx.cacheDir, "vlog-dry.mp4"))
        setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        setVideoSize(size.width, size.height)
        setVideoFrameRate(30)
        setVideoEncodingBitRate(16_000_000)
        if (!dryRun) {
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioSamplingRate(48_000)
            setAudioEncodingBitRate(128_000)
            helmet?.let { setPreferredDevice(it) }
        }
        setInputSurface(persistent)
        // The sensor's turn and however the phone is held, so the video plays upright (the front camera turns the other way).
        val sensor = chars(cam.id).get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        setOrientationHint(if (cam.front) (sensor - deviceDegrees + 360) % 360 else (sensor + deviceDegrees) % 360)
        prepare()
    }

    /**
     * Start a take. With [helmetMic] the call link to the helmet opens first (Android needs about
     * a second for it); without a helmet the phone's mic records.
     */
    fun start(helmetMic: Boolean) {
        if (recording.value || session == null) return
        val out = if (helmetMic) helmetOut() else null
        if (out != null) runCatching { am.setCommunicationDevice(out) }.onFailure { Live.log("vlog: helmet mic refused: ${it.message}") }
        main.postDelayed({ begin(out != null) }, if (out != null) SCO_SETTLE_MS else 0)
    }

    private fun begin(helmet: Boolean) {
        runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "Helianthus_${System.currentTimeMillis()}.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Helianthus")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: error("no space for the video")
            file = uri
            pfd = ctx.contentResolver.openFileDescriptor(uri, "w")
            val input = if (helmet) am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            } else null
            recorder = newRecorder(helmet = input).also { it.start() }
            recording.value = true
            repeat()
            Live.log("vlog: recording, ${if (input != null) "helmet" else "phone"} mic, ${if (cam.front) "front" else "%.1fx".format(zoom.value)}, stabilizer ${if (stabilize) "on" else "off"}")
        }.onFailure {
            problem.value = "Couldn't start recording: ${it.message}"
            cleanupTake(keep = false)
        }
    }

    /** Stop and save to Movies/Helianthus. */
    fun stop() {
        if (!recording.value) return
        recording.value = false
        repeat()
        val ok = runCatching { recorder?.stop() }.isSuccess // fails when stopped within a moment of starting
        cleanupTake(keep = ok)
        if (!ok) problem.value = "Too short to save."
    }

    private fun cleanupTake(keep: Boolean) {
        recorder?.release(); recorder = null
        runCatching { pfd?.close() }; pfd = null
        file?.let { uri ->
            if (keep) ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            else ctx.contentResolver.delete(uri, null, null)
        }
        file = null
        runCatching { am.clearCommunicationDevice() }
    }

    private fun closeCamera() {
        runCatching { session?.close() }; session = null
        runCatching { camera?.close() }; camera = null
    }

    /** Screen gone: save any take, free the camera and the helmet link. */
    fun close() {
        stop()
        orientation.disable()
        closeCamera()
        preview?.release(); preview = null
    }

    fun release() { close(); persistent.release() }

    companion object {
        private const val SCO_SETTLE_MS = 1_200L
    }
}
