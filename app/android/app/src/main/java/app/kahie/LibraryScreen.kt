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
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListPopupWindow
import android.widget.ScrollView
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
 *
 * It is also the app's home screen. Its menu (Home, every folder with its colour and icon,
 * Trash, then Settings, Tutorials and Report a problem) is a sidebar on a screen at least
 * [WIDE_DP] wide, where folders in it also take dragged items, and a drawer opened from the
 * header's menu button on a phone. The header keeps two icons (search, options); *New notebook*
 * is the floating button at the bottom end. At the top level the most recently opened
 * notebooks come first, in a row.
 */
class LibraryScreen(
    activity: Activity,
    private val notebooksRoot: File,
    private val library: LibraryDoc,
    private val host: Host,
) : Screen(activity) {

    /** A notebook to export: its directory, its title and the folders it is filed in (outermost first). */
    class ExportItem(val dir: String, val title: String, val folders: List<String>)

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
        /** New notebook from a template (built in or saved). */
        fun newFromTemplate()
        /** Open a `.kahie` file as a new notebook. */
        fun importKahie()
        /** Join a notebook someone shared for sync. */
        fun join()
        fun search()
        /**
         * Export these notebooks: one `.kahie` file for a single notebook, else one ZIP of `.kahie`
         * files laid out like the folders they come from. `name` is the file's name without extension.
         */
        fun export(items: List<ExportItem>, name: String)
        /** The settings; `close` closes this screen first when the app is laid out again or a screen of the notebook opens. */
        fun settings(close: () -> Unit)
        /** Help and feedback (tutorials, tips, report a problem); `close` as for [settings]. */
        fun help(close: () -> Unit)
    }

    private val prefs = activity.getSharedPreferences("kahie", Activity.MODE_PRIVATE)
    /** Selecting several items to export them together; the nodes picked so far. */
    private var selecting = false
    private val picked = LinkedHashSet<String>()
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
    /** The menu is a sidebar (wide screen) rather than a drawer (phone). */
    private var wide = false
    /** The open drawer (phone): its scrim and panel. */
    private var drawer: Pair<View, View>? = null

    init {
        root.setOnDragListener { _, ev -> onDrag(ev) }
        dialog.setOnKeyListener { _, code, ev ->
            if (code == KeyEvent.KEYCODE_BACK && ev.action == KeyEvent.ACTION_UP && (drawer != null || selecting || showingTrash || folder != null)) {
                if (drawer != null) closeDrawer() else if (selecting) stopSelecting() else stepBack()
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

    override fun onBack() = when {
        drawer != null -> closeDrawer()
        selecting -> stopSelecting()
        showingTrash || folder != null -> stepBack()
        else -> dismiss()
    }

    /** Turned or resized: sidebar or drawer, and the number of columns, follow the new width. */
    override fun onWidthChanged() {
        if (dragging != null) return
        closeDrawer(animate = false)
        render()
    }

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
        targets.clear()
        wide = widthDp() >= WIDE_DP
        setSideWidth(if (wide) sideWidthDp() else 0)
        side.removeAllViews()
        if (wide) side.addView(menu(inDrawer = false))
        // The leading button: back up a level; at the top, back to the notebook (wide) or the menu (phone).
        when {
            showingTrash || folder != null -> resetNav()
            wide -> setNav(R.drawable.ic_back, str(R.string.home_continue)) { dismiss() }
            else -> setNav(R.drawable.ic_menu, str(R.string.home_menu_open)) { openDrawer() }
        }
        if (showingTrash) {
            floatingAction(null)
            return renderTrash()
        }
        val path = folder?.let { f -> library.path(f) + library.folders().filter { it.node == f } } ?: emptyList()
        titleView.text = if (path.isEmpty()) str(R.string.home) else title(path.last())
        if (selecting) {
            // Picking items to export: the count, select all, export; the leading button leaves.
            setNav(R.drawable.ic_m_close, str(R.string.lib_select_done)) { stopSelecting() }
            titleView.text = str(R.string.lib_selected, picked.size)
            iconAction(R.drawable.ic_m_selection, str(R.string.lib_select_all)) { selectAllHere() }
            iconAction(R.drawable.ic_m_export, str(R.string.lib_export)) { exportPicked() }
            floatingAction(null)
        } else {
            // Two icons only (search, options); the main action floats at the bottom end.
            iconAction(R.drawable.ic_search, str(R.string.search)) { host.search() }
            var options: View? = null
            options = iconAction(R.drawable.ic_more, str(R.string.home_options)) { options?.let { showOptions(it) } }
            floatingAction(icon = R.drawable.ic_plus, label = str(R.string.new_notebook)) { showNew() }
        }
        // Room under the last row for the floating button.
        body.setPadding(body.paddingLeft, body.paddingTop, body.paddingRight, px(96))
        if (path.isNotEmpty()) header.addView(breadcrumb(path))
        // At the top level: the notebooks opened last, wherever they are filed.
        val recent = if (folder == null) library.recent().filter { it.kind == LibraryKind.NOTEBOOK && it.dir != null }.take(RECENT) else emptyList()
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
        val showRecent = recent.size >= 2
        if (showRecent) {
            body.addView(sectionLabel(str(R.string.home_recent)))
            body.addView(recentRow(recent))
        }
        val labelled = showRecent || (folders.isNotEmpty() && notebooks.isNotEmpty())
        if (labelled && folders.isNotEmpty()) body.addView(sectionLabel(str(R.string.lib_folders)))
        show(folders)
        if (labelled && notebooks.isNotEmpty()) body.addView(sectionLabel(str(R.string.notebooks)))
        show(notebooks)
    }

    /** The sidebar: 256 dp, 280 dp from 840 dp (Material's expanded width). */
    private fun sideWidthDp() = if (widthDp() >= 840) 280 else 256

    /** The width the body's covers can use, in pixels. */
    private fun bodyWidth(): Int =
        px(widthDp()) - (if (wide) px(sideWidthDp()) else 0) - body.paddingLeft - body.paddingRight

    private fun newFolder() =
        ask(R.string.lib_new_folder, "") { t -> if (t.isNotEmpty()) { library.addFolder(folder, t); render() } }

    /**
     * The *New* button's choices, every way a notebook starts, in one place (design pass 2026-12-21):
     * blank, from a template, from a PDF, from a `.kahie` file, or by joining a shared one. Before,
     * the button made a blank notebook, the PDF was in the header's options and the rest in the
     * open notebook's menu.
     */
    private fun showNew() {
        val f = folder
        val entries = listOf(
            MenuEntry(R.drawable.ic_m_page, str(R.string.new_blank)) { dismiss(); host.newNotebook(f) },
            MenuEntry(R.drawable.ic_m_template, str(R.string.new_from_template)) { dismiss(); host.newFromTemplate() },
            MenuEntry(R.drawable.ic_m_import_pdf, str(R.string.new_from_pdf)) { dismiss(); host.importPdf(f) },
            MenuEntry(R.drawable.ic_m_import, str(R.string.import_kahie)) { dismiss(); host.importKahie() },
            MenuEntry(R.drawable.ic_m_sync_join, str(R.string.sync_join)) { dismiss(); host.join() },
            MenuEntry(R.drawable.ic_m_folder_new, str(R.string.lib_new_folder)) { newFolder() },
        )
        android.app.AlertDialog.Builder(activity)
            .setTitle(R.string.new_what)
            .setAdapter(IconMenu.adapter(activity, entries)) { _, i -> entries[i].action() }
            .show()
    }

    /** The header's options: how the library is shown (list or grid, order) and a new folder. */
    private fun showOptions(anchor: View) {
        val entries = listOf(
            MenuEntry(if (asList) R.drawable.ic_grid else R.drawable.ic_list, str(if (asList) R.string.home_view_grid else R.string.home_view_list)) {
                asList = !asList
                prefs.edit().putBoolean("libraryList", asList).apply()
                render()
            },
            MenuEntry(R.drawable.ic_m_sort, str(R.string.lib_order)) { chooseOrder() },
            MenuEntry(R.drawable.ic_m_selection, str(R.string.lib_select)) { startSelecting(null) },
            MenuEntry(R.drawable.ic_m_folder_new, str(R.string.lib_new_folder)) { newFolder() },
        )
        ListPopupWindow(activity).apply {
            anchorView = anchor
            setAdapter(IconMenu.adapter(activity, entries))
            width = minOf(px(320), activity.resources.displayMetrics.widthPixels - px(32))
            isModal = true
            setBackgroundDrawable(Ui.floating(activity, 16f))
            setDropDownGravity(Gravity.END)
            setOnItemClickListener { _, _, i, _ -> dismiss(); entries[i].action() }
            show()
        }
    }

    // ---- The menu: sidebar or drawer -------------------------------------------------------

    /**
     * Home, the folders (all of them, nested ones indented, each in its colour and with its icon),
     * Trash; then the app: Settings, Tutorials, Report a problem. In the sidebar, a folder row
     * takes a dragged notebook or folder like a step of the path does.
     */
    private fun menu(inDrawer: Boolean): View {
        val list = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(12), px(12), px(12), px(24))
        }
        list.addView(label(activity.getString(R.string.app_name), 22f, INK, bold = true).apply {
            setPadding(px(16), px(4), px(16), px(12))
            isAccessibilityHeading = true
        })
        fun go(f: String?, trash: Boolean) {
            closeDrawer()
            folder = f
            showingTrash = trash
            render()
        }
        if (inDrawer) list.addView(menuRow(R.drawable.ic_back, str(R.string.home_continue), false) { closeDrawer(animate = false); dismiss() })
        list.addView(menuRow(R.drawable.ic_m_home, str(R.string.home), !showingTrash && folder == null) { go(null, false) })
        // Folders, with a button to add one at the top level.
        val head = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, px(8), 0, 0)
            addView(sectionLabel(str(R.string.lib_folders)).apply { setPadding(px(16), px(8), 0, px(4)) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Ui.iconButton(activity, R.drawable.ic_m_folder_new, str(R.string.lib_new_folder), ACCENT) {
                closeDrawer(animate = false)
                ask(R.string.lib_new_folder, "") { t -> if (t.isNotEmpty()) { library.addFolder(null, t); render() } }
            }, LinearLayout.LayoutParams(px(48), px(48)))
        }
        list.addView(head)
        val folders = library.folders()
        if (folders.isEmpty()) list.addView(label(str(R.string.home_no_folders), 13f, MUTED).apply { setPadding(px(16), px(4), px(16), px(8)) })
        for (f in folders) {
            val count = activity.resources.getQuantityString(R.plurals.lib_items, f.count.toInt(), f.count.toInt())
            val row = menuRow(0, title(f), !showingTrash && folder == f.node, folder = f, trailing = f.count.toString(),
                indent = f.depth.toInt()) { go(f.node, false) }
            row.contentDescription = "${title(f)}, $count"
            if (!inDrawer) targets += Target(row, null, crumb = true, crumbFolder = f.node)
            list.addView(row)
        }
        list.addView(menuRow(R.drawable.ic_trash, str(R.string.trash), showingTrash) { go(null, true) })
        list.addView(View(activity).apply {
            setBackgroundColor(DIVIDER)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxOf(1, px(1) / 2)).apply { setMargins(px(16), px(12), px(16), px(4)) })
        list.addView(sectionLabel(str(R.string.home_app)).apply { setPadding(px(16), px(8), 0, px(4)) })
        list.addView(menuRow(R.drawable.ic_m_settings, str(R.string.settings), false) {
            closeDrawer(animate = false)
            host.settings { dismiss() }
        })
        list.addView(menuRow(R.drawable.ic_m_help, str(R.string.help_feedback), false) {
            closeDrawer(animate = false)
            host.help { dismiss() }
        })
        return ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(list)
            if (!inDrawer) {
                // A hairline between the sidebar and the body.
                foreground = object : android.graphics.drawable.Drawable() {
                    private val p = android.graphics.Paint().apply { color = DIVIDER }
                    override fun draw(c: android.graphics.Canvas) {
                        val x = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) bounds.left.toFloat() else bounds.right - maxOf(1f, dp / 2)
                        c.drawRect(x, bounds.top.toFloat(), x + maxOf(1f, dp / 2), bounds.bottom.toFloat(), p)
                    }
                    override fun setAlpha(alpha: Int) {}
                    override fun setColorFilter(f: android.graphics.ColorFilter?) {}
                    @Deprecated("Deprecated in Java")
                    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
                }
            }
        }
    }

    /**
     * One row of the menu: an icon (or the [folder]'s own small cover), its label and an optional
     * count at the end; the current place is filled with the soft accent, like Material's drawer.
     */
    private fun menuRow(icon: Int, text: String, selected: Boolean, folder: LibraryEntry? = null, trailing: String? = null,
                        indent: Int = 0, onClick: () -> Unit): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = px(52)
        setPadding(px(16) + px(16) * indent.coerceAtMost(4), 0, px(16), 0)
        background = Ui.ripple(activity, 26f, if (selected) Ui.rounded(activity, 26f, ACCENT_SOFT) else null)
        isClickable = true
        isFocusable = true
        isSelected = selected
        contentDescription = text
        setOnClickListener { onClick() }
        val fg = if (selected) ACCENT else INK
        if (folder != null) {
            addView(View(activity).apply {
                background = FolderDrawable(activity, folder.color?.toInt(), folder.icon)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(px(26), px(22)))
        } else {
            addView(ImageView(activity).apply {
                setImageResource(icon)
                imageTintList = android.content.res.ColorStateList.valueOf(fg)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(px(24), px(24)))
        }
        addView(label(text, 15f, fg, bold = true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(px(14), 0, px(8), 0)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (trailing != null) addView(label(trailing, 13f, MUTED).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO })
    }

    /** The menu as a drawer from the start edge (phone), over a dimmed screen. */
    private fun openDrawer() {
        if (drawer != null) return
        val w = minOf(px(320), (root.width - root.paddingLeft - root.paddingRight) * 85 / 100)
        val rtl = root.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val scrim = View(activity).apply {
            setBackgroundColor(Ui.alpha(0xFF000000.toInt(), 0x66))
            contentDescription = str(R.string.home_menu_close)
            isClickable = true
            setOnClickListener { closeDrawer() }
        }
        val r = 20 * dp
        val panel = FrameLayout(activity).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(RAISED)
                cornerRadii = if (rtl) floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r) else floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
            }
            elevation = 8 * dp
            isClickable = true
            addView(menu(inDrawer = true))
        }
        root.addView(scrim, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(panel, FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START))
        drawer = scrim to panel
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            scrim.alpha = 0f
            scrim.animate().alpha(1f).setDuration(200).start()
            panel.translationX = (if (rtl) w else -w).toFloat()
            panel.animate().translationX(0f).setDuration(220).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }
        panel.post { panel.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED) }
    }

    private fun closeDrawer(animate: Boolean = true) {
        val (scrim, panel) = drawer ?: return
        drawer = null
        if (!animate || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            root.removeView(scrim); root.removeView(panel); return
        }
        val rtl = root.layoutDirection == View.LAYOUT_DIRECTION_RTL
        scrim.animate().alpha(0f).setDuration(160).start()
        panel.animate().translationX((if (rtl) panel.width else -panel.width).toFloat()).setDuration(180)
            .setInterpolator(android.view.animation.AccelerateInterpolator())
            .withEndAction { root.removeView(scrim); root.removeView(panel) }.start()
    }

    /** The notebooks opened last, in a row of small covers that scrolls sideways. */
    private fun recentRow(recent: List<LibraryEntry>): View {
        val line = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val w = px(if (wide) 120 else 104)
        for (e in recent) {
            val t = tile(e, w)
            t.isClickable = true
            t.contentDescription = title(e)
            t.setOnClickListener { if (selecting) toggle(e) else { dismiss(); host.open(File(notebooksRoot, e.dir!!)) } }
            t.setOnLongClickListener { actionsFor(e); true }
            if (selecting) markPicked(t, e)
            A11yActions.add(t, A11yActions.ACTIONS, str(R.string.lib_actions)) { actionsFor(e) }
            line.addView(t, LinearLayout.LayoutParams(w + px(20), ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        return HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            addView(line)
        }
    }

    /**
     * Notebooks › Maths › Algebra: each step but the last opens that folder, and takes a dragged
     * item (dropped on it, or opened by resting on it).
     */
    private fun breadcrumb(path: List<LibraryEntry>): View {
        val line = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val steps = listOf<Pair<String?, String>>(null to str(R.string.home)) + path.map { it.node to title(it) }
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
        val avail = bodyWidth()
        val columns = (avail / px(176)).coerceIn(2, 8)
        val cell = avail / columns
        val tileW = cell - px(20)
        entries.chunked(columns).forEach { chunk ->
            val line = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEach { e -> line.addView(tile(e, tileW).also { bind(it, e) }, LinearLayout.LayoutParams(cell, ViewGroup.LayoutParams.WRAP_CONTENT)) }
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

    private fun tile(e: LibraryEntry, w: Int): LinearLayout = LinearLayout(activity).apply {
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
            if (selecting) toggle(e)
            else if (e.kind == LibraryKind.FOLDER) { folder = e.node; render() } else {
                dismiss()
                host.open(File(notebooksRoot, e.dir!!))
            }
        }
        v.setOnLongClickListener { if (selecting) false else startDrag(v, e) }
        if (selecting) markPicked(v, e)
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
        if (t.crumb) return LibraryDrop.Zone.INTO.takeIf { t.crumbFolder != dragFolder && t.crumbFolder != dragged.node }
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
                into == null -> str(R.string.home)
                t === here -> titleView.text.toString()
                else -> t.entry?.let { title(it) } ?: library.folders().firstOrNull { it.node == into }?.let { title(it) }
                    ?: (t.view as? TextView)?.text?.toString() ?: ""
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
            MenuEntry(R.drawable.ic_m_export, str(R.string.lib_export)) { exportEntries(listOf(e)) },
            MenuEntry(R.drawable.ic_m_selection, str(R.string.lib_select)) { startSelecting(e) },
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

    // ---- Select and export ----------------------------------------------------------------

    private fun startSelecting(first: LibraryEntry?) {
        selecting = true
        picked.clear()
        first?.let { picked += it.node }
        render()
    }

    private fun stopSelecting() {
        selecting = false
        picked.clear()
        render()
    }

    private fun toggle(e: LibraryEntry) {
        if (!picked.remove(e.node)) picked += e.node
        render()
    }

    /** Everything on the screen (the folders and notebooks of this folder), or none if all are picked. */
    private fun selectAllHere() {
        val here = library.listInOrder(folder).map { it.node }
        if (picked.containsAll(here)) picked.removeAll(here.toSet()) else picked.addAll(here)
        render()
    }

    /** Show that [v] is picked: a soft accent behind it. */
    private fun markPicked(v: View, e: LibraryEntry) {
        val on = e.node in picked
        v.isSelected = on
        v.background = Ui.ripple(activity, 16f, if (on) Ui.rounded(activity, 16f, ACCENT_SOFT) else null)
        v.contentDescription = if (on) str(R.string.lib_picked, title(e)) else title(e)
    }

    private fun exportPicked() {
        // Picked items may be in other folders (the menu and the path move around while selecting).
        val everything = library.list(null) + library.folders() + library.folders().flatMap { library.list(it.node) }
        val all = everything.filter { it.node in picked }.distinctBy { it.node }
        if (all.isEmpty()) {
            android.widget.Toast.makeText(activity, str(R.string.lib_select_none), android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        stopSelecting()
        exportEntries(all)
    }

    /**
     * Export notebooks and folders (with everything inside them): a single notebook is one `.kahie`
     * file, anything else one ZIP of `.kahie` files kept in their folders.
     */
    private fun exportEntries(entries: List<LibraryEntry>) {
        val items = ArrayList<ExportItem>()
        val seen = HashSet<String>()
        fun add(e: LibraryEntry, above: List<String>) {
            if (e.kind == LibraryKind.NOTEBOOK) {
                val dir = e.dir ?: return
                if (seen.add(dir)) items += ExportItem(dir, title(e), above)
            } else {
                library.listInOrder(e.node).forEach { add(it, above + title(e)) }
            }
        }
        // A notebook picked on its own goes at the top of the archive; one inside a picked folder keeps the folder.
        entries.forEach { add(it, emptyList()) }
        if (items.isEmpty()) {
            android.widget.Toast.makeText(activity, str(R.string.lib_export_empty), android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val name = if (entries.size == 1) title(entries[0]) else str(R.string.lib_export_name)
        host.export(items, name)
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

    companion object {
        /** From this width (dp) the menu is a sidebar; below it, a drawer. */
        const val WIDE_DP = 600
        /** Most recently opened notebooks shown at the top of Home. */
        const val RECENT = 10
    }
}
