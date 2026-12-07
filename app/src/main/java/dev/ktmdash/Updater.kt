package dev.ktmdash

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-app update check. CI publishes version.json next to the APK on the public
 * "android-latest" GitHub release: {"versionCode": 207, "notes": "- ...", "apk": "https://..."}.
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
}
