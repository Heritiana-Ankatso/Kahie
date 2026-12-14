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
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import uniffi.nb_ffi.PageDoc

/**
 * The page panel docked at the left of the page on wide screens: "n/m", a thumbnail per page
 * (the open one outlined), and "Add page" at the end. Tap a thumbnail to open its page; long
 * press for the page's actions.
 *
 * It folds away: the ‹ button in its header hides it, and [tab], a small tab on the page's left
 * edge, brings it back (the toolbar's page panel button does both). MainActivity animates the
 * width and remembers the choice (pref `pagePanel`).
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
        /** Hide (false) or show (true) the panel. */
        fun setShown(show: Boolean)
    }

    private val dp = a.resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()
    private fun color(id: Int) = a.getColor(id)
    /** Press ripple in the ink colour, faint (follows dark mode). */
    private val rippleColor = (a.getColor(R.color.kahie_on_surface) and 0xFFFFFF) or 0x22000000

    private val header = TextView(a).apply {
        setTextColor(color(R.color.kahie_on_surface))
        textSize = 15f
        typeface = Ui.MEDIUM
        gravity = Gravity.CENTER
        setPadding(0, px(6), 0, px(6))
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    /** An icon button with its label (screen readers, long-press tooltip), 48 dp touch target. */
    private fun chevron(icon: Int, label: Int, onClick: () -> Unit) = ImageButton(a).apply {
        setImageResource(icon)
        contentDescription = a.getString(label)
        tooltipText = a.getString(label)
        scaleType = ImageView.ScaleType.CENTER
        imageTintList = ColorStateList.valueOf(color(R.color.kahie_on_surface))
        background = RippleDrawable(ColorStateList.valueOf(rippleColor), null, GradientDrawable().apply { cornerRadius = 8 * dp; setColor(Color.BLACK) })
        setOnClickListener { onClick() }
    }
    private val hideButton = chevron(R.drawable.ic_prev, R.string.hide_pages) { host.setShown(false) }
    private val headerRow = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        // The count stays centred over the thumbnails: an empty space on the left as wide as the button.
        addView(View(a), LinearLayout.LayoutParams(px(40), 1))
        addView(header, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(hideButton, LinearLayout.LayoutParams(px(40), px(48)))
    }

    /**
     * The tab that brings the hidden panel back: a small rounded tab with a › on the page's left
     * edge, near the top (away from where the hand rests). MainActivity adds it over the page and
     * shows it only while the panel is hidden.
     */
    val tab: View = chevron(R.drawable.ic_next, R.string.show_pages) { host.setShown(true) }.apply {
        val r = 12 * dp
        background = RippleDrawable(ColorStateList.valueOf(rippleColor), GradientDrawable().apply {
            cornerRadii = floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
            setColor(color(R.color.kahie_surface_raised))
            setStroke(px(1), color(R.color.kahie_divider))
        }, null)
        elevation = 4 * dp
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
            addView(headerRow)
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
                // Paper with a soft lift; the page being edited gets an accent ring.
                background = GradientDrawable().apply {
                    cornerRadius = 8 * dp
                    setColor(color(R.color.kahie_paper))
                    if (selected) setStroke(px(2), color(R.color.kahie_accent))
                }
                val pad = px(if (selected) 2 else 0)
                setPadding(pad, pad, pad, pad)
                elevation = (if (selected) 4 else 2) * dp
                clipToOutline = true
                foreground = RippleDrawable(ColorStateList.valueOf(rippleColor), null, GradientDrawable().apply { cornerRadius = 8 * dp; setColor(Color.BLACK) })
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
            list.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(10) })
            list.addView(TextView(a).apply {
                text = (i + 1).toString()
                textSize = 12f
                setTextColor(color(if (selected) R.color.kahie_accent else R.color.kahie_on_surface_muted))
                if (selected) typeface = Ui.MEDIUM
                gravity = Gravity.CENTER
                setPadding(0, px(4), 0, 0)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            if (selected) currentView = card
        }
        list.addView(TextView(a).apply {
            text = "＋  " + a.getString(R.string.add_page)
            contentDescription = a.getString(R.string.add_page)
            textSize = 14f
            typeface = Ui.MEDIUM
            setTextColor(color(R.color.kahie_accent))
            gravity = Gravity.CENTER
            minHeight = px(48)
            isClickable = true
            isFocusable = true
            // A tonal pill, 40 dp tall inside the 48 dp target.
            background = RippleDrawable(ColorStateList.valueOf(rippleColor),
                android.graphics.drawable.InsetDrawable(GradientDrawable().apply { cornerRadius = 20 * dp; setColor(color(R.color.kahie_accent_soft)) }, 0, px(4), 0, px(4)),
                null)
            setOnClickListener { host.addPage() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(12) })
        currentView?.let { v -> scroll.post { scroll.smoothScrollTo(0, (v.top - px(24)).coerceAtLeast(0)) } }
    }
}
