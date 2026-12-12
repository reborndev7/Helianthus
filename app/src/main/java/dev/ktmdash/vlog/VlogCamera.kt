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

    /** A lens the rider can pick: a camera, and the zoom ratio on it. [label] is how wide it is, "0.6x" or "1x". */
    data class Lens(val id: String, val zoom: Float, val label: String)

    val lenses: List<Lens>
    val recording = MutableStateFlow(false)
    val problem = MutableStateFlow<String?>(null)

    private val cm = ctx.getSystemService(CameraManager::class.java)
    private val am = ctx.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val size: Size

    private var lens: Lens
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

    init {
        val back = cm.cameraIdList.filter { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
        val mainId = back.firstOrNull() ?: cm.cameraIdList.first()
        val minZoom = if (Build.VERSION.SDK_INT >= 30) cm.getCameraCharacteristics(mainId).get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.lower ?: 1f else 1f
        fun focal(id: String) = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.minOrNull() ?: 0f
        val wide = when {
            // Most phones: the main camera reaches the ultra-wide by zooming below 1x.
            minZoom < .95f -> Lens(mainId, minZoom, "%.1fx".format(minZoom))
            // Others list the ultra-wide as its own camera, with a shorter focal length.
            else -> back.filter { it != mainId && focal(it) > 0f && focal(it) < focal(mainId) * .9f }.minByOrNull(::focal)
                ?.let { Lens(it, 1f, "%.1fx".format(focal(it) / focal(mainId))) }
        }
        lenses = listOfNotNull(wide, Lens(mainId, 1f, "1x"))
        // 1080p where the camera records it; else its biggest 16:9 size, else its biggest under 1080p.
        val sizes = cm.getCameraCharacteristics(mainId).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(MediaRecorder::class.java).orEmpty().filter { it.width <= 1920 && it.height <= 1080 }
        size = sizes.firstOrNull { it.width == 1920 && it.height == 1080 }
            ?: sizes.filter { it.width * 9 == it.height * 16 }.maxByOrNull { it.width * it.height }
            ?: sizes.maxByOrNull { it.width * it.height } ?: Size(1280, 720)
        lens = lenses.last()
        // A dry run gives the persistent surface its size and format before the camera writes to it.
        newRecorder(dryRun = true).release()
    }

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
            cm.openCamera(lens.id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) { camera = d; startSession(d) }
                override fun onDisconnected(d: CameraDevice) { d.close(); if (camera === d) camera = null }
                override fun onError(d: CameraDevice, e: Int) { d.close(); if (camera === d) camera = null; problem.value = "Camera unavailable ($e). Close other camera apps." }
            }, main)
        }.onFailure { problem.value = "Camera unavailable: ${it.message}" }
    }

    @Suppress("DEPRECATION") // the list form of createCaptureSession works on every Android this app runs on
    private fun startSession(d: CameraDevice) {
        val p = preview ?: return
        d.createCaptureSession(listOf(p, persistent), object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) { session = s; repeat() }
            override fun onConfigureFailed(s: CameraCaptureSession) { problem.value = "This camera can't record 1080p video." }
        }, main)
    }

    /** Push the current lens, stabilizer and recording state to the camera. */
    private fun repeat() {
        val s = session ?: return
        val d = camera ?: return
        val chars = cm.getCameraCharacteristics(lens.id)
        val r = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
            addTarget(preview ?: return)
            if (recording.value) addTarget(persistent)
            if (Build.VERSION.SDK_INT >= 30) set(CaptureRequest.CONTROL_ZOOM_RATIO, lens.zoom)
            val eis = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.toList().orEmpty()
            // Preview stabilization (Android 13+) steadies what's recorded and what's shown alike; plain EIS otherwise.
            val on = if (Build.VERSION.SDK_INT >= 33 && CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION in eis)
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION else CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
            set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                if (stabilize && on in eis) on else CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            val ois = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.toList().orEmpty()
            if (CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON in ois)
                set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                    if (stabilize) CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON else CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF)
        }.build()
        runCatching { s.setRepeatingRequest(r, null, main) }.onFailure { problem.value = "Camera stopped: ${it.message}" }
    }

    /** Whether the stabilizer can be used on this lens at all. */
    fun canStabilize(): Boolean {
        val c = cm.getCameraCharacteristics(lens.id)
        val eis = c.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.any { it != CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF } == true
        val ois = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.any { it != CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF } == true
        return eis || ois
    }

    fun stabilizer(on: Boolean) { stabilize = on; repeat() }

    /** Switch lens. A zoom on the same camera works mid-recording; another camera only between takes. */
    fun use(l: Lens): Boolean {
        if (l == lens) return true
        if (recording.value && l.id != lens.id) return false
        val sameCamera = l.id == lens.id
        lens = l
        if (sameCamera) repeat() else startCamera()
        return true
    }

    val current get() = lens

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
        // Back camera: the sensor's turn plus however the phone is held, so the video plays upright.
        val sensor = cm.getCameraCharacteristics(lens.id).get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        setOrientationHint((sensor + deviceDegrees) % 360)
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
            Live.log("vlog: recording, ${if (input != null) "helmet" else "phone"} mic, ${lens.label}, stabilizer ${if (stabilize) "on" else "off"}")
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
