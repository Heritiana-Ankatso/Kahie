package app.kahie

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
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
 * (the open one outlined), and "Add page" at the end. Tap a thumbnail to open its page. Long
 * press a thumbnail and drag it to move the page: a line shows where it will go and the list
 * scrolls near its ends ([PageDrop]); let go without moving for the page's actions. TalkBack
 * users get *Move page up* and *Move page down* as actions on each thumbnail.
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
        /** Move page [from] into [gap] (a place between pages, see [PageDrop]). */
        fun movePage(from: Int, gap: Int)
        /** Hide (false) or show (true) the panel. */
        fun setShown(show: Boolean)
        /** The part of the open page in view, in page units. */
        fun viewRect(): RectF?
        /** The open page's sheet, or on an endless page its content, in page units. */
        fun contentArea(): RectF?
        fun isEndless(): Boolean
        /** Centre the view on a point of the open page (page units). */
        fun centerOn(x: Float, y: Float)
    }

    /**
     * The box drawn over the open page's thumbnail: the part of the page in view. Drag it to move
     * the view over the page. It does not take touches when it covers the whole thumbnail (nothing
     * to move), so a tap or a long press there still reaches the page card.
     */
    private inner class ViewportBox(ctx: Activity) : View(ctx) {
        private val fill = Paint().apply { color = (a.getColor(R.color.kahie_accent) and 0xFFFFFF) or 0x22000000 }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = a.getColor(R.color.kahie_accent); style = Paint.Style.STROKE; strokeWidth = 2 * dp
        }
        private var grab: FloatArray? = null

        /** The thumbnail's image area inside this view (the image is centred and keeps the shape of [shownArea]). */
        private fun image(area: RectF): RectF {
            val aspect = area.width() / area.height()
            val w = width.toFloat(); val h = height.toFloat()
            val iw = if (w / h > aspect) h * aspect else w
            val ih = iw / aspect
            return RectF((w - iw) / 2, (h - ih) / 2, (w + iw) / 2, (h + ih) / 2)
        }

        /** The view's box in this view's pixels, clipped to the thumbnail; null when nothing to show. */
        private fun box(): RectF? {
            val area = shownArea ?: return null
            val v = host.viewRect() ?: return null
            if (area.width() <= 0f || area.height() <= 0f) return null
            val im = image(area)
            val k = im.width() / area.width()
            val r = RectF(im.left + (v.left - area.left) * k, im.top + (v.top - area.top) * k, im.left + (v.right - area.left) * k, im.top + (v.bottom - area.top) * k)
            return if (r.intersect(im)) r else null
        }

        /** Nothing to move when the box covers the whole thumbnail. */
        private fun whole(b: RectF): Boolean {
            val area = shownArea ?: return true
            val im = image(area)
            return b.width() > im.width() * 0.98f && b.height() > im.height() * 0.98f
        }

        override fun onDraw(c: Canvas) {
            val b = box() ?: return
            if (whole(b)) return
            c.drawRect(b, fill)
            c.drawRect(b, stroke)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val area = shownArea ?: return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val b = box() ?: return false
                    if (whole(b) || !RectF(b).apply { inset(-6 * dp, -6 * dp) }.contains(e.x, e.y)) return false
                    parent?.requestDisallowInterceptTouchEvent(true)
                    grab = floatArrayOf(e.x - b.centerX(), e.y - b.centerY())
                    dragging = true
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val g = grab ?: return false
                    val im = image(area)
                    val k = area.width() / im.width()
                    val x = (e.x - g[0] - im.left).coerceIn(0f, im.width()) * k + area.left
                    val y = (e.y - g[1] - im.top).coerceIn(0f, im.height()) * k + area.top
                    host.centerOn(x, y)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    grab = null
                    dragging = false
                    // An endless page's thumbnail follows the view again now that the drag is over.
                    redrawSoon()
                    return true
                }
            }
            return false
        }
    }
    private var box: ViewportBox? = null

    /** What the open page's thumbnail shows (page units), and its image view. */
    private var shownArea: RectF? = null
    private var liveThumb: ImageView? = null
    private var dragging = false
    private val redraw = Runnable { drawLive() }

    /** The view moved or zoomed: redraw the viewport box, and on an endless page the thumbnail once the view settles. */
    fun viewChanged() {
        box?.invalidate()
        val area = shownArea
        val v = host.viewRect()
        if (host.isEndless() && area != null && v != null && !dragging && !area.contains(v)) redrawSoon()
    }

    /** The page's content changed: redraw its thumbnail soon (not on every stroke). */
    fun contentChanged() = redrawSoon(900)

    private fun redrawSoon(delay: Long = 500) {
        liveThumb ?: return
        if (dragging) return
        list.removeCallbacks(redraw)
        list.postDelayed(redraw, delay)
    }

    /** Draw the open page's thumbnail from the page as it is now. An endless page shows its content and where the view is. */
    private fun drawLive() {
        val img = liveThumb ?: return
        val doc = host.openDoc() ?: return
        var area = host.contentArea() ?: return
        if (host.isEndless()) host.viewRect()?.let { area = RectF(area).apply { union(it); inset(-24f, -24f) } }
        shownArea = area
        Thumbnails.loadLive(img, doc, area, px(108))
        box?.invalidate()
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

    /** The thumbnails and their numbers, in page order, for the drop place while dragging. */
    private val cards = ArrayList<View>()
    private val numbers = ArrayList<View>()
    /** The page being dragged (-1 none), and whether the finger went to another place. */
    private var dragFrom = -1
    private var dragMoved = false
    /** The accent line that shows where the dragged page will go. */
    private val marker = GradientDrawable().apply { cornerRadius = 2 * dp; setColor(a.getColor(R.color.kahie_accent)) }

    /** The finger's height in the panel's window while dragging, for scrolling near its ends. */
    private var fingerY = 0f
    private var scrollStep = 0
    private val autoScroll = object : Runnable {
        override fun run() {
            scrollStep = LibraryDrop.edgeScroll(fingerY, scroll.height.toFloat(), px(64).toFloat(), px(20).toFloat())
            if (scrollStep == 0 || dragFrom < 0 || !scroll.canScrollVertically(if (scrollStep < 0) -1 else 1)) {
                scrollStep = 0
                return
            }
            scroll.scrollBy(0, scrollStep)
            // The finger rests while the list moves under it: move the drop line along.
            val gap = gapAt(fingerY + scroll.scrollY)
            showMarker(if (PageDrop.moves(dragFrom, gap)) gap else null)
            scroll.postOnAnimation(this)
        }
    }

    init {
        list.setOnDragListener { _, ev -> onDrag(ev) }
    }

    /** Long press on page [i]: pick it up. */
    private fun startDrag(card: View, i: Int): Boolean {
        dragFrom = i
        dragMoved = false
        val ok = card.startDragAndDrop(android.content.ClipData.newPlainText("kahie-page", i.toString()),
            View.DragShadowBuilder(card), i, View.DRAG_FLAG_OPAQUE)
        if (!ok) {
            // No drag (rare): long press still gives the page's actions.
            dragFrom = -1
            host.open(i); host.pageActions(i)
            return true
        }
        card.alpha = 0.35f
        card.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        return true
    }

    private fun gapAt(y: Float) = PageDrop.gap(cards.map { (it.top + it.bottom) / 2f }, y)

    /** Show the drop line in [gap], or hide it (null). */
    private fun showMarker(gap: Int?) {
        list.overlay.remove(marker)
        if (gap == null || cards.isEmpty()) return
        val y = when {
            gap == 0 -> cards[0].top - px(5)
            gap >= cards.size -> numbers.last().bottom + px(3)
            else -> (numbers[gap - 1].bottom + cards[gap].top) / 2
        }
        val left = cards[0].left - px(4)
        val right = cards[0].right + px(4)
        marker.setBounds(left, y - px(2), right, y + px(2))
        list.overlay.add(marker)
    }

    private fun onDrag(ev: android.view.DragEvent): Boolean {
        val from = ev.localState as? Int ?: return false
        when (ev.action) {
            android.view.DragEvent.ACTION_DRAG_STARTED -> return true
            android.view.DragEvent.ACTION_DRAG_LOCATION -> {
                val gap = gapAt(ev.y)
                val moves = PageDrop.moves(from, gap)
                if (moves) dragMoved = true
                showMarker(if (moves) gap else null)
                // Keep scrolling while the finger stays near the top or bottom of the panel.
                fingerY = ev.y - scroll.scrollY
                if (scrollStep == 0) autoScroll.run()
            }
            android.view.DragEvent.ACTION_DRAG_EXITED -> { showMarker(null); dragMoved = true }
            android.view.DragEvent.ACTION_DROP -> {
                showMarker(null)
                scroll.removeCallbacks(autoScroll)
                scrollStep = 0
                val gap = gapAt(ev.y)
                if (!PageDrop.moves(from, gap)) return false
                dragFrom = -1
                // After the drag event: moving rebuilds the list.
                list.post { host.movePage(from, gap) }
                return true
            }
            android.view.DragEvent.ACTION_DRAG_ENDED -> {
                showMarker(null)
                scroll.removeCallbacks(autoScroll)
                scrollStep = 0
                cards.getOrNull(from)?.alpha = 1f
                // Let go where it was: the page's actions, as a long press gave before.
                if (dragFrom == from && !dragMoved) list.post { host.open(from); host.pageActions(from) }
                dragFrom = -1
            }
        }
        return true
    }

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
        cards.clear()
        numbers.clear()
        box = null
        liveThumb = null
        shownArea = null
        list.removeCallbacks(redraw)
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
                setOnLongClickListener { v -> startDrag(v, i) }
                // TalkBack: move without dragging.
                if (i > 0) A11yActions.add(this, A11yActions.MOVE_UP, a.getString(R.string.move_page_up)) { host.movePage(i, i - 1) }
                if (i < ids.size - 1) A11yActions.add(this, A11yActions.MOVE_DOWN, a.getString(R.string.move_page_down)) { host.movePage(i, i + 2) }
            }
            val thumb = ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            card.addView(thumb, FrameLayout.LayoutParams(thumbW, (thumbW * 1.414f).toInt()))
            Thumbnails.load(a, thumb, host.pagePath(id), thumbW, if (selected) host.openDoc() else null)
            if (selected) {
                liveThumb = thumb
                host.contentArea()?.let { shownArea = it }
                card.addView(ViewportBox(a).also { box = it }, FrameLayout.LayoutParams(thumbW, (thumbW * 1.414f).toInt()))
                redrawSoon(150)
            }
            list.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(10) })
            val number = TextView(a).apply {
                text = (i + 1).toString()
                textSize = 12f
                setTextColor(color(if (selected) R.color.kahie_accent else R.color.kahie_on_surface_muted))
                if (selected) typeface = Ui.MEDIUM
                gravity = Gravity.CENTER
                setPadding(0, px(4), 0, 0)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            list.addView(number, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            cards += card
            numbers += number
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

