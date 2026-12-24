package com.indika.livetv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class Channel(val slug: String, val name: String, val logo: String) {
    /** The name to show: in Sinhala when it's known. */
    val title = Sinhala.name(name)
}

/** The channel list from last time, so it's on screen at once while a fresh one loads. */
class ChannelStore(c: Context) {
    private val prefs = c.getSharedPreferences("channels", Context.MODE_PRIVATE)
    private val remote = c.getSharedPreferences("remote", Context.MODE_PRIVATE)

    var last: String?
        get() = prefs.getString("last", null)
        set(v) = prefs.edit().putString("last", v).apply()

    /** This remote's CH button has reached the app at least once. */
    var hasChannelKeys: Boolean
        get() = remote.getBoolean("ch", false)
        set(v) = remote.edit().putBoolean("ch", v).apply()

    fun load(): List<Channel> = try {
        parse(JSONArray(prefs.getString("list", "[]")))
    } catch (_: Exception) {
        emptyList()
    }

    fun save(list: List<Channel>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("slug", it.slug).put("name", it.name).put("logo", it.logo)) }
        prefs.edit().putString("list", a.toString()).apply()
    }

    fun clear() = prefs.edit().clear().apply()

    companion object {
        fun parse(a: JSONArray): List<Channel> = (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Channel(o.getString("slug"), o.getString("name"), o.optString("logo"))
        }.filterNot { unwanted(it.name) }

        /** Names found nowhere else, so PEO may write the rest as it likes: "TV Supreme", "The Beauty TV". */
        private val UNWANTED = listOf("ahasa", "supreme", "parliament", "beauty", "liyasi")
        /** Names close to a channel that stays, such as Event TV, so these have to match whole. */
        private val UNWANTED_WHOLE = setOf(
            "eventtvplus", "eventplus", "eventplustv", "eventtvextra", "eventextra", "eventextratv", "eventtvxtra", "eventxtra", "eventxtratv",
            "tv1", "tvone", "arttv", "art",
        )

        /** The channels the owner asked to leave out of the list. */
        fun unwanted(name: String): Boolean {
            val plain = name.lowercase().filter(Char::isLetterOrDigit).removeSuffix("hd")
            return UNWANTED.any { it in plain } || plain in UNWANTED_WHOLE
        }
    }
}
