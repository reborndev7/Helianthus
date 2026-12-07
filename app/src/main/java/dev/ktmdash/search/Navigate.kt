package dev.ktmdash.search

import android.content.Context
import android.content.pm.PackageManager
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Android side of search and routing: the HTTP transport and the Google key headers. */
object Navigate {

    /** Lets a Google key restricted to this app's package and signing certificate work. */
    fun androidHeaders(ctx: Context): Map<String, String> {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val cert = info.signingInfo?.apkContentsSigners?.firstOrNull() ?: return emptyMap()
        val sha1 = MessageDigest.getInstance("SHA-1").digest(cert.toByteArray()).joinToString("") { "%02X".format(it) }
        return mapOf("X-Android-Package" to ctx.packageName, "X-Android-Cert" to sha1)
    }

    /** Blocking HTTP for search and routing; call off the main thread. */
    fun http(req: PlaceSearch.Request): PlaceSearch.Response {
        val c = URL(req.url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = req.timeoutMs
            c.readTimeout = req.timeoutMs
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
