package app.kahie

import android.app.Activity
import android.app.AlertDialog
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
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
import java.io.File

/**
 * The library (P1-02): folders and notebooks with covers (first page), most recently opened
 * first, as a grid or a list. Tap a notebook to open it, a folder to go in; long-press for
 * rename / move / delete. The library trash keeps deleted notebooks and folders for 30 days.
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

    init {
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
        iconAction(R.drawable.ic_trash, str(R.string.trash)) { showingTrash = true; render() }
        iconAction(R.drawable.ic_more, str(R.string.more)) { dismiss(); host.more() }
        action(str(R.string.lib_new_folder)) {
            ask(R.string.lib_new_folder, "") { t -> if (t.isNotEmpty()) { library.addFolder(folder, t); render() } }
        }
        iconAction(R.drawable.ic_m_import_pdf, str(R.string.lib_import_pdf)) { dismiss(); host.importPdf(folder) }
        primaryAction(icon = R.drawable.ic_plus, label = str(R.string.new_notebook)) { dismiss(); host.newNotebook(folder) }
        if (path.isNotEmpty()) {
            header.addView(label((listOf(str(R.string.notebooks)) + path.map { it.title }).joinToString("  ›  "), 13f, MUTED))
        }
        val entries = library.list(folder)
        if (entries.isEmpty()) {
            body.addView(emptyState(R.drawable.ic_folder, str(R.string.lib_folder_empty)))
            return
        }
        // Folders first, then notebooks (each keeps the library's order: most recent first).
        val (folders, notebooks) = entries.partition { it.kind == LibraryKind.FOLDER }
        if (folders.isNotEmpty() && notebooks.isNotEmpty()) body.addView(sectionLabel(str(R.string.lib_folders)))
        show(folders)
        if (folders.isNotEmpty() && notebooks.isNotEmpty()) body.addView(sectionLabel(str(R.string.notebooks)))
        show(notebooks)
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
            return FrameLayout(activity).apply {
                background = FolderShape()
                addView(label(activity.resources.getQuantityString(R.plurals.lib_items, e.count.toInt(), e.count.toInt()), 13f, MUTED).apply {
                    gravity = Gravity.CENTER
                    typeface = Ui.MEDIUM
                }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply { topMargin = h / 6 })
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

    /** A folder drawn as one: a tab on the top left, then the body, in the folder tint. */
    private inner class FolderShape : android.graphics.drawable.Drawable() {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val path = android.graphics.Path()
        private val tab = activity.getColor(R.color.kahie_folder_tab)
        private val front = activity.getColor(R.color.kahie_folder)
        override fun draw(c: android.graphics.Canvas) {
            val b = bounds
            val r = 12 * dp
            val top = b.top + b.height() * 0.08f
            val tabW = b.width() * 0.42f
            paint.color = tab
            path.reset()
            path.addRoundRect(b.left.toFloat(), b.top.toFloat(), b.left + tabW, top + 3 * r, r, r, android.graphics.Path.Direction.CW)
            c.drawPath(path, paint)
            paint.color = tab
            c.drawRoundRect(b.left.toFloat(), top + r * 0.6f, b.right.toFloat(), b.bottom.toFloat(), r, r, paint)
            paint.color = front
            c.drawRoundRect(b.left.toFloat(), top + r * 1.4f, b.right.toFloat(), b.bottom.toFloat(), r, r, paint)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(f: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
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
        v.setOnLongClickListener { actionsFor(e); true }
    }

    private fun actionsFor(e: LibraryEntry) {
        AlertDialog.Builder(activity)
            .setTitle(title(e))
            .setAdapter(IconMenu.adapter(activity, listOf(
                MenuEntry(R.drawable.ic_m_rename, str(R.string.rename)),
                MenuEntry(R.drawable.ic_m_move_to, str(R.string.lib_move_to_folder)),
                MenuEntry(R.drawable.ic_trash, str(R.string.lib_delete), danger = true),
            ))) { _, which ->
                when (which) {
                    0 -> ask(R.string.rename, e.title) { t ->
                        if (e.kind == LibraryKind.FOLDER) { if (t.isNotEmpty()) library.rename(e.node, t) } else host.renameNotebook(e.dir!!, t)
                        render()
                    }
                    1 -> chooseFolder(e)
                    else -> {
                        val dirs = if (e.kind == LibraryKind.NOTEBOOK) listOfNotNull(e.dir) else folderDirs(e.node)
                        library.deleteNode(e.node)
                        android.widget.Toast.makeText(activity, str(R.string.lib_moved_to_trash), android.widget.Toast.LENGTH_SHORT).show()
                        host.deleted(dirs)
                        render()
                    }
                }
            }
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
                val target = if (which == 0) null else folders[which - 1].node
                if (!library.moveTo(e.node, target)) {
                    android.widget.Toast.makeText(activity, str(R.string.lib_cannot_move), android.widget.Toast.LENGTH_SHORT).show()
                }
                render()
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
