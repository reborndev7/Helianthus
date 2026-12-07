package dev.ktmdash

import android.content.Context
import dev.ktmdash.search.Place

/** The settings the screens edit, in private SharedPreferences. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("ktmdash", Context.MODE_PRIVATE)

    private fun bool(key: String, default: Boolean) = object {
        operator fun getValue(r: Any?, p: Any?) = sp.getBoolean(key, default)
        operator fun setValue(r: Any?, p: Any?, v: Boolean) = sp.edit().putBoolean(key, v).apply()
    }

    var name: String
        get() = sp.getString("name", "Rider") ?: "Rider"
        set(v) = sp.edit().putString("name", v.take(16)).apply()

    var latinOnly by bool("latinOnly", true)
    var senderOnlyMoving by bool("holdLong", true)
    var greet by bool("greet", true)
    var clock by bool("clock", true)
    var nowPlaying by bool("nowPlaying", true)
    var emotes by bool("emotes", true)
    var twoWheeler by bool("twoWheeler", true)
    var leftHandRoundabouts by bool("lhRoundabouts", true)
    var buttonsOn by bool("buttonsOn", true)

    var allowed: Set<String>
        get() = sp.getStringSet("allowed", DEFAULT_ALLOWED) ?: DEFAULT_ALLOWED
        set(v) = sp.edit().putStringSet("allowed", v).apply()

    var home: Place?
        get() = decode(sp.getString("home", null))
        set(v) = sp.edit().putString("home", v?.let(::encode)).apply()
    var work: Place?
        get() = decode(sp.getString("work", null))
        set(v) = sp.edit().putString("work", v?.let(::encode)).apply()

    private fun encode(p: Place) = listOf(p.name, p.address, p.googleId.orEmpty(), p.lat?.toString().orEmpty(), p.lon?.toString().orEmpty())
        .joinToString("\u001f")

    private fun decode(s: String?): Place? = s?.split("\u001f")?.takeIf { it.size == 5 }?.let {
        Place(it[0], it[1], it[2].ifEmpty { null }, it[3].toDoubleOrNull(), it[4].toDoubleOrNull())
    }

    companion object {
        val DEFAULT_ALLOWED = setOf("com.whatsapp", "com.google.android.apps.messaging", "org.telegram.messenger")
        /** Apps offered on the Messages screen. */
        val APPS = linkedMapOf(
            "com.whatsapp" to "WhatsApp",
            "com.google.android.apps.messaging" to "Messages (SMS)",
            "org.telegram.messenger" to "Telegram",
            "org.thoughtcrime.securesms" to "Signal",
        )
    }
}
