package com.indika.livetv

import android.graphics.Paint

/**
 * The channel names in Sinhala. PEO only sends them in English, so each word is looked up here.
 * A name with a word that isn't here stays in English rather than coming out half and half.
 */
object Sinhala {
    const val CHANNELS = "නාලිකා"
    const val REWIND = "ආපසු බලන්න"
    const val LOCAL = "දේශීය නාලිකා"
    const val ALL = "සියලු නාලිකා"

    // The Rewind panel, and the labels shown when a programme is picked in it.
    const val GUIDE_HELP = "ශ්‍රී ලංකා වේලාව.  දවස මාරු කරන්න වම හෝ දකුණ ඔබන්න."
    const val GUIDE_LOADING = "වැඩසටහන් ගේනවා..."
    const val GUIDE_FAILED = "වැඩසටහන් ගන්න බැරි වුණා. Back ඔබලා ආයෙත් උත්සාහ කරන්න."
    const val GUIDE_EMPTY = "මේ නාලිකාවට වැඩසටහන් ලැයිස්තුවක් නැහැ."
    const val TODAY = "අද"
    const val YESTERDAY = "ඊයේ"
    const val ON_NOW = "දැන් යනවා"
    const val LATER = "පසුව"
    const val NOT_AVAILABLE = "බලන්න බැහැ"
    const val NOT_YET = "මේ වැඩසටහන තවම විකාශය වෙලා නැහැ"
    const val NOT_KEPT = "මේ වැඩසටහන නැවත බලන්න බැහැ"
    const val SHOW_KEYS = "OK: නවත්වන්න   වම / දකුණ: පස්සට / ඉදිරියට   Back: සජීවී"

    /** Sunday first, as Calendar counts them. */
    private val DAYS = listOf("ඉරිදා", "සඳුදා", "අඟහරුවාදා", "බදාදා", "බ්‍රහස්පතින්දා", "සිකුරාදා", "සෙනසුරාදා")

    fun day(calendarDay: Int) = DAYS[calendarDay - 1]

    /** "14:05" as "ප.ව. 2:05". */
    fun clock(t: String): String {
        val h = t.take(2).toIntOrNull() ?: return t
        return "${if (h < 12) "පෙ.ව." else "ප.ව."} ${if (h % 12 == 0) 12 else h % 12}${t.drop(2)}"
    }

    private val WHOLE = mapOf(
        "the buddhist" to "බෞද්ධයා",
        "the buddhist tv" to "බෞද්ධයා",
        "buddhist tv" to "බෞද්ධයා",
    )

    private val WORDS = mapOf(
        "tv" to "ටීවී", "channel" to "චැනල්", "news" to "නිව්ස්", "kids" to "කිඩ්ස්", "music" to "මියුසික්",
        "sports" to "ස්පෝර්ට්ස්", "one" to "වන්", "plus" to "ප්ලස්", "a" to "ඒ", "c" to "සී", "eye" to "අයි",
        "sirasa" to "සිරස", "hiru" to "හිරු", "derana" to "දෙරණ", "ada" to "අද", "charana" to "චරණ",
        "swarnavahini" to "ස්වර්ණවාහිනී", "rupavahini" to "රූපවාහිනී", "itn" to "අයිටීඑන්",
        "siyatha" to "සියත", "supreme" to "සුප්‍රීම්", "shraddha" to "ශ්‍රද්ධා", "haritha" to "හරිත",
        "rangiri" to "රංගිරි", "didula" to "දිදුල", "ridee" to "රිදී", "sarana" to "සරණ", "monara" to "මොනර",
        "shakthi" to "ශක්ති", "vasantham" to "වසන්තම්", "nethra" to "නේත්‍රා", "art" to "ආර්ට්",
        "tnl" to "ටීඑන්එල්", "etv" to "ඊටීවී", "utv" to "යූටීවී", "tv1" to "ටීවී 1", "dharmavahini" to "ධර්මවාහිනී",
        "verbum" to "වර්බම්", "swarga" to "ස්වර්ග", "talent" to "ටැලන්ට්", "colombo" to "කොළඹ",
        "heritage" to "හෙරිටේජ්", "jaya" to "ජය", "sri" to "ශ්‍රී", "lanka" to "ලංකා", "dream" to "ඩ්‍රීම්",
        "knowledge" to "නොලෙජ්", "citi" to "සිටි", "hitz" to "හිට්ස්", "star" to "ස්ටාර්", "tamil" to "ටැමිල්",
        "guru" to "ගුරු", "lak" to "ලක්", "sinhala" to "සිංහල", "hd" to "HD",
    )

    /** Every Android has Sinhala letters unless its maker took them out; boxes would be worse than English. */
    private val canDraw by lazy { Paint().hasGlyph("ක") }

    fun name(english: String): String = if (canDraw) translate(english) else english

    fun translate(english: String): String {
        val words = english.trim().lowercase().split(Regex("[\\s_-]+"))
        WHOLE[words.joinToString(" ")]?.let { return it }
        return words.map { w -> WORDS[w] ?: w.takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return english }.joinToString(" ")
    }
}
