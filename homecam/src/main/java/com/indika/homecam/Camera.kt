package com.indika.homecam

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Camera(
    var name: String = "Camera",
    var ip: String = "",
    var port: Int = 554,
    var user: String = "admin",
    var password: String = "",
    var channel: Int = 1,
    var subStream: Boolean = false,
    var customUrl: String = ""
) {
    /** iCSee / XMEye (Xiongmai) cameras use this RTSP format. A custom URL overrides it. */
    fun rtspUrl(): String {
        if (customUrl.isNotBlank()) return customUrl.trim()
        val stream = if (subStream) 1 else 0
        return "rtsp://$ip:$port/user=$user&password=$password&channel=$channel&stream=$stream.sdp?"
    }

    fun toJson() = JSONObject().apply {
        put("name", name); put("ip", ip); put("port", port); put("user", user)
        put("password", password); put("channel", channel)
        put("subStream", subStream); put("customUrl", customUrl)
    }

    companion object {
        fun fromJson(o: JSONObject) = Camera(
            o.optString("name", "Camera"), o.optString("ip"), o.optInt("port", 554),
            o.optString("user", "admin"), o.optString("password"), o.optInt("channel", 1),
            o.optBoolean("subStream"), o.optString("customUrl")
        )
    }
}

object CameraStore {
    private const val PREFS = "homecam"
    private const val KEY = "cameras"

    /**
     * The house's cameras, already filled in the first time the app runs. No passwords here:
     * this repo is public, so each one is typed once on the TV and stays on the TV.
     */
    private fun defaults() = mutableListOf(
        Camera(name = "Homefront", ip = "192.168.1.2"),
        Camera(name = "Living room", ip = "192.168.1.11")
    )

    fun load(ctx: Context): MutableList<Camera> {
        // Nothing saved yet means a first run. An emptied list is saved as "[]" and stays empty.
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            ?: return defaults()
        val arr = try { JSONArray(raw) } catch (e: Exception) { JSONArray() }
        return MutableList(arr.length()) { Camera.fromJson(arr.getJSONObject(it)) }
    }

    fun save(ctx: Context, list: List<Camera>) {
        val arr = JSONArray().apply { list.forEach { put(it.toJson()) } }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, arr.toString()).apply()
    }

    fun lastIndex(ctx: Context) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("last", 0)

    fun setLastIndex(ctx: Context, i: Int) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt("last", i).apply()
}
