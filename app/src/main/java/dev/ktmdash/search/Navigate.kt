package dev.ktmdash.search

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Android side of search and routing: the HTTP transport and handing off to the router. */
object Navigate {

    const val GOOGLE_MAPS = "com.google.android.apps.maps"
    private val OSMAND = listOf("net.osmand.plus", "net.osmand")

    /**
     * Start turn-by-turn to [place]. Google Maps in two-wheeler mode; OsmAnd only when Google
     * Maps isn't installed. Returns false when neither is.
     */
    // ponytail: falls back on "not installed" only. Switching to OsmAnd mid-ride when Maps
    // stops posting guidance needs a watchdog in DashService; add it if a ride shows that.
    fun go(ctx: Context, place: Place, twoWheeler: Boolean = true): Boolean {
        val dest = place.lat?.let { "$it,${place.lon}" } ?: "${place.name}, ${place.address}"
        val maps = Uri.parse("https://www.google.com/maps/dir/?api=1&dir_action=navigate&travelmode=" + if (twoWheeler) "two-wheeler" else "driving")
            .buildUpon().appendQueryParameter("destination", dest)
            .apply { place.googleId?.let { appendQueryParameter("destination_place_id", it) } }
            .build()
        if (launch(ctx, Intent(Intent.ACTION_VIEW, maps).setPackage(GOOGLE_MAPS))) return true

        val osm = OSMAND.firstOrNull { installed(ctx, it) } ?: return false
        val geo = if (place.lat != null) Uri.parse("geo:${place.lat},${place.lon}")
        else Uri.parse("geo:0,0?q=" + Uri.encode(dest))
        return launch(ctx, Intent(Intent.ACTION_VIEW, geo).setPackage(osm))
    }

    private fun launch(ctx: Context, i: Intent) = try {
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (_: ActivityNotFoundException) { false }

    private fun installed(ctx: Context, pkg: String) =
        runCatching { ctx.packageManager.getPackageInfo(pkg, 0) }.isSuccess

    /** Lets a Google key restricted to this app's package and signing certificate work. */
    fun androidHeaders(ctx: Context): Map<String, String> {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val cert = info.signingInfo?.apkContentsSigners?.firstOrNull() ?: return emptyMap()
        val sha1 = MessageDigest.getInstance("SHA-1").digest(cert.toByteArray()).joinToString("") { "%02X".format(it) }
        return mapOf("X-Android-Package" to ctx.packageName, "X-Android-Cert" to sha1)
    }

    /** Blocking HTTP for [PlaceSearch]; call off the main thread. */
    fun http(req: PlaceSearch.Request): PlaceSearch.Response {
        val c = URL(req.url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = PlaceSearch.TIMEOUT_MS
            c.readTimeout = PlaceSearch.TIMEOUT_MS
            req.headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (req.body != null) {
                c.requestMethod = "POST"; c.doOutput = true
                c.outputStream.use { it.write(req.body.toByteArray()) }
            }
            val code = c.responseCode
            val body = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            return PlaceSearch.Response(code, body)
        } finally {
            c.disconnect()
        }
    }
}
