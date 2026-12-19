package app.kahie

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.DragEvent
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import uniffi.nb_ffi.LibraryDoc
import uniffi.nb_ffi.LibraryEntry
import uniffi.nb_ffi.LibraryKind
import uniffi.nb_ffi.LibraryPlace
import java.io.File

/**
 * The library (P1-02): folders and notebooks with covers (first page), as a grid or a list.
 * Notebooks show most recently opened first, or in the user's own order; folders always keep
 * the order they were arranged in, and their own colour and icon. Tap a notebook to open it, a
 * folder to go in. Touch and hold to pick one up and drag it: into a folder (its middle, or a
 * step of the path at the top), between folders, or between notebooks in your own order; rest
 * on a folder to open it while dragging, and near the top or bottom to scroll. Let go where it
 * was for rename / move / colour / delete. *Undo* puts a dragged item back. The library trash
 * keeps deleted notebooks and folders for 30 days.
 */
class LibraryScreen(
    activity: Activity,
    private val notebooksRoot: File,
    private val library: LibraryDoc,
    private val host: Host,
) : Screen(activity) {

    /** What the library asks of the activity that owns the open notebook. */
    interface Host {
        /** The directory name of the open notebook. */
        fun currentDir(): String?
        fun open(dir: File)
        /** Create a notebook (asks for its title) and file it in `folder`. */
        fun newNotebook(folder: String?)
        /** Pick a PDF and make a notebook of it (in `folder`), to write on. */
        fun importPdf(folder: String?)
        fun renameNotebook(dir: String, title: String)
        /** The notebook in `dir` went to the trash (the activity opens another if it was open). */
        fun deleted(dirs: List<String>)
        fun more()
        fun search()
    }

    private val prefs = activity.getSharedPreferences("kahie", Activity.MODE_PRIVATE)
    private var folder: String? = null
    private var showingTrash = false
    private var asList = prefs.getBoolean("libraryList", false)
    /** Notebooks in the user's own order (dragging arranges them) instead of most recent first. */
    private var ownOrder = prefs.getBoolean("libraryOwnOrder", false)

    /** What a drag can land on: an item of this folder, or a step of the path (a folder, null = top). */
    private class Target(val view: View, val entry: LibraryEntry?, val crumb: Boolean, val crumbFolder: String?)
    private val targets = ArrayList<Target>()
    /** The item being dragged, whether the finger went anywhere, and whether it was dropped. */
    private var dragging: LibraryEntry? = null
    private var dragView: View? = null
    /** The folder the dragged item was in when picked up (null = top level). */
    private var dragFolder: String? = null
    private var dragMoved = false
    private var dragStartX = Float.NaN
    private var dragStartY = Float.NaN
    private var lastX = 0f
    private var lastY = 0f
    private var hover: Target? = null
    private var hoverZone: LibraryDrop.Zone? = null
    private val marker = GradientDrawable().apply { cornerRadius = 2 * dp; setColor(ACCENT) }
    private val spring = Runnable { springOpen() }
    private var scrollStep = 0
    private val autoScroll = object : Runnable {
        override fun run() {
            if (scrollStep == 0 || dragging == null) return
            scroll.scrollBy(0, scrollStep)
            track(lastX, lastY)
            root.postOnAnimation(this)
        }
    }
    private val undoBar by lazy { UndoBar(dialog.findViewById<FrameLayout>(android.R.id.content)!!) }

    init {
        root.setOnDragListener { _, ev -> onDrag(ev) }
        dialog.setOnKeyListener { _, code, ev ->
            if (code == KeyEvent.KEYCODE_BACK && ev.action == KeyEvent.ACTION_UP && (showingTrash || folder != null)) {
                stepBack()
                true
            } else {
                false
            }
        }
    }

    /** Out of the trash, or up one folder. */
    private fun stepBack() {
        if (showingTrash) showingTrash = false else folder = folder?.let { library.path(it).lastOrNull()?.node }
        render()
    }

    override fun onBack() = if (showingTrash || folder != null) stepBack() else dismiss()

    override fun show() {
        folder = host.currentDir()?.let { library.folderOf(it) }
        render()
        super.show()
    }

    private fun str(id: Int, vararg args: Any) = activity.getString(id, *args)

    private fun render() {
        clearActions()
        header.removeAllViews()
        body.removeAllViews()
        if (showingTrash) return renderTrash()
        val path = folder?.let { f -> library.path(f) + library.folders().filter { it.node == f } } ?: emptyList()
        titleView.text = if (path.isEmpty()) str(R.string.notebooks) else path.last().title
        iconAction(R.drawable.ic_search, str(R.string.search)) { host.search() }
        val (viewIcon, viewLabel) = if (asList) R.drawable.ic_grid to R.string.lib_grid else R.drawable.ic_list to R.string.lib_list
        iconAction(viewIcon, str(viewLabel)) {
            asList = !asList
            prefs.edit().putBoolean("libraryList", asList).apply()
            render()
        }
        iconAction(R.drawable.ic_m_sort, str(R.string.lib_order)) { chooseOrder() }
        iconAction(R.drawable.ic_trash, str(R.string.trash)) { showingTrash = true; render() }
        iconAction(R.drawable.ic_more, str(R.string.more)) { dismiss(); host.more() }
        action(str(R.string.lib_new_folder)) {
            ask(R.string.lib_new_folder, "") { t -> if (t.isNotEmpty()) { library.addFolder(folder, t); render() } }
        }
        iconAction(R.drawable.ic_m_import_pdf, str(R.string.lib_import_pdf)) { dismiss(); host.importPdf(folder) }
        primaryAction(icon = R.drawable.ic_plus, label = str(R.string.new_notebook)) { dismiss(); host.newNotebook(folder) }
        targets.clear()
        if (path.isNotEmpty()) header.addView(breadcrumb(path))
        // Folders first, in the order they were arranged; then notebooks, most recent first or
        // in the user's own order.
        val arranged = library.listInOrder(folder)
        val folders = arranged.filter { it.kind == LibraryKind.FOLDER }
        val notebooks = if (ownOrder) arranged.filter { it.kind == LibraryKind.NOTEBOOK }
            else library.list(folder).filter { it.kind == LibraryKind.NOTEBOOK }
        if (folders.isEmpty() && notebooks.isEmpty()) {
            body.addView(emptyState(R.drawable.ic_folder, str(R.string.lib_folder_empty)))
            return
        }
        if (folders.isNotEmpty() && notebooks.isNotEmpty()) body.addView(sectionLabel(str(R.string.lib_folders)))
        show(folders)
        if (folders.isNotEmpty() && notebooks.isNotEmpty()) body.addView(sectionLabel(str(R.string.notebooks)))
        show(notebooks)
    }

    /**
     * Notebooks › Maths › Algebra: each step but the last opens that folder, and takes a dragged
     * item (dropped on it, or opened by resting on it).
     */
    private fun breadcrumb(path: List<LibraryEntry>): View {
        val line = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val steps = listOf<Pair<String?, String>>(null to str(R.string.notebooks)) + path.map { it.node to title(it) }
        steps.forEachIndexed { i, (node, name) ->
            if (i > 0) line.addView(label("›", 13f, MUTED).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO })
            val last = i == steps.lastIndex
            val step = label(name, 13f, if (last) INK else MUTED).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                minHeight = px(40)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(px(8), 0, px(8), 0)
                if (last) typeface = Ui.MEDIUM
            }
            if (!last) {
                step.background = Ui.ripple(activity, 12f)
                step.isClickable = true
                step.isFocusable = true
                step.setOnClickListener { folder = node; render() }
                targets += Target(step, null, crumb = true, crumbFolder = node)
            }
            line.addView(step, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (last) weight = 0f
            })
        }
        return android.widget.HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(line)
            post { fullScroll(View.FOCUS_RIGHT) }
        }
    }

    private fun chooseOrder() {
        val labels = arrayOf(str(R.string.lib_order_recent), str(R.string.lib_order_own))
        AlertDialog.Builder(activity)
            .setTitle(R.string.lib_order)
            .setSingleChoiceItems(labels, if (ownOrder) 1 else 0) { d, which ->
                ownOrder = which == 1
                prefs.edit().putBoolean("libraryOwnOrder", ownOrder).apply()
                d.dismiss()
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun show(entries: List<LibraryEntry>) {
        if (entries.isEmpty()) return
        if (asList) entries.forEach { body.addView(row(it)) } else grid(entries)
    }

    /** Covers about 170 dp wide (four to six across on a tablet, two on a phone). */
    private fun grid(entries: List<LibraryEntry>) {
        val avail = activity.resources.displayMetrics.widthPixels - body.paddingLeft - body.paddingRight
        val columns = (avail / px(176)).coerceIn(2, 8)
        val cell = avail / columns
        val tileW = cell - px(20)
        entries.chunked(columns).forEach { chunk ->
            val line = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEach { e -> line.addView(tile(e, tileW), LinearLayout.LayoutParams(cell, ViewGroup.LayoutParams.WRAP_CONTENT)) }
            body.addView(line)
        }
    }

    private fun cover(e: LibraryEntry, w: Int, h: Int): View {
        val open = e.dir != null && e.dir == host.currentDir()
        if (e.kind == LibraryKind.FOLDER) {
            val shape = FolderDrawable(activity, e.color?.toInt(), e.icon)
            return FrameLayout(activity).apply {
                background = shape
                // The item count, unless the folder shows its icon there (small list covers
                // show the icon; big grid covers show both, the count under the icon).
                val items = activity.resources.getQuantityString(R.plurals.lib_items, e.count.toInt(), e.count.toInt())
                if (!shape.hasIcon || h > px(100)) {
                    addView(label(items, 13f, if (e.color != null) shape.onFolder else MUTED).apply {
                        gravity = if (shape.hasIcon) Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM else Gravity.CENTER
                        typeface = Ui.MEDIUM
                        setPadding(0, 0, 0, if (shape.hasIcon) px(12) else 0)
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply { topMargin = h / 6 })
                }
                layoutParams = LinearLayout.LayoutParams(w, h)
            }
        }
        // A sheet of paper with rounded corners and a soft shadow; the first page as its cover.
        return FrameLayout(activity).apply {
            background = Ui.rounded(activity, 10f, activity.getColor(R.color.kahie_paper),
                if (open) ACCENT else Ui.alpha(INK, 0x1A))
            clipToOutline = true
            elevation = 3 * dp
            outlineSpotShadowColor = Ui.alpha(0xFF000000.toInt(), 0x55)
            outlineAmbientShadowColor = Ui.alpha(0xFF000000.toInt(), 0x33)
            val pad = if (open) px(2) else px(1)
            setPadding(pad, pad, pad, pad)
            addView(ImageView(activity).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                Thumbnails.loadCover(activity, this, File(notebooksRoot, e.dir ?: ""), w)
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            if (open && h > px(100)) {
                // "Open now" badge in the corner.
                addView(label(str(R.string.lib_open_now), 11f, activity.getColor(R.color.kahie_on_accent)).apply {
                    typeface = Ui.MEDIUM
                    setPadding(px(8), px(3), px(8), px(3))
                    background = Ui.rounded(activity, 10f, ACCENT)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                    setMargins(px(8), px(8), px(8), px(8))
                })
            }
            layoutParams = LinearLayout.LayoutParams(w, h)
        }
    }

    private fun title(e: LibraryEntry) = e.title.ifEmpty {
        str(if (e.kind == LibraryKind.FOLDER) R.string.lib_folder else R.string.untitled)
    }

    private fun subtitle(e: LibraryEntry): String = when {
        e.kind == LibraryKind.FOLDER -> str(R.string.lib_folder)
        e.dir == host.currentDir() -> str(R.string.lib_open_now)
        e.openedSecs > 0 -> android.text.format.DateUtils.getRelativeTimeSpanString(e.openedSecs * 1000).toString()
        else -> ""
    }

    private fun tile(e: LibraryEntry, w: Int) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(px(10), px(12), px(10), px(12))
        background = Ui.ripple(activity, 16f)
        addView(cover(e, w, (w * 1.3f).toInt()))
        addView(label(title(e), 15f, INK, bold = true).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(px(2), px(10), px(2), 0)
        }, LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(label(subtitle(e), 12f, MUTED).apply { setPadding(px(2), px(2), px(2), 0); maxLines = 1 },
            LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT))
        bind(this, e)
    }

    private fun row(e: LibraryEntry) = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(px(8), px(8), px(8), px(8))
        background = Ui.ripple(activity, 14f)
        addView(cover(e, px(48), px(64)))
        val text = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), 0, 0, 0)
            addView(label(title(e), 16f, INK, bold = true))
            addView(label(subtitle(e), 13f, MUTED))
        }
        addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bind(this, e)
    }

    private fun bind(v: View, e: LibraryEntry) {
        v.isClickable = true
        v.contentDescription = title(e)
        v.setOnClickListener {
            if (e.kind == LibraryKind.FOLDER) { folder = e.node; render() } else {
                dismiss()
                host.open(File(notebooksRoot, e.dir!!))
            }
        }
        v.setOnLongClickListener { startDrag(v, e) }
        targets += Target(v, e, crumb = false, crumbFolder = null)
        // TalkBack: the actions (move to a folder, colour…) and, where the order is the
        // user's, one step earlier or later, without dragging.
        A11yActions.add(v, A11yActions.ACTIONS, str(R.string.lib_actions)) { actionsFor(e) }
        if (e.kind == LibraryKind.FOLDER || ownOrder) {
            A11yActions.add(v, A11yActions.MOVE_UP, str(R.string.lib_move_earlier)) { stepAlong(e, -1) }
            A11yActions.add(v, A11yActions.MOVE_DOWN, str(R.string.lib_move_later)) { stepAlong(e, 1) }
        }
    }

    /** Move [e] one place earlier ([by] = -1) or later among its kind, for TalkBack. */
    private fun stepAlong(e: LibraryEntry, by: Int) {
        val same = library.listInOrder(folder).filter { it.kind == e.kind }
        val i = same.indexOfFirst { it.node == e.node }
        val other = same.getOrNull(i + by) ?: return
        val was = library.place(e.node)
        if (library.moveNextTo(e.node, other.node, by > 0)) moved(e, was, str(R.string.lib_moved))
    }

    // ---- Drag to move -------------------------------------------------------------------

    /** Touch and hold [v]: pick up [e]. Let go where it was for its actions. */
    private fun startDrag(v: View, e: LibraryEntry): Boolean {
        undoBar.hide()
        dragging = e
        dragView = v
        dragFolder = library.place(e.node)?.folder
        dragMoved = false
        dragStartX = Float.NaN
        val shadow = (v as? ViewGroup)?.getChildAt(0)?.takeIf { it.width > 0 } ?: v
        val ok = v.startDragAndDrop(ClipData.newPlainText("kahie-library", e.node), View.DragShadowBuilder(shadow), e.node, View.DRAG_FLAG_OPAQUE)
        if (!ok) {
            dragging = null
            actionsFor(e)
            return true
        }
        v.alpha = 0.35f
        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        return true
    }

    private val hit = Rect()

    /** The drop target under ([x], [y]) (root coordinates), and where on it, 0..1 along. */
    private fun targetAt(x: Float, y: Float): Pair<Target, Float>? {
        for (t in targets) {
            val v = t.view
            if (!v.isAttachedToWindow || v.width == 0) continue
            v.getDrawingRect(hit)
            root.offsetDescendantRectToMyCoords(v, hit)
            if (!t.crumb) {
                // Only the part of the list that shows.
                val vis = Rect()
                scroll.getDrawingRect(vis)
                root.offsetDescendantRectToMyCoords(scroll, vis)
                if (!vis.contains(x.toInt(), y.toInt())) continue
            }
            if (hit.contains(x.toInt(), y.toInt())) {
                val f = if (asList || t.crumb) (y - hit.top) / hit.height() else (x - hit.left) / hit.width()
                return t to f.coerceIn(0f, 1f)
            }
        }
        // Anywhere else in the list: into the folder on screen (after resting on a folder
        // opened it, or to bring an item up from a folder inside).
        scroll.getDrawingRect(hit)
        root.offsetDescendantRectToMyCoords(scroll, hit)
        if (hit.contains(x.toInt(), y.toInt())) return here to 0.5f
        return null
    }

    private val here by lazy { Target(scroll, null, crumb = true, crumbFolder = null) }

    /** Where [dragged] would land on [t] at [f]; null where nothing would happen. */
    private fun zoneOn(dragged: LibraryEntry, t: Target, f: Float): LibraryDrop.Zone? {
        if (t === here) return LibraryDrop.Zone.INTO.takeIf { folder != dragFolder && folder != dragged.node }
        if (t.crumb) return LibraryDrop.Zone.INTO.takeIf { t.crumbFolder != dragFolder }
        val e = t.entry ?: return null
        return LibraryDrop.zone(dragged.kind == LibraryKind.FOLDER, e.kind == LibraryKind.FOLDER, f, ownOrder, same = e.node == dragged.node)
    }

    /** Follow the finger: highlight where it would land, open a folder it rests on, scroll. */
    private fun track(x: Float, y: Float) {
        val dragged = dragging ?: return
        lastX = x; lastY = y
        if (dragStartX.isNaN()) { dragStartX = x; dragStartY = y }
        if (kotlin.math.hypot(x - dragStartX, y - dragStartY) > px(24)) dragMoved = true
        val found = targetAt(x, y)
        val zone = found?.let { (t, f) -> zoneOn(dragged, t, f) }
        val t = found?.first?.takeIf { zone != null }
        if (t != hover || zone != hoverZone) {
            root.removeCallbacks(spring)
            showDrop(t, zone)
            hover = t
            hoverZone = zone
            // Resting on a folder (or a step of the path) opens it, to drop deeper inside.
            if (zone == LibraryDrop.Zone.INTO && t != null && t !== here) root.postDelayed(spring, LibraryDrop.SPRING_MS)
        }
        if (t != null) dragMoved = true
        // Keep scrolling while the finger stays near the top or bottom of the list.
        val box = Rect()
        scroll.getDrawingRect(box)
        root.offsetDescendantRectToMyCoords(scroll, box)
        val step = if (x >= box.left && x <= box.right && y >= box.top - px(24) && y <= box.bottom + px(24))
            LibraryDrop.edgeScroll(y - box.top, box.height().toFloat(), px(72).toFloat(), px(22).toFloat()) else 0
        val was = scrollStep
        scrollStep = when {
            step < 0 && scroll.scrollY == 0 -> 0
            step > 0 && !scroll.canScrollVertically(1) -> 0
            else -> step
        }
        if (scrollStep != 0 && was == 0) root.postOnAnimation(autoScroll)
    }

    /** The accent outline on a folder it would go into, or a line where it would be put. */
    private fun showDrop(t: Target?, zone: LibraryDrop.Zone?) {
        hover?.view?.foreground = null
        root.overlay.remove(marker)
        if (t == null || zone == null) return
        if (zone == LibraryDrop.Zone.INTO) {
            t.view.foreground = Ui.rounded(activity, if (t.crumb && t !== here) 12f else 16f, Ui.alpha(ACCENT, 0x22), ACCENT).apply { setStroke(px(2), ACCENT) }
            return
        }
        t.view.getDrawingRect(hit)
        root.offsetDescendantRectToMyCoords(t.view, hit)
        val before = zone == LibraryDrop.Zone.BEFORE
        if (asList) {
            val y = if (before) hit.top else hit.bottom
            marker.setBounds(hit.left + px(8), y - px(2), hit.right - px(8), y + px(2))
        } else {
            val x = if (before) hit.left else hit.right
            marker.setBounds(x - px(2), hit.top + px(8), x + px(2), hit.bottom - px(8))
        }
        root.overlay.add(marker)
    }

    /** The dragged item rested on a folder: go in (the drag goes on). */
    private fun springOpen() {
        val t = hover ?: return
        if (dragging == null || hoverZone != LibraryDrop.Zone.INTO) return
        val into = if (t.crumb) t.crumbFolder else t.entry?.node
        if (t === here || into == dragging?.node) return
        root.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        showDrop(null, null)
        hover = null
        hoverZone = null
        folder = into
        render()
    }

    private fun endDrag() {
        root.removeCallbacks(spring)
        root.removeCallbacks(autoScroll)
        scrollStep = 0
        showDrop(null, null)
        hover = null
        hoverZone = null
        dragView?.alpha = 1f
        dragView = null
        dragging = null
    }

    private fun onDrag(ev: DragEvent): Boolean {
        val dragged = dragging
        if (dragged == null || ev.localState != dragged.node) return false
        when (ev.action) {
            DragEvent.ACTION_DRAG_STARTED -> return true
            DragEvent.ACTION_DRAG_LOCATION -> track(ev.x, ev.y)
            DragEvent.ACTION_DRAG_EXITED -> { dragMoved = true; showDrop(null, null); hover = null; hoverZone = null; scrollStep = 0 }
            DragEvent.ACTION_DROP -> {
                val found = targetAt(ev.x, ev.y)
                val zone = found?.let { (t, f) -> zoneOn(dragged, t, f) }
                val moved = dragMoved
                endDrag()
                if (found == null || zone == null) {
                    if (!moved) {
                        // Let go where it was: the actions, as a long press gave before.
                        root.post { actionsFor(dragged) }
                    } else if (found?.first?.entry?.let { it.kind == LibraryKind.NOTEBOOK && it.node != dragged.node } == true &&
                        dragged.kind == LibraryKind.NOTEBOOK && !ownOrder) {
                        // A notebook let go on a notebook while they show most recent first.
                        android.widget.Toast.makeText(activity, str(R.string.lib_order_hint), android.widget.Toast.LENGTH_LONG).show()
                    }
                    return false
                }
                // After the drag event: moving rebuilds the screen.
                root.post { drop(dragged, found.first, zone) }
                return true
            }
            DragEvent.ACTION_DRAG_ENDED -> {
                // Let go outside any place (or the drag was cancelled).
                val moved = dragMoved
                endDrag()
                if (!moved) root.post { actionsFor(dragged) }
            }
        }
        return true
    }

    /** Put [dragged] into or next to [t]. */
    private fun drop(dragged: LibraryEntry, t: Target, zone: LibraryDrop.Zone) {
        val was = library.place(dragged.node)
        if (zone == LibraryDrop.Zone.INTO) {
            val into = when {
                t === here -> folder
                t.crumb -> t.crumbFolder
                else -> t.entry?.node
            }
            if (was != null && was.folder == into) return render()
            if (!library.moveTo(dragged.node, into)) {
                android.widget.Toast.makeText(activity, str(R.string.lib_cannot_move), android.widget.Toast.LENGTH_SHORT).show()
                return render()
            }
            val name = when {
                into == null -> str(R.string.notebooks)
                t === here -> titleView.text.toString()
                else -> t.entry?.let { title(it) } ?: (t.view as? TextView)?.text?.toString() ?: ""
            }
            moved(dragged, was, str(R.string.lib_moved_to, name))
        } else {
            val e = t.entry ?: return render()
            if (!library.moveNextTo(dragged.node, e.node, zone == LibraryDrop.Zone.AFTER)) {
                android.widget.Toast.makeText(activity, str(R.string.lib_cannot_move), android.widget.Toast.LENGTH_SHORT).show()
                return render()
            }
            moved(dragged, was, str(R.string.lib_moved))
        }
    }

    /** After a move: show it, with *Undo* putting [e] back where it [was]. */
    private fun moved(e: LibraryEntry, was: LibraryPlace?, message: String) {
        render()
        if (was == null) return
        undoBar.show(message) {
            val back = was.next?.let { library.moveNextTo(e.node, it, false) } ?: false
            if (!back) library.moveTo(e.node, was.folder)
            render()
        }
    }

    private fun actionsFor(e: LibraryEntry) {
        val entries = listOfNotNull(
            MenuEntry(R.drawable.ic_m_rename, str(R.string.rename)) {
                ask(R.string.rename, e.title) { t ->
                    if (e.kind == LibraryKind.FOLDER) { if (t.isNotEmpty()) library.rename(e.node, t) } else host.renameNotebook(e.dir!!, t)
                    render()
                }
            },
            MenuEntry(R.drawable.ic_m_move_to, str(R.string.lib_move_to_folder)) { chooseFolder(e) },
            if (e.kind == LibraryKind.FOLDER) MenuEntry(R.drawable.ic_m_palette, str(R.string.folder_style)) {
                FolderStyleDialog.show(activity, title(e), e.color?.toInt(), e.icon) { color, icon ->
                    library.setFolderStyle(e.node, color?.toUInt(), icon)
                    render()
                }
            } else null,
            MenuEntry(R.drawable.ic_trash, str(R.string.lib_delete), danger = true) {
                val dirs = if (e.kind == LibraryKind.NOTEBOOK) listOfNotNull(e.dir) else folderDirs(e.node)
                library.deleteNode(e.node)
                android.widget.Toast.makeText(activity, str(R.string.lib_moved_to_trash), android.widget.Toast.LENGTH_SHORT).show()
                host.deleted(dirs)
                render()
            },
        )
        AlertDialog.Builder(activity)
            .setTitle(title(e))
            .setAdapter(IconMenu.adapter(activity, entries)) { _, which -> entries[which].action() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Notebook directories inside folder `node` (any depth). */
    private fun folderDirs(node: String): List<String> = library.list(node).flatMap { c ->
        if (c.kind == LibraryKind.FOLDER) folderDirs(c.node) else listOfNotNull(c.dir)
    }

    private fun chooseFolder(e: LibraryEntry) {
        val folders = library.folders().filter { it.node != e.node }
        val entries = listOf(MenuEntry(R.drawable.ic_m_library, str(R.string.top_level))) +
            folders.map { MenuEntry(R.drawable.ic_m_folder, "    ".repeat(it.depth.toInt()) + title(it)) }
        AlertDialog.Builder(activity)
            .setTitle(R.string.lib_move_to_folder)
            .setAdapter(IconMenu.adapter(activity, entries)) { _, which ->
                val target = if (which == 0) null else folders[which - 1]
                val was = library.place(e.node)
                if (was?.folder == target?.node) return@setAdapter
                if (!library.moveTo(e.node, target?.node)) {
                    android.widget.Toast.makeText(activity, str(R.string.lib_cannot_move), android.widget.Toast.LENGTH_SHORT).show()
                    render()
                } else {
                    moved(e, was, str(R.string.lib_moved_to, target?.let { title(it) } ?: str(R.string.top_level)))
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun renderTrash() {
        titleView.text = str(R.string.trash)
        val entries = library.trash()
        if (entries.isNotEmpty()) {
            action(str(R.string.empty_trash)) {
                AlertDialog.Builder(activity)
                    .setMessage(R.string.lib_empty_trash_confirm)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.empty_trash) { _, _ -> library.emptyTrash(); render() }
                    .show()
            }
        }
        header.addView(label(str(R.string.lib_trash_note), 13f, MUTED))
        if (entries.isEmpty()) {
            body.addView(emptyState(R.drawable.ic_trash, str(R.string.trash_empty)))
            return
        }
        for (e in entries) {
            val days = e.deletedSecs?.let { ((System.currentTimeMillis() / 1000 - it) / 86_400).toInt() } ?: 0
            val left = (30 - days).coerceAtLeast(0)
            val v = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(8), px(12), px(8), px(12))
                background = Ui.ripple(activity, 14f)
                addView(label(title(e), 16f, INK, bold = true))
                addView(label(activity.resources.getQuantityString(R.plurals.lib_days_left, left, left), 12f, MUTED))
                isClickable = true
                setOnClickListener {
                    AlertDialog.Builder(activity)
                        .setTitle(title(e))
                        .setAdapter(IconMenu.adapter(activity, listOf(MenuEntry(R.drawable.ic_m_restore, str(R.string.lib_restore))))) { _, _ ->
                            library.restoreNode(e.node)
                            android.widget.Toast.makeText(activity, str(R.string.restored), android.widget.Toast.LENGTH_SHORT).show()
                            render()
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
            }
            body.addView(v)
            body.addView(divider())
        }
    }

    private fun ask(title: Int, initial: String, onOk: (String) -> Unit) {
        val input = android.widget.EditText(activity).apply { setText(initial); setSingleLine(); setSelection(text.length) }
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ -> onOk(input.text.toString().trim()) }
            .show()
    }
}
