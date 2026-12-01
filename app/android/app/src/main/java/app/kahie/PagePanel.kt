package app.kahie

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import uniffi.nb_ffi.PageDoc

/**
 * The page panel docked at the left of the page on wide screens: "n/m", a thumbnail per page
 * (the open one outlined), and "Add page" at the end. Tap a thumbnail to open its page; long
 * press for the page's actions.
 */
class PagePanel(private val a: Activity, private val host: Host) {

    interface Host {
        fun pageIds(): List<String>
        fun current(): Int
        fun pagePath(id: String): String
        fun openDoc(): PageDoc?
        fun open(index: Int)
        fun addPage()
        fun pageActions(index: Int)
    }

    private val dp = a.resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()
    private fun color(id: Int) = a.getColor(id)

    private val header = TextView(a).apply {
        setTextColor(color(R.color.kahie_accent))
        textSize = 18f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(0, px(10), 0, px(10))
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val list = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(px(10), px(4), px(10), px(16))
    }
    private val scroll = ScrollView(a).apply { isVerticalScrollBarEnabled = false; addView(list) }

    /** The panel, to add at the left of the page. */
    val view: View = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL
        val column = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.kahie_surface))
            addView(header)
            addView(View(a).apply { setBackgroundColor(color(R.color.kahie_divider)) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(1)))
            addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        addView(View(a).apply { setBackgroundColor(color(R.color.kahie_divider)) }, LinearLayout.LayoutParams(px(1), ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private var shown: List<String> = emptyList()
    private var shownCurrent = -1

    /** Rebuild after a page change, an added or moved page. */
    fun refresh() {
        val ids = host.pageIds()
        val cur = host.current()
        header.text = a.getString(R.string.page_count, cur + 1, ids.size)
        header.contentDescription = a.getString(R.string.page_of, cur + 1, ids.size)
        if (ids == shown && cur == shownCurrent) return
        shown = ids
        shownCurrent = cur
        list.removeAllViews()
        val thumbW = px(108)
        var currentView: View? = null
        for ((i, id) in ids.withIndex()) {
            val selected = i == cur
            val card = FrameLayout(a).apply {
                background = GradientDrawable().apply {
                    cornerRadius = 6 * dp
                    setColor(color(R.color.kahie_paper))
                    setStroke(px(if (selected) 2 else 1), color(if (selected) R.color.kahie_accent else R.color.kahie_divider))
                }
                val pad = px(if (selected) 2 else 1)
                setPadding(pad, pad, pad, pad)
                foreground = RippleDrawable(ColorStateList.valueOf(0x22000000), null, GradientDrawable().apply { cornerRadius = 6 * dp; setColor(Color.BLACK) })
                contentDescription = a.getString(R.string.page_n, i + 1)
                isSelected = selected
                isClickable = true
                isFocusable = true
                setOnClickListener { host.open(i) }
                setOnLongClickListener { host.open(i); host.pageActions(i); true }
            }
            val thumb = ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            card.addView(thumb, FrameLayout.LayoutParams(thumbW, (thumbW * 1.414f).toInt()))
            Thumbnails.load(a, thumb, host.pagePath(id), thumbW, if (selected) host.openDoc() else null)
            list.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(8) })
            list.addView(TextView(a).apply {
                text = (i + 1).toString()
                textSize = 12f
                setTextColor(color(if (selected) R.color.kahie_accent else R.color.kahie_on_surface_muted))
                if (selected) typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            if (selected) currentView = card
        }
        list.addView(TextView(a).apply {
            text = "＋  " + a.getString(R.string.add_page)
            contentDescription = a.getString(R.string.add_page)
            textSize = 14f
            setTextColor(color(R.color.kahie_accent))
            gravity = Gravity.CENTER
            minHeight = px(48)
            isClickable = true
            isFocusable = true
            background = RippleDrawable(ColorStateList.valueOf(0x22000000), null, GradientDrawable().apply { cornerRadius = 8 * dp; setColor(Color.BLACK) })
            setOnClickListener { host.addPage() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(12) })
        currentView?.let { v -> scroll.post { scroll.smoothScrollTo(0, (v.top - px(24)).coerceAtLeast(0)) } }
    }
}
