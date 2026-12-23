package com.blindnav

import android.content.Context
import com.blindnav.core.LatLon

data class Contact(val name: String, val number: String)

data class Place(val name: String, val pos: LatLon)

/** Everything stays on the phone. Cloud features are on by default only in a build that has a server address; see BuildConfig. */
class Settings(ctx: Context) {
    private val p = ctx.getSharedPreferences("blindnav", Context.MODE_PRIVATE)

    var language: String
        get() = p.getString("language", "en-IN")!!
        set(v) = p.edit().putString("language", v).apply()

    var speechRate: Float
        get() = p.getFloat("rate", 1.0f)
        set(v) = p.edit().putFloat("rate", v.coerceIn(0.5f, 2.0f)).apply()

    var cloudEnabled: Boolean
        get() = p.getBoolean("cloud", BuildConfig.BACKEND_URL.isNotEmpty())
        set(v) = p.edit().putBoolean("cloud", v).apply()

    var backendUrl: String
        get() = p.getString("backend", "")!!.ifEmpty { BuildConfig.BACKEND_URL }
        set(v) = p.edit().putString("backend", v.trim()).apply()

    var registerKey: String
        get() = p.getString("regkey", "")!!.ifEmpty { BuildConfig.REGISTER_KEY }
        set(v) = p.edit().putString("regkey", v.trim()).apply()

    /** "whatsapp" opens a WhatsApp chat with the SOS message; "call" rings the first contact. */
    var sosMethod: String
        get() = p.getString("sosMethod", "whatsapp")!!
        set(v) = p.edit().putString("sosMethod", v).apply()

    /** How long the live location link stays active after an SOS. The server caps it (default 15). */
    var shareHours: Int
        get() = p.getInt("shareHours", 8)
        set(v) = p.edit().putInt("shareHours", v).apply()

    /** The Ultimate Assistant switch: read the screen and notifications, listen everywhere. */
    var ultimate: Boolean
        get() = p.getBoolean("ultimate", false)
        set(v) = p.edit().putBoolean("ultimate", v).apply()

    var welcomed: Boolean
        get() = p.getBoolean("welcomed", false)
        set(v) = p.edit().putBoolean("welcomed", v).apply()

    var token: String
        get() = p.getString("token", "")!!
        set(v) = p.edit().putString("token", v).apply()

    var contacts: List<Contact>
        get() = p.getString("contacts", "")!!.lines().filter { it.contains('|') }
            .map { it.split('|', limit = 2).let { (n, num) -> Contact(n, num) } }
        set(v) = p.edit().putString("contacts", v.joinToString("\n") { "${it.name.replace('|', ' ')}|${it.number.trim()}" }).apply()

    /** Saved places ("home"), kept on the phone only. */
    var places: Map<String, com.blindnav.core.LatLon>
        get() = p.getString("places", "")!!.lines().mapNotNull {
            val (n, a, o) = it.split('|').takeIf { x -> x.size == 3 } ?: return@mapNotNull null
            n to com.blindnav.core.LatLon(a.toDoubleOrNull() ?: return@mapNotNull null, o.toDoubleOrNull() ?: return@mapNotNull null)
        }.toMap()
        set(v) = p.edit().putString("places", v.entries.joinToString("\n") { "${it.key.replace('|', ' ')}|${it.value.lat}|${it.value.lon}" }).apply()

    /** Remembered indoor ways, name to legs. */
    var ways: Map<String, List<com.blindnav.core.Leg>>
        get() = p.getString("ways", "")!!.lines().filter { '|' in it }.associate { it.substringBefore('|') to com.blindnav.core.Way.decode(it.substringAfter('|')) }
        set(v) = p.edit().putString("ways", v.entries.joinToString("\n") { "${it.key.replace('|', ' ')}|${com.blindnav.core.Way.encode(it.value)}" }).apply()

    fun clearAll() = p.edit().clear().apply()

    fun langCode() = language.substringBefore('-')

    companion object {
        val LANGUAGES = listOf("en-IN" to "English", "hi-IN" to "Hindi", "kn-IN" to "Kannada", "te-IN" to "Telugu")
        fun nameOf(tag: String) = LANGUAGES.firstOrNull { it.first == tag }?.second ?: tag
    }
}
