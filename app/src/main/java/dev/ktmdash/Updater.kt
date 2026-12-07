package dev.ktmdash

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-app updates, the same way as PAISAA: check version.json on the "android-latest"
 * GitHub release, download the APK inside the app, then hand it to Android's installer.
 * Same signing key, so it installs over this build and keeps pairing and settings.
 * No browser and no extra APK in Downloads.
 */
object Updater {
    const val RELEASE = "https://github.com/reborndev7/Helianthus/releases/download/android-latest"

    data class Update(val versionCode: Int, val notes: String, val apk: String)

    /** The newer build, or null when up to date or offline. Blocking; call off the main thread. */
    fun check(current: Int = BuildConfig.VERSION_CODE): Update? = runCatching {
        val c = URL("$RELEASE/version.json").openConnection() as HttpURLConnection
        c.connectTimeout = 5_000; c.readTimeout = 5_000
        try {
            if (c.responseCode != 200) return null
            parse(c.inputStream.bufferedReader().use { it.readText() }).takeIf { it.versionCode > current }
        } finally { c.disconnect() }
    }.getOrNull()

    internal fun parse(json: String) = JSONObject(json).let {
        Update(it.getInt("versionCode"), it.optString("notes").trim(), it.optString("apk").ifEmpty { "$RELEASE/helianthus.apk" })
    }

    private fun apk(ctx: Context) = File(ctx.cacheDir, "updates/helianthus.apk")

    /**
     * Downloads [url] into the app's cache, reporting 0..1. Blocking; call off the main thread.
     * Returns null on success, else a short reason. GitHub redirects to its file host; both are https.
     */
    fun download(ctx: Context, url: String, onProgress: (Float) -> Unit): String? {
        val file = apk(ctx)
        return try {
            file.parentFile?.mkdirs()
            file.delete()
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            c.instanceFollowRedirects = true
            try {
                if (c.responseCode != 200) error("server returned ${c.responseCode}")
                val total = c.contentLengthLong
                var done = 0L
                c.inputStream.use { input ->
                    file.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n); done += n
                            if (total > 0) onProgress(done.toFloat() / total)
                        }
                    }
                }
            } finally { c.disconnect() }
            // An error page or a cut-off download must never reach the installer: an APK is a zip, so it starts "PK".
            if (!looksLikeApk(file.length(), file.inputStream().use { s -> ByteArray(2).also { s.read(it) } })) error("the file isn't a valid app package")
            null
        } catch (e: Exception) {
            file.delete()
            e.message ?: "no connection"
        }
    }

    internal fun looksLikeApk(size: Long, head: ByteArray) =
        size >= 500_000 && head.size >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()

    /**
     * Hands the downloaded APK to the system installer. False when Android first needs the
     * one-time "install unknown apps" permission: its settings screen opens, then try again.
     */
    fun install(ctx: Context): Boolean = runCatching {
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return@runCatching false
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.updates", apk(ctx))
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)
}
