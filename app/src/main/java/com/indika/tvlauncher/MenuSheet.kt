package com.indika.tvlauncher

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * A light side panel menu for the TV, sliding in from the right.
 * Pages are built from small item lists; Back goes up a level, then closes.
 */
class MenuSheet(private val activity: Activity) {

    sealed class Item(val title: String, val summary: String?) {
        /** Opens another page. */
        class Nav(title: String, summary: String? = null, val page: () -> Page) : Item(title, summary)
        /** Switch shown with an ON/OFF pill; the page redraws after it's pressed. */
        class Toggle(title: String, summary: String? = null, val on: Boolean, val flip: () -> Unit) : Item(title, summary)
        /** One choice in a list; ticked when [checked]. */
        class Choice(title: String, summary: String? = null, val checked: Boolean, val pick: () -> Unit) : Item(title, summary)
        /** Does something. [close] closes the menu first. [accent] makes it stand out. */
        class Action(
            title: String, summary: String? = null, val close: Boolean = true,
            val accent: Boolean = false, val run: () -> Unit,
        ) : Item(title, summary)
        /** Plain text, not selectable. */
        class Info(text: String) : Item(text, null)
    }

    class Page(val title: String, val subtitle: String? = null, val items: () -> List<Item>)

    private val stack = ArrayList<Page>()
    private val dialog = Dialog(activity)
    private val header: TextView
    private val sub: TextView
    private val crumb: TextView
    private val list: LinearLayout
    private val scroll: ScrollView

    private fun dp(v: Float) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v, activity.resources.displayMetrics,
    ).toInt()

    init {
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28f), dp(36f), dp(24f), dp(24f))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE16181C"))
                cornerRadii = floatArrayOf(dp(28f).toFloat(), dp(28f).toFloat(), 0f, 0f, 0f, 0f, dp(28f).toFloat(), dp(28f).toFloat())
            }
        }
        crumb = TextView(activity).apply {
            setTextColor(Color.parseColor("#8AB4F8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            letterSpacing = 0.08f
        }
        header = TextView(activity).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            typeface = activity.resources.getFont(R.font.pacifico)
            setPadding(0, dp(2f), 0, 0)
        }
        sub = TextView(activity).apply {
            setTextColor(Color.parseColor("#9AA0A6"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, 0, 0, dp(14f))
        }
        list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(list)
        }
        root.addView(crumb)
        root.addView(header)
        root.addView(sub)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.END)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.35f)
            setWindowAnimations(android.R.style.Animation_Translucent)
        }
        dialog.setOnKeyListener { _, code, e ->
            if (code == KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_UP) {
                if (stack.size > 1) { stack.removeAt(stack.size - 1); draw(0) } else dialog.dismiss()
                true
            } else code == KeyEvent.KEYCODE_BACK
        }
    }

    fun show(page: Page) {
        stack.clear(); stack.add(page); draw(0); dialog.show()
        dialog.window?.setLayout(dp(460f), ViewGroup.LayoutParams.MATCH_PARENT)
    }

    fun push(page: Page) { stack.add(page); draw(0) }

    fun close() = dialog.dismiss()

    /** Redraws the current page, keeping the focused row. */
    fun refresh() {
        val focused = (0 until list.childCount).firstOrNull { list.getChildAt(it).hasFocus() } ?: 0
        draw(focused)
    }

    private fun draw(focus: Int) {
        val page = stack.last()
        crumb.text = stack.dropLast(1).joinToString("  ›  ") { it.title }.uppercase()
        crumb.visibility = if (stack.size > 1) View.VISIBLE else View.GONE
        header.text = page.title
        sub.text = page.subtitle ?: ""
        sub.visibility = if (page.subtitle == null) View.GONE else View.VISIBLE
        list.removeAllViews()
        page.items().forEach { list.addView(row(it)) }
        val target = list.getChildAt(focus.coerceAtMost(list.childCount - 1))
            ?.takeIf { it.isFocusable }
            ?: (0 until list.childCount).map { list.getChildAt(it) }.firstOrNull { it.isFocusable }
        target?.post { target.requestFocus() }
        scroll.scrollTo(0, 0)
    }

    private fun row(item: Item): View {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { bottomMargin = dp(4f) }
        }
        val texts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val title = TextView(activity).apply {
            text = item.title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (item is Item.Info) 14f else 18f)
            setTextColor(
                when {
                    item is Item.Info -> Color.parseColor("#BDC1C6")
                    item is Item.Action && item.accent -> Color.parseColor("#8AB4F8")
                    else -> Color.WHITE
                }
            )
        }
        texts.addView(title)
        item.summary?.let {
            texts.addView(TextView(activity).apply {
                text = it
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(Color.parseColor("#9AA0A6"))
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        box.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val right: View? = when (item) {
            is Item.Nav -> label("›", "#9AA0A6", 24f)
            is Item.Choice -> if (item.checked) label("✓", "#8AB4F8", 20f) else null
            is Item.Toggle -> pill(item.on)
            else -> null
        }
        right?.let { box.addView(it) }

        if (item is Item.Info) {
            box.isFocusable = false
            return box
        }
        box.isFocusable = true
        box.isClickable = true
        box.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                setColor(Color.parseColor("#26FFFFFF"))
                cornerRadius = dp(14f).toFloat()
                setStroke(dp(1.5f), Color.parseColor("#55FFFFFF"))
            })
            addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
        }
        box.setOnClickListener {
            when (item) {
                is Item.Nav -> push(item.page())
                is Item.Toggle -> { item.flip(); refresh() }
                is Item.Choice -> { item.pick(); refresh() }
                is Item.Action -> { if (item.close) close(); item.run(); if (!item.close) refresh() }
                is Item.Info -> {}
            }
        }
        return box
    }

    private fun label(t: String, color: String, size: Float) = TextView(activity).apply {
        text = t
        setTextColor(Color.parseColor(color))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setPadding(dp(12f), 0, 0, 0)
    }

    private fun pill(on: Boolean) = TextView(activity).apply {
        text = if (on) "ON" else "OFF"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        letterSpacing = 0.1f
        setTextColor(Color.parseColor(if (on) "#0B2E13" else "#BDC1C6"))
        setPadding(dp(12f), dp(4f), dp(12f), dp(4f))
        background = GradientDrawable().apply {
            setColor(Color.parseColor(if (on) "#81C995" else "#3C4043"))
            cornerRadius = dp(20f).toFloat()
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { marginStart = dp(12f) }
    }
}
