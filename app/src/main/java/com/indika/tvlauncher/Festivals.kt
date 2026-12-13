package com.indika.tvlauncher

import android.content.Context
import org.json.JSONArray
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.floor

/**
 * Which festival decoration (if any) to show today.
 *
 * Dates come from assets/holidays.json, which the build downloads from
 * github.com/Dilshan-H/srilanka-holidays every time the launcher is built, so they
 * update each year with the launcher. If a year isn't published yet, Poya days are
 * worked out from the moon and Awurudu falls back to 13–14 April.
 */
object Festivals {

    enum class Kind { CHRISTMAS, VESAK, AWURUDU, POYA, OTHER }

    class Season(val kind: Kind, val greeting: String)

    private var cache: List<Pair<LocalDate, String>>? = null

    private fun holidays(c: Context): List<Pair<LocalDate, String>> {
        cache?.let { return it }
        val list = try {
            val text = c.assets.open("holidays.json").bufferedReader().use { it.readText() }
            val arr = JSONArray(text)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                try {
                    LocalDate.parse(o.getString("date")) to o.getString("name")
                } catch (_: Exception) {
                    null
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
        cache = list
        return list
    }

    fun today(c: Context, date: LocalDate = LocalDate.now()): Season? {
        val all = holidays(c)
        val todays = all.filter { it.first == date }.map { it.second }
        val yearKnown = all.any { it.first.year == date.year }

        todays.firstOrNull { it.contains("vesak", true) }?.let {
            return Season(Kind.VESAK, "Happy Vesak")
        }
        if (todays.any { it.contains("new year", true) && (it.contains("sinhala", true) || it.contains("tamil", true)) } ||
            (!yearKnown && date.monthValue == 4 && date.dayOfMonth in 13..14)
        ) {
            return Season(Kind.AWURUDU, "Subha Aluth Avuruddak Wewa!")
        }
        // Christmas: the three weeks up to the 31st.
        if (date.monthValue == 12 && date.dayOfMonth >= 10) {
            return Season(Kind.CHRISTMAS, if (date.dayOfMonth >= 24 && date.dayOfMonth <= 26) "Merry Christmas" else "Season's greetings")
        }
        todays.firstOrNull { it.contains("poya", true) }?.let {
            return Season(Kind.POYA, it.replace("Full Moon Poya Day", "Poya").trim())
        }
        if (!yearKnown && isFullMoonDay(date)) return Season(Kind.POYA, "Full Moon Poya Day")
        todays.firstOrNull()?.let { return Season(Kind.OTHER, it) }
        return null
    }

    /** Rough full-moon check for years with no published calendar (Sri Lanka time). */
    private fun isFullMoonDay(date: LocalDate): Boolean {
        val reference = LocalDate.of(2000, 1, 21) // a known full moon
        val synodic = 29.530588853
        val days = ChronoUnit.DAYS.between(reference, date).toDouble()
        val phase = days / synodic
        val nearest = floor(phase + 0.5)
        return kotlin.math.abs((phase - nearest) * synodic) < 0.5
    }
}
