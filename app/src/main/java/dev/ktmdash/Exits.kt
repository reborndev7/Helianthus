package dev.ktmdash

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Why Helianthus stopped last time, as Android recorded it: a crash, Android freeing memory,
 * battery saver, a freeze. Written to the connection log at start so a ride that cut out
 * can be explained afterwards from Pairing > export log.
 */
object Exits {
    fun log(ctx: Context) = runCatching {
        val since = System.currentTimeMillis() - 2 * 24 * 3_600_000L
        val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.US)
        ctx.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(ctx.packageName, 0, 5)
            .filter { it.timestamp > since }
            .forEach { e -> Live.log("last stop ${fmt.format(Date(e.timestamp))}: ${reason(e.reason)} ${e.description.orEmpty()}".trim()) }
    }

    private fun reason(r: Int) = when (r) {
        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> "app crashed"
        ApplicationExitInfo.REASON_ANR -> "app froze"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "Android freed memory"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Android stopped it for battery use"
        ApplicationExitInfo.REASON_FREEZER -> "Android froze it in the background"
        ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED -> "stopped by you"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "updated"
        ApplicationExitInfo.REASON_SIGNALED -> "killed by the system"
        ApplicationExitInfo.REASON_EXIT_SELF -> "closed itself"
        else -> "reason $r"
    }
}
