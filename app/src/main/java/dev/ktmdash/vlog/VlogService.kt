package dev.ktmdash.vlog

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.PowerManager
import dev.ktmdash.Live
import dev.ktmdash.MainActivity
import dev.ktmdash.R

/**
 * Runs only while a take is being recorded. Android cuts the camera and the mic off from an app
 * that isn't on screen unless a foreground service of those types is up, so this is what keeps
 * a take going with the phone locked. Its notification can stop the take or snap a photo.
 */
class VlogService : Service() {
    private var awake: PowerManager.WakeLock? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val cam = VlogCamera.get(this)
        when (intent?.action) {
            ACTION_STOP -> cam.stop()
            ACTION_PHOTO -> cam.photo()
        }
        if (!cam.recording.value) { stopSelf(); return START_NOT_STICKY }
        runCatching {
            startForeground(NOTIF_ID, notice(cam.startedAt), ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        }.onFailure {
            Live.log("vlog: can't record with the screen off: ${it.message}")
            cam.problem.value = "Keep this screen open: Android won't allow recording in the background now."
        }
        if (awake == null) awake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "helianthus:vlog").apply { setReferenceCounted(false); acquire(MAX_TAKE_MS) }
        return START_NOT_STICKY
    }

    private fun notice(since: Long): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Vlog recording", NotificationManager.IMPORTANCE_LOW))
        fun action(name: String, what: String, code: Int) = Notification.Action.Builder(null, name, PendingIntent.getService(this, code,
            Intent(this, VlogService::class.java).setAction(what), PendingIntent.FLAG_IMMUTABLE)).build()
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("Recording video")
            .setContentText("Keeps going with the screen locked")
            .setSmallIcon(R.drawable.ic_notify)
            .setWhen(since).setShowWhen(true).setUsesChronometer(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .addAction(action("Stop", ACTION_STOP, 1))
            .addAction(action("Photo", ACTION_PHOTO, 2))
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        awake?.release(); awake = null
        // Ended by Android, not by the rider: what is recorded so far is still saved.
        VlogCamera.get(this).stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null

    companion object {
        private const val CHANNEL = "vlog"
        private const val NOTIF_ID = 2
        private const val ACTION_STOP = "dev.ktmdash.vlog.STOP"
        private const val ACTION_PHOTO = "dev.ktmdash.vlog.PHOTO"
        private const val MAX_TAKE_MS = 12 * 3_600_000L

        /** Called with the recorder on screen, so a plain start is allowed. */
        fun start(ctx: Context) = runCatching { ctx.startService(Intent(ctx, VlogService::class.java)) }
            .onFailure { Live.log("vlog: service refused: ${it.message}") }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, VlogService::class.java)) }
    }
}
