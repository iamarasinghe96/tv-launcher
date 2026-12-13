package com.indika.tvlauncher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reads your open Google Tasks from the private link of your own Google Apps Script
 * (see tools/google-tasks-script.js). The last list is remembered for when the
 * internet is down.
 */
object TasksFeed {
    private const val PREFS = "tasks"
    private const val KEY_URL = "url"
    private const val KEY_CACHE = "cache"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun setUrl(c: Context, url: String) {
        prefs(c).edit().putString(KEY_URL, url.trim()).apply()
    }

    fun hasUrl(c: Context) = !prefs(c).getString(KEY_URL, null).isNullOrBlank()

    fun cached(c: Context): List<String> = parseTitles(prefs(c).getString(KEY_CACHE, null))

    /** Fetches the list; call off the main thread. Returns null when it couldn't be read. */
    fun fetch(c: Context): List<String>? {
        val url = prefs(c).getString(KEY_URL, null)
        if (url.isNullOrBlank()) return null
        return try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 15_000
                instanceFollowRedirects = true
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val titles = parseTitles(body)
            if (JSONObject(body).has("tasks")) {
                prefs(c).edit().putString(KEY_CACHE, body).apply()
                titles
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseTitles(body: String?): List<String> {
        if (body.isNullOrBlank()) return emptyList()
        return try {
            val arr: JSONArray = JSONObject(body).optJSONArray("tasks") ?: return emptyList()
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.optString("title")?.trim()?.takeIf { it.isNotEmpty() }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
