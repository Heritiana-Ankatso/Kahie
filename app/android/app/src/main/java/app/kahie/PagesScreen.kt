package app.kahie

import android.app.Activity
import android.content.ClipData
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.view.DragEvent
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import uniffi.nb_ffi.NotebookDoc
import uniffi.nb_ffi.OutlineEntry
import uniffi.nb_ffi.OutlineKind
import uniffi.nb_ffi.PageDoc

/**
 * The page list (P1-03): sections and pages with thumbnails. Tap a page to open it, a section
 * for its actions; long-press a page or a section and drag it to reorder (drop on the top half
 * of a row to put it before, the bottom half to put it after, the middle of a section to put
 * it inside). The list keeps scrolling while the finger rests near its top or bottom, and
 * *Undo* puts a moved page or section back.
 */
class PagesScreen(
    activity: Activity,
    private val notebook: NotebookDoc,
    private val currentPageId: String?,
    private val openDoc: PageDoc?,
    private val host: Host,
) : Screen(activity) {

    interface Host {
        fun openPage(pageId: String)
        fun addPage()
        fun more()
        fun search()
        fun section(entries: List<OutlineEntry>, index: Int)
        /** The order of pages changed (the activity refreshes its page list). */
        fun reordered()
    }

    private enum class Zone { BEFORE, INTO, AFTER }

    /** The row being dragged (faded while it moves). */
    private var dragRow: View? = null
    /** The finger's height in the list's window, for scrolling near its ends. */
    private var fingerY = 0f
    private var scrollStep = 0
    private val autoScroll = object : Runnable {
        override fun run() {
            scrollStep = LibraryDrop.edgeScroll(fingerY, scroll.height.toFloat(), px(72).toFloat(), px(22).toFloat())
            if (scrollStep == 0 || dragRow == null || !scroll.canScrollVertically(if (scrollStep < 0) -1 else 1)) {
                scrollStep = 0
                return
            }
            scroll.scrollBy(0, scrollStep)
            scroll.postOnAnimation(this)
        }
    }
    private val undoBar by lazy { UndoBar(dialog.findViewById<FrameLayout>(android.R.id.content)!!) }

    init {
        titleView.text = activity.getString(R.string.pages)
        iconAction(R.drawable.ic_search, activity.getString(R.string.search)) { dismiss(); host.search() }
        iconAction(R.drawable.ic_more, activity.getString(R.string.more)) { dismiss(); host.more() }
        floatingAction(icon = R.drawable.ic_plus, label = activity.getString(R.string.add_page)) { dismiss(); host.addPage() }
        body.setPadding(body.paddingLeft, body.paddingTop, body.paddingRight, px(96))
        header.addView(label(activity.getString(R.string.pages_drag_hint), 13f, MUTED))
    }

    override fun show() {
        render()
        super.show()
        // Bring the open page into view.
        scroll.post {
            val row = (0 until body.childCount).map { body.getChildAt(it) }.firstOrNull { it.tag == currentPageId }
            row?.let { scroll.scrollTo(0, (it.top - px(80)).coerceAtLeast(0)) }
        }
    }

    private fun render() {
        body.removeAllViews()
        val entries = notebook.outline()
        var number = 0
        entries.forEachIndexed { i, e ->
            val row = if (e.kind == OutlineKind.PAGE) pageRow(e, ++number) else sectionRow(entries, i)
            row.tag = e.pageId ?: e.node
            row.setOnLongClickListener { v ->
                undoBar.hide()
                if (v.startDragAndDrop(ClipData.newPlainText("kahie-node", e.node), View.DragShadowBuilder(v), e.node, 0)) {
                    dragRow = v
                    v.alpha = 0.35f
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                }
                true
            }
            row.setOnDragListener { v, ev -> onDrag(v, ev, e) }
            body.addView(row)
        }
    }

    private fun indent(e: OutlineEntry) = px(16) * e.depth.toInt()

    private fun pageRow(e: OutlineEntry, number: Int) = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(indent(e) + px(8), px(8), px(8), px(8))
        val current = e.pageId == currentPageId
        background = Ui.ripple(activity, 14f, if (current) Ui.rounded(activity, 14f, ACCENT_SOFT) else null)
        val thumbW = px(64)
        val thumb = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = Ui.rounded(activity, 6f, activity.getColor(R.color.kahie_paper), if (current) ACCENT else Ui.alpha(INK, 0x1A))
            clipToOutline = true
            elevation = 2 * dp
            val pad = px(1)
            setPadding(pad, pad, pad, pad)
            contentDescription = activity.getString(R.string.page_n, number)
        }
        addView(thumb, LinearLayout.LayoutParams(thumbW, (thumbW * 1.414f).toInt()))
        val id = e.pageId
        if (id != null) Thumbnails.load(activity, thumb, notebook.pagePath(id), thumbW, if (id == currentPageId) openDoc else null)
        val text = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), 0, 0, 0)
            addView(label(activity.getString(R.string.page_n, number), 12f, if (current) ACCENT else MUTED, bold = current))
            addView(label(e.title.ifEmpty { activity.getString(R.string.untitled_page) }, 16f, if (e.title.isEmpty()) MUTED else INK, e.pageId == currentPageId))
        }
        addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        isClickable = true
        setOnClickListener { id?.let { dismiss(); host.openPage(it) } }
    }

    private fun sectionRow(entries: List<OutlineEntry>, i: Int): View {
        val e = entries[i]
        return label("▸  " + e.title.ifEmpty { activity.getString(R.string.new_section) }, 17f, INK, bold = true).apply {
            setPadding(indent(e) + px(8), px(18), px(8), px(8))
            setTextColor(MUTED)
            textSize = 14f
            isClickable = true
            setOnClickListener { dismiss(); host.section(entries, i) }
        }
    }

    private fun zone(v: View, y: Float, e: OutlineEntry): Zone {
        val f = y / v.height.coerceAtLeast(1)
        return if (e.kind == OutlineKind.SECTION) {
            when { f < 0.3f -> Zone.BEFORE; f > 0.8f -> Zone.AFTER; else -> Zone.INTO }
        } else if (f < 0.5f) Zone.BEFORE else Zone.AFTER
    }

    private fun onDrag(v: View, ev: DragEvent, target: OutlineEntry): Boolean {
        val dragged = ev.localState as? String ?: return false
        when (ev.action) {
            DragEvent.ACTION_DRAG_STARTED -> return true
            DragEvent.ACTION_DRAG_LOCATION -> {
                v.foreground = if (dragged == target.node) null else Mark(zone(v, ev.y, target))
                // Keep scrolling while the finger stays near the top or bottom of the list.
                fingerY = v.top + body.top + ev.y - scroll.scrollY
                if (scrollStep == 0) autoScroll.run()
            }
            DragEvent.ACTION_DRAG_EXITED -> v.foreground = null
            DragEvent.ACTION_DRAG_ENDED -> {
                v.foreground = null
                endDrag()
            }
            DragEvent.ACTION_DROP -> {
                v.foreground = null
                endDrag()
                if (dragged == target.node) return false
                val before = notebook.outline()
                val was = OutlineUndo.placeOf(before, dragged)
                val ok = when (zone(v, ev.y, target)) {
                    Zone.INTO -> notebook.moveNode(dragged, target.node, 0u)
                    Zone.BEFORE -> notebook.moveNextTo(dragged, target.node, false)
                    Zone.AFTER -> notebook.moveNextTo(dragged, target.node, true)
                }
                if (!ok) Toast.makeText(activity, R.string.pages_cannot_move, Toast.LENGTH_SHORT).show()
                host.reordered()
                v.post {
                    render()
                    if (ok && was != null) undoBar.show(activity.getString(R.string.pages_moved)) { putBack(dragged, was, before) }
                }
                return ok
            }
        }
        return true
    }

    private fun endDrag() {
        scroll.removeCallbacks(autoScroll)
        scrollStep = 0
        dragRow?.alpha = 1f
        dragRow = null
    }

    /** Undo a drag: put [node] back at [was] in the outline as it was ([before]). */
    private fun putBack(node: String, was: OutlinePlace, before: List<OutlineEntry>) {
        if (OutlineUndo.putBack(notebook, node, was, before)) {
            host.reordered()
            render()
        }
    }

    /** Where a drop would land: a line above or below the row, or the whole row (into a section). */
    private inner class Mark(private val zone: Zone) : Drawable() {
        private val paint = Paint().apply { color = ACCENT; strokeWidth = 3 * dp }
        private val fill = Paint().apply { color = ACCENT_SOFT }
        override fun draw(c: Canvas) {
            val b = bounds
            when (zone) {
                Zone.BEFORE -> c.drawLine(b.left.toFloat(), b.top + 1.5f * dp, b.right.toFloat(), b.top + 1.5f * dp, paint)
                Zone.AFTER -> c.drawLine(b.left.toFloat(), b.bottom - 1.5f * dp, b.right.toFloat(), b.bottom - 1.5f * dp, paint)
                Zone.INTO -> c.drawRect(b, fill)
            }
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
