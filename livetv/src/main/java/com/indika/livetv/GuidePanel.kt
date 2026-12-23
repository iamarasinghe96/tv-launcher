package com.indika.livetv

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors

class Show(
    val day: String, val index: Int, val title: String, val from: String, val to: String,
    val start: Long, val end: Long, val picture: String, val playable: Boolean,
)

/**
 * The Rewind panel: days along the top, that day's programmes below. It's drawn by the
 * TV itself, not by the web page, and only the rows on screen exist, so it scrolls smoothly
 * however long the day is.
 */
@SuppressLint("ViewConstructor")
class GuidePanel(c: Context, private val onPick: (Show) -> Unit) : LinearLayout(c) {
    private val title = text(22f).apply { typeface = Typeface.DEFAULT_BOLD }
    private val dayRow = LinearLayout(c)
    private val dayScroll = HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; isFocusable = false }
    private val note = text(18f, 0xFF9FB3BD.toInt())
    private val list = ListView(c)
    private val adapter = Rows()

    private var days = emptyList<Pair<String, List<Show>>>()
    private var day = 0
    private val shows get() = days.getOrNull(day)?.second ?: emptyList()

    init {
        orientation = VERTICAL
        setBackgroundColor(0xF20B1220.toInt())
        setPadding(dp(20), dp(24), dp(20), dp(8))
        addView(title)
        addView(text(13f, 0xFF9FB3BD.toInt()).apply { text = "Sri Lanka time.  Left and Right change the day." })
        dayScroll.addView(dayRow)
        addView(dayScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12); bottomMargin = dp(10) })
        addView(note)
        list.apply {
            divider = null
            setSelector(R.drawable.focus_bg)
            isVerticalScrollBarEnabled = false
            adapter = this@GuidePanel.adapter
            setOnItemClickListener { _, _, i, _ -> shows.getOrNull(i)?.let(onPick) }
        }
        addView(list, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun message(channel: String, t: String) {
        title.text = channel
        days = emptyList()
        dayRow.removeAllViews()
        note.text = t
        note.visibility = View.VISIBLE
        adapter.notifyDataSetChanged()
    }

    fun fill(channel: String, guide: JSONObject) {
        val a = guide.getJSONArray("days")
        days = (0 until a.length()).map { i ->
            val d = a.getJSONObject(i)
            val name = d.getString("day")
            val s = d.getJSONArray("shows")
            name to (0 until s.length()).map { k ->
                val o = s.getJSONObject(k)
                Show(
                    name, k, o.getString("title"), o.optString("from"), o.optString("to"),
                    o.optLong("start"), o.optLong("end"), o.optString("picture"), o.optBoolean("playable"),
                )
            }
        }
        if (days.isEmpty()) return message(channel, "PEO has no programme guide for this channel.")
        title.text = channel
        dayRow.removeAllViews()
        val today = colombo("yyyy-MM-dd").format(Date())
        val yesterday = colombo("yyyy-MM-dd").format(Date(System.currentTimeMillis() - 86_400_000L))
        days.forEach { (d, _) ->
            dayRow.addView(text(16f).apply {
                text = when (d) {
                    today -> "TODAY"
                    yesterday -> "YESTERDAY"
                    else -> try {
                        colombo("EEE").format(colombo("yyyy-MM-dd").parse(d)!!).uppercase(Locale.US)
                    } catch (_: Exception) { d }
                }
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(12), dp(8), dp(12), dp(8))
            })
        }
        showDay(days.indexOfFirst { it.first == today }.let { if (it >= 0) it else days.size - 1 })
    }

    fun moveDay(step: Int) {
        if (day + step in days.indices) showDay(day + step)
    }

    fun focusList() = list.requestFocus()

    private fun showDay(i: Int) {
        day = i
        for (k in 0 until dayRow.childCount) (dayRow.getChildAt(k) as TextView).apply {
            setTextColor(if (k == i) 0xFF0B1220.toInt() else Color.WHITE)
            setBackgroundColor(if (k == i) 0xFF4FC3F7.toInt() else Color.TRANSPARENT)
        }
        dayRow.getChildAt(i)?.let { v -> dayScroll.post { dayScroll.scrollTo(v.left - dp(120), 0) } }
        note.visibility = View.GONE
        adapter.notifyDataSetChanged()
        val now = System.currentTimeMillis()
        val on = shows.indexOfFirst { now >= it.start && now < it.end }
        // Today opens at what's on now, with the ones you can rewind to just above it.
        list.post { list.setSelectionFromTop(if (on >= 0) on else 0, if (on > 0) dp(180) else 0) }
    }

    private inner class Rows : BaseAdapter() {
        override fun getCount() = shows.size
        override fun getItem(i: Int) = shows[i]
        override fun getItemId(i: Int) = i.toLong()

        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val row = old as? LinearLayout ?: newRow()
            val r = row.tag as Row
            val s = shows[i]
            val now = System.currentTimeMillis()
            val on = now >= s.start && now < s.end
            r.title.text = s.title
            r.time.text = "${clock(s.from)} - ${clock(s.to)}" + when {
                on -> "   ON NOW"
                s.playable -> ""
                s.start > now -> "   Later"
                else -> "   Not available"
            }
            r.time.setTextColor(if (on) 0xFF4FC3F7.toInt() else 0xFF9FB3BD.toInt())
            r.title.alpha = if (s.playable || on) 1f else 0.5f
            r.picture.alpha = r.title.alpha
            pictures.into(r.picture, s.picture, dp(112))
            return row
        }
    }

    private class Row(val picture: ImageView, val title: TextView, val time: TextView)

    private fun newRow() = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10), dp(8), dp(10), dp(8))
        val p = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0x22FFFFFF) }
        val t = text(18f).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        val w = text(14f)
        addView(p, LayoutParams(dp(112), dp(66)))
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            addView(t)
            addView(w)
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14) })
        tag = Row(p, t, w)
    }

    private fun clock(t: String): String {
        val h = t.take(2).toIntOrNull() ?: return t
        return "${if (h % 12 == 0) 12 else h % 12}${t.drop(2)} ${if (h < 12) "AM" else "PM"}"
    }

    private fun colombo(f: String) = SimpleDateFormat(f, Locale.US).apply { timeZone = TimeZone.getTimeZone("Asia/Colombo") }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun text(size: Float, color: Int = Color.WHITE) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
    }

    private companion object {
        val pictures = Pictures()
    }
}

