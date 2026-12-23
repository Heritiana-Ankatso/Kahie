package app.kahie

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.kahie.IconMenu.setIconItems
import uniffi.nb_ffi.CoreException
import uniffi.nb_ffi.LibraryDoc
import uniffi.nb_ffi.SearchIndex
import uniffi.nb_ffi.parsePageRange
import uniffi.nb_ffi.NotebookDoc
import uniffi.nb_ffi.OutlineKind
import uniffi.nb_ffi.SyncListener
import uniffi.nb_ffi.SyncSession
import uniffi.nb_ffi.SyncStatus
import uniffi.nb_ffi.casAvailable
import uniffi.nb_ffi.casEval
import uniffi.nb_ffi.clipboardCount
import uniffi.nb_ffi.exportKahie
import uniffi.nb_ffi.syncPageOnce
import uniffi.nb_ffi.newShareCode
import uniffi.nb_ffi.customPageSize
import uniffi.nb_ffi.customPageSizeMm
import uniffi.nb_ffi.parseShareCode
import uniffi.nb_ffi.ShareInfo
import uniffi.nb_ffi.LibraryKind
import uniffi.nb_ffi.importKahie
import uniffi.nb_ffi.PageDoc
import uniffi.nb_ffi.PdfPageSize
import uniffi.nb_ffi.pdfImport
import java.io.File
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var ink: InkView
    private lateinit var aids: DrawingAidsUi
    private lateinit var shapeUi: ShapeUi
    private lateinit var layersUi: LayersUi
    /** Page toolbar (Toolbar.kt): one customizable bar, top or side, left-handed (P1-38, P1-41). */
    private lateinit var toolbar: Toolbar
    /** Page thumbnails at the left of the page (wide screens only). */
    private var pagePanel: PagePanel? = null
    /** Whether the page panel is shown (or being shown); remembered as the pref `pagePanel`. */
    private var panelShown = true
    private var panelAnim: android.animation.ValueAnimator? = null
    private val panelWidth get() = (136 * resources.displayMetrics.density).toInt()
    /** The floating ‹ n / m › pill, hidden while the page panel shows. */
    private var pageNavView: View? = null
    /** The top bar or side rail, hidden in focus mode. */
    private var barView: View? = null
    /** Focus mode's floating pill of tools; shown instead of the bars. */
    private var focusView: View? = null
    private var focusOn = false
    private val pageLabel: TextView get() = toolbar.pageLabel
    /** One-time tips and the interactive tutorials (P1-40). */
    private lateinit var coach: Coach
    private var presenting: Presenting? = null

    private val io = Executors.newSingleThreadExecutor()
    /**
     * The CAS on its own thread with a large stack: Giac recurses deeply (a long expression can
     * overflow the 1 MB of an ordinary thread, which kills the app), and a slow computation must
     * not hold up saving the page.
     */
    private val cas = Executors.newSingleThreadExecutor { r -> Thread(null, r, "kahie-cas", 64L shl 20).apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    private val saveRunnable = Runnable { saveAsync() }
    private val prefs by lazy { getSharedPreferences("kahie", Context.MODE_PRIVATE) }
    /** Pins and learned usage of the quick toolbox ([QuickToolbox]). */
    private val quickStore by lazy { QuickToolStore(prefs) }

    /** One directory per notebook under `notebooks/`. */
    private val notebooksRoot by lazy { File(filesDir, "notebooks").apply { mkdirs() } }
    private lateinit var notebook: NotebookDoc
    private val syncDot: TextView? get() = if (::toolbar.isInitialized) toolbar.syncDot else null
    private var mathRenderer: MathRenderer? = null
    private var pageIds: List<String> = emptyList()
    private var pageIndex = 0
    private var doc: PageDoc? = null
    /** Phase 1 editing UI: tools, insert, clipboard, groups, crop (EditingUi.kt). */
    private lateinit var editing: EditingUi


    private val dp get() = resources.displayMetrics.density

    private companion object {
        /** Body size of the last new text block, used for the next one ([TextSizes]). */
        const val PREF_TEXT_SIZE = "textSize"
        const val PREF_MATH_SIZE = "mathSize"
        const val REQ_EXPORT = 41
        const val REQ_IMPORT = 42
        const val REQ_EXPORT_PDF = 43
        const val REQ_EXPORT_PNG = 44
        const val REQ_IMAGE = 45
        const val REQ_IMPORT_PDF = 46
        const val REQ_BACKUP_DIR = 47
        const val REQ_EXPORT_SVG = 48
        const val REQ_EXPORT_MD = 49
        const val REQ_EXPORT_TEX = 50
        const val REQ_NEW_FROM_PDF = 51
        const val REQ_EXPORT_MANY = 52
        const val REQ_EXPORT_JPG = 53
        const val REQ_EXPORT_TYPESET = 54
        const val BACKUP_EVERY_MS = 24 * 3600 * 1000L
    }

    /**
     * Apply the language chosen in the app ("" = follow the system). Needed on Android 12, which
     * has no per-app language setting, and because Android offers no Malagasy system language.
     */
    override fun attachBaseContext(base: Context) {
        val p = base.getSharedPreferences("kahie", Context.MODE_PRIVATE)
        val lang = p.getString("language", "")!!
        // Theme chosen in Settings (P1-39): "" follows the system (dark mode).
        val theme = p.getString(Settings.PREF_THEME, "")!!
        if (lang.isEmpty() && theme.isEmpty()) return super.attachBaseContext(base)
        val config = android.content.res.Configuration(base.resources.configuration)
        if (lang.isNotEmpty()) config.setLocale(java.util.Locale.forLanguageTag(lang))
        if (theme.isNotEmpty()) {
            val night = if (theme == "dark") android.content.res.Configuration.UI_MODE_NIGHT_YES else android.content.res.Configuration.UI_MODE_NIGHT_NO
            config.uiMode = (config.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        }
        super.attachBaseContext(base.createConfigurationContext(config))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Paper.setLabels(this)
        CrashReports.install(this) // records nothing unless the user opted in (D8)
        Modules.start(this) // what the installed modules need at start (WorkManager, the CAS library)
        TypesetFont.init(this, prefs)
        // Debug builds only (CI smoke test): `--ei tileCacheMin 0` forces the ink tile cache on.
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0 && intent.hasExtra("tileCacheMin")) {
            prefs.edit().putInt("tileCacheMin", intent.getIntExtra("tileCacheMin", 250)).commit()
        }
        ink = InkView(this)
        aids = DrawingAidsUi(this, ink, prefs, { doc }) { ink.refresh(); ink.onChanged() }
        aids.load()
        shapeUi = ShapeUi(this, ink, prefs, { doc }) { ink.onChanged() }
        shapeUi.load()
        layersUi = LayersUi(this, ink, { doc }) { ink.refresh(); ink.onChanged() }
        ink.onTextTap = { x, y, blockId -> editText(x, y, blockId) }
        // A two-finger tap or hold can come from a hand resting on the page: say what happened,
        // so ink brought back by an undo is not taken for erased ink returning by itself.
        ink.onUndoGesture = { if (doc?.undo() == true) { ink.refresh(); ink.onChanged(); toast(getString(R.string.gesture_undone)) } }
        ink.onRedoGesture = { if (doc?.redo() == true) { ink.refresh(); ink.onChanged(); toast(getString(R.string.gesture_redone)) } }
        val renderer = MathRenderer(this) { ink.invalidate() }
        mathRenderer = renderer
        ink.math = renderer
        ink.onMathTap = { x, y, blockId -> editMath(x, y, blockId) }
        ink.onPlotTap = { x, y, blockId -> editPlot(x, y, blockId) }
        editing = EditingUi(this, ink, { doc }, io)
        editing.importPdf = { startPdfImport() }
        ink.onStrokeEnded = { editing.strokeEnded() }
        // Sync on this Wi-Fi: paired devices writing on the same page see where this pen is.
        ink.onPen = { x, y, down ->
            val dir = notebookDir?.name
            val page = pageIds.getOrNull(pageIndex)
            if (dir != null && page != null) LanSync.feature(this)?.presence(dir, page, x.toDouble(), y.toDouble(), down)
        }
        editing.restore()
        ink.onAttachmentTap = { editing.openAttachment(it) }
        ink.onPdfTextSelected = { showSelectedPdfText(it) }
        ink.onPdfSelection = { showSelectedPdfText(it) }
        ink.horizontal = prefs.getBoolean("horizontalPages", false)
        ink.onPageTurn = { dir ->
            val next = pageIndex + dir
            if (next in pageIds.indices) { goToPage(next); true } else false
        }
        ink.onChanged = {
            updateHistoryButtons()
            main.removeCallbacks(saveRunnable)
            main.postDelayed(saveRunnable, 400)
            coach.event(Coach.Event.CHANGED)
            pagePanel?.contentChanged()
        }
        coach = Coach(this, prefs, ::coachState)
        coach.importSample = { importSamplePdf() }

        toolbar = Toolbar(this, ink, prefs, toolbarActions())
        val bar = toolbar.build()
        // Top bar above the page, or a side rail (left; right when left-handed).
        val root = LinearLayout(this).apply { orientation = if (toolbar.side) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
        val barParams = if (toolbar.side) LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
        else LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        if (!(toolbar.side && toolbar.leftHanded)) root.addView(bar, barParams)
        // The page draws the stroke in progress itself, exactly as it will be kept. Jetpack Ink
        // (front-buffered, but with its own brush, so the ink changed when the pen lifted) is
        // only used when the preference `jetpackInk` is set.
        val page = android.widget.FrameLayout(this)
        page.addView(ink, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (prefs.getBoolean("jetpackInk", false)) {
            val wet = JetpackWetInk(this)
            ink.wetInk = wet
            page.addView(wet.view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        } else if (Settings.fastInkTools(prefs).isNotEmpty()) {
            // The same stroke on Android's low-latency layer, so the ink keeps up with the pen.
            val fast = runCatching { FastInk(this) }.onFailure { Diagnostics.note("fast ink unavailable") }.getOrNull()
            if (fast != null) {
                ink.frontInk = fast
                ink.fastInkTools = Settings.fastInkTools(prefs)
                page.addView(fast.view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
        }
        // Page navigation floats in the corner under the free hand (the rail carries it on a side bar).
        pageNavView = toolbar.pageNav()
        pageNavView?.let { nav ->
            val edge = if (toolbar.leftHanded) Gravity.END else Gravity.START
            page.addView(nav, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or edge).apply {
                val m = (12 * resources.displayMetrics.density).toInt()
                setMargins(m, m, m, m)
            })
        }
        // Duplicate / delete / more for the selection, one tap away while something is selected.
        val selBar = toolbar.selectionBar(
            duplicate = { doc?.let { d -> ink.select(d.duplicateItems(ink.selection, 24.0, 24.0)); ink.refresh(); ink.onChanged() } },
            delete = { doc?.let { d -> d.deleteItems(ink.selection); ink.select(emptyList()); ink.refresh(); ink.onChanged() } },
            more = { showSelectionActions() },
        )
        page.addView(selBar, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            val m = (12 * resources.displayMetrics.density).toInt()
            setMargins(m, m, m, m)
        })
        ink.onSelectionChanged = { n ->
            val show = n > 0 && !ink.readOnly
            if (show) {
                // At the top of the page; when the selection is up there under it, at the bottom, in the
                // corner away from the page navigation pill.
                val r = ink.selectionOnScreen()
                val lp = selBar.layoutParams as android.widget.FrameLayout.LayoutParams
                val top = r == null || r.top > (96 * dp)
                lp.gravity = if (top) Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    else Gravity.BOTTOM or (if (toolbar.leftHanded) Gravity.START else Gravity.END)
                selBar.layoutParams = lp
            }
            selBar.visibility = if (show) View.VISIBLE else View.GONE
        }
        // Wide screens: the page panel (thumbnails) docked at the left of the page.
        if (!toolbar.side && resources.configuration.screenWidthDp >= 600) {
            val panel = PagePanel(this, object : PagePanel.Host {
                override fun pageIds() = this@MainActivity.pageIds
                override fun current() = pageIndex
                override fun pagePath(id: String) = notebook.pagePath(id)
                override fun openDoc() = doc
                override fun open(index: Int) { if (index != pageIndex) goToPage(index) }
                override fun addPage() = this@MainActivity.addPage()
                override fun pageActions(index: Int) = showPageActions()
                override fun setShown(show: Boolean) = setPagePanelShown(show)
                override fun movePage(from: Int, gap: Int) = movePageTo(from, gap)
                override fun viewRect() = ink.viewRect()
                override fun contentArea() = ink.contentArea()
                override fun isEndless() = ink.isEndless()
                override fun centerOn(x: Float, y: Float) = ink.centerOnPoint(x, y)
            })
            pagePanel = panel
            val content = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            content.addView(panel.view, LinearLayout.LayoutParams(panelWidth, ViewGroup.LayoutParams.MATCH_PARENT))
            // While the panel is hidden, a tab on the page's left edge brings it back.
            page.addView(panel.tab, android.widget.FrameLayout.LayoutParams((32 * dp).toInt(), (56 * dp).toInt(), Gravity.TOP or Gravity.START).apply {
                topMargin = (16 * dp).toInt()
            })
            setPagePanelShown(prefs.getBoolean("pagePanel", true), animate = false)
            content.addView(page, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            root.addView(page, if (toolbar.side) LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                else LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        // Focus mode: only a small pill of tools in the top corner on the free hand's side.
        barView = bar
        val pill = toolbar.focusPill { setFocus(false) }
        pill.visibility = View.GONE
        focusView = pill
        page.addView(pill, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or (if (toolbar.leftHanded) Gravity.END else Gravity.START)).apply {
            val m = (12 * resources.displayMetrics.density).toInt()
            setMargins(m, m, m, m)
        })
        // The quick toolbox: pinned and most used tools in a column on the edge of the page.
        toolbar.quickToolbox(quickStore).attach(page)
        toolbar.onPageChanged = { pagePanel?.refresh() }
        // The zoom, as a percentage of 100% (page units at 1 dp), small at the page's bottom corner away from the hand.
        val scaleLabel = TextView(this).apply {
            textSize = 12f
            typeface = Ui.MEDIUM
            setTextColor(getColor(R.color.kahie_on_surface))
            setPadding((10 * dp).toInt(), (4 * dp).toInt(), (10 * dp).toInt(), (4 * dp).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 12 * dp
                setColor(getColor(R.color.kahie_surface_raised))
                setStroke((1 * dp).toInt(), getColor(R.color.kahie_divider))
            }
            elevation = 2 * dp
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        page.addView(scaleLabel, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or (if (toolbar.leftHanded) Gravity.END else Gravity.START)).apply {
            val m = (12 * dp).toInt()
            setMargins(m, m, m, m)
        })
        ink.onViewChanged = {
            val z = ink.zoomPercent()
            scaleLabel.text = "$z %"
            scaleLabel.contentDescription = getString(R.string.zoom_level, z)
            pagePanel?.viewChanged()
        }
        if (toolbar.side && toolbar.leftHanded) root.addView(bar, barParams)
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        root.setBackgroundColor(getColor(R.color.kahie_surface))
        aids.attach(page)
        // Kahie Extras: laser, curtain and timer float over the page (offered in More only with Extras on).
        presenting = Presenting(this, page).also { it.ink = ink }
        // Pictures dragged in from another app (split screen, a file manager) land on the page, as on the web.
        page.setOnDragListener { _, ev -> onPageDrag(ev) }
        // Tips and tutorial steps float over the bottom of the page (never blocking it).
        coach.attach(page)
        setContentView(root)
        if (prefs.getBoolean("focusMode", false)) setFocus(true, announce = false)

        // Before several notebooks existed, the only notebook lived in `notebook/`.
        val legacy = File(filesDir, "notebook")
        if (legacy.isDirectory && notebooksRoot.list().isNullOrEmpty()) legacy.renameTo(File(notebooksRoot, "nb-0001"))
        purgeOldTrash()
        val current = prefs.getString("notebook", null)?.takeIf { library.isVisible(it) }?.let { File(notebooksRoot, it) }
            ?: libraryFirst() ?: File(notebooksRoot, nextNotebookName())
        openNotebook(current, prefs.getString("pageId", null))
        // First run (P1-37): a blank page with the pen selected, no prompt of any kind.
        val firstRun = !prefs.getBoolean("firstRunDone", false)
        if (firstRun) {
            ink.tool = InkView.Tool.PEN
            prefs.edit().putBoolean("firstRunDone", true).apply()
        }
        updateToolbar()
        Updates.onLaunch(this, prefs, firstRun)
        Modules.onLaunch(this, prefs)
        if (savedInstanceState == null) {
            if (intent?.action == Updates.ACTION_INSTALL_STATUS) Updates.onInstallStatus(this, intent)
            else handleIncoming(intent)
            // A fresh start (not a turn or a restart) lands on Home, not on the notebook that was open last.
            // Not on the first run (a blank page, pen in hand) nor when another app handed over a file.
            val handedOver = intent?.action in setOf(android.content.Intent.ACTION_VIEW, android.content.Intent.ACTION_SEND, Updates.ACTION_INSTALL_STATUS)
            // CI smoke test (a release APK): `--ez noHome true` keeps the old landing on the notebook.
            val noHome = intent.getBooleanExtra("noHome", false)
            if (!firstRun && !handedOver && !noHome) main.post { if (!isFinishing) showNotebooks() }
        }
    }

    override fun onResume() {
        super.onResume()
        LanSync.feature(this)?.start(this, prefs, notebooksRoot, lanEvents)
        // New-version check, at most once a day and only if the user said yes (Settings → Updates).
        Updates.onResume(this, prefs) { yes, no ->
            coach.ask(R.string.update_ask_message, 30_000, R.string.update_ask_yes to yes, R.string.update_ask_no to no)
        }
    }

    override fun onPause() {
        super.onPause()
        LanSync.feature(this)?.stop()
        main.removeCallbacks(saveRunnable)
        saveNow()
        editing.rememberPen()
        pageIds.getOrNull(pageIndex)?.let { prefs.edit().putString("pageId", it).apply() }
        io.execute { runCatching { notebook.save() } }
        backupIfDue()
    }

    override fun onDestroy() {
        stopSync()
        super.onDestroy()
        io.shutdown()
    }

    // ---------- notebooks ----------

    private fun notebookDirs(): List<File> =
        notebooksRoot.listFiles { f -> f.isDirectory }?.sortedBy { it.name } ?: emptyList()

    private var notebookDir: File? = null

    /** `folder`: library folder a new notebook is filed in (P1-01). */
    private fun openNotebook(dir: File, pageId: String? = null, folder: String? = null) {
        if (::notebook.isInitialized) {
            main.removeCallbacks(saveRunnable)
            saveNow()
            val old = notebook
            io.execute { runCatching { old.save() } }
        }
        notebook = try {
            NotebookDoc.open(dir.path, getString(R.string.untitled))
        } catch (e: CoreException) {
            toast(getString(R.string.open_failed, e.message ?: ""))
            NotebookDoc.open(File(notebooksRoot, "recovered-${System.currentTimeMillis()}").path, getString(R.string.untitled))
        }
        prefs.edit().putString("notebook", dir.name).apply()
        notebookDir = dir
        toolbar.setTitle(notebook.title())
        noteOpened(dir, folder)
        PdfPages.reset()
        PdfPages.notebookDir = dir.path
        // A notebook joined with a viewer's code is read-only: pan and zoom only.
        ink.readOnly = share()?.readOnly == true
        if (ink.readOnly) toast(getString(R.string.sync_read_only_notebook))
        restartNotebookSync()
        pageIds = notebook.pageIds()
        pageIndex = -1
        goToPage(pageIds.indexOf(pageId).takeIf { it >= 0 } ?: 0)
    }

    // ---------- library, trash, search (P1-01, P1-02, P1-04, P1-32) ----------

    /** Folders and notebooks of `notebooks/` (`library.db`). */
    private val library by lazy {
        // An unreadable library only loses the folders: set it aside and start a new one.
        runCatching { LibraryDoc.open(notebooksRoot.path) }.getOrElse {
            File(notebooksRoot, "library.db").renameTo(File(notebooksRoot, "library.db.broken-${System.currentTimeMillis()}"))
            LibraryDoc.open(notebooksRoot.path)
        }
    }
    /** Search index, cached in the cache directory (rebuilt if it is cleared). */
    private val searchIndex by lazy { SearchIndex.open(notebooksRoot.path, File(cacheDir, "search-index.json").path) }

    private fun nextNotebookName() =
        "nb-%04d".format((notebookDirs().mapNotNull { it.name.removePrefix("nb-").toIntOrNull() }.maxOrNull() ?: 0) + 1)

    /** The most recently opened notebook not in the trash. */
    private fun libraryFirst(): File? = library.recent().firstNotNullOfOrNull { e -> e.dir?.let { File(notebooksRoot, it) } }

    /** A notebook was opened: record it in the library and purge its pages trashed 30+ days ago. */
    private fun noteOpened(dir: File, folder: String?) {
        runCatching { library.noteOpened(dir.name, notebook.title(), folder) }
        runCatching { notebook.purgeExpired(30u) }
    }

    /** Things in a trash for 30 days are deleted for good (library, and the open notebook's pages). */
    private fun purgeOldTrash() {
        runCatching { library.purgeExpired(30u) }
        Thumbnails.trimDiskCache(this)
    }

    /** The library: all notebooks in folders, with covers (replaces the old notebook list). */
    private fun showNotebooks() {
        saveNow()
        runCatching { library.rescan() }
        notebookDir?.let { library.setNotebookTitle(it.name, notebook.title()) }
        LibraryScreen(this, notebooksRoot, library, object : LibraryScreen.Host {
            override fun currentDir() = notebookDir?.name
            override fun open(dir: File) { if (dir.name != notebookDir?.name) openNotebook(dir) }
            override fun newNotebook(folder: String?) {
                askText(R.string.new_notebook, "") { title ->
                    openNotebook(File(notebooksRoot, nextNotebookName()), folder = folder)
                    setNotebookTitle(title.ifBlank { getString(R.string.untitled) })
                }
            }
            override fun renameNotebook(dir: String, title: String) {
                if (dir == notebookDir?.name) setNotebookTitle(title)
                else runCatching {
                    NotebookDoc.open(File(notebooksRoot, dir).path, "").setTitle(title)
                    library.setNotebookTitle(dir, title)
                }
            }
            override fun deleted(dirs: List<String>) {
                if (notebookDir?.name !in dirs) return
                openNotebook(libraryFirst() ?: File(notebooksRoot, nextNotebookName()))
            }
            override fun importPdf(folder: String?) {
                pdfFolder = folder
                startActivityForResult(
                    android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(android.content.Intent.CATEGORY_OPENABLE)
                        .setType("application/pdf"),
                    REQ_NEW_FROM_PDF,
                )
            }
            override fun newFromTemplate() = newNotebookFromTemplate()
            override fun importKahie() = startImport()
            override fun join() = joinNotebook()
            override fun search() = showSearch()
            override fun export(items: List<LibraryScreen.ExportItem>, name: String) = startLibraryExport(items, name)
            override fun settings(close: () -> Unit) =
                Settings.show(this@MainActivity, prefs, { close(); saveNow(); recreate() }, settingsHooks(close))
            override fun help(close: () -> Unit) =
                Settings.showHelp(this@MainActivity, prefs, { close(); saveNow(); recreate() }, settingsHooks(close))
        }).show()
        io.execute { runCatching { library.refreshTitles() } }
    }

    /** Library folder for the notebook made from the PDF being picked ([REQ_NEW_FROM_PDF]). */
    private var pdfFolder: String? = null

    private fun setNotebookTitle(title: String) {
        notebook.setTitle(title)
        toolbar.setTitle(title)
        notebookDir?.let { library.setNotebookTitle(it.name, title) }
    }

    /** Search the open notebook or all notebooks; a result opens its page and highlights the block. */
    private fun showSearch() {
        saveNow()
        SearchScreen(this, searchIndex, notebookDir?.name, { library.recent().mapNotNull { it.dir } }) { hit ->
            if (hit.notebookDir != notebookDir?.name) openNotebook(File(notebooksRoot, hit.notebookDir), hit.pageId)
            else hit.pageId?.let { id -> pageIds.indexOf(id).takeIf { it >= 0 }?.let { if (it != pageIndex) goToPage(it) } }
            val block = hit.blockId ?: return@SearchScreen
            ink.post {
                ink.reveal(hit.x, hit.y, hit.width, hit.height)
                ink.select(listOf(block))
                // The highlight goes away after a while unless the user started selecting.
                main.postDelayed({ if (ink.tool != InkView.Tool.SELECT && ink.selection == listOf(block)) ink.clearSelection() }, 4000)
            }
        }.show()
    }

    /**
     * *More → Notebook options*: what belongs to the open notebook alone (design pass 2026-12-21,
     * `docs/ux-audit.md`). Exports are in [showShareExport]; ways to start a notebook (template,
     * `.kahie` file, PDF, join) in the library's *New notebook*; language, page scrolling, the sync
     * server and the backup in Settings; adding PDF pages in *Insert*.
     */
    private fun showNotebookActions() {
        val actions = listOf(
            MenuEntry(R.drawable.ic_m_rename, getString(R.string.rename)) { askText(R.string.rename, notebook.title()) { setNotebookTitle(it) } },
            MenuEntry(R.drawable.ic_m_sync_share, getString(R.string.sync_share)) { shareNotebook() },
            MenuEntry(R.drawable.ic_m_template_save, getString(R.string.save_notebook_as_template)) {
                askText(R.string.template_name, notebook.title()) { name ->
                    saveNow()
                    val nb = notebook
                    io.execute {
                        val r = runCatching { nb.save(); Templates.saveNotebook(this, nb, name) }
                        main.post {
                            r.onSuccess { toast(getString(R.string.template_saved)) }
                            r.onFailure { toast(getString(R.string.open_failed, it.message ?: "")) }
                        }
                    }
                }
            },
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.notebook_options)
            .setIconItems(actions)
            .show()
    }

    /**
     * *More → Share and export*: every way to send or save the notebook or the page shown
     * elsewhere, in one list. Before, the notebook's exports were in a menu reached from the
     * library and the page's in the page's own menu.
     */
    private fun showShareExport() {
        val actions = listOf(
            MenuEntry(R.drawable.ic_m_share, getString(R.string.share_pdf)) { sharePdf() },
            MenuEntry(R.drawable.ic_m_export_pdf, getString(R.string.export_pdf)) { startPdfExport() },
            MenuEntry(R.drawable.ic_m_export_pdf, getString(R.string.export_pdf_clean)) { startPdfExport(plain = true) },
            MenuEntry(R.drawable.ic_m_export_pdf, getString(R.string.export_pdf_typeset)) { startTypesetExport() },
            MenuEntry(R.drawable.ic_m_share, getString(R.string.share_png)) { sharePng() },
            MenuEntry(R.drawable.ic_m_png, getString(R.string.export_png)) { startPngExport() },
            MenuEntry(R.drawable.ic_m_png, getString(R.string.export_jpeg)) { startPngExport(jpeg = true) },
            MenuEntry(R.drawable.ic_m_svg, getString(R.string.export_svg)) { startSvgExport() },
            MenuEntry(R.drawable.ic_m_markdown, getString(R.string.export_markdown)) { startDocExport(REQ_EXPORT_MD, "-markdown.zip") },
            MenuEntry(R.drawable.ic_m_latex, getString(R.string.export_latex)) { startDocExport(REQ_EXPORT_TEX, "-latex.zip") },
            MenuEntry(R.drawable.ic_m_export, getString(R.string.export_kahie)) { startExport() },
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.share_export)
            .setIconItems(actions)
            .show()
    }

    // ---------- sync with a self-hosted relay (decision D9) ----------

    private var notebookSync: SyncSession? = null
    private var pageSync: SyncSession? = null

    private fun relayUrl() = prefs.getString("relayUrl", "")!!.trim()
    private fun relayToken() = prefs.getString("relayToken", "")!!
    /** Share code of the current notebook, or null when it is not synced. */
    private fun syncCode(): String? = notebookDir?.let { prefs.getString("sync_${it.name}", null) }
    /** Parsed share code of the current notebook (group, key, read-only), or null. */
    private fun share(): ShareInfo? = syncCode()?.let { parseShareCode(it) }

    private fun syncSettings() {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        val url = android.widget.EditText(this).apply { hint = "wss://relay.example.org"; setText(relayUrl()); setSingleLine() }
        val token = android.widget.EditText(this).apply {
            hint = getString(R.string.sync_token)
            setText(relayToken())
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        box.addView(url)
        box.addView(token)
        AlertDialog.Builder(this)
            .setTitle(R.string.sync_settings)
            .setView(box)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                prefs.edit().putString("relayUrl", url.text.toString().trim()).putString("relayToken", token.text.toString()).apply()
                restartNotebookSync()
                restartPageSync()
            }
            .show()
    }

    /** Turn sync on for this notebook and show the code other devices use to join it. */
    private fun shareNotebook() {
        val dir = notebookDir ?: return
        if (relayUrl().isEmpty()) { syncSettings(); return }
        val existing = syncCode()
        if (existing == null) {
            // First share: let the teacher choose end-to-end encryption (default).
            AlertDialog.Builder(this)
                .setTitle(R.string.sync_encrypt_title)
                .setMessage(R.string.sync_encrypt_message)
                .setPositiveButton(R.string.sync_encrypt_yes) { _, _ -> startSharing(dir, true) }
                .setNegativeButton(R.string.sync_encrypt_no) { _, _ -> startSharing(dir, false) }
                .show()
            return
        }
        showShareCodes(existing)
    }

    private fun startSharing(dir: File, encrypted: Boolean) {
        val code = newShareCode(encrypted)
        prefs.edit().putString("sync_${dir.name}", code).apply()
        restartNotebookSync()
        restartPageSync()
        showShareCodes(code)
    }

    private fun showShareCodes(code: String) {
        val info = parseShareCode(code)
        val codes = when {
            info == null -> getString(R.string.sync_code_is, code)
            info.readOnly -> getString(R.string.sync_read_only_notebook)
            info.readOnlyCode != null -> getString(R.string.sync_codes_are, code, info.readOnlyCode)
            else -> getString(R.string.sync_code_is, code)
        }
        val note = getString(if (info?.encrypted == true) R.string.sync_encrypted_note else R.string.sync_not_encrypted_note)
        val message = "$codes\n\n$note"
        val box = TextView(this).apply {
            text = message
            setTextIsSelectable(true)
            val pad = (20 * dp).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.sync_share)
            .setView(box)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun joinNotebook() {
        if (relayUrl().isEmpty()) { syncSettings(); return }
        askText(R.string.sync_join, "") { code ->
            if (parseShareCode(code) == null) { toast(getString(R.string.sync_bad_code)); return@askText }
            val next = (notebookDirs().mapNotNull { it.name.removePrefix("nb-").toIntOrNull() }.maxOrNull() ?: 0) + 1
            val dir = File(notebooksRoot, "nb-%04d".format(next))
            NotebookDoc.join(dir.path).save()
            prefs.edit().putString("sync_${dir.name}", code).apply()
            openNotebook(dir)
        }
    }

    private val syncListenerFor: (Boolean) -> SyncListener = { isNotebook ->
        object : SyncListener {
            override fun onRemoteChange() {
                main.post {
                    if (isNotebook) {
                        val current = pageIds.getOrNull(pageIndex)
                        pageIds = notebook.pageIds()
                        syncOtherPages()
                        when {
                            pageIndex < 0 || current == null -> goToPage(0)
                            current in pageIds -> pageIndex = pageIds.indexOf(current)
                            else -> goToPage(pageIndex.coerceAtMost(pageIds.size - 1))
                        }
                        if (pageIndex >= 0) pageLabel.text = getString(R.string.page_count, pageIndex + 1, pageIds.size)
                    } else {
                        ink.refresh()
                        updateHistoryButtons()
                    }
                }
            }
            override fun onStatus(status: SyncStatus) {
                if (isNotebook) return
                main.post {
                    val dot = syncDot ?: return@post
                    dot.visibility = View.VISIBLE
                    when (status) {
                        is SyncStatus.Online -> {
                            syncState = null
                            dot.setTextColor(getColor(R.color.kahie_ok))
                            dot.stateDescription = getString(R.string.sync_online)
                        }
                        is SyncStatus.Connecting -> {
                            dot.setTextColor(getColor(R.color.kahie_pending))
                            dot.stateDescription = getString(R.string.sync_connecting)
                        }
                        is SyncStatus.Offline -> {
                            syncState = getString(R.string.sync_offline, status.detail)
                            dot.setTextColor(getColor(R.color.kahie_error))
                            dot.stateDescription = syncState
                        }
                    }
                }
            }
        }
    }

    /** Last sync error, shown in the sync dialog; null when online. */
    private var syncState: String? = null

    private fun restartNotebookSync() {
        notebookSync?.stop(); notebookSync = null
        val s = share() ?: return hideSyncDot()
        if (relayUrl().isEmpty()) return
        notebookSync = SyncSession.startNotebook(notebook, relayUrl(), relayToken(), s.group, s.key, syncListenerFor(true))
        syncOtherPages()
    }

    private val backgroundSync = java.util.concurrent.atomic.AtomicBoolean(false)
    private val periodicSync = Runnable { syncOtherPages() }

    /** One-shot sync of every page except the open one (which syncs live). */
    private fun syncOtherPages() {
        main.removeCallbacks(periodicSync)
        val s = share() ?: return
        val url = relayUrl()
        if (url.isEmpty() || !backgroundSync.compareAndSet(false, true)) return
        val token = relayToken()
        val open = pageIds.getOrNull(pageIndex)
        // Plus the notebook's asset store (PDFs kept once per notebook, sync id "assets").
        val targets = pageIds.filter { it != open }.map { it to notebook.pagePath(it) } + ("assets" to notebook.pagePath("assets"))
        Thread {
            try {
                for ((id, path) in targets) {
                    val n = runCatching { syncPageOnce(PageDoc.open(path), url, token, "${s.group}-$id", s.key, 1500u) }.getOrDefault(0u)
                    // The user may have opened this page meanwhile: reload it to show what arrived.
                    if (n > 0u) main.post {
                        if (id == "assets") { PdfPages.reset(); ink.invalidate() }
                        else if (pageIds.getOrNull(pageIndex) == id) goToPage(pageIndex)
                    }
                }
            } finally {
                backgroundSync.set(false)
                main.postDelayed(periodicSync, 5 * 60_000L)
            }
        }.apply { name = "kahie-sync-pages"; isDaemon = true }.start()
    }

    private fun restartPageSync() {
        pageSync?.stop(); pageSync = null
        val s = share() ?: return
        val d = doc ?: return
        val pageId = pageIds.getOrNull(pageIndex) ?: return
        if (relayUrl().isEmpty()) return
        pageSync = SyncSession.start(d, relayUrl(), relayToken(), "${s.group}-$pageId", s.key, syncListenerFor(false))
    }

    private fun hideSyncDot() {
        syncDot?.visibility = View.GONE
    }

    private fun stopSync() {
        main.removeCallbacks(periodicSync)
        notebookSync?.stop(); notebookSync = null
        pageSync?.stop(); pageSync = null
    }

    // ---------- sync on this Wi-Fi (optional module, docs/local-sync.md) ----------

    private fun lanSyncSettings() {
        val f = LanSync.feature(this) ?: return Modules.offer(this, Modules.LOCAL_SYNC)
        f.showSettings(this, prefs, notebooksRoot, lanEvents)
    }

    /** The open notebook's outline changed on another device: show its pages as they are now. */
    private fun outlineArrived() {
        val current = pageIds.getOrNull(pageIndex)
        pageIds = notebook.pageIds()
        when {
            pageIds.isEmpty() -> return
            pageIndex < 0 || current == null -> goToPage(0)
            current in pageIds -> pageIndex = pageIds.indexOf(current)
            else -> goToPage(pageIndex.coerceAtMost(pageIds.size - 1))
        }
        if (pageIndex >= 0) pageLabel.text = getString(R.string.page_count, pageIndex + 1, pageIds.size)
        toolbar.setTitle(notebook.title())
    }

    private val lanEvents = object : LanSyncEvents {
        override fun changed(dir: String, pageId: String?) {
            if (dir != notebookDir?.name) return
            // The open notebook and page are the same objects the sync merged into: redraw.
            if (pageId == null) outlineArrived()
            else if (pageId == "assets") { PdfPages.reset(); ink.invalidate() }
            else if (pageIds.getOrNull(pageIndex) == pageId) { ink.refresh(); updateHistoryButtons() }
        }

        override fun newNotebook(dir: String, folder: List<String>) {
            runCatching {
                library.rescan()
                // File it in the folder of the same name as on the other device (made if missing).
                var parent: String? = null
                for (title in folder) {
                    parent = library.list(parent).firstOrNull { it.kind == LibraryKind.FOLDER && it.title == title }?.node
                        ?: library.addFolder(parent, title) ?: break
                }
                if (parent != null) library.nodeOf(dir)?.let { library.moveTo(it, parent) }
                library.refreshTitles()
            }
            val title = runCatching { library.list(null) + library.folders().flatMap { library.list(it.node) } }
                .getOrDefault(emptyList()).firstOrNull { it.dir == dir }?.title
            if (!title.isNullOrBlank()) toast(getString(R.string.lan_new_notebook, title))
        }

        override fun presence(dir: String, pageId: String, device: String, name: String, x: Double, y: Double, active: Boolean) {
            if (dir == notebookDir?.name && pageIds.getOrNull(pageIndex) == pageId) ink.showRemotePen(device, name, x.toFloat(), y.toFloat(), active)
        }

        override fun relayGroup(dir: String): String? = prefs.getString("sync_$dir", null)?.let { parseShareCode(it)?.group }
    }

    // ---------- .kahie export / import (system file picker) ----------

    private fun startExport() {
        saveNow()
        val name = notebook.title().ifBlank { getString(R.string.untitled) }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val intent = android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(android.content.Intent.CATEGORY_OPENABLE)
            .setType("application/octet-stream")
            .putExtra(android.content.Intent.EXTRA_TITLE, "$name.kahie")
        startActivityForResult(intent, REQ_EXPORT)
    }

    /** The notebooks the library asked to export, until the file is chosen ([REQ_EXPORT_MANY]). */
    private var pendingExport: List<LibraryScreen.ExportItem> = emptyList()

    /**
     * Export notebooks picked in the library: a lone notebook as `<title>.kahie`, anything else as
     * a ZIP of `.kahie` files in the folders they were filed in (system file picker).
     */
    private fun startLibraryExport(items: List<LibraryScreen.ExportItem>, name: String) {
        saveNow()
        pendingExport = items
        val single = items.size == 1
        val file = name.ifBlank { getString(R.string.untitled) }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val intent = android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(android.content.Intent.CATEGORY_OPENABLE)
            .setType(if (single) "application/octet-stream" else "application/zip")
            .putExtra(android.content.Intent.EXTRA_TITLE, if (single) "$file.kahie" else "$file.zip")
        startActivityForResult(intent, REQ_EXPORT_MANY)
    }

    private fun exportMany(uri: android.net.Uri) {
        val items = pendingExport
        pendingExport = emptyList()
        io.execute {
            val tmp = File(cacheDir, "transfer.kahie")
            val result = runCatching {
                if (items.size == 1) {
                    exportKahie(File(notebooksRoot, items[0].dir).path, tmp.path)
                    contentResolver.openOutputStream(uri)!!.use { out -> tmp.inputStream().use { it.copyTo(out) } }
                } else {
                    val clean = { t: String -> t.ifBlank { getString(R.string.untitled) }.replace(Regex("[\\\\/:*?\"<>|]"), "_") }
                    val used = HashSet<String>()
                    java.util.zip.ZipOutputStream(contentResolver.openOutputStream(uri)!!).use { zip ->
                        zip.setLevel(java.util.zip.Deflater.NO_COMPRESSION) // .kahie files are compressed already
                        for (item in items) {
                            exportKahie(File(notebooksRoot, item.dir).path, tmp.path)
                            val base = (item.folders.map(clean) + clean(item.title)).joinToString("/")
                            var path = "$base.kahie"
                            var n = 2
                            while (!used.add(path.lowercase())) path = "$base (${n++}).kahie"
                            zip.putNextEntry(java.util.zip.ZipEntry(path))
                            tmp.inputStream().use { inp -> inp.copyTo(zip) }
                            zip.closeEntry()
                        }
                    }
                }
            }
            tmp.delete()
            main.post {
                result.onSuccess { toast(resources.getQuantityString(R.plurals.exported_many, items.size, items.size)) }
                    .onFailure { toast(getString(R.string.transfer_failed, it.message ?: "")) }
            }
        }
    }

    /** Pages (0-based indices) chosen for the PDF being exported; null for all (P1-33). */
    private var pdfPages: List<Int>? = null

    /** The PDF made by Typst, ready in the cache until the writer picks where to save it. */
    private val typesetFile get() = File(cacheDir, "typeset-export.pdf")

    /** Exports the notebook as a document laid out by Typst (module "Typeset PDF"): offers the module when it is missing. */
    private fun startTypesetExport() {
        if (!TypesetPdf.available(this)) { Modules.offer(this, Modules.TYPESET); return }
        saveNow()
        toast(getString(R.string.typeset_working))
        val nb = notebook
        val currentId = pageIds.getOrNull(pageIndex)
        val open = { id: String -> if (id == currentId && doc != null) doc!! else PageDoc.open(nb.pagePath(id)) }
        val name = nb.title().ifBlank { getString(R.string.untitled) }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        io.execute {
            val zip = File(cacheDir, "typeset-export.zip")
            val dir = File(cacheDir, "typeset-export")
            val error = runCatching {
                zip.outputStream().use { DocExport.write(nb, uniffi.nb_ffi.DocFormat.MARKDOWN, open, it) }
                dir.deleteRecursively()
                TypesetPdf.unzip(zip, dir)
                TypesetPdf.make(this, dir, typesetFile)
            }.getOrElse { it.message ?: it.javaClass.simpleName }
            zip.delete()
            dir.deleteRecursively()
            main.post {
                if (error != null) { toast(getString(R.string.transfer_failed, error)); return@post }
                val intent = android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(android.content.Intent.CATEGORY_OPENABLE)
                    .setType("application/pdf")
                    .putExtra(android.content.Intent.EXTRA_TITLE, "$name.pdf")
                startActivityForResult(intent, REQ_EXPORT_TYPESET)
            }
        }
    }

    private fun saveTypeset(uri: android.net.Uri) {
        val result = runCatching { contentResolver.openOutputStream(uri)!!.use { out -> typesetFile.inputStream().use { it.copyTo(out) } } }
        typesetFile.delete()
        result.onSuccess { toast(getString(R.string.exported)) }
            .onFailure { toast(getString(R.string.transfer_failed, it.message ?: "")) }
    }

    /** The PDF being exported has no paper pattern or colour: converted text and formulas on white, with the handwriting that stayed. */
    private var pdfPlain = false

    private fun startPdfExport(plain: Boolean = false) {
        saveNow()
        pdfPlain = plain
        choosePdfPages { pages ->
            pdfPages = pages
            val name = notebook.title().ifBlank { getString(R.string.untitled) }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val suffix = if (pages == null) "" else if (pages.size == 1) "-${pages[0] + 1}" else "-${pages.first() + 1}-${pages.last() + 1}"
            val intent = android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(android.content.Intent.CATEGORY_OPENABLE)
                .setType("application/pdf")
                .putExtra(android.content.Intent.EXTRA_TITLE, "$name$suffix.pdf")
            startActivityForResult(intent, REQ_EXPORT_PDF)
        }
    }

    /** All pages, the open page, or a range typed like "1-3, 5" (parsed in the core). */
    private fun choosePdfPages(onChosen: (List<Int>?) -> Unit) {
        val choices = listOf(
            MenuEntry(R.drawable.ic_m_pages_all, getString(R.string.pdf_all_pages, pageIds.size)),
            MenuEntry(R.drawable.ic_m_page, getString(R.string.pdf_current_page, pageIndex + 1)),
            MenuEntry(R.drawable.ic_m_page_range, getString(R.string.pdf_page_range)),
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.export_pdf)
            .setAdapter(IconMenu.adapter(this, choices)) { _, which ->
                when (which) {
                    0 -> onChosen(null)
                    1 -> onChosen(listOf(pageIndex))
                    else -> askText(R.string.pdf_page_range, "1-${pageIds.size}") { text ->
                        val pages = parsePageRange(text, pageIds.size.toUInt())
                        if (pages == null) toast(getString(R.string.pdf_bad_range, pageIds.size))
                        else onChosen(pages.map { it.toInt() })
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Markdown or LaTeX of the notebook with its pictures, as a ZIP (E2.12). */
    private fun startDocExport(req: Int, suffix: String) {
        saveNow()
        val name = notebook.title().ifBlank { getString(R.string.untitled) }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val intent = android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(android.content.Intent.CATEGORY_OPENABLE)
            .setType("application/zip")
            .putExtra(android.content.Intent.EXTRA_TITLE, "$name$suffix")
        startActivityForResult(intent, req)
    }

    private fun exportDocument(uri: android.net.Uri, format: uniffi.nb_ffi.DocFormat) {
        val nb = notebook
        val currentId = pageIds.getOrNull(pageIndex)
        val open = { id: String -> if (id == currentId && doc != null) doc!! else PageDoc.open(nb.pagePath(id)) }
        val result = runCatching { contentResolver.openOutputStream(uri)!!.use { DocExport.write(nb, format, open, it) } }
        result.onSuccess { toast(getString(R.string.exported)) }
            .onFailure { toast(getString(R.string.transfer_failed, it.message ?: "")) }
    }

    private fun exportPdf(uri: android.net.Uri) {
        val plain = pdfPlain
        pdfPlain = false
        exportPdf({ contentResolver.openOutputStream(uri)!! }, pdfPages, plain = plain) { toast(getString(R.string.exported)) }
    }

    /**
     * Vector PDF of every page (or of the pages `only`), each at its size, after all formulas are
     * rendered. An imported PDF page goes under its page's writing as the original page itself
     * (sharp text, small file, fast on big PDFs), put in by the core ([pdfAddUnderlays]); if that
     * fails, the export is made again with the PDF pages drawn as pictures (`raster`).
     */
    private fun exportPdf(open: () -> java.io.OutputStream, only: List<Int>? = null, raster: Boolean = false, plain: Boolean = false, done: () -> Unit) {
        val renderer = mathRenderer
        val currentId = pageIds.getOrNull(pageIndex)
        val ids = only?.mapNotNull { pageIds.getOrNull(it) } ?: pageIds
        val pages = ids.map { id -> if (id == currentId && doc != null) doc!! else PageDoc.open(notebook.pagePath(id)) }
        val requests = pages.flatMap { PageRenderer.mathRequests(it) }.distinct()
        var remaining = requests.size
        val dir = notebookDir?.path
        fun write() {
            val pdf = android.graphics.pdf.PdfDocument()
            val underlays = ArrayList<uniffi.nb_ffi.PdfUnderlay>()
            pages.forEachIndexed { i, p ->
                // Page units are 1/96 in; PDF points are 1/72 in.
                val area = PageRenderer.exportArea(p) // the paper, or an infinite canvas's content
                val w = (area.width() * 0.75f).toInt().coerceAtLeast(1)
                val h = (area.height() * 0.75f).toInt().coerceAtLeast(1)
                val src = p.pdfSource()
                val under = if (raster || src == null || p.isInfinite() || dir == null) null else uniffi.nb_ffi.pdfFile(dir, src.asset)
                if (under != null) {
                    underlays += uniffi.nb_ffi.PdfUnderlay(i.toUInt(), under, src!!.pageIndex, 0.0, 0.0, w.toDouble(), h.toDouble())
                }
                val page = pdf.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(w, h, i + 1).create())
                page.canvas.scale(w / area.width(), h / area.height())
                page.canvas.translate(-area.left, -area.top)
                PageRenderer.drawPage(page.canvas, p, renderer, paper = !plain, pdfUnder = under != null)
                pdf.finishPage(page)
            }
            io.execute {
                val drawing = File(cacheDir, "export-drawing.pdf")
                val annotated = File(cacheDir, "export-annotated.pdf")
                var fallback = false
                val result = runCatching {
                    if (underlays.isEmpty()) {
                        open().use { pdf.writeTo(it) }
                    } else {
                        drawing.outputStream().use { pdf.writeTo(it) }
                        try {
                            uniffi.nb_ffi.pdfAddUnderlays(drawing.path, annotated.path, underlays)
                            annotated.inputStream().use { input -> open().use { input.copyTo(it) } }
                            // The smoke test (smoke.sh) looks for this line.
                            android.util.Log.i("Kahie", "PDF export: ${underlays.size} of ${pages.size} pages kept as the original PDF")
                        } catch (e: uniffi.nb_ffi.CoreException) {
                            android.util.Log.w("Kahie", "PDF export: pages as pictures instead", e)
                            fallback = true
                        }
                    }
                }
                pdf.close()
                drawing.delete()
                annotated.delete()
                main.post {
                    if (fallback) { exportPdf(open, only, raster = true, plain = plain, done = done); return@post }
                    result.onSuccess { done() }
                        .onFailure { toast(getString(R.string.transfer_failed, it.message ?: "")) }
                }
            }
        }
        if (renderer == null || remaining == 0) { write(); return }
        toast(getString(R.string.preparing_export))
        for ((latex, size, color) in requests) {
            renderer.request(latex, size, color) { if (--remaining == 0) write() }
        }
    }

    // ---------- local backup (P1-27) ----------

    private fun showBackup() {
        val last = prefs.getLong("lastBackup", 0)
        val msg = if (last == 0L) getString(R.string.backup_never)
        else getString(R.string.backup_last, android.text.format.DateUtils.getRelativeTimeSpanString(last))
        AlertDialog.Builder(this)
            .setTitle(R.string.backup)
            .setMessage(msg)
            .setPositiveButton(R.string.backup_now) { _, _ -> runBackup(quiet = false) }
            .setNeutralButton(R.string.backup_restore) { _, _ -> restoreFromBackup() }
            .setNegativeButton(R.string.more) { _, _ ->
                AlertDialog.Builder(this)
                    .setIconItems(listOf(
                        MenuEntry(R.drawable.ic_m_folder_settings, getString(R.string.backup_folder)) { chooseBackupFolder() },
                        MenuEntry(R.drawable.ic_m_off, getString(R.string.backup_off)) { prefs.edit().remove("backupTree").apply() },
                    ))
                    .show()
            }
            .show()
    }

    /**
     * Restore a notebook from the backup folder (P1-27): list the `.kahie` copies there, and
     * import the chosen one as a new notebook (the current notebooks are left untouched).
     */
    private fun restoreFromBackup() {
        val tree = prefs.getString("backupTree", null)?.let { android.net.Uri.parse(it) } ?: return chooseBackupFolder()
        io.execute {
            val found = runCatching {
                val children = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(
                    tree, android.provider.DocumentsContract.getTreeDocumentId(tree),
                )
                val out = ArrayList<Triple<String, Long, android.net.Uri>>()
                contentResolver.query(children, arrayOf(
                    android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                ), null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val name = c.getString(1) ?: continue
                        if (!name.endsWith(".kahie")) continue
                        out += Triple(name, c.getLong(2), android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)))
                    }
                }
                out.sortedByDescending { it.second }
            }
            main.post {
                found.onFailure { toast(getString(R.string.transfer_failed, it.message ?: "")) }
                val files = found.getOrNull() ?: return@post
                if (files.isEmpty()) { toast(getString(R.string.backup_none)); return@post }
                val labels = files.map { (name, time, _) ->
                    val date = android.text.format.DateUtils.formatDateTime(
                        this, time, android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_SHOW_TIME,
                    )
                    "${name.removeSuffix(".kahie")}\n$date"
                }
                AlertDialog.Builder(this)
                    .setTitle(R.string.backup_restore)
                    .setAdapter(IconMenu.adapter(this, labels.map { MenuEntry(R.drawable.ic_m_backup, it) })) { _, which ->
                        val (name, _, uri) = files[which]
                        AlertDialog.Builder(this)
                            .setMessage(getString(R.string.backup_restore_confirm, name.removeSuffix(".kahie")))
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton(R.string.backup_restore) { _, _ -> importKahieUri(uri) }
                            .show()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }

    private fun chooseBackupFolder() {
        startActivityForResult(android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_BACKUP_DIR)
    }

    private fun backupIfDue() {
        if (prefs.getString("backupTree", null) == null) return
        if (System.currentTimeMillis() - prefs.getLong("lastBackup", 0) >= BACKUP_EVERY_MS) runBackup(quiet = true)
    }

    private val backingUp = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Copy every notebook as `<title> (<folder>).kahie` into the chosen folder, replacing the
     * previous copy. Each file is written under a temporary name and checked (it must import)
     * before it replaces the old one, so a failed backup never destroys the last good one.
     */
    private fun runBackup(quiet: Boolean) {
        val tree = prefs.getString("backupTree", null)?.let { android.net.Uri.parse(it) } ?: return
        if (!backingUp.compareAndSet(false, true)) return
        val items = notebookDirs().map { d ->
            val title = if (d.name == notebookDir?.name) notebook.title() else runCatching { NotebookDoc.open(d.path, "").title() }.getOrDefault("")
            d to (title.ifBlank { getString(R.string.untitled) }.replace(Regex("[\\\\/:*?\"<>|]"), "_") + " (${d.name}).kahie")
        }
        io.execute {
            val result = runCatching {
                val cr = contentResolver
                val parent = android.provider.DocumentsContract.buildDocumentUriUsingTree(
                    tree, android.provider.DocumentsContract.getTreeDocumentId(tree),
                )
                val existing = HashMap<String, android.net.Uri>()
                val children = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(
                    tree, android.provider.DocumentsContract.getDocumentId(parent),
                )
                cr.query(children, arrayOf(
                    android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                ), null, null, null)?.use { c ->
                    while (c.moveToNext()) existing[c.getString(1)] = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                }
                val tmp = File(cacheDir, "backup.kahie")
                val check = File(cacheDir, "backup-check")
                for ((dir, name) in items) {
                    exportKahie(dir.path, tmp.path)
                    check.deleteRecursively(); check.mkdirs()
                    importKahie(tmp.path, check.path) // integrity check: the file must import
                    val partName = "$name.part"
                    existing[partName]?.let { android.provider.DocumentsContract.deleteDocument(cr, it) }
                    val part = android.provider.DocumentsContract.createDocument(cr, parent, "application/octet-stream", partName)
                        ?: error("cannot create $partName")
                    cr.openOutputStream(part)!!.use { out -> tmp.inputStream().use { it.copyTo(out) } }
                    existing[name]?.let { android.provider.DocumentsContract.deleteDocument(cr, it) }
                    android.provider.DocumentsContract.renameDocument(cr, part, name)
                }
                tmp.delete(); check.deleteRecursively()
                items.size
            }
            backingUp.set(false)
            main.post {
                result.onSuccess { n ->
                    prefs.edit().putLong("lastBackup", System.currentTimeMillis()).apply()
                    if (!quiet) toast(resources.getQuantityString(R.plurals.backed_up, n, n))
                }.onFailure { toast(getString(R.string.backup_failed, it.message ?: "")) }
            }
        }
    }

    private fun reportProblem() {
        runCatching { Diagnostics.share(this) }.onFailure { toast(getString(R.string.report_failed)) }
    }

    // ---------- share sheet and "open with" (P1-36) ----------

    private fun fileName(ext: String, suffix: String = "") =
        notebook.title().ifBlank { getString(R.string.untitled) }.replace(Regex("[\\\\/:*?\"<>|]"), "_") + suffix + "." + ext

    private fun shareFile(file: File, mime: String) {
        val send = android.content.Intent(android.content.Intent.ACTION_SEND)
            .setType(mime)
            .putExtra(android.content.Intent.EXTRA_STREAM, ShareProvider.uriFor(file))
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(android.content.Intent.createChooser(send, file.name))
    }

    private fun sharePdf() {
        saveNow()
        val dir = ShareProvider.dir(this)
        dir.listFiles()?.forEach { it.delete() }
        val f = File(dir, fileName("pdf"))
        exportPdf({ f.outputStream() }) { shareFile(f, "application/pdf") }
    }

    private fun sharePng() {
        val dir = ShareProvider.dir(this)
        dir.listFiles()?.forEach { it.delete() }
        val f = File(dir, fileName("png", "-${pageIndex + 1}"))
        exportPng({ f.outputStream() }) { shareFile(f, "image/png") }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (intent.action == Updates.ACTION_INSTALL_STATUS) Updates.onInstallStatus(this, intent)
        else handleIncoming(intent)
    }

    /** A PDF or .kahie opened with / shared to Kahie: import it as a new notebook. */
    private fun handleIncoming(intent: android.content.Intent?) {
        val i = intent ?: return
        val uri: android.net.Uri = when (i.action) {
            android.content.Intent.ACTION_VIEW -> i.data
            @Suppress("DEPRECATION")
            android.content.Intent.ACTION_SEND -> i.getParcelableExtra(android.content.Intent.EXTRA_STREAM)
            else -> null
        } ?: return
        setIntent(android.content.Intent()) // handle once, not again after rotation
        val mime = i.type ?: contentResolver.getType(uri) ?: ""
        if (mime == "application/pdf" || uri.path.orEmpty().endsWith(".pdf", ignoreCase = true)) {
            newNotebookFromPdf(uri)
        } else {
            importKahieUri(uri)
        }
    }

    /**
     * A new notebook (in library folder `folder`) holding the PDF at `uri`, one page per PDF
     * page, named after the file: open it and write on it.
     */
    private fun newNotebookFromPdf(uri: android.net.Uri, folder: String? = null) {
        val name = displayName(uri)?.substringBeforeLast('.')?.ifBlank { null } ?: getString(R.string.untitled)
        openNotebook(File(notebooksRoot, nextNotebookName()), folder = folder)
        setNotebookTitle(name)
        // The new notebook's first page is blank: drop it once the PDF pages are in.
        val blank = notebook.outline().firstOrNull()?.node
        importPdf(uri) {
            if (blank != null && pageIds.size > 1) {
                notebook.deleteNode(blank)
                pageIds = notebook.pageIds()
                goToPage(0)
            }
        }
    }

    private fun displayName(uri: android.net.Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment

    private fun importKahieUri(uri: android.net.Uri) {
        io.execute {
            val tmp = File(cacheDir, "transfer.kahie")
            val result = runCatching {
                contentResolver.openInputStream(uri)!!.use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
                File(importKahie(tmp.path, notebooksRoot.path))
            }
            tmp.delete()
            main.post {
                result.onSuccess { openNotebook(it); toast(getString(R.string.imported)) }
                    .onFailure { toast(getString(R.string.transfer_failed, it.message ?: "")) }
            }
        }
    }

    private fun startSvgExport() {
        val intent = android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(android.content.Intent.CATEGORY_OPENABLE)
            .setType("image/svg+xml")
            .putExtra(android.content.Intent.EXTRA_TITLE, fileName("svg", "-${pageIndex + 1}"))
        startActivityForResult(intent, REQ_EXPORT_SVG)
    }

    /** The current page as SVG (P1-34), after its formulas are rendered. */
    private fun exportSvg(uri: android.net.Uri) {
        val d = doc ?: return
        val renderer = mathRenderer
        val requests = PageRenderer.mathRequests(d).distinct()
        var remaining = requests.size
        fun write() {
            val svg = SvgExport.page(d, renderer)
            io.execute {
                val result = runCatching { contentResolver.openOutputStream(uri)!!.use { it.write(svg.toByteArray()) } }
                main.post {
                    result.onSuccess { toast(getString(R.string.exported)) }
                        .onFailure { toast(getString(R.string.transfer_failed, it.message ?: "")) }
                }
            }
        }
        if (renderer == null || remaining == 0) { write(); return }
        for ((latex, size, color) in requests) renderer.request(latex, size, color) { if (--remaining == 0) write() }
    }

    private fun startPngExport(jpeg: Boolean = false) {
        val name = notebook.title().ifBlank { getString(R.string.untitled) }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val intent = android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(android.content.Intent.CATEGORY_OPENABLE)
            .setType(if (jpeg) "image/jpeg" else "image/png")
            .putExtra(android.content.Intent.EXTRA_TITLE, "$name-${pageIndex + 1}." + if (jpeg) "jpg" else "png")
        startActivityForResult(intent, if (jpeg) REQ_EXPORT_JPG else REQ_EXPORT_PNG)
    }

    private fun exportPng(uri: android.net.Uri, jpeg: Boolean = false) =
        exportPng({ contentResolver.openOutputStream(uri)!! }, jpeg) { toast(getString(R.string.exported)) }

    /** The current page as a PNG at 2× (1588 × 2246 px for A4), after its formulas are rendered. */
    private fun exportPng(open: () -> java.io.OutputStream, jpeg: Boolean = false, done: () -> Unit) {
        val d = doc ?: return
        val renderer = mathRenderer
        val requests = PageRenderer.mathRequests(d).distinct()
        var remaining = requests.size
        fun write() {
            val area = PageRenderer.exportArea(d) // the paper, or an infinite canvas's content
            // 2×, but at most 8 000 px on a side (a large infinite canvas).
            val scale = minOf(2f, 8000f / maxOf(area.width(), area.height()))
            val bmp = android.graphics.Bitmap.createBitmap(
                (area.width() * scale).toInt().coerceAtLeast(1), (area.height() * scale).toInt().coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888,
            )
            val c = android.graphics.Canvas(bmp)
            c.scale(scale, scale)
            c.translate(-area.left, -area.top)
            PageRenderer.drawPage(c, d, renderer)
            io.execute {
                val result = runCatching {
                    open().use { if (jpeg) bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) else bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                }
                bmp.recycle()
                main.post {
                    result.onSuccess { done() }
                        .onFailure { toast(getString(R.string.transfer_failed, it.message ?: "")) }
                }
            }
        }
        if (renderer == null || remaining == 0) { write(); return }
        for ((latex, size, color) in requests) renderer.request(latex, size, color) { if (--remaining == 0) write() }
    }

    /** Place the picture at `uri` on the page (raster formats, SVG, TIFF; see [EditingUi.insertImage]). */
    private fun insertImage(uri: android.net.Uri) = editing.insertImage(uri)

    private fun startPdfImport() {
        val intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(android.content.Intent.CATEGORY_OPENABLE)
            .setType("application/pdf")
        startActivityForResult(intent, REQ_IMPORT_PDF)
    }

    /**
     * Each PDF page becomes a new page, after the page shown, showing that PDF page under its
     * content (annotate on top). The PDF is kept once per notebook and rendered on demand
     * ([PdfPages], P1-21); the core also stores each page's text layer (P1-23).
     */
    private fun importPdf(uri: android.net.Uri, onDone: () -> Unit = {}) {
        saveNow()
        toast(getString(R.string.importing_pdf))
        val after = pageIds.getOrNull(pageIndex) ?: pageIds.lastOrNull()
        val nb = notebook
        io.execute {
            val tmp = File(cacheDir, "import.pdf")
            val result = runCatching {
                contentResolver.openInputStream(uri)!!.use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
                // Page sizes as Android's renderer sees them (it draws the pages).
                val sizes = PdfPages.pageSizes(tmp.path).map { (w, h) -> PdfPageSize(w.toDouble(), h.toDouble()) }
                // First page alone, shown at once (P1-21: ≤ 2 s even for 300 pages)…
                val first = pdfImport(nb, after, tmp.path, sizes.take(1), 0u).firstOrNull()
                main.post {
                    pageIds = notebook.pageIds()
                    first?.let { goToPage(pageIds.indexOf(it)) }
                }
                // …then the other pages after it, while the user can already write.
                if (first != null && sizes.size > 1) pdfImport(nb, first, tmp.path, sizes.drop(1), 1u)
                first
            }
            tmp.delete()
            main.post {
                result.onSuccess {
                    pageIds = notebook.pageIds()
                    if (pageIndex >= 0) pageLabel.text = getString(R.string.page_count, pageIndex + 1, pageIds.size)
                    toast(getString(R.string.imported))
                    coach.event(Coach.Event.PDF_IMPORTED)
                    onDone()
                }.onFailure { toast(getString(R.string.transfer_failed, it.message ?: "")) }
            }
        }
    }

    /** The text of the PDF page under this page, selectable, with Copy all (P1-23). */
    private fun showPdfText() {
        val d = doc ?: return
        if (d.pdfSource() == null) { toast(getString(R.string.pdf_text_none)); return }
        val text = d.pdfText()
        val box = TextView(this).apply {
            this.text = text.ifEmpty { getString(R.string.pdf_text_empty) }
            setTextIsSelectable(true)
            textSize = 15f
            val pad = (20 * dp).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        val scroll = android.widget.ScrollView(this).apply { addView(box) }
        AlertDialog.Builder(this)
            .setTitle(R.string.pdf_text)
            .setView(scroll)
            .setPositiveButton(R.string.copy_all) { _, _ ->
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newPlainText(getString(R.string.pdf_text), text))
                toast(getString(R.string.copied))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        coach.event(Coach.Event.PDF_TEXT_OPENED)
    }

    private fun startImport() {
        val intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(android.content.Intent.CATEGORY_OPENABLE)
            .setType("*/*")
        startActivityForResult(intent, REQ_IMPORT)
    }

    @Deprecated("Platform Activity API; this app does not use AndroidX Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (editing.onResult(requestCode, resultCode, data)) return
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        if (requestCode == REQ_EXPORT_PDF) { exportPdf(uri); return }
        if (requestCode == REQ_EXPORT_TYPESET) { saveTypeset(uri); return }
        if (requestCode == REQ_EXPORT_MD || requestCode == REQ_EXPORT_TEX) {
            exportDocument(uri, if (requestCode == REQ_EXPORT_TEX) uniffi.nb_ffi.DocFormat.LATEX else uniffi.nb_ffi.DocFormat.MARKDOWN)
            return
        }
        if (requestCode == REQ_EXPORT_MANY) { exportMany(uri); return }
        if (requestCode == REQ_EXPORT_PNG) { exportPng(uri); return }
        if (requestCode == REQ_EXPORT_JPG) { exportPng(uri, jpeg = true); return }
        if (requestCode == REQ_EXPORT_SVG) { exportSvg(uri); return }
        if (requestCode == REQ_IMAGE) { insertImage(uri); return }
        if (requestCode == REQ_IMPORT_PDF) { importPdf(uri); return }
        if (requestCode == REQ_NEW_FROM_PDF) { newNotebookFromPdf(uri, pdfFolder); pdfFolder = null; return }
        if (requestCode == REQ_BACKUP_DIR) {
            contentResolver.takePersistableUriPermission(
                uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            prefs.edit().putString("backupTree", uri.toString()).apply()
            runBackup(quiet = false)
            return
        }
        val dir = notebookDir ?: return
        io.execute {
            val tmp = File(cacheDir, "transfer.kahie")
            val result = runCatching {
                when (requestCode) {
                    REQ_EXPORT -> {
                        exportKahie(dir.path, tmp.path)
                        contentResolver.openOutputStream(uri)!!.use { out -> tmp.inputStream().use { it.copyTo(out) } }
                        null
                    }
                    REQ_IMPORT -> {
                        contentResolver.openInputStream(uri)!!.use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
                        File(importKahie(tmp.path, notebooksRoot.path))
                    }
                    else -> null
                }
            }
            tmp.delete()
            main.post {
                result.onSuccess { imported ->
                    if (imported != null) openNotebook(imported)
                    toast(getString(if (requestCode == REQ_EXPORT) R.string.exported else R.string.imported))
                }.onFailure { toast(getString(R.string.transfer_failed, it.message ?: "")) }
            }
        }
    }

    /**
     * Create a maths block at (x, y) or edit the one tapped, in Maths mode's editor
     * ([app.kahie.maths.MathsMode]). The new or edited formula stays selected, so it can be moved
     * or resized straight away with the selection handles.
     */
    private fun editMath(x: Float, y: Float, blockId: String?) {
        val d = doc ?: return
        val renderer = mathRenderer ?: return
        val existing = blockId?.let { id -> d.mathBlocks().firstOrNull { it.id == id } }
        val color = existing?.color ?: (ink.penColor and 0xFFFFFF).toUInt()
        val opaque = (color.toInt() and 0xFFFFFF) or (0xFF shl 24)
        val startSize = existing?.size ?: prefs.getFloat(PREF_MATH_SIZE, app.kahie.maths.MathsMode.DEFAULT_SIZE)
        fun changed(id: String?) {
            ink.refresh()
            ink.onChanged()
            if (id != null) ink.select(listOf(id))
        }
        app.kahie.maths.MathsMode.edit(
            this, renderer, existing?.latex ?: "", startSize, opaque, isNew = existing == null,
            onDone = { latex, size ->
                if (latex.isEmpty()) {
                    if (existing != null) { d.setMath(existing.id, "", 0.0, 0.0); ink.clearSelection(); changed(null) }
                    return@edit
                }
                prefs.edit().putFloat(PREF_MATH_SIZE, size).apply()
                // Measure with the renderer first, so the block's bounds match what is drawn. A
                // formula with an error is kept too: the page shows its source with a ⚠.
                renderer.request(latex, size, opaque) { r ->
                    val w = if (r.width > 0f && !r.error) r.width else maxOf(60f, latex.length * size * 0.5f)
                    val h = if (r.height > 0f && !r.error) r.height else size * 1.4f
                    if (existing != null) {
                        d.setMathSized(existing.id, latex, size.toDouble(), w.toDouble(), h.toDouble())
                        changed(existing.id)
                    } else {
                        changed(d.addMath(x.toDouble(), y.toDouble(), w.toDouble(), h.toDouble(), latex, size.toDouble(), color))
                    }
                }
            },
            onDelete = existing?.let { e -> { d.setMath(e.id, "", 0.0, 0.0); ink.clearSelection(); changed(null) } },
        )
    }

    /** Replaces the ink `ids` with a maths block for [latex] where the ink was (handwriting recognition). */
    fun replaceInkWithMath(ids: List<String>, latex: String) {
        val d = doc ?: return
        val renderer = mathRenderer ?: return
        val b = d.boundsOf(ids)
        if (b.size < 4) return
        val size = (b[3] * 0.55f).coerceIn(18f, 60f)
        val color = (ink.penColor and 0xFFFFFF).toUInt()
        renderer.request(latex, size, (color.toInt() and 0xFFFFFF) or (0xFF shl 24)) { r ->
            if (r.error) { toast(getString(R.string.math_error)); return@request }
            val w = if (r.width > 0f) r.width else 60f
            val h = if (r.height > 0f) r.height else size * 1.4f
            // On ruled paper a formula starts on a ruling line.
            val ruling = Ruling.of(d.template())
            val top = ruling?.nearest(b[1]) ?: b[1]
            d.deleteItems(ids)
            d.addMath(b[0].toDouble(), top.toDouble(), w.toDouble(), h.toDouble(), latex, size.toDouble(), color)
            ink.clearSelection()
            ink.refresh()
            ink.onChanged()
        }
    }

    /** Create a plot at (x, y) or edit the one tapped ([PlotDialog]). */
    private fun editPlot(x: Float, y: Float, blockId: String?) {
        val d = doc ?: return
        val existing = blockId?.let { id -> d.plotBlocks().firstOrNull { it.id == id } }
        PlotDialog(this, d) {
            ink.refresh()
            ink.onChanged()
        }.show(x, y, existing)
    }

    /** Page the clipboard was copied from: pasting there offsets the copy so it is visible. */
    private var copiedFrom: String? = null

    private fun paste() {
        // Something copied in another app since the last copy in Kahie wins (P1-15).
        if (editing.pasteFromSystem()) return
        val d = doc ?: return
        val here = pageIds.getOrNull(pageIndex)
        val off = if (here == copiedFrom) 24.0 else 0.0
        ink.select(d.pasteItems(off, off))
        ink.refresh()
        ink.onChanged()
    }

    /** Copy, duplicate, delete, order and the extra actions of the current selection (or paste). */
    private fun showSelectionActions() {
        val sel = ink.selection
        val d = doc ?: return
        if (sel.isEmpty()) {
            val n = clipboardCount().toInt()
            val system = editing.systemClipAvailable()
            if (n == 0 && !system) { toast(getString(R.string.nothing_selected)); return }
            val label = if (system) getString(R.string.paste) else resources.getQuantityString(R.plurals.paste_items, n, n)
            AlertDialog.Builder(this)
                .setTitle(R.string.nothing_selected)
                .setIconItems(listOf(MenuEntry(R.drawable.ic_m_paste, label) { paste() }))
                .show()
            return
        }
        val extras = editing.selectionExtras(sel) + aids.selectionExtras(sel) + layersUi.selectionExtras(sel) + lineStyleExtras(sel)
        AlertDialog.Builder(this)
            .setTitle(resources.getQuantityString(R.plurals.selected_items, sel.size, sel.size))
            .setAdapter(IconMenu.adapter(this, listOf(
                MenuEntry(R.drawable.ic_copy, getString(R.string.copy)),
                MenuEntry(R.drawable.ic_m_duplicate, getString(R.string.duplicate)),
                MenuEntry(R.drawable.ic_trash, getString(R.string.delete), danger = true),
                MenuEntry(R.drawable.ic_m_to_front, getString(R.string.bring_to_front)),
                MenuEntry(R.drawable.ic_m_to_back, getString(R.string.send_to_back)),
                MenuEntry(R.drawable.ic_m_close, getString(R.string.deselect)),
            ) + extras)) { _, which ->
                when (which) {
                    0 -> {
                        d.copyItems(sel); editing.copyToSystem(sel)
                        copiedFrom = pageIds.getOrNull(pageIndex); toast(getString(R.string.copied))
                    }
                    1 -> ink.select(d.duplicateItems(sel, 24.0, 24.0))
                    2 -> { d.deleteItems(sel); ink.select(emptyList()) }
                    3 -> d.reorderItems(sel, true)
                    4 -> d.reorderItems(sel, false)
                    5 -> ink.clearSelection()
                    else -> extras.getOrNull(which - 6)?.action?.invoke()
                }
                ink.refresh()
                ink.onChanged()
            }
            .show()
    }

    /**
     * *Line style* in the selection menu, when the selection holds ink or drawn shapes: solid,
     * dashed or dotted for all of them at once (one undo step). The style shown is theirs when
     * they share one.
     */
    private fun lineStyleExtras(sel: List<String>): List<MenuEntry> {
        val d = doc ?: return emptyList()
        if (d.itemsStrokeCount(sel) == 0u) return emptyList()
        val shared = d.itemsLineStyle(sel)
        val icon = shared?.let { LineStyles.entry(LineStyles.name(it)).icon }
            ?: R.drawable.ic_line_dashed // decorative: the entry's label is R.string.line_style
        return listOf(MenuEntry(icon, getString(R.string.line_style)) {
            val entries = LineStyles.ENTRIES.map { e ->
                MenuEntry(e.icon, getString(e.label)) {
                    if (d.setItemsLineStyle(sel, e.style) > 0u) { ink.refresh(); ink.onChanged() }
                }
            }
            AlertDialog.Builder(this)
                .setTitle(R.string.line_style)
                .setAdapter(IconMenu.adapter(this, entries, LineStyles.ENTRIES.indexOfFirst { it.style == shared })) { _, i -> entries[i].action() }
                .show()
        })
    }

    /** Create a text block at (x, y) or edit the one tapped. */
    private fun editText(x: Float, y: Float, blockId: String?) {
        val d = doc ?: return
        val existing = blockId?.let { id -> d.textBlocks().firstOrNull { it.id == id } }
        // Evaluate the last line with the CAS and append "= result" to the text.
        val compute: ((String, (String) -> Unit) -> Unit)? = if (!casAvailable()) null else { line, append ->
            cas.execute {
                // As typed, but with the tablet's ², ×, − in Giac's syntax.
                val result = runCatching { casEval(uniffi.nb_ffi.casCommand(uniffi.nb_ffi.CasOp.AS_TYPED, line)).text }
                main.post {
                    result.onSuccess { append(it) }
                        .onFailure { toast(getString(R.string.compute_failed, it.message ?: "")) }
                }
            }
        }
        RichText.edit(
            this, if (existing == null) R.string.add_text else R.string.edit_text,
            existing?.text ?: "", existing?.spans ?: emptyList(), existing?.size ?: prefs.getFloat(PREF_TEXT_SIZE, 20f),
            EditingUi.penPalette, compute, extra = { casOpsRow(it) },
        ) { text, spans, chosenSize ->
            // Auto-width boxes (P1-17) fit their longest line up to the page edge; a box whose
            // width was changed by hand keeps it and wraps.
            val maxWidth = if (d.isInfinite()) 1600f else (d.pageDims()[0] - (existing?.x ?: x) - 24f).coerceAtLeast(120f)
            fun fit(t: String, sp: List<uniffi.nb_ffi.RichSpan>, size: Float) = minOf(RichText.naturalWidth(t, sp, size), maxWidth)
            if (existing != null) {
                val auto = RichText.isAutoWidth(existing.text, existing.spans, existing.size, existing.width)
                // The size changes only when − / + was used (an old block may sit between two steps).
                val size = if (chosenSize == TextSizes.nearest(existing.size)) existing.size else chosenSize
                val width = if (auto) fit(text, spans, size) else existing.width
                d.setRichTextSized(existing.id, text, spans, size.toDouble(), if (auto) width.toDouble() else 0.0, ink.measureRich(text, spans, width, size).toDouble())
            } else if (text.isNotBlank()) {
                val size = chosenSize
                prefs.edit().putFloat(PREF_TEXT_SIZE, size).apply()
                val width = fit(text, spans, size)
                d.addRichText(x.toDouble(), y.toDouble(), width.toDouble(), ink.measureRich(text, spans, width, size).toDouble(), text, spans, size.toDouble(), (penColor() and 0xFFFFFF).toUInt())
            }
            ink.refresh()
            ink.onChanged()
        }
    }

    /**
     * A row of CAS operations (E2.3) under the text field, when this build has the CAS: each
     * applies to the last expression line (skipping "= result" lines) and appends "= result"
     * (exact unless "≈" is chosen).
     */
    private fun casOpsRow(input: android.widget.EditText): android.view.View? {
        if (!casAvailable()) {
            // Computing is the optional module "Maths tools": offer it where it would be used.
            return android.widget.Button(this, null, android.R.attr.buttonStyleSmall).apply {
                text = getString(R.string.module_cas_offer)
                isAllCaps = false
                setOnClickListener { Modules.offer(this@MainActivity, Modules.CAS) }
            }
        }
        val ops = listOf(
            R.string.cas_solve to uniffi.nb_ffi.CasOp.SOLVE, R.string.cas_factor to uniffi.nb_ffi.CasOp.FACTOR,
            R.string.cas_expand to uniffi.nb_ffi.CasOp.EXPAND, R.string.cas_simplify to uniffi.nb_ffi.CasOp.SIMPLIFY,
            R.string.cas_derivative to uniffi.nb_ffi.CasOp.DERIVATIVE, R.string.cas_antiderivative to uniffi.nb_ffi.CasOp.ANTIDERIVATIVE,
            R.string.cas_numeric to uniffi.nb_ffi.CasOp.NUMERIC,
        )
        // Two rows, so that every operation shows on a phone too (one long row scrolled off).
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for ((i, pair) in ops.withIndex()) {
            val (label, op) = pair
            if (i == 0 || i == 4) rows.addView(LinearLayout(this@MainActivity))
            val row = rows.getChildAt(rows.childCount - 1) as LinearLayout
            row.addView(android.widget.Button(this, null, android.R.attr.buttonStyleSmall).apply {
                text = getString(label)
                isAllCaps = false
                setOnClickListener {
                    // The last expression typed, not a "= result" line added by an earlier op.
                    val line = input.text.toString().lines().map { it.trim() }
                        .lastOrNull { it.isNotEmpty() && !it.startsWith("=") }.orEmpty()
                    if (line.isEmpty()) return@setOnClickListener
                    cas.execute {
                        val result = runCatching { casEval(uniffi.nb_ffi.casCommand(op, line)).text }
                        main.post {
                            result.onSuccess { input.append("\n= $it"); input.setSelection(input.text.length) }
                                .onFailure { toast(getString(R.string.compute_failed, it.message ?: "")) }
                        }
                    }
                }
            })
        }
        return android.widget.HorizontalScrollView(this).apply { addView(rows) }
    }

    private fun penColor(): Int = ink.penColor

    private fun askText(title: Int, initial: String, onOk: (String) -> Unit) {
        val input = android.widget.EditText(this).apply {
            setText(initial)
            setSingleLine()
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ -> onOk(input.text.toString().trim()) }
            .show()
    }

    // ---------- pages ----------

    private fun goToPage(i: Int) {
        if (i < 0 || i >= pageIds.size) return
        main.removeCallbacks(saveRunnable)
        saveNow()
        if (i != pageIndex) ink.clearRemotePens()
        pageIndex = i
        doc = try {
            PageDoc.open(notebook.pagePath(pageIds[i]))
        } catch (e: CoreException) {
            toast(getString(R.string.open_failed, e.message ?: ""))
            PageDoc.newInMemory()
        }
        ink.doc = doc
        restartPageSync()
        pageLabel.text = getString(R.string.page_count, i + 1, pageIds.size)
        pageLabel.contentDescription = getString(R.string.page_of, i + 1, pageIds.size)
        updateHistoryButtons()
        coach.event(Coach.Event.PAGE)
    }

    /** Insert a page after the current one, with the same paper. */
    private fun addPage() {
        val template = doc?.template() ?: "lined"
        val id = notebook.addPage(pageIds.getOrNull(pageIndex))
        pageIds = notebook.pageIds()
        goToPage(pageIds.indexOf(id))
        doc?.setTemplate(template)
        ink.invalidate()
    }

    /**
     * Page list with thumbnails (P1-03): tap a page to open it, a section to rename or delete
     * it, long-press and drag to reorder.
     */
    private fun showPages() {
        saveNow()
        PagesScreen(this, notebook, pageIds.getOrNull(pageIndex), doc, object : PagesScreen.Host {
            override fun openPage(pageId: String) {
                pageIds.indexOf(pageId).takeIf { it >= 0 }?.let { goToPage(it) }
            }
            override fun addPage() = this@MainActivity.addPage()
            override fun more() = showPageActions()
            override fun search() = showSearch()
            override fun section(entries: List<uniffi.nb_ffi.OutlineEntry>, index: Int) = showSectionActions(entries, index)
            override fun reordered() {
                val current = pageIds.getOrNull(pageIndex)
                pageIds = notebook.pageIds()
                pageIndex = pageIds.indexOf(current).coerceAtLeast(0)
                pageLabel.text = getString(R.string.page_count, pageIndex + 1, pageIds.size)
            }
        }).show()
    }

    /**
     * "More" actions of the page list, on the open page, in groups: the page itself, its place in
     * the notebook, sharing it, history, and deleting it last. Each label carries its action, so
     * reordering the list cannot mismatch them.
     */
    private fun showPageActions() {
        fun entry(icon: Int, label: Int, danger: Boolean = false, action: () -> Unit) = MenuEntry(icon, getString(label), danger, action)
        val actions = listOf(
            entry(R.drawable.ic_m_rename, R.string.rename_page) { renameCurrentPage() },
            entry(R.drawable.ic_m_size_custom, R.string.paper_size) { choosePageSize() },
            entry(R.drawable.ic_m_template, R.string.new_page_from_template) { newPageFromTemplate() },
            entry(R.drawable.ic_m_template_save, R.string.save_as_template) { saveCurrentPageAsTemplate() },
            entry(R.drawable.ic_m_move_up, R.string.move_page_up) { shiftCurrentPage(-1) },
            entry(R.drawable.ic_m_move_down, R.string.move_page_down) { shiftCurrentPage(1) },
            entry(R.drawable.ic_m_move_to, R.string.move_page) { moveCurrentPage() },
            entry(R.drawable.ic_m_folder_new, R.string.new_section) {
                askText(R.string.section_title, "") { t ->
                    if (t.isNotEmpty()) notebook.addSection(t)
                    showPages()
                }
            },
            entry(R.drawable.ic_m_history, R.string.page_versions) { showVersions() },
            entry(R.drawable.ic_m_restore, R.string.trash) { showTrash() },
            entry(R.drawable.ic_trash, R.string.delete_page, danger = true) { confirmDeletePage() },
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.page_options)
            .setIconItems(actions)
            .show()
    }

    private fun saveCurrentPageAsTemplate() {
        askText(R.string.template_name, pageTitleOrEmpty()) { name ->
            val d = doc ?: return@askText
            saveNow()
            io.execute {
                val r = runCatching { Templates.save(this, d, name) }
                main.post {
                    r.onSuccess { toast(getString(R.string.template_saved)) }
                        .onFailure { toast(getString(R.string.transfer_failed, it.message ?: "")) }
                }
            }
        }
    }

    private fun currentPageNode() =
        pageIds.getOrNull(pageIndex)?.let { id -> notebook.outline().firstOrNull { it.pageId == id } }

    private fun renameCurrentPage() {
        val e = currentPageNode() ?: return
        askText(R.string.page_title, e.title) { t ->
            notebook.rename(e.node, t)
            showPages()
        }
    }

    /** Move the open page one place up or down among its siblings. */
    private fun shiftCurrentPage(delta: Int) {
        val e = currentPageNode() ?: return
        if (notebook.shiftNode(e.node, delta)) {
            pageIds = notebook.pageIds()
            pageIndex = pageIds.indexOf(e.pageId).coerceAtLeast(0)
            pageLabel.text = getString(R.string.page_count, pageIndex + 1, pageIds.size)
        }
        showPages()
    }

    /**
     * Page [from] dragged into [gap] in the page panel ([PageDrop]): put it next to the page at
     * that place (it joins that page's section, if any). The open page stays open.
     */
    private fun movePageTo(from: Int, gap: Int) {
        val (at, after) = PageDrop.anchor(from, gap, pageIds.size) ?: return
        val outline = notebook.outline()
        fun node(i: Int) = pageIds.getOrNull(i)?.let { id -> outline.firstOrNull { it.pageId == id }?.node }
        val moving = node(from) ?: return
        val target = node(at) ?: return
        val movedId = pageIds[from]
        val was = OutlineUndo.placeOf(outline, moving)
        if (!notebook.moveNextTo(moving, target, after)) {
            toast(getString(R.string.pages_cannot_move))
            return
        }
        pagesReordered()
        // Undo puts the page back where it was, in its own section.
        if (was != null) {
            pageUndoBar.show(getString(R.string.page_moved, pageIds.indexOf(movedId) + 1)) {
                if (OutlineUndo.putBack(notebook, moving, was, outline)) pagesReordered()
            }
        }
    }

    private val pageUndoBar by lazy { UndoBar(findViewById<android.widget.FrameLayout>(android.R.id.content)!!) }

    /** The page order changed: keep the open page open, and refresh the panel. */
    private fun pagesReordered() {
        val current = pageIds.getOrNull(pageIndex)
        pageIds = notebook.pageIds()
        pageIndex = pageIds.indexOf(current).coerceAtLeast(0)
        pageLabel.text = getString(R.string.page_count, pageIndex + 1, pageIds.size)
        pagePanel?.refresh()
    }

    /** Move the open page to the end of a section (or to the top level). */
    private fun moveCurrentPage() {
        val e = currentPageNode() ?: return
        val sections = notebook.outline().filter { it.kind == OutlineKind.SECTION }
        if (sections.isEmpty()) {
            toast(getString(R.string.no_sections))
            return
        }
        val labels = listOf(MenuEntry(R.drawable.ic_m_notebooks, getString(R.string.top_level))) +
            sections.map { MenuEntry(R.drawable.ic_m_folder, "    ".repeat(it.depth.toInt()) + it.title) }
        AlertDialog.Builder(this)
            .setTitle(R.string.move_page)
            .setAdapter(IconMenu.adapter(this, labels)) { _, which ->
                val parent = if (which == 0) null else sections[which - 1].node
                notebook.moveNode(e.node, parent, UInt.MAX_VALUE)
                pageIds = notebook.pageIds()
                pageIndex = pageIds.indexOf(e.pageId).coerceAtLeast(0)
                pageLabel.text = getString(R.string.page_count, pageIndex + 1, pageIds.size)
                showPages()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Rename or delete the section at `entries[i]`. */
    private fun showSectionActions(entries: List<uniffi.nb_ffi.OutlineEntry>, i: Int) {
        val sec = entries[i]
        // Pages of the section: the rows after it that are deeper.
        val inside = entries.drop(i + 1).takeWhile { it.depth > sec.depth }.mapNotNull { it.pageId }
        AlertDialog.Builder(this)
            .setTitle(sec.title)
            .setAdapter(IconMenu.adapter(this, listOf(
                MenuEntry(R.drawable.ic_m_rename, getString(R.string.rename)),
                MenuEntry(R.drawable.ic_trash, getString(R.string.delete_section), danger = true),
            ))) { _, which ->
                if (which == 0) {
                    askText(R.string.section_title, sec.title) { t ->
                        if (t.isNotEmpty()) notebook.rename(sec.node, t)
                        showPages()
                    }
                } else if (inside.size >= pageIds.size) {
                    toast(getString(R.string.section_holds_all_pages))
                } else {
                    AlertDialog.Builder(this)
                        .setMessage(getString(R.string.delete_section_confirm, inside.size))
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.delete_section) { _, _ ->
                            val current = pageIds.getOrNull(pageIndex)
                            notebook.deleteNode(sec.node)
                            pageIds = notebook.pageIds()
                            val j = pageIds.indexOf(current)
                            if (j >= 0) {
                                pageIndex = j
                                pageLabel.text = getString(R.string.page_count, j + 1, pageIds.size)
                            } else {
                                goToPage(pageIndex.coerceAtMost(pageIds.size - 1))
                            }
                        }
                        .show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pageTitleOrEmpty() = currentPageNode()?.title ?: ""

    /** Insert a page after the current one, made from a built-in or saved template (P1-08). */
    private fun newPageFromTemplate() {
        val saved = Templates.saved(this)
        val labels = Templates.builtIn.map { MenuEntry(R.drawable.ic_m_template, Templates.title(this, it)) } +
            saved.map { MenuEntry(R.drawable.ic_m_template_saved, it.first) }
        AlertDialog.Builder(this)
            .setTitle(R.string.new_page_from_template)
            .setAdapter(IconMenu.adapter(this, labels)) { _, which ->
                val template = if (which < Templates.builtIn.size) {
                    Templates.build(this, Templates.builtIn[which]) { t, w, sz -> ink.measureText(t, w, sz) }
                } else {
                    PageDoc.open(saved[which - Templates.builtIn.size].second.path)
                }
                val id = notebook.addPage(pageIds.getOrNull(pageIndex))
                pageIds = notebook.pageIds()
                goToPage(pageIds.indexOf(id))
                doc?.copyContentFrom(template)
                ink.refresh()
                ink.onChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** A new notebook made from a built-in or saved notebook template (P1-08). */
    private fun newNotebookFromTemplate() {
        val saved = Templates.savedNotebooks(this)
        val labels = Templates.builtInNotebooks.map { Templates.notebookTitle(this, it) } + saved.map { it.first }
        val entries = labels.mapIndexed { i, l ->
            MenuEntry(if (i < Templates.builtInNotebooks.size) R.drawable.ic_m_template else R.drawable.ic_m_template_saved, l)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.new_notebook_from_template)
            .setAdapter(IconMenu.adapter(this, entries)) { _, which ->
                askText(R.string.new_notebook, labels[which]) { title ->
                    saveNow()
                    val template = if (which < Templates.builtInNotebooks.size) {
                        Templates.buildNotebook(this, Templates.builtInNotebooks[which]) { t, w, sz -> ink.measureText(t, w, sz) }
                    } else {
                        NotebookDoc.open(saved[which - Templates.builtInNotebooks.size].second.path, labels[which])
                    }
                    val next = (notebookDirs().mapNotNull { it.name.removePrefix("nb-").toIntOrNull() }.maxOrNull() ?: 0) + 1
                    val dir = File(notebooksRoot, "nb-%04d".format(next))
                    val r = runCatching {
                        NotebookDoc.open(dir.path, title.ifBlank { labels[which] }).apply {
                            copyFromTemplate(template)
                            save()
                        }
                    }
                    r.onSuccess { openNotebook(dir) }
                    r.onFailure { toast(getString(R.string.open_failed, it.message ?: "")) }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Text of a PDF page selected with the Select tool (P1-23): show it, copy it. */
    private fun showSelectedPdfText(text: String) {
        val view = TextView(this).apply {
            this.text = text
            setTextIsSelectable(true)
            val pad = (20 * dp).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.pdf_text)
            .setView(android.widget.ScrollView(this).apply { addView(view) })
            .setPositiveButton(R.string.copy) { _, _ ->
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("PDF", text))
                toast(getString(R.string.copied))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Paper size of the open page (P1-05): a named size or a custom one in millimetres. */
    private fun choosePageSize() {
        val d = doc ?: return
        val paper = listOf("a3", "a3-landscape", "a4", "a4-landscape", "a5", "a5-landscape", "letter", "letter-landscape")
        val ratios = listOf("ratio-16x9", "ratio-16x10", "ratio-4x3", "ratio-3x2", "ratio-21x9")
        val sizes = paper + ratios
        val portrait = getString(R.string.portrait)
        val landscape = getString(R.string.landscape)
        val current = d.pageSize()
        val customMm = customPageSizeMm(current)
        val names = sizes.map { sz ->
            if (sz.startsWith("ratio-")) return@map MenuEntry(R.drawable.ic_m_landscape, getString(R.string.paper_whiteboard, sz.removePrefix("ratio-").replace('x', ':')))
            val base = sz.substringBefore('-').let { if (it == "letter") "Letter" else it.uppercase() }
            val wide = sz.endsWith("landscape")
            MenuEntry(if (wide) R.drawable.ic_m_landscape else R.drawable.ic_m_portrait, "$base — " + if (wide) landscape else portrait)
        } + MenuEntry(R.drawable.ic_m_size_custom, customMm?.let { getString(R.string.paper_custom_current, mm(it[0]), mm(it[1])) } ?: getString(R.string.paper_custom))
        val checked = when {
            current == "infinite" -> sizes.size + 1
            customMm != null -> sizes.size
            else -> sizes.indexOf(current).coerceAtLeast(0)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.paper_size)
            .setAdapter(IconMenu.adapter(this, names + MenuEntry(R.drawable.ic_m_infinite, getString(R.string.paper_infinite)), checked)) { _, which ->
                when (which) {
                    sizes.size -> chooseCustomSize(d, customMm)
                    sizes.size + 1 -> applyPageSize(d, "infinite") // P1-06 infinite canvas
                    else -> applyPageSize(d, sizes[which])
                }
            }
            .show()
    }

    private fun mm(v: Double) = if (v % 1.0 == 0.0) v.toInt().toString() else v.toString()

    private fun applyPageSize(d: PageDoc, size: String) {
        d.setPageSize(size)
        ink.refresh()
        ink.onChanged()
    }

    /** Width and height in millimetres (50–1000 each). */
    private fun chooseCustomSize(d: PageDoc, current: List<Double>?) {
        val pad = (16 * dp).toInt()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        fun field(hint: Int, value: Double) = android.widget.EditText(this).apply {
            this.hint = getString(hint)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine()
            setText(mm(value))
        }
        val width = field(R.string.paper_width_mm, current?.get(0) ?: 210.0)
        val height = field(R.string.paper_height_mm, current?.get(1) ?: 297.0)
        box.addView(width)
        box.addView(height)
        AlertDialog.Builder(this)
            .setTitle(R.string.paper_custom)
            .setView(box)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val w = width.text.toString().replace(',', '.').toDoubleOrNull()
                val h = height.text.toString().replace(',', '.').toDoubleOrNull()
                val size = if (w != null && h != null) customPageSize(w, h) else null
                if (size == null) toast(getString(R.string.paper_custom_bad)) else applyPageSize(d, size)
            }
            .show()
    }

    /** Earlier versions of the open page recorded on this device (P1-28); tap one to restore it. */
    private fun showVersions() {
        val d = doc ?: return
        saveNow()
        val versions = d.versions()
        if (versions.isEmpty()) {
            toast(getString(R.string.no_versions))
            return
        }
        val labels = versions.map { v ->
            val time = android.text.format.DateUtils.formatDateTime(
                this, v.timeSecs * 1000,
                android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_SHOW_TIME,
            )
            MenuEntry(R.drawable.ic_m_history, resources.getQuantityString(R.plurals.version_label, v.items.toInt(), time, v.items.toInt()))
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.page_versions)
            .setAdapter(IconMenu.adapter(this, labels)) { _, which ->
                val ok = runCatching { d.restoreVersion(versions[which].index) }.getOrDefault(false)
                ink.refresh()
                ink.onChanged()
                if (ok) toast(getString(R.string.version_restored))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Deleted pages and sections; tap one to restore it. */
    private fun showTrash() {
        val entries = notebook.trash()
        if (entries.isEmpty()) {
            toast(getString(R.string.trash_empty))
            return
        }
        val labels = entries.map { e ->
            MenuEntry(if (e.pageId == null) R.drawable.ic_m_folder else R.drawable.ic_m_page, e.title.ifEmpty { getString(R.string.untitled_page) })
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.trash)
            .setAdapter(IconMenu.adapter(this, labels)) { _, which ->
                val e = entries[which]
                notebook.restoreNode(e.node)
                pageIds = notebook.pageIds()
                e.pageId?.let { id -> goToPage(pageIds.indexOf(id)) }
                toast(getString(R.string.restored))
            }
            .setNeutralButton(R.string.empty_trash) { _, _ ->
                AlertDialog.Builder(this)
                    .setMessage(R.string.empty_trash_confirm)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.empty_trash) { _, _ -> notebook.emptyTrash() }
                    .show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmDeletePage() {
        if (pageIds.size <= 1) {
            toast(getString(R.string.last_page))
            return
        }
        val id = pageIds.getOrNull(pageIndex) ?: return
        AlertDialog.Builder(this)
            .setMessage(R.string.delete_page_confirm)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.delete_page) { _, _ ->
                val node = notebook.outline().firstOrNull { it.pageId == id }?.node ?: return@setPositiveButton
                notebook.deleteNode(node)
                pageIds = notebook.pageIds()
                goToPage(pageIndex.coerceAtMost(pageIds.size - 1))
            }
            .show()
    }

    /** Paper picker: pattern thumbnails, and a button to the paper size. */
    private fun choosePaper() {
        val d = doc ?: return
        Paper.pick(this, d.template(), Extras.on(prefs), { id ->
            d.setTemplate(id)
            ink.invalidate()
            saveAsync()
        }, { choosePageSize() })
    }

    private fun confirmClear() {
        if ((doc?.itemCount() ?: 0u) == 0u) return
        AlertDialog.Builder(this)
            .setMessage(R.string.clear_confirm)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.clear) { _, _ ->
                if (doc?.clear() == true) { ink.refresh(); ink.onChanged() }
            }
            .show()
    }

    private fun saveAsync() {
        val d = doc ?: return
        io.execute { save(d) }
    }

    private fun saveNow() {
        val d = doc ?: return
        io.submit { save(d) }.get()
    }

    private fun save(d: PageDoc) {
        try {
            d.save()
        } catch (e: CoreException) {
            main.post { toast(getString(R.string.save_failed, e.message ?: "")) }
        }
    }

    // ---------- toolbar (built in Toolbar.kt) ----------

    private fun toolbarActions() = Toolbar.Actions(
        undo = { doc?.undo(); ink.refresh(); ink.onChanged(); coach.event(Coach.Event.UNDO) },
        redo = { doc?.redo(); ink.refresh(); ink.onChanged() },
        toolChosen = { coach.event(Coach.Event.TOOL) },
        textTool = { toggleTool(InkView.Tool.TEXT, R.string.text_tool_hint) },
        mathTool = { ink.clearSelection(); toggleTool(InkView.Tool.MATH, R.string.math_tool_hint) },
        plotTool = { ink.clearSelection(); toggleTool(InkView.Tool.PLOT, R.string.plot_tool_hint) },
        shapeTool = { ink.clearSelection(); shapeUi.pick { updateToolbar() } },
        graphTool = { graphTool() },
        selectTool = {
            ink.lasso = false
            ink.tool = if (ink.tool == InkView.Tool.SELECT) InkView.Tool.PEN else InkView.Tool.SELECT
            if (ink.tool != InkView.Tool.SELECT) ink.clearSelection()
            updateToolbar()
            if (ink.tool == InkView.Tool.SELECT) coach.tip(Coach.Tip.SELECT)
        },
        selection = { showSelectionActions() },
        // Insert: photo (gallery or camera), clipboard, file attachment (P1-18/19).
        image = { quickStore.note(QuickTool.IMAGE); editing.showInsertMenu() },
        paper = { quickStore.note(QuickTool.PAPER); choosePaper() },
        notebooks = { showNotebooks() },
        pages = { showPages(); coach.event(Coach.Event.PAGES_OPENED) },
        fit = { ink.fit() },
        clear = { confirmClear() },
        prevPage = { goToPage(pageIndex - 1) },
        nextPage = { goToPage(pageIndex + 1) },
        addPage = { addPage() },
        // Page tools are learned from the change of tool ([Toolbar.update]); these open a dialog, so each use counts.
        toggleShapes = { quickStore.note(QuickTool.SHAPES); aids.showShapeOptions { updateToolbar() } },
        instruments = { quickStore.note(QuickTool.INSTRUMENTS); aids.showInstruments() },
        layers = { quickStore.note(QuickTool.LAYERS); layersUi.show() },
        pdfText = { showPdfText() },
        pdfSelect = { if (ink.pdfSelectStart()) toast(getString(R.string.pdf_select_hint)) else toast(getString(R.string.pdf_text_none)) },
        tutorials = { coach.chooseTutorial() },
        settings = { Settings.show(this, prefs, { saveNow(); recreate() }, settingsHooks()) },
        relayout = { saveNow(); recreate() },
        report = { reportProblem() },
        modules = { Modules.show(this) },
        syncStatus = { toast(syncState ?: getString(R.string.sync_online)) },
        lasso = {
            ink.lasso = !(ink.tool == InkView.Tool.SELECT && ink.lasso)
            ink.tool = if (ink.lasso) InkView.Tool.SELECT else InkView.Tool.PEN
            if (!ink.lasso) ink.clearSelection()
            updateToolbar()
            if (ink.lasso) toast(getString(R.string.lasso_hint))
        },
        search = { showSearch() },
        widthPreset = { editing.setWidth(it) },
        currentWidthPreset = { editing.activeWidthPreset() },
        barMm = { editing.barMm() },
        setBarMm = { editing.setBarMm(it) },
        resetBar = { editing.resetBar() },
        barRange = { editing.barRange() },
        togglePanel = { if (pagePanel == null) showPages() else setPagePanelShown(!panelShown) },
        focus = { setFocus(!focusOn) },
        rename = { setNotebookTitle(it) },
        present = { presenting?.start(it) },
        shareExport = { showShareExport() },
        notebookOptions = { showNotebookActions() },
        pageOptions = { showPageActions() },
        help = { Settings.showHelp(this, prefs, { saveNow(); recreate() }, settingsHooks()) },
    )

    /** What Settings opens that belongs to this activity (sync server, backup, tutorials, report a problem). */
    private fun settingsHooks(beforeScreen: () -> Unit = {}) = Settings.Hooks(
        syncServer = { beforeScreen(); syncSettings() },
        localSync = { beforeScreen(); lanSyncSettings() },
        backup = { beforeScreen(); if (prefs.getString("backupTree", null) == null) chooseBackupFolder() else showBackup() },
        tutorials = { beforeScreen(); coach.chooseTutorial() },
        report = { reportProblem() },
    )

    /**
     * The system bars in focus mode: they hide and come back with a swipe from the edge (the old
     * *More → Full screen*, now part of focus mode so there is one way to clear the screen).
     */
    private fun setSystemBarsHidden(on: Boolean) {
        window.insetsController?.let {
            if (on) {
                it.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                it.hide(WindowInsets.Type.systemBars())
            } else {
                it.show(WindowInsets.Type.systemBars())
            }
        }
    }

    /** A picture file dropped on the page is inserted like one from the gallery; anything else is not accepted. */
    private fun onPageDrag(ev: android.view.DragEvent): Boolean {
        when (ev.action) {
            android.view.DragEvent.ACTION_DRAG_STARTED -> {
                val d = ev.clipDescription ?: return false
                return (0 until d.mimeTypeCount).any { d.getMimeType(it).startsWith("image/") }
            }
            android.view.DragEvent.ACTION_DROP -> {
                val clip = ev.clipData ?: return false
                val uris = (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
                if (uris.isEmpty()) return false
                // Read access for the drag's content ends with this call unless it is requested here.
                requestDragAndDropPermissions(ev)
                for (u in uris) insertImage(u)
                return true
            }
        }
        return true
    }

    /**
     * Focus mode on or off (remembered). On: the bars, the page panel, its tab, the page pill and
     * the system bars hide (a swipe from the edge shows the system bars for a moment), and the
     * focus pill shows. Off: everything comes back as it was (the page panel as the user last left
     * it). Back leaves focus mode.
     */
    private fun setFocus(on: Boolean, announce: Boolean = true) {
        focusOn = on
        prefs.edit().putBoolean("focusMode", on).apply()
        setSystemBarsHidden(on)
        barView?.visibility = if (on) View.GONE else View.VISIBLE
        focusView?.visibility = if (on) View.VISIBLE else View.GONE
        val panel = pagePanel
        if (on) {
            panel?.view?.visibility = View.GONE
            panel?.tab?.visibility = View.GONE
            pageNavView?.visibility = View.GONE
        } else if (panel != null) {
            setPagePanelShown(prefs.getBoolean("pagePanel", true), animate = false)
        } else {
            pageNavView?.visibility = View.VISIBLE
        }
        toolbar.update()
        if (on) focusView?.let { Ui.pop(it) }
        if (announce) (focusView ?: barView)?.announceForAccessibility(getString(if (on) R.string.focus_mode else R.string.focus_exit))
    }

    /** A tap outside the name being renamed at the top keeps the new name ([Toolbar.startRename]). */
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN && ::toolbar.isInitialized) {
            toolbar.renameField?.let { f ->
                val r = android.graphics.Rect()
                f.getGlobalVisibleRect(r)
                if (!r.contains(ev.rawX.toInt(), ev.rawY.toInt())) toolbar.finishRename()
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::toolbar.isInitialized && toolbar.renaming) { toolbar.finishRename(keep = false); return }
        if (focusOn) { setFocus(false); return }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    /**
     * Fold the page panel away (the page gets its width) or bring it back, and remember the choice.
     * The width slides over 180 ms (instant when the system turns animations off); the page moves
     * with the panel's edge, so what is under the pen keeps its size. While it is hidden the edge
     * tab and the floating ‹ n / m › pill show instead.
     */
    private fun setPagePanelShown(show: Boolean, animate: Boolean = true) {
        val panel = pagePanel ?: return
        val v = panel.view
        val lp = v.layoutParams
        val full = panelWidth
        val from = if (v.visibility == View.VISIBLE) lp.width else 0
        val to = if (show) full else 0
        panelShown = show
        prefs.edit().putBoolean("pagePanel", show).apply()
        panelAnim?.cancel()
        panelAnim = null
        if (show) {
            v.visibility = View.VISIBLE
            panel.refresh()
        }
        pageNavView?.visibility = if (show) View.GONE else View.VISIBLE
        panel.tab.visibility = if (show) View.GONE else View.VISIBLE
        toolbar.setPanelShown(show)
        fun settle() {
            lp.width = full
            v.layoutParams = lp
            if (!show) v.visibility = View.GONE
        }
        if (!animate || from == to || !android.animation.ValueAnimator.areAnimatorsEnabled()) { settle(); return }
        lp.width = from
        v.layoutParams = lp
        panelAnim = android.animation.ValueAnimator.ofInt(from, to).apply {
            duration = 180
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { lp.width = it.animatedValue as Int; v.layoutParams = lp }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(animation: android.animation.Animator) { if (!cancelled) settle() }
            })
            start()
        }
    }

    /** Switch to `t`, or back to the pen if `t` is already on; show its hint once. */
    /**
     * Graph mode (the optional module "Graphs"): offers the module when it is missing, turns the
     * mode on (with its hint), or opens its menu when it is already on.
     */
    private fun graphTool() {
        ink.clearSelection()
        val mode = graphMode() ?: run { Modules.offer(this, Modules.GRAPHS); return }
        if (ink.tool == InkView.Tool.GRAPH) {
            mode.options { updateToolbar(); ink.invalidate() }
            return
        }
        ink.tool = InkView.Tool.GRAPH
        quickStore.note(QuickTool.GRAPH)
        updateToolbar()
        toast(mode.hint())
    }

    /** The graph mode of the module, made once (null while the module is not installed). */
    private fun graphMode(): GraphMode? {
        ink.graphs?.let { return it }
        val mode = Modules.create(this, Modules.GRAPHS, "app.kahie.graphs.GraphTool") as? GraphMode ?: return null
        val act = this
        mode.attach(object : GraphMode.Host {
            override val activity get() = act
            override val prefs get() = act.prefs
            override val density get() = resources.displayMetrics.density
            override fun doc() = act.doc
            override fun changed() { ink.refresh(); ink.onChanged() }
            override fun invalidate() = ink.invalidate()
            override fun pen() = ink.penNow()
            override fun viewCentre() = ink.viewCentre()
            override fun postDelayed(r: Runnable, ms: Long) { ink.postDelayed(r, ms) }
            override fun removeCallbacks(r: Runnable) { ink.removeCallbacks(r) }
            override fun haptic() { ink.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) }
        })
        ink.graphs = mode
        return mode
    }

    private fun toggleTool(t: InkView.Tool, hint: Int) {
        ink.tool = if (ink.tool == t) InkView.Tool.PEN else t
        updateToolbar()
        if (ink.tool == t) toast(getString(hint))
    }

    /** What the tutorials look at to know a step is done. */
    private fun coachState() = Coach.State(
        items = doc?.itemCount()?.toInt() ?: 0,
        tool = ink.tool,
        pages = pageIds.size,
        notebooks = notebookDirs().size,
        pdfPage = doc?.pdfSource() != null,
    )

    /** A one-page worksheet PDF made on the device, for the "annotate a PDF" tutorial. */
    private fun importSamplePdf() {
        val f = File(cacheDir, "sample-worksheet.pdf")
        val pdf = android.graphics.pdf.PdfDocument()
        val page = pdf.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, 1).create())
        val c = page.canvas
        val title = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 22f; isFakeBoldText = true }
        val body = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 14f }
        c.drawText(getString(R.string.sample_pdf_title), 60f, 90f, title)
        var y = 140f
        for (line in getString(R.string.sample_pdf_body).split('\n')) {
            c.drawText(line, 60f, y, body)
            y += 48f
        }
        pdf.finishPage(page)
        runCatching { f.outputStream().use { pdf.writeTo(it) } }
        pdf.close()
        importPdf(android.net.Uri.fromFile(f))
    }

    private fun updateToolbar() {
        toolbar.update()
        updateHistoryButtons()
    }

    private fun updateHistoryButtons() {
        val d = doc
        toolbar.updateHistory(d?.canUndo() == true, d?.canRedo() == true)
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
