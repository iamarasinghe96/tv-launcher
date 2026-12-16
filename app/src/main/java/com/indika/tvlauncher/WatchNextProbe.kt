package com.indika.tvlauncher

import android.content.Context
import android.media.tv.TvContract
import android.net.Uri

/** READ-ONLY: what the TV's shared "Watch Next" list (continue watching) lets this launcher see. */
object WatchNextProbe {
    fun run(c: Context): List<String> {
        val out = ArrayList<String>()
        out += read(c, "Watch Next", TvContract.WatchNextPrograms.CONTENT_URI)
        out += read(c, "Home screen rows", TvContract.PreviewPrograms.CONTENT_URI)
        return out
    }

    private fun read(c: Context, label: String, uri: Uri): List<String> = try {
        c.contentResolver.query(
            uri, arrayOf("title", "package_name", "last_engagement_time_utc_millis"), null, null, null,
        )?.use { cur ->
            val rows = ArrayList<String>()
            while (cur.moveToNext() && rows.size < 25) {
                rows += "• ${cur.getString(0) ?: "?"}  (${cur.getString(1)?.substringAfterLast('.') ?: "?"})"
            }
            listOf("$label: ${cur.count} entries visible") + rows
        } ?: listOf("$label: nothing returned")
    } catch (t: Throwable) {
        // last_engagement column only exists on Watch Next; retry without it.
        try {
            c.contentResolver.query(uri, arrayOf("title", "package_name"), null, null, null)?.use { cur ->
                val rows = ArrayList<String>()
                while (cur.moveToNext() && rows.size < 25) rows += "• ${cur.getString(0)}  (${cur.getString(1)})"
                listOf("$label: ${cur.count} entries visible") + rows
            } ?: listOf("$label: nothing returned")
        } catch (t2: Throwable) { listOf("$label: blocked (${t2.javaClass.simpleName}: ${t2.message?.take(120)})") }
    }
}