/** Off the main thread only. */
internal fun download(url: String): ByteArray {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 8000; readTimeout = 8000 }
    return try { conn.inputStream.use { it.readBytes() } } finally { conn.disconnect() }
}

/** Small programme pictures: fetched and shrunk off the screen's thread, the recent ones kept. */
private class Pictures {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newFixedThreadPool(2)
    private val kept = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, b: Bitmap) = b.byteCount
    }

    fun into(v: ImageView, url: String, width: Int) {
        if (v.tag == url && v.drawable != null) return
        v.tag = url
        val have = kept.get(url)
        v.setImageBitmap(have)
        if (have != null || !url.startsWith("https://")) return
        io.execute {
            // Scrolled past before its turn came: don't bother.
            if (v.tag != url) return@execute
            val b = kept.get(url) ?: load(url, width) ?: return@execute
            kept.put(url, b)
            main.post { if (v.tag == url) v.setImageBitmap(b) }
        }
    }

    private fun load(url: String, width: Int): Bitmap? = try {
        val bytes = download(url)
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        o.inJustDecodeBounds = false
        o.inPreferredConfig = Bitmap.Config.RGB_565
        o.inSampleSize = 1
        while (o.outWidth / (o.inSampleSize * 2) >= width) o.inSampleSize *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
    } catch (_: Exception) {
        null
    }
}
