package com.indika.tvlauncher

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/**
 * Position 0 is the header (photo date, dots, "Your apps").
 * Positions 1..n are the app banners.
 */
class AppAdapter(
    private val columns: Int,
    private val onClick: (AppEntry) -> Unit,
    private val onLongClick: (AppEntry, Int) -> Unit,
    private val onUpFromFirstRow: () -> Unit,
    private val onFirstRowFocused: () -> Unit,
): RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    var apps: List<AppEntry> = emptyList()
        private set

    private var caption = ""
    private var index = 0
    private var total = 0
    private var header: HeaderHolder? = null

    init {
        setHasStableIds(true)
    }

    fun submit(list: List<AppEntry>) {
        apps = list
        notifyDataSetChanged()
    }

    fun updateHeader(caption: String, index: Int, total: Int) {
        this.caption = caption
        this.index = index
        this.total = total
        header?.bind()
    }

    override fun getItemCount() = apps.size + 1
    override fun getItemViewType(position: Int) = if (position == 0) TYPE_HEADER else TYPE_APP
    override fun getItemId(position: Int): Long =
        if (position == 0) Long.MIN_VALUE else apps[position - 1].key.hashCode().toLong()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            val v = inflater.inflate(R.layout.item_header, parent, false)
            v.layoutParams.height = headerHeight(parent)
            HeaderHolder(v).also { header = it }
        } else {
            AppHolder(inflater.inflate(R.layout.item_app, parent, false))
        }
    }

    /**
     * The photo area fills the screen except for exactly one row of apps at the
     * bottom, so the other rows stay hidden until you scroll down.
     */
    private fun headerHeight(parent: ViewGroup): Int {
        val dm = parent.resources.displayMetrics
        val screenW = if (parent.width > 0) parent.width else dm.widthPixels
        val screenH = if (parent.height > 0) parent.height else dm.heightPixels
        val usableW = screenW - parent.paddingLeft - parent.paddingRight
        val margin = 12 * dm.density * 2          // tile margin, both sides
        val tileH = (usableW / columns - margin) * 9f / 16f
        val rowH = tileH + margin
        // The row sits right at the bottom edge (its own margin gives the gap),
        // so the next row starts below the screen and none of it peeks in.
        return kotlin.math.ceil(screenH - rowH).toInt().coerceAtLeast(screenH / 2)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is HeaderHolder -> holder.bind()
            is AppHolder -> holder.bind(apps[position - 1], position - 1)
        }
    }

    /** Your open to-dos; they take turns with today's date in the header. */
    var tasks: List<String> = emptyList()

    inner class HeaderHolder(v: View) : RecyclerView.ViewHolder(v) {
        private val captionView: TextView = v.findViewById(R.id.caption)
        private val dots: LinearLayout = v.findViewById(R.id.dots)
        private val counter: TextView = v.findViewById(R.id.counter)
        private val today: View = v.findViewById(R.id.today)
        private val task: TextView = v.findViewById(R.id.task)
        private val shift = 36 * v.resources.displayMetrics.density

        /** -1 = showing the date; otherwise the index of the to-do on screen. */
        private var step = -1

        private val cycle = object : Runnable {
            override fun run() {
                advance()
                itemView.postDelayed(this, if (step == -1) DATE_MS else TASK_MS)
            }
        }

        init {
            v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) {
                    view.removeCallbacks(cycle)
                    view.postDelayed(cycle, DATE_MS)
                }

                override fun onViewDetachedFromWindow(view: View) {
                    view.removeCallbacks(cycle)
                }
            })
        }

        private fun advance() {
            val list = tasks
            val next = if (list.isEmpty() || step + 1 >= list.size) -1 else step + 1
            when {
                next == -1 && step == -1 -> return
                next == -1 -> swap(task, today)
                step == -1 -> {
                    task.text = list[next]
                    swap(today, task)
                }
                else -> swap(task, task, list[next])
            }
            step = next
        }

        /** Slide [out] up and away, then bring [into] up from below with a small bounce. */
        private fun swap(out: View, into: View, newText: String? = null) {
            out.animate().cancel()
            out.animate().translationY(-shift).alpha(0f).setDuration(260)
                .setInterpolator(android.view.animation.AccelerateInterpolator())
                .withEndAction {
                    if (out !== into) out.visibility = View.INVISIBLE
                    if (newText != null) task.text = newText
                    into.visibility = View.VISIBLE
                    into.translationY = shift
                    into.alpha = 0f
                    into.animate().translationY(0f).alpha(1f).setDuration(420)
                        .setInterpolator(android.view.animation.OvershootInterpolator(1.6f))
                        .start()
                }
                .start()
        }

        fun bind() {
            captionView.text = caption
            captionView.visibility = if (caption.isEmpty()) View.GONE else View.VISIBLE
            if (total in 2..MAX_DOTS) {
                counter.visibility = View.GONE
                dots.visibility = View.VISIBLE
                if (dots.childCount != total) {
                    dots.removeAllViews()
                    val size = (8 * dots.resources.displayMetrics.density).toInt()
                    repeat(total) {
                        dots.addView(View(dots.context).apply {
                            setBackgroundResource(R.drawable.dot)
                            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                                marginEnd = size
                            }
                        })
                    }
                }
                for (i in 0 until dots.childCount) {
                    dots.getChildAt(i).alpha = if (i == index) 1f else 0.4f
                }
            } else {
                dots.visibility = View.GONE
                counter.visibility = if (total > MAX_DOTS) View.VISIBLE else View.GONE
                counter.text = "${index + 1} / $total"
            }
        }
    }

    inner class AppHolder(v: View) : RecyclerView.ViewHolder(v) {
        private val banner: ImageView = v.findViewById(R.id.banner)
        private val fallback: View = v.findViewById(R.id.fallback)
        private val icon: ImageView = v.findViewById(R.id.icon)
        private val label: TextView = v.findViewById(R.id.label)
        private val dp = v.resources.displayMetrics.density
        private val lift = 10 * dp
        private var hidden = false

        // The logo stays see-through, even when selected, so the glass and photo show.
        private fun logoAlpha(selected: Boolean) = when {
            hidden -> if (selected) 0.5f else 0.25f
            selected -> 0.8f
            else -> 0.45f
        }

        init {
            v.findViewById<GlassView>(R.id.glass).cornerRadius = 16 * dp
            v.findViewById<GlassView>(R.id.rim).apply {
                cornerRadius = 16 * dp
                rimOnly = true
            }
            Glass.round(banner, 12 * dp)
            Glass.round(v, 16 * dp)
            v.elevation = 4 * dp
            // Up from the first row of apps goes to the top bar.
            v.setOnKeyListener { _, keyCode, event ->
                val pos = bindingAdapterPosition
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP && pos in 1..columns) {
                    if (event.action == KeyEvent.ACTION_DOWN) onUpFromFirstRow()
                    true
                } else {
                    false
                }
            }
            v.setOnFocusChangeListener { view, focused ->
                Glass.select(view, focused, 1.05f, lift)
                val a = logoAlpha(focused)
                banner.animate().alpha(a).setDuration(200).start()
                fallback.animate().alpha(a).setDuration(200).start()
                if (focused && bindingAdapterPosition in 1..columns) onFirstRowFocused()
            }
        }

        fun bind(app: AppEntry, pos: Int) {
            if (app.banner != null) {
                banner.setImageDrawable(app.banner)
                banner.visibility = View.VISIBLE
                fallback.visibility = View.GONE
            } else {
                banner.setImageDrawable(null)
                banner.visibility = View.GONE
                fallback.visibility = View.VISIBLE
                icon.setImageDrawable(app.icon)
                label.text = app.label
            }
            itemView.contentDescription = app.label
            hidden = app.hidden
            val a = logoAlpha(itemView.isFocused)
            banner.alpha = a
            fallback.alpha = a
            itemView.setOnClickListener { view ->
                Glass.press(view, 1.05f)
                view.postDelayed({ onClick(app) }, 140)
            }
            itemView.setOnLongClickListener { onLongClick(app, pos); true }
        }
    }

    private companion object {
        const val TYPE_HEADER = 0
        const val TYPE_APP = 1
        const val MAX_DOTS = 10
        const val DATE_MS = 8_000L
        const val TASK_MS = 5_000L
    }
}
