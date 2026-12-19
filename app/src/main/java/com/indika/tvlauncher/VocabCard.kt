package com.indika.tvlauncher

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.random.Random

/** One IELTS word: built-in list of 300 in assets/vocab.tsv. */
data class Word(val word: String, val ipa: String, val pos: String, val meaning: String, val example: String, val similar: List<String>)

object Vocab {
    private var words: List<Word>? = null

    private fun all(c: Context): List<Word> = words ?: c.assets.open("vocab.tsv").bufferedReader().readLines()
        .mapNotNull { l ->
            val p = l.split('\t')
            if (p.size < 6) null else Word(p[0], p[1], p[2], p[3], p[4], p[5].split(',').map { it.trim() })
        }.also { words = it }

    @Suppress("DEPRECATION")
    private fun prefs(c: Context) = c.getSharedPreferences("options", Context.MODE_MULTI_PROCESS)

    /** Next word in a shuffled order; every word is shown once before any repeats. */
    fun next(c: Context): Word {
        val list = all(c)
        val p = prefs(c)
        var seed = p.getLong("vocab_seed", 0L)
        var pos = p.getInt("vocab_pos", 0)
        if (seed == 0L || pos >= list.size) { seed = System.currentTimeMillis(); pos = 0 }
        val order = list.indices.shuffled(Random(seed))
        p.edit().putLong("vocab_seed", seed).putInt("vocab_pos", pos + 1).apply()
        return list[order[pos]]
    }
}

/** "Word of the break": a pinned card on the same cork board as the vision board. */
class VocabCard(context: Context) : FrameLayout(context) {
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()
    private fun sp(t: TextView, v: Float) = t.setTextSize(TypedValue.COMPLEX_UNIT_SP, v)

    private val word = TextView(context)
    private val ipa = TextView(context)
    private val meaning = TextView(context)
    private val example = TextView(context)
    private val similar = LinearLayout(context)

    init {
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xFF9C7A55.toInt(), 0xFF8A6845.toInt(), 0xFF73553A.toInt()),
        )
        addView(TextView(context).apply {
            text = "Word of the break"
            typeface = resources.getFont(R.font.pacifico)
            setTextColor(Color.WHITE)
            sp(this, 40f)
            setShadowLayer(6f, 4f, 4f, 0xB3000000.toInt())
            gravity = Gravity.CENTER
        }, LayoutParams(-1, -2, Gravity.TOP).apply { topMargin = dp(18f) })

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(40f), dp(30f), dp(40f), dp(30f))
            background = GradientDrawable().apply {
                setColor(0xFFFAFAF5.toInt())
                cornerRadius = dp(8f).toFloat()
            }
            elevation = dp(10f).toFloat()
            rotation = -1.2f
        }
        card.addView(TextView(context).apply {
            text = "IELTS · Band 8+"
            setTextColor(0xFFB07828.toInt())
            sp(this, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        word.apply {
            setTextColor(0xFF1C1E24.toInt())
            sp(this, 54f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            includeFontPadding = false
            setPadding(0, dp(4f), 0, dp(6f))
        }
        card.addView(word)
        ipa.apply { setTextColor(0xFF6E727A.toInt()); sp(this, 18f) }
        card.addView(ipa)
        card.addView(View(context).apply { setBackgroundColor(0xFFE2DBCD.toInt()) },
            LinearLayout.LayoutParams(-1, dp(1.5f)).apply { topMargin = dp(14f); bottomMargin = dp(14f) })
        meaning.apply { setTextColor(0xFF282A30.toInt()); sp(this, 22f) }
        card.addView(meaning)
        example.apply {
            setTextColor(0xFF545860.toInt())
            sp(this, 19f)
            setTypeface(typeface, Typeface.ITALIC)
            setPadding(0, dp(10f), 0, dp(16f))
        }
        card.addView(example)
        similar.orientation = LinearLayout.HORIZONTAL
        similar.gravity = Gravity.CENTER_VERTICAL
        card.addView(similar)

        val w = (resources.displayMetrics.widthPixels * 0.66f).toInt()
        val holder = FrameLayout(context)
        holder.addView(card, LayoutParams(w, -2).apply { topMargin = dp(8f) })
        // Red pin at the top of the card.
        holder.addView(View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFFE53935.toInt())
                setStroke(dp(1.5f), 0x66000000)
            }
            elevation = dp(14f).toFloat()
        }, LayoutParams(dp(16f), dp(16f), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        addView(holder, LayoutParams(-2, -2, Gravity.CENTER).apply { topMargin = dp(30f) })
    }

    fun show(w: Word) {
        word.text = w.word.replaceFirstChar { it.uppercase() }
        ipa.text = "${w.ipa}   ·   ${w.pos}"
        meaning.text = w.meaning
        example.text = "“${w.example}”"
        similar.removeAllViews()
        similar.addView(TextView(context).apply {
            text = "Similar:"
            setTextColor(0xFF6E727A.toInt()); sp(this, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(0, 0, dp(10f), 0)
        })
        for (s in w.similar) similar.addView(TextView(context).apply {
            text = s
            setTextColor(0xFF463C2D.toInt()); sp(this, 15f)
            setPadding(dp(12f), dp(5f), dp(12f), dp(5f))
            background = GradientDrawable().apply { setColor(0xFFF0E9DC.toInt()); cornerRadius = dp(20f).toFloat() }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8f) })
    }
}
