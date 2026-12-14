package dev.ktmdash.ride

import android.content.Context
import dev.ktmdash.BuildConfig
import dev.ktmdash.DashService
import dev.ktmdash.Live
import dev.ktmdash.Prefs
import dev.ktmdash.search.Navigate
import dev.ktmdash.search.PlaceSearch
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/**
 * Live location sharing. The phone encrypts each position and writes it to the rider's own
 * Firebase Realtime Database; the web page (web/) reads and decrypts it. The key is only in the
 * link, after the #, which browsers never send to a server: Firebase and Vercel hold nothing
 * readable. Every share gets a new link, and ending it wipes the last position.
 */
object LiveShare {
    /** [id] names the share in the database, [key] decrypts it, [secret] (never in the link) allows writing it. */
    data class Session(val id: String, val key: String, val secret: String, val startedMs: Long) {
        fun encode() = "$id,$key,$secret,$startedMs"
        companion object {
            fun decode(s: String?): Session? = s?.split(',')?.takeIf { it.size == 4 }
                ?.let { Session(it[0], it[1], it[2], it[3].toLongOrNull() ?: return null) }
        }
    }

    private val db = BuildConfig.FIREBASE_DB_URL.trim().trimEnd('/')
    private val page = BuildConfig.SHARE_PAGE_URL.trim().trimEnd('/')
    val configured get() = db.startsWith("https://") && page.startsWith("https://")

    val session = MutableStateFlow<Session?>(null)
    /** When a position last reached the database; 0 before the first. */
    val sentAt = MutableStateFlow(0L)

    fun link(s: Session) = "$page/#${s.id}.${s.key}.${db.removePrefix("https://")}"

    private fun token() = ByteArray(16).also(SecureRandom()::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }

    fun start(ctx: Context): Session {
        val s = Session(token(), token(), token(), System.currentTimeMillis())
        Prefs(ctx).run { share = s.encode(); enabled = true }
        sentAt.value = 0; session.value = s
        Live.log("location sharing on")
        DashService.start(ctx, DashService.ACTION_RELOAD)
        return s
    }

    /** A share that was on when Android stopped the app carries on. */
    fun restore(ctx: Context) { if (session.value == null) session.value = Session.decode(Prefs(ctx).share) }

    fun stop(ctx: Context) {
        val s = session.value ?: return
        session.value = null
        Prefs(ctx).share = null
        Live.log("location sharing off")
        DashService.poke(ctx, DashService.ACTION_RELOAD)
        // Wipes the last position. No signal right now: keep trying for a while.
        thread { for (i in 0 until 20) { if (write(s, "")) break; Thread.sleep(15_000) } }
    }

    /** Sends one position; call off the main thread. */
    fun send(s: Session, position: JSONObject): Boolean {
        val ok = synchronized(this) {
            // Ended while this one waited: it must not bring the position back.
            if (session.value != s) return false
            write(s, seal(s.key, position.toString()))
        }
        if (ok) sentAt.value = System.currentTimeMillis()
        return ok
    }

    @Synchronized private fun write(s: Session, data: String): Boolean = runCatching {
        // A POST that Firebase treats as PUT, which the shared HTTP helper can send as it is.
        Navigate.http(PlaceSearch.Request("$db/live/${s.id}.json?print=silent",
            mapOf("X-HTTP-Method-Override" to "PUT", "Content-Type" to "application/json"),
            JSONObject().put("w", s.secret).put("d", data).toString(), 10_000))
    }.fold({ r -> (r.code in 200..299).also { if (!it) Live.log("sharing refused (${r.code}): ${r.body.take(120)}") } },
        { Live.log("sharing: ${it.message}"); false })

    /** AES-GCM, the nonce in front; what the page's crypto.subtle opens. */
    internal fun seal(key: String, text: String): String {
        val iv = ByteArray(12).also(SecureRandom()::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(Base64.getUrlDecoder().decode(key), "AES"), GCMParameterSpec(128, iv))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(iv + c.doFinal(text.toByteArray()))
    }
}
