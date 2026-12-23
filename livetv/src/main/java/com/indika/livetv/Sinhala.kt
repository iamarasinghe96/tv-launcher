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
