package app.kahie

import android.content.Context
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import uniffi.nb_ffi.GeometryKind
import uniffi.nb_ffi.InkTool
import uniffi.nb_ffi.PageDoc
import uniffi.nb_ffi.RenderItem
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Page canvas: stylus/touch/mouse input, pan and zoom, and drawing of the core's geometry. */
class InkView(context: Context) : View(context) {
    enum class Tool { PEN, PENCIL, BRUSH, HIGHLIGHTER, ERASER, TEXT, SELECT, MATH, PLOT, SHAPE, GRAPH }

    private companion object {
        /** How long another device's pen stays shown after its last position. */
        const val REMOTE_PEN_MS = 3000L
        /** Tools that write or erase with a stroke. */
        val INK_TOOLS = setOf(Tool.PEN, Tool.PENCIL, Tool.BRUSH, Tool.HIGHLIGHTER, Tool.ERASER)
        val PEN_NIBS = setOf(Tool.PEN, Tool.PENCIL, Tool.BRUSH)
        /** How far a finger that erases moves before it erases (else it was a tap). */
        const val FINGER_ERASE_SLOP_DP = 4f
        /** Page frames a finished stroke stays on the low-latency layer after the lift. */
        const val FRONT_HOLD_FRAMES = 4
    }

    /** Optional low-latency renderer for the stroke in progress (see [JetpackWetInk]). */
    interface WetInk {
        /** Returns false if the stroke could not be started; InkView then draws it itself. */
        fun start(e: MotionEvent, pointerId: Int, highlighter: Boolean, colorArgb: Int, sizePx: Float): Boolean
        fun add(e: MotionEvent, pointerId: Int)
        fun finish(e: MotionEvent, pointerId: Int)
        fun cancel(e: MotionEvent?)
    }

    /** When set, wet ink is drawn by this layer instead of [onDraw]. */
    var wetInk: WetInk? = null

    /**
     * Low-latency overlay for the stroke in progress (see [FastInk]): it shows the same
     * geometry as [drawWet], about two frames sooner. [show] replaces everything shown.
     */
    interface FrontInk {
        fun show(strokes: List<FrontStroke>)
        fun hide()
        /** True once the layer has drawn at least once (it works on this device). */
        val working: Boolean
    }

    /**
     * One stroke on the overlay: its path in page units, drawn with [matrix] (page to view).
     * Translucent ink (pencil, highlighter) multiplies with the page: [under] is a recording of
     * the page as this view shows it, drawn first within [underClip] (view pixels) so the blend
     * comes out the same. Where the overlay cannot draw recordings, [plainPaint] is used.
     */
    class FrontStroke(
        val path: Path,
        val paint: Paint,
        val matrix: Matrix,
        val under: android.graphics.RenderNode? = null,
        val underClip: android.graphics.Rect? = null,
        val plainPaint: Paint? = null,
    )

    /** Set by the activity when the low-latency layer is on for at least one tool. */
    var frontInk: FrontInk? = null

    /** Ink tools drawn on [frontInk] while writing (Settings → Pen → Fast ink, each on by default). */
    var fastInkTools: Set<Tool> = emptySet()

    var doc: PageDoc? = null
        set(value) {
            field = value
            dropFront()
            dropHeld() // another page: the held strokes belong to the old one
            val hadSelection = selection.isNotEmpty()
            selection = emptyList()
            selBounds = null
            band = null
            paths.clear()
            tiles.clear()
            stopPdfSelect()
            shapes.reset()
            Diagnostics.note("page opened")
            fitted = false
            refresh()
            // The instrument stays where it was left; if it is off this page, bring it back.
            val d = value
            val sp = instruments.spec
            if (d != null && sp != null && !d.isInfinite()) {
                val dims = d.pageDims()
                instruments.spec = uniffi.nb_ffi.keepInstrumentInView(sp, 0.0, 0.0, dims[0].toDouble(), dims[1].toDouble())
            }
            if (hadSelection) onSelectionChanged(0)
        }
    var tool = Tool.PEN
        set(v) {
            if (field == Tool.SHAPE && v != Tool.SHAPE) leaveShapes()
            if (field == Tool.GRAPH && v != Tool.GRAPH) leaveGraphs()
            field = v; if (v in PEN_NIBS) nib = v; stopPdfSelect()
        }
    /** The pen, pencil or brush in use, or last used (its colour is [penColor], its width [penWidth]). */
    var nib = Tool.PEN
        private set

    // ---- PDF text selection (P1-23): drag over the text of the PDF page under the ink ----
    /** While true, a one-pointer drag selects PDF text instead of drawing (see [pdfSelectStart]). */
    var pdfSelecting = false
        private set
    private var pdfFrom: FloatArray? = null
    private var pdfSel: uniffi.nb_ffi.PdfSelection? = null
    private var pdfPlace: RectF? = null
    private val pdfPaint = Paint().apply { color = 0x553D7BFF; style = Paint.Style.FILL }
    /** The text of the selection once the pointer is lifted. */
    var onPdfSelection: (String) -> Unit = {}

    /** Start selecting PDF text; false when this page shows no PDF. */
    fun pdfSelectStart(): Boolean {
        val d = doc ?: return false
        if (d.pdfSource() == null) return false
        clearSelection()
        pdfSelecting = true
        pdfSel = null
        pdfPlace = PdfPages.pageRect(d)
        invalidate()
        return true
    }

    fun stopPdfSelect() {
        if (!pdfSelecting && pdfSel == null) return
        pdfSelecting = false
        pdfFrom = null
        pdfSel = null
        invalidate()
    }

    private fun handlePdfSelect(e: MotionEvent) {
        val d = doc ?: return
        val place = PdfPages.pageRect(d)?.also { pdfPlace = it } ?: pdfPlace ?: return
        if (place.width() <= 0f || place.height() <= 0f) return
        val nx = (toPageX(e.x) - place.left) / place.width()
        val ny = (toPageY(e.y) - place.top) / place.height()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pdfFrom = floatArrayOf(nx, ny); pdfSel = null }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                val a = pdfFrom ?: return
                val sel = d.pdfSelect(a[0], a[1], nx, ny)
                pdfSel = sel.takeIf { it.words > 0u }
                if (e.actionMasked == MotionEvent.ACTION_UP) {
                    pdfFrom = null
                    pdfSel?.let { onPdfSelection(it.text) }
                }
            }
            MotionEvent.ACTION_CANCEL -> { pdfFrom = null; pdfSel = null }
        }
        invalidate()
    }

    private fun drawPdfSelection(canvas: Canvas) {
        val sel = pdfSel ?: return
        val pl = pdfPlace ?: return
        for (b in sel.boxes) canvas.drawRect(
            pl.left + b.x0 * pl.width(), pl.top + b.y0 * pl.height(),
            pl.left + b.x1 * pl.width(), pl.top + b.y1 * pl.height(), pdfPaint)
    }
    /** Viewer of a read-only shared notebook: touches only pan and zoom. */
    var readOnly = false
    /**
     * Horizontal page scrolling: pages fit the screen and a sideways pan past the edge of the
     * page turns to the next (left) or previous (right) page, like a book.
     */
    var horizontal = false
        set(value) { field = value; fit() }
    /** Turn the page by +1 or -1; returns false when there is no such page. */
    var onPageTurn: (Int) -> Boolean = { false }
    private var slide: android.animation.ValueAnimator? = null
    /** Every ink tool's own size and colour ([ToolSettings]); saved by EditingUi. */
    var toolSettings = ToolSettings()
    /** Colour of the current pen, pencil or brush ([nib]); each keeps its own. */
    var penColor: Int
        get() = toolSettings.color(keyOf(nib))
        set(v) = toolSettings.setColor(keyOf(nib), v)
    var highlighterColor: Int
        get() = toolSettings.color(ToolKey.HIGHLIGHTER)
        set(v) = toolSettings.setColor(ToolKey.HIGHLIGHTER, v)
    /** Width of the current pen, pencil or brush ([nib]); each keeps its own. */
    var penWidth: Double
        get() = toolSettings.size(keyOf(nib))
        set(v) = toolSettings.setSize(keyOf(nib), v)
    /** Line style of the tool in use (pen family or highlighter): `solid`, `dashed` or `dotted`. */
    var lineDash: String
        get() = toolSettings.dash(keyOf(if (tool == Tool.HIGHLIGHTER) Tool.HIGHLIGHTER else nib))
        set(v) = toolSettings.setDash(keyOf(if (tool == Tool.HIGHLIGHTER) Tool.HIGHLIGHTER else nib), v)
    /** Advanced: stretch of the dashes and of the gaps of the tool in use (1 = the usual pattern). */
    val lineDashLength: Float get() = toolSettings.dashLength(keyOf(if (tool == Tool.HIGHLIGHTER) Tool.HIGHLIGHTER else nib))
    val lineDashGap: Float get() = toolSettings.dashGap(keyOf(if (tool == Tool.HIGHLIGHTER) Tool.HIGHLIGHTER else nib))
    fun setLineDashPattern(length: Float, gap: Float) =
        toolSettings.setDashPattern(keyOf(if (tool == Tool.HIGHLIGHTER) Tool.HIGHLIGHTER else nib), length, gap)
    var highlighterWidth: Double
        get() = toolSettings.size(ToolKey.HIGHLIGHTER)
        set(v) = toolSettings.setSize(ToolKey.HIGHLIGHTER, v)
    /** Radius of the eraser in the mode chosen ([partialEraser]); each mode keeps its own. */
    var eraserRadius: Double
        get() = toolSettings.size(eraserKey(partialEraser))
        set(v) = toolSettings.setSize(eraserKey(partialEraser), v)

    /** The settings of tool [t]; tools without their own (select, text…) use the current nib's. */
    fun keyOf(t: Tool): ToolKey = when (t) {
        Tool.PENCIL -> ToolKey.PENCIL
        Tool.BRUSH -> ToolKey.BRUSH
        Tool.HIGHLIGHTER -> ToolKey.HIGHLIGHTER
        Tool.ERASER -> eraserKey(partialEraser)
        Tool.PEN -> ToolKey.PEN
        else -> keyOf(nib) // nib is a pen, pencil or brush
    }

    private fun eraserKey(partial: Boolean) = if (partial) ToolKey.ERASER_AREA else ToolKey.ERASER_STROKE

    /** Radius of the eraser that is erasing now (the stylus's eraser end may use the other mode). */
    private fun erasingRadius(): Double = toolSettings.size(eraserKey(partialErasing)) * (if (erasing && eraserGrows) scribble.scale else 1.0)

    /** Rubbing frantically makes the eraser bigger (Settings → Pen and touch; on by default). */
    var eraserGrows = true
    private val scribble = ScribbleGrow()
    /** Stylus pressure varies the line width; off, every stroke has an even width. */
    var pressure = true
    /** Shape tidying (E2.8): free, suggest or auto; snapping to grid and shapes (E2.9). */
    var tidyMode = uniffi.nb_ffi.TidyMode.FREE
    var snapping = true
    /** Alignment guides and snapping while a selection is moved or resized (E2.9). */
    var smartGuides = true
    /** Guide lines shown while a selection is dragged. */
    private var guides: List<uniffi.nb_ffi.GuideLine> = emptyList()
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFFE0409A.toInt()
    }
    val autoShapes get() = tidyMode != uniffi.nb_ffi.TidyMode.FREE
    /** A stroke was kept with a suggested shape (tidy mode "suggest"): its id. */
    var onShapeSuggested: (String) -> Unit = {}
    /** Virtual instruments (E2.10). */
    val instruments by lazy { InstrumentOverlay(density) }
    private var guidedStart: Double? = null
    /** What one finger does once a stylus has been used (default: erase when dragged, select when tapped). */
    var fingerAction = FingerAction.ERASE
    /**
     * One finger that erases: undecided until it moves past a small slop (erase) or lifts (tap:
     * select). The slop is 4 dp, not the system's scroll slop (8 dp or more), so erasing starts
     * as soon as the finger really moves; a tap moves far less than that.
     */
    private val fingerTap = TapOrDrag(
        minOf(android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat(), FINGER_ERASE_SLOP_DP * resources.displayMetrics.density),
    )
    /** That finger went down on the selection or one of its handles: it moves, scales or turns it. */
    private var fingerMovesSelection = false
    /** Eraser tool erases only what it touches (P1-11) instead of whole strokes. */
    var partialEraser = false
    /** The stylus eraser end erases partially (else whole strokes). */
    var eraserEndPartial = false
    /** Stylus side button held: 0 stroke eraser, 1 partial eraser, 2 nothing (draw). */
    var sideButton = 0
    /** Select tool draws a free-form lasso instead of a rectangle (P1-14). */
    var lasso = false
    /**
     * The stylus is lassoing (or moving the selection) because a finger holds the page
     * ([PointerKind.HOLD]); the pointer id of that stylus, or -1.
     */
    private var holdStylus = -1
    /**
     * The stroke in progress is a straight line from where the pen landed to where it is, because
     * two fingers hold the page ([PointerKind.LINE_HOLD]): the core keeps it as a held shape.
     */
    private var lineMode = false
    /** Tap on an attached file with the Select tool (P1-19). */
    var onAttachmentTap: (id: String) -> Unit = {}

    /** Called after every committed change (stroke, erase, undo…). */
    var onChanged: () -> Unit = {}
    /** Called when a finger or pen stroke has just been committed (automatic handwriting conversion waits for a pause after it). */
    var onStrokeEnded: () -> Unit = {}
    /** True while a stroke is being drawn. */
    val isDrawing: Boolean get() = drawing

    /** Selected item ids (Select tool); empty when nothing is selected. */
    var selection: List<String> = emptyList()
        private set
    /** Called when the selection changes (size of the new selection). */
    var onSelectionChanged: (Int) -> Unit = {}
    /** A selection rectangle over PDF text with no objects in it (P1-23): the text it covers. */
    var onPdfTextSelected: (String) -> Unit = {}
    private var selBounds: RectF? = null
    private var band: RectF? = null          // rubber band in page coordinates
    private var lassoPts: ArrayList<Float>? = null // lasso path in page coordinates
    private var dragFrom: FloatArray? = null // page point where a move started
    private var dragDx = 0f
    private var dragDy = 0f
    /** Handle being dragged: 0 none (move), 1 scale, 2 rotate (P1-15). */
    private var handle = 0
    private var tfScale = 1f
    private var tfAngle = 0f
    /** Preview transform of the selection while it is moved, scaled or rotated. */
    private val selMatrix = Matrix()
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2F5BD3.toInt() }
    private val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFF2F5BD3.toInt()
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(8f, 6f), 0f)
    }

    fun clearSelection() {
        if (selection.isEmpty() && band == null && lassoPts == null) return
        selection = emptyList()
        selBounds = null
        band = null
        lassoPts = null
        onSelectionChanged(0)
        invalidate()
    }

    private fun updateSelBounds() {
        val b = doc?.boundsOf(selection)
        selBounds = if (b == null || b.size < 4) null else RectF(b[0], b[1], b[0] + b[2], b[1] + b[3])
    }

    /**
     * A colour was tapped while something is selected: the selection takes [argb] (ink of any
     * tool, text, maths, plots; highlighters stay see-through) as one undo step, and stays
     * selected so another colour can be tried. False when nothing is selected (the colour is
     * then the pen's, as before).
     */
    fun recolorSelection(argb: Int): Boolean {
        val d = doc ?: return false
        if (selection.isEmpty() || readOnly) return false
        if (d.recolorItems(selection, (argb and 0xFFFFFF).toUInt()) > 0u) {
            refresh()
            onChanged()
        }
        return true
    }

    /** After duplicate/delete from the UI: select `ids` (may be empty). */
    fun select(ids: List<String>) {
        selection = ids
        updateSelBounds()
        onSelectionChanged(ids.size)
        invalidate()
    }

    /** Renders maths blocks (set by the activity). */
    var math: MathRenderer? = null
    private var maths: List<uniffi.nb_ffi.MathBlock> = emptyList()
    private val mathPlaceholder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x55888888
    }

    private var plots: List<uniffi.nb_ffi.PlotBlock> = emptyList()

    // Dragging a free point of a construction (E2.6) with the Plot tool.
    private var dragPlot: String? = null
    private var dragPoint: String? = null
    private var dragLines: List<String>? = null
    private var dragMoved = false

    /** Free point of a plot under (x, y) page units, within ~14 screen px: (plot id, name). */
    private fun freePointAt(x: Float, y: Float): Pair<String, String>? {
        val r = 14f * density / s
        for (p in plots.asReversed()) {
            val m = p.markers.firstOrNull { it.kind == "free" && hypot(it.x - x, it.y - y) <= r } ?: continue
            return p.id to m.label
        }
        return null
    }

    /** The shape tool: one pointer draws, reshapes or picks a figure (other pointers are ignored). */
    private fun handleShape(e: MotionEvent) {
        val d = doc ?: return
        if (e.pointerCount > 1 && e.actionMasked != MotionEvent.ACTION_CANCEL) return
        val i = e.actionIndex
        val changed = shapes.touch(d, e.actionMasked, toPageX(e.getX(i)), toPageY(e.getY(i)), s, snapping,
            inkToolOf(nib), colorFor(nib), widthFor(nib))
        val hide = shapes.hiddenKey
        val want = if (hide == null) emptySet() else setOf(hide)
        if (want != hidden && !erasing) hidden = want
        if (changed) invalidate()
    }

    private fun handleGraph(e: MotionEvent) {
        val d = doc ?: return
        val g = graphs ?: return
        if (e.pointerCount > 1 && e.actionMasked != MotionEvent.ACTION_CANCEL) return
        val i = e.actionIndex
        val changed = g.touch(d, e.actionMasked, toPageX(e.getX(i)), toPageY(e.getY(i)), s, snapping,
            inkToolOf(nib), colorFor(nib), widthFor(nib))
        val hide = g.hiddenKey
        val want = if (hide == null) emptySet() else setOf(hide)
        if (want != hidden && !erasing) hidden = want
        if (changed) invalidate()
    }

    private fun leaveGraphs() {
        graphs?.reset()
        if (!erasing) hidden = emptySet()
        invalidate()
    }

    /** The pen in use (graph mode's ready graphs are drawn with it). */
    fun penNow(): Triple<uniffi.nb_ffi.InkTool, Int, Double> = Triple(inkToolOf(nib), colorFor(nib), widthFor(nib))

    /** Leaving the shape tool: a polygon being placed is added as it is. */
    private fun leaveShapes() {
        shapes.finish(doc, inkToolOf(nib), colorFor(nib).toUInt(), widthFor(nib))
        shapes.reset()
        if (!erasing) hidden = emptySet()
        invalidate()
    }

    /** Finish the free polygon or polyline being placed (the bar's Finish). */
    fun finishShape() {
        shapes.finish(doc, inkToolOf(nib), colorFor(nib).toUInt(), widthFor(nib))
        invalidate()
    }

    private fun handlePlot(e: MotionEvent) {
        val x = toPageX(e.x)
        val y = toPageY(e.y)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = if (readOnly) null else freePointAt(x, y)
                dragPlot = hit?.first
                dragPoint = hit?.second
                dragLines = null
                dragMoved = false
            }
            MotionEvent.ACTION_MOVE -> {
                val id = dragPlot ?: return
                val d = doc ?: return
                // Snap to half units, like a squared exercise book.
                val lines = d.movePlotPoint(id, dragPoint!!, x.toDouble(), y.toDouble(), 0.5) ?: return
                if (lines == dragLines) return
                dragLines = lines
                dragMoved = true
                val preview = d.previewPlot(id, lines) ?: return
                plots = plots.map { if (it.id == id) preview else it }
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val id = dragPlot
                val lines = dragLines
                dragPlot = null
                if (id != null && dragMoved && lines != null) {
                    // One undoable, synced change for the whole drag.
                    val p = plots.firstOrNull { it.id == id }
                    if (p != null) runCatching { doc?.setPlot(id, lines, p.x0, p.x1, p.y0, p.y1) }
                    refresh()
                    onChanged()
                } else if (id == null) {
                    onPlotTap(x, y, doc?.plotAt(x.toDouble(), y.toDouble()))
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                dragPlot = null
                refresh()
            }
        }
    }
    private var images: List<uniffi.nb_ffi.ImageBlock> = emptyList()
    private var attachments: List<uniffi.nb_ffi.AttachmentBlock> = emptyList()

    /** Plot tool tap at page coordinates, with the id of the plot there (if any). */
    var onPlotTap: (x: Float, y: Float, blockId: String?) -> Unit = { _, _, _ -> }

    /** Maths tool tap at page coordinates, with the id of the maths block there (if any). */
    var onMathTap: (x: Float, y: Float, blockId: String?) -> Unit = { _, _, _ -> }

    /** Text tool tap at page coordinates, with the id of the text block there (if any). */
    var onTextTap: (x: Float, y: Float, blockId: String?) -> Unit = { _, _, _ -> }

    // Text blocks: laid out once per key (a key changes whenever the block does).
    private class CachedText(val block: uniffi.nb_ffi.TextBlock, val layout: android.text.StaticLayout)
    private var texts: List<CachedText> = emptyList()
    private val textLayouts = HashMap<String, CachedText>()

    /** Page size in page units, from the page (A4 portrait until a page is set). */
    private var pageW = 794f
    private var pageH = 1123f
    /** Infinite canvas page (P1-06): no paper edges, zoom 5 %–3 200 %. */
    private var infinite = false
    private val density = resources.displayMetrics.density

    /** The shape tool (figures with draggable points); see [ShapeTool]. */
    val shapes = ShapeTool(context, density)

    /** Graph mode, from the optional module "Graphs" ([GraphMode]); null while it is not installed. */
    var graphs: GraphMode? = null

    /** The middle of what the screen shows, in page units. */
    fun viewCentre(): FloatArray = floatArrayOf(toPageX(width / 2f), toPageY(height / 2f))

    // View transform: screen = page * s + (ox, oy)
    private var s = 1f
    private var ox = 0f
    private var oy = 0f
    private var fitted = false
    /** A stylus has been used on this tablet; restored from the preferences (EditingUi). */
    var stylusSeen = false
    /** Called the first time a stylus touches or hovers, so it can be stored. */
    var onStylusSeen: () -> Unit = {}
    /** Palm rejection (pointer classification); handedness set from the preferences. */
    val palm by lazy {
        val dm = resources.displayMetrics
        val xdpi = if (dm.xdpi in 100f..1000f) dm.xdpi else dm.density * 160f
        PalmRejection(xdpi / 25.4f).also { it.log = { m -> android.util.Log.i("KahieInput", m) } }
    }
    /** The stroke or erase in progress was started by the stylus (a palm must not cut it). */
    private var inkByStylus = false
    /** When the pointer that writes or erases went down (`eventTime`), see [interruptInk]. */
    private var inkDownAt = 0L
    /** The rest of this touch sequence is ignored (it started on a palm, or its owner left or was a palm). */
    private var ignoreRest = false

    private class CachedPath(val path: Path, val paint: Paint) {
        val bounds = RectF().also { path.computeBounds(it, true) }
    }
    /** What is left of strokes under the partial eraser, drawn while erasing. */
    private var erasePreview: List<CachedPath> = emptyList()
    private var partialErasing = false
    private val paths = HashMap<String, CachedPath>()
    private var order: List<String> = emptyList()
    private var hidden: Set<String> = emptySet()

    // Tile cache (P0-05) for pages with many strokes; see [InkTiles].
    private val tiles = InkTiles()
    /** Strokes from this many on are drawn through the tile cache (pref `tileCacheMin`; 0 = always, -1 = never). */
    private val tileMin = context.getSharedPreferences("kahie", android.content.Context.MODE_PRIVATE).getInt("tileCacheMin", 250)
    private var tileExcluded: List<String> = emptyList()
    private var exclMoving = false
    private var exclSelection: List<String>? = null
    private var exclHidden: Set<String>? = null

    // Wet ink
    private val wet = ArrayList<FloatArray>() // x, y, pressure, tilt (page coords)
    /** The stroke in progress as the core will store it ([PageDoc.currentGeometry]), rebuilt once per frame. */
    private var wetPath: CachedPath? = null
    private var wetDirty = false
    private var lastPressure = 0.5f
    /** Draws the stroke one frame ahead of the pen (pref `inkPrediction`, on by default). */
    private val predictor = InkPredictor()
    /** Kahie Extras' pen stabilisation: on for the stroke being written when both prefs are on. */
    private val kprefs = context.getSharedPreferences("kahie", android.content.Context.MODE_PRIVATE)
    private val stabiliser = PenStabiliser()
    private var stabilising = false
    private val predict = context.getSharedPreferences("kahie", android.content.Context.MODE_PRIVATE).getBoolean("inkPrediction", true)
    private var wetTool = Tool.PEN
    private var snapPreview: CachedPath? = null
    private var drawing = false
    private var fastWet = false // the current stroke is drawn by [wetInk]
    /** The stroke in progress on [frontInk], or null when it is drawn only by this view. */
    private var frontCurrent: FrontStroke? = null
    /** The page under a translucent stroke, recorded once per stroke for [frontInk]. */
    private var frontUnder: android.graphics.RenderNode? = null
    private var erasing = false
    private var lastErase: FloatArray? = null
    private var activePointer = -1
    private var holdX = 0f
    private var holdY = 0f
    private val handler = Handler(Looper.getMainLooper())
    private val holdRunnable = Runnable { trySnap() }

    private val pagePaint = Paint().apply { color = Color.WHITE }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val shadowRect = RectF()
    private val rulePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val eraserPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x88333333.toInt()
        strokeWidth = 1.5f * density
    }
    private var eraserCursor: FloatArray? = null

    // Gestures (fingers when a stylus is in use, or two fingers any time)
    private var panning = false
    private var lastPanX = 0f
    private var lastPanY = 0f
    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            zoomAt(d.focusX, d.focusY, d.scaleFactor)
            return true
        }
    })

    init {
        shapes.onChanged = { refresh(); onChanged() }
        isFocusable = true
        setBackgroundColor(context.getColor(R.color.kahie_desk))
        // TalkBack: what this area is (P1-46); writing itself needs a stylus or a finger.
        contentDescription = context.getString(R.string.page_canvas)
    }

    // ---------- core sync ----------

    /** Re-read the item list from the core and build paths for new keys. */
    fun refresh() {
        val d = doc ?: return
        val inf = d.isInfinite()
        if (inf != infinite) {
            infinite = inf
            if (width > 0) fit()
        }
        val dims = d.pageDims()
        if (!infinite && (dims[0] != pageW || dims[1] != pageH)) {
            pageW = dims[0]
            pageH = dims[1]
            if (width > 0) fit()
        }
        attachments = d.attachmentBlocks()
        if (tool == Tool.SHAPE) shapes.sync(d)
        if (tool == Tool.GRAPH) graphs?.sync(d)
        val before = order
        order = d.layout()
        val live = order.toHashSet()
        // Tiles to redraw: where strokes went away or came in, or everything if the stacking changed.
        for ((k, p) in paths) if (k !in live) tiles.invalidate(inked(p))
        paths.keys.retainAll(live)
        for (key in order) if (key !in paths) d.geometry(key)?.let { val p = toPath(it); paths[key] = p; tiles.invalidate(inked(p)) }
        if (before.isNotEmpty() && order.size > 1) {
            val was = before.toHashSet()
            if (before.filter { it in live } != order.filter { it in was }) tiles.invalidateAll()
        }
        maths = d.mathBlocks()
        plots = d.plotBlocks()
        images = d.imageBlocks()
        val blocks = d.textBlocks()
        textLayouts.keys.retainAll(blocks.map { it.key }.toSet())
        texts = blocks.map { b -> textLayouts.getOrPut(b.key) { CachedText(b, RichText.layout(b.text, b.spans, b.width, b.size, b.color)) } }
        invalidate()
    }

    private fun layoutText(text: String, width: Float, size: Float, color: UInt): android.text.StaticLayout {
        val paint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = (color.toInt() and 0xFFFFFF) or (0xFF shl 24)
            TypesetFont.current?.let { typeface = it }
        }
        return android.text.StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt().coerceAtLeast(20)).build()
    }

    /** Height in page units that `text` takes when wrapped to `width` (for new and edited blocks). */
    fun measureText(text: String, width: Float, size: Float): Float = layoutText(text, width, size, 0u).height.toFloat()

    /** Height of a rich text block (P1-17). */
    fun measureRich(text: String, spans: List<uniffi.nb_ffi.RichSpan>, width: Float, size: Float): Float =
        RichText.height(text, spans, width, size)

    /** Page area a stroke covers, with room for its line width. */
    private fun inked(p: CachedPath): RectF {
        val pad = p.paint.strokeWidth / 2 + 2f
        return RectF(p.bounds.left - pad, p.bounds.top - pad, p.bounds.right + pad, p.bounds.bottom + pad)
    }

    private fun toPath(g: RenderItem): CachedPath {
        val c = g.coords
        val path = Path()
        Coords.addTo(path, c, g.closed)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = (g.color.toInt() and 0xFFFFFF) or (0xFF shl 24)
            alpha = (g.alpha * 255).toInt()
            if (g.alpha < 1f) blendMode = BlendMode.MULTIPLY
            if (g.kind == GeometryKind.FILL) {
                style = Paint.Style.FILL
            } else {
                style = Paint.Style.STROKE
                strokeWidth = g.width
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
        }
        return CachedPath(path, paint)
    }

    // ---------- view transform ----------

    fun fit() {
        if (width == 0) return
        if (infinite) {
            // Zoom to fit the content (or an A4 sheet at the origin when empty).
            val e = doc?.pageExtent() ?: return
            s = min(width / e[2], height / e[3]).coerceIn(minZoom(), min(maxZoom(), 1.5f * density))
            ox = (width - e[2] * s) / 2 - e[0] * s
            oy = (height - e[3] * s) / 2 - e[1] * s
            invalidate()
            return
        }
        s = min((width - 32 * density) / pageW, 1.5f * density)
        if (horizontal) s = min(s, (height - 32 * density) / pageH)
        ox = (width - pageW * s) / 2
        oy = if (horizontal) (height - pageH * s) / 2 else 16 * density
        invalidate()
    }

    /** Space left of the page when it is centred, or the 16 dp margin when it is wider. */
    private fun restGap() = max(16 * density, (width - pageW * s) / 2)

    /** End of a pan in horizontal mode: turn the page or settle back to the page edge. */
    private fun settleHorizontal() {
        val gap = restGap()
        val pulledLeft = (width - (ox + pageW * s)) - gap // past the right edge
        val pulledRight = ox - gap // past the left edge
        val threshold = width * 0.2f
        val dir = when {
            pulledLeft > threshold -> 1
            pulledRight > threshold -> -1
            else -> 0
        }
        if (dir != 0 && onPageTurn(dir)) {
            // The new page slides in from the side the gesture came from.
            fit()
            val target = ox
            animateOx(target + dir * width, target)
            return
        }
        // Back to the nearest edge (or centred if the page is narrower than the view).
        val target = if (pageW * s + 2 * gap <= width) (width - pageW * s) / 2
            else ox.coerceIn(width - gap - pageW * s, gap)
        animateOx(ox, target)
    }

    private fun animateOx(from: Float, to: Float) = animateAxis(from, to, vertical = false)

    private fun animateAxis(from: Float, to: Float, vertical: Boolean) {
        slide?.cancel()
        if (from == to) { invalidate(); return }
        slide = android.animation.ValueAnimator.ofFloat(from, to).apply {
            duration = 220
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener {
                if (vertical) oy = it.animatedValue as Float else ox = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    /**
     * End of a pan in vertical mode: pulled far enough past the bottom (or top) edge of the page,
     * the next (or previous) page turns in; otherwise the page settles back inside its edges.
     */
    private fun settleVertical() {
        if (infinite) return
        val gap = 16 * density
        val ph = pageH * s
        // Resting range of the page's top edge: pinned at the margin when the page fits.
        val lo = if (ph + 2 * gap <= height) gap else height - gap - ph
        val hi = gap
        val threshold = height * 0.15f
        val dir = when {
            lo - oy > threshold -> 1 // page bottom pulled up: continue to the next page
            oy - hi > threshold -> -1
            else -> 0
        }
        if (dir != 0 && onPageTurn(dir)) {
            fit()
            // Moving back lands on the end of the previous page, as if scrolling on.
            val target = if (dir < 0) min(gap, height - gap - pageH * s) else oy
            oy = target
            animateAxis(target + dir * height, target, vertical = true)
            return
        }
        animateAxis(oy, oy.coerceIn(lo, hi), vertical = true)
    }

    private fun minZoom() = if (infinite) 0.05f * density else 0.15f * density
    private fun maxZoom() = if (infinite) 32f * density else 8f * density

    /** Current zoom in percent (100 = page units at 1 dp). */
    fun zoomPercent(): Int = (s / density * 100).toInt()

    private fun zoomAt(fx: Float, fy: Float, factor: Float) {
        val ns = (s * factor).coerceIn(minZoom(), maxZoom())
        val wx = (fx - ox) / s
        val wy = (fy - oy) / s
        s = ns
        ox = fx - wx * s
        oy = fy - wy * s
        invalidate()
    }

    private fun toPageX(x: Float) = (x - ox) / s
    private fun toPageY(y: Float) = (y - oy) / s

    /** Bounds of the selection in view pixels, or null when nothing is selected. */
    fun selectionOnScreen(): RectF? = selBounds?.let { RectF(it.left * s + ox, it.top * s + oy, it.right * s + ox, it.bottom * s + oy) }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (!fitted) { fit(); fitted = true }
    }

    // ---------- drawing ----------

    override fun onDraw(canvas: Canvas) {
        val t0 = System.nanoTime()
        drawAll(canvas)
        if (remotePens.isNotEmpty()) drawRemotePens(canvas)
        Diagnostics.time("page draw", (System.nanoTime() - t0) / 1e6)
        frontDrawn()
        val v = floatArrayOf(s, ox, oy, width.toFloat(), height.toFloat())
        if (!v.contentEquals(lastView)) {
            lastView = v
            moveHeld() // the page moved: the held strokes move with it
            onViewChanged()
        }
    }

    // ---------- other devices' pens (Sync on this Wi-Fi, LanSync.kt) ----------

    /** This device's pen on the page (page units; `down` false on lift), for paired devices. */
    var onPen: (x: Float, y: Float, down: Boolean) -> Unit = { _, _, _ -> }

    private class RemotePen(val name: String, val x: Float, val y: Float, val active: Boolean, val at: Long)

    /** Pens of other devices writing on this page, by device id. */
    private val remotePens = LinkedHashMap<String, RemotePen>()
    private val remotePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val remoteLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12f * resources.displayMetrics.density }
    private val fadeRemote = Runnable { invalidate() }

    /** Show where another device's pen is ([x], [y] in page units); it fades after a few seconds. */
    fun showRemotePen(device: String, name: String, x: Float, y: Float, active: Boolean) {
        remotePens[device] = RemotePen(name, x, y, active, android.os.SystemClock.uptimeMillis())
        removeCallbacks(fadeRemote)
        postDelayed(fadeRemote, REMOTE_PEN_MS + 50)
        invalidate()
    }

    /** Forget other devices' pens (another page or notebook is shown). */
    fun clearRemotePens() {
        if (remotePens.isEmpty()) return
        remotePens.clear()
        invalidate()
    }

    private fun drawRemotePens(canvas: Canvas) {
        val now = android.os.SystemClock.uptimeMillis()
        remotePens.entries.removeAll { now - it.value.at > REMOTE_PEN_MS }
        val d = resources.displayMetrics.density
        val accent = context.getColor(R.color.kahie_accent)
        for (p in remotePens.values) {
            val age = (now - p.at).toFloat() / REMOTE_PEN_MS
            val alpha = ((if (p.active) 1f else 0.6f) * (1f - age * age)).coerceIn(0f, 1f)
            val vx = p.x * s + ox
            val vy = p.y * s + oy
            remotePaint.style = Paint.Style.FILL
            remotePaint.color = accent
            remotePaint.alpha = (alpha * 255).toInt()
            canvas.drawCircle(vx, vy, 5f * d, remotePaint)
            remotePaint.style = Paint.Style.STROKE
            remotePaint.strokeWidth = 1.5f * d
            remotePaint.color = android.graphics.Color.WHITE
            remotePaint.alpha = (alpha * 255).toInt()
            canvas.drawCircle(vx, vy, 5f * d, remotePaint)
            // The device's name in a small pill above the pen.
            val w = remoteLabel.measureText(p.name)
            val pad = 4f * d
            val top = vy - 12f * d - remoteLabel.textSize - 2 * pad
            remotePaint.style = Paint.Style.FILL
            remotePaint.color = accent
            remotePaint.alpha = (alpha * 230).toInt()
            canvas.drawRoundRect(vx - w / 2 - pad, top, vx + w / 2 + pad, top + remoteLabel.textSize + 2 * pad, 6f * d, 6f * d, remotePaint)
            remoteLabel.color = android.graphics.Color.WHITE
            remoteLabel.alpha = (alpha * 255).toInt()
            canvas.drawText(p.name, vx - w / 2, top + pad + remoteLabel.textSize * 0.85f, remoteLabel)
        }
        if (remotePens.isNotEmpty()) postInvalidateDelayed(100)
    }

    /** Called after a frame when the zoom, the pan or the size changed (the page panel's viewport box follows it). */
    var onViewChanged: () -> Unit = {}
    private var lastView = FloatArray(0)

    /** The part of the page in view, in page units; null before the view has a size. */
    fun viewRect(): RectF? = if (width == 0) null else RectF(toPageX(0f), toPageY(0f), toPageX(width.toFloat()), toPageY(height.toFloat()))

    /** The sheet, or on an endless page its content: what the page panel's thumbnail shows (see [PageRenderer.exportArea]). */
    fun contentArea(): RectF? = doc?.let { PageRenderer.exportArea(it) }

    /** Whether the open page is endless (no fixed sheet). */
    fun isEndless() = infinite

    /** Move the view so the point ([x], [y]) of the page (page units) is at its centre, keeping the zoom. */
    fun centerOnPoint(x: Float, y: Float) {
        if (width == 0) return
        slide?.cancel()
        ox = width / 2f - x * s
        oy = height / 2f - y * s
        invalidate()
    }

    /**
     * While a stroke is being written, everything under it is the same on every frame. It is
     * recorded once (a hardware display list) and replayed, so each frame only rebuilds the
     * wet stroke instead of walking the whole page again. Dropped when the stroke ends, the
     * view changes, or something under the stroke is still loading ([underStale]).
     */
    private var underNode: android.graphics.RenderNode? = null
    private var underStale = false

    private fun dropUnder() { underNode = null }

    private fun drawAll(canvas: Canvas) {
        if (drawing && !fastWet && canvas.isHardwareAccelerated && width > 0 && height > 0) {
            var node = underNode
            if (node == null || underStale || node.width != width || node.height != height) {
                if (underStale) frontUnder = null // the overlay's copy is out of date too
                underStale = false
                node = node ?: android.graphics.RenderNode("kahie-under")
                node.setPosition(0, 0, width, height)
                val rc = node.beginRecording(width, height)
                try { drawUnder(rc) } finally { node.endRecording() }
                underNode = node
            }
            canvas.drawRenderNode(node)
        } else {
            dropUnder()
            drawUnder(canvas)
        }
        canvas.save()
        canvas.translate(ox, oy)
        canvas.scale(s, s)
        drawOver(canvas)
        canvas.restore()
        eraserCursor?.let { canvas.drawCircle(it[0], it[1], (if (erasing) erasingRadius() else eraserRadius).toFloat() * density, eraserPaint) }
    }

    /** The page and its ink, without the stroke in progress and what is drawn on top of it. */
    private fun drawUnder(canvas: Canvas) {
        canvas.save()
        val boardColor = Paper.background(doc?.template() ?: "lined")
        pagePaint.color = boardColor
        if (infinite) canvas.drawColor(boardColor)
        canvas.translate(ox, oy)
        canvas.scale(s, s)
        // Visible area in page units, to skip what is off screen.
        val view = RectF(toPageX(0f), toPageY(0f), toPageX(width.toFloat()), toPageY(height.toFloat()))
        if (infinite) {
            drawInfiniteTemplate(canvas, doc?.template() ?: "blank", view)
        } else {
            // A soft shadow: a few faint, growing layers lower than the page, the same size on
            // screen at any zoom (lifted paper instead of a hard grey edge).
            val u = density / s
            for (i in 1..4) {
                val g = i * 1.5f * u
                shadowPaint.alpha = 20 - i * 3
                shadowRect.set(-g, -g + i * 1.2f * u, pageW + g, pageH + g + i * 1.2f * u)
                canvas.drawRoundRect(shadowRect, g, g, shadowPaint)
            }
            canvas.drawRect(0f, 0f, pageW, pageH, pagePaint)
            drawTemplate(canvas, doc?.template() ?: "lined")
        }
        doc?.let { PageRenderer.drawBackground(canvas, it, PageRenderer.Live(s, view) { underStale = true; invalidate() }) }
        val moving = (dragFrom != null || handle != 0) && selection.isNotEmpty()
        doc?.let { d ->
            for (img in images) { // under the ink, so it can be annotated
                if (img.key in hidden) continue
                canvas.save()
                if (moving && img.id in selection) canvas.concat(selMatrix)
                PageRenderer.drawImage(canvas, d, img)
                canvas.restore()
            }
        }
        // Plots too, so ink written over a plot stays on top of it (it used to vanish under the
        // plot's white box). Plots are transparent unless they ask for a white background.
        for (p in plots) {
            if (p.key in hidden) continue
            canvas.save()
            if (moving && p.id in selection) canvas.concat(selMatrix)
            PageRenderer.drawPlot(canvas, p, 1f / s * density)
            canvas.restore()
        }
        if (tileMin >= 0 && paths.size >= tileMin) {
            drawInkTiles(canvas, view, moving)
        } else {
            drawStrokes(canvas, view, moving, Strokes.ALL)
        }
        for (p in erasePreview) canvas.drawPath(p.path, p.paint)
        for (a in attachments) {
            if (a.key in hidden) continue
            canvas.save()
            if (moving && a.id in selection) canvas.concat(selMatrix)
            Attachments.draw(canvas, a, density / s)
            canvas.restore()
        }
        for (t in texts) {
            if (t.block.key in hidden) continue
            canvas.save()
            if (moving && t.block.id in selection) canvas.concat(selMatrix)
            canvas.translate(t.block.x, t.block.y)
            t.layout.draw(canvas)
            canvas.restore()
        }
        for (m in maths) {
            if (m.key in hidden) continue
            canvas.save()
            if (moving && m.id in selection) canvas.concat(selMatrix)
            canvas.translate(m.x, m.y)
            val r = math?.get(m.latex, m.size, (m.color.toInt() and 0xFFFFFF) or (0xFF shl 24))
            if (!app.kahie.maths.MathDraw.draw(canvas, r, m.latex, m.width, m.height)) {
                mathPlaceholder.strokeWidth = 1f / s * density
                canvas.drawRect(0f, 0f, m.width, m.height, mathPlaceholder)
            }
            canvas.restore()
        }
        drawPdfSelection(canvas)
        canvas.restore()
    }

    /** The stroke in progress, then the selection, guides and other overlays, in page units. */
    private fun drawOver(canvas: Canvas) {
        drawWet(canvas)
        if (tool == Tool.SHAPE) shapes.draw(canvas, s)
        if (tool == Tool.GRAPH) graphs?.draw(canvas, s)
        bandPaint.strokeWidth = 1.5f * density / s
        band?.let { canvas.drawRect(it, bandPaint) }
        lassoPts?.let { pts ->
            if (pts.size >= 4) {
                val path = Path()
                path.moveTo(pts[0], pts[1])
                var i = 2
                while (i + 1 < pts.size) { path.lineTo(pts[i], pts[i + 1]); i += 2 }
                canvas.drawPath(path, bandPaint)
            }
        }
        selBounds?.let {
            val pad = 6f / s * density
            canvas.save()
            canvas.concat(selMatrix)
            canvas.drawRect(it.left - pad, it.top - pad, it.right + pad, it.bottom + pad, bandPaint)
            if ((tool == Tool.SELECT || tool == Tool.MATH || tool in INK_TOOLS) && !readOnly) {
                // Handles: scale at the bottom-right corner, rotate above the top edge.
                val r = 7f / s * density
                canvas.drawRect(it.right + pad - r, it.bottom + pad - r, it.right + pad + r, it.bottom + pad + r, handlePaint)
                val (hx, hy) = rotateHandle(it)
                canvas.drawLine(hx, it.top - pad, hx, hy, bandPaint)
                canvas.drawCircle(hx, hy, r, handlePaint)
            }
            canvas.restore()
        }
        if (guides.isNotEmpty()) {
            guidePaint.strokeWidth = 1.2f * density / s
            guidePaint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(6f * density / s, 4f * density / s), 0f)
            for (g in guides) {
                if (g.vertical) canvas.drawLine(g.at, g.from, g.at, g.to, guidePaint)
                else canvas.drawLine(g.from, g.at, g.to, g.at, guidePaint)
            }
        }
        instruments.draw(canvas, s)
        guidedStart?.let { start ->
            val sp = instruments.spec
            val last = wet.lastOrNull()
            if (sp != null && last != null) {
                val value = instruments.readingText(sp, start, doc?.instrumentReading(last[0].toDouble(), last[1].toDouble()) ?: 0.0)
                instruments.drawReading(canvas, s, value, last[0], last[1])
            }
        }
    }

    /** The strokes in `cull` (page units), straight from their paths. `moving` ones follow [selMatrix]. */
    private enum class Strokes { ALL, STILL, MOVING }

    private fun drawStrokes(canvas: Canvas, cull: RectF, moving: Boolean, which: Strokes) {
        // Strokes smaller than about a pixel on screen are skipped when zoomed far out.
        val tiny = 0.6f / s
        for (key in order) {
            if (key in hidden) continue
            val p = paths[key] ?: continue
            if (moving && key.substringBefore(':') in selection) {
                if (which == Strokes.STILL) continue
                canvas.save()
                canvas.concat(selMatrix)
                canvas.drawPath(p.path, p.paint)
                canvas.restore()
            } else {
                if (which == Strokes.MOVING) continue
                val b = p.bounds
                if (!RectF.intersects(b, cull) && !(b.isEmpty && cull.contains(b.left, b.top))) continue
                if (b.width() < tiny && b.height() < tiny) continue
                canvas.drawPath(p.path, p.paint)
            }
        }
    }

    /**
     * The same ink through the tile cache. Strokes being erased or moved are left out of the
     * tiles (the tiles under them are redrawn when that changes) and drawn here.
     */
    private fun drawInkTiles(canvas: Canvas, view: RectF, moving: Boolean) {
        val d = doc ?: return
        if (moving != exclMoving || selection !== exclSelection || hidden !== exclHidden) {
            val now = LinkedHashSet<String>(hidden)
            if (moving) for (key in order) if (paths.containsKey(key) && key.substringBefore(':') in selection) now.add(key)
            val old = tileExcluded.toHashSet()
            for (k in old) if (k !in now) paths[k]?.let { tiles.invalidate(inked(it)) }
            for (k in now) if (k !in old) paths[k]?.let { tiles.invalidate(inked(it)) }
            tileExcluded = now.toList()
            exclMoving = moving
            exclSelection = selection
            exclHidden = hidden
        }
        val more = tiles.draw(canvas, view, s, ox, oy, d, tileExcluded) { c, r -> drawStrokes(c, r, moving, Strokes.STILL) }
        if (moving) drawStrokes(canvas, view, true, Strokes.MOVING)
        if (more) { underStale = true; postInvalidateOnAnimation() }
    }

    private fun drawTemplate(canvas: Canvas, template: String) {
        rulePaint.strokeWidth = 1f / s * density
        Paper.draw(canvas, template, pageW, pageH, rulePaint)
    }

    // ---------- low-latency layer ----------

    private fun viewMatrix() = Matrix().apply { setScale(s, s); postTranslate(ox, oy) }

    /**
     * Put the stroke in progress on the low-latency layer, as the core will keep it, with a
     * shorter prediction than [drawWet] (that layer is about two frames closer to the pen).
     */
    private fun updateFront() {
        val f = frontInk ?: return
        val t0 = System.nanoTime()
        val d = doc
        val g = if (d == null || !drawing || fastWet || snapPreview != null || wetTool !in fastInkTools) null else {
            val ahead = if (predict && guidedStart == null) {
                predictor.predict(android.os.SystemClock.uptimeMillis(), InkPredictor.frontHorizonFor(display?.refreshRate ?: 60f))
            } else DoubleArray(0)
            d.currentGeometry((s / density).toDouble(), ahead.toList())
        }
        frontCurrent = g?.let { frontStroke(it) }
        pushFront()
        Diagnostics.time("fast ink", (System.nanoTime() - t0) / 1e6)
    }

    private fun frontStroke(g: RenderItem): FrontStroke? {
        val cp = toPath(g)
        val m = viewMatrix()
        if (g.alpha >= 1f) return FrontStroke(cp.path, cp.paint, m)
        // Translucent: multiplies with the page. Not along an instrument (drawn over the page).
        if (guidedStart != null || width <= 0 || height <= 0) return null
        val under = frontUnder ?: android.graphics.RenderNode("kahie-front-under").also { n ->
            n.setPosition(0, 0, width, height)
            val rc = n.beginRecording(width, height)
            try { drawUnder(rc) } finally { n.endRecording() }
            frontUnder = n
        }
        val b = RectF()
        cp.path.computeBounds(b, true)
        m.mapRect(b)
        val pad = (g.width * s / 2f) + 2f * density
        val clip = android.graphics.Rect(
            kotlin.math.floor(b.left - pad).toInt(), kotlin.math.floor(b.top - pad).toInt(),
            kotlin.math.ceil(b.right + pad).toInt(), kotlin.math.ceil(b.bottom + pad).toInt(),
        )
        val plain = Paint(cp.paint).apply { blendMode = null }
        return FrontStroke(cp.path, cp.paint, m, under, clip, plain)
    }

    /**
     * Take the stroke off the low-latency layer. Called in the same step as this view's own
     * change (the committed stroke, the snapped shape, nothing for a cancel): the layer hides
     * in step with this view's next frame, so the hand-over shows no gap and no double ink.
     */
    private fun dropFront(afterPage: Boolean = false) {
        val done = frontCurrent
        frontCurrent = null
        frontUnder = null
        if (done == null) return
        if (afterPage && frontInk != null) {
            // The layer hides on its own thread, and the kept stroke is drawn by this view in
            // the frames after the lift. The layer draws the same pixels as the page (the page
            // under a translucent stroke included), so the stroke stays on it until this view
            // has drawn the page a few times: no gap, and no visible double ink. It stays in
            // [frontHeld] even when the next stroke starts, so that one does not take it off
            // the layer too early. A tidied shape differs from the ink on the layer, so then
            // the hold is one frame.
            val tidied = tidyMode != uniffi.nb_ffi.TidyMode.FREE && tidyMode != uniffi.nb_ffi.TidyMode.SUGGEST
            frontHeld.add(done)
            if (frontHeld.size > 8) frontHeld.removeAt(0)
            hideAfterFrames = if (tidied) maxOf(hideAfterFrames, 1) else FRONT_HOLD_FRAMES
            postInvalidateOnAnimation()
        }
        pushFront()
    }

    /** Finished strokes still on the layer, until this view has drawn them (see [hideAfterFrames]). */
    private val frontHeld = ArrayList<FrontStroke>()

    /** Page frames still to be drawn before the finished strokes leave the layer (0: none pending). */
    private var hideAfterFrames = 0

    /** Show the held strokes and the stroke in progress on the layer, or hide it when there are none. */
    private fun pushFront() {
        val f = frontInk ?: return
        val list = ArrayList<FrontStroke>(frontHeld.size + 1)
        list.addAll(frontHeld)
        frontCurrent?.let { list.add(it) }
        if (list.isEmpty()) f.hide() else f.show(list)
    }

    /** The finished strokes go now (the page moved under them, or the document changed). */
    private fun dropHeld() {
        if (frontHeld.isEmpty() && hideAfterFrames == 0) return
        frontHeld.clear()
        hideAfterFrames = 0
        pushFront()
    }

    /**
     * The page moved or zoomed while strokes are held: draw them at the new place instead of
     * taking them off the layer, which could show a frame without them. A stroke that has the
     * page recorded under it (translucent ink) cannot move, so then they all go.
     */
    private fun moveHeld() {
        if (frontHeld.isEmpty()) return
        if (frontHeld.any { it.under != null }) { dropHeld(); return }
        val m = viewMatrix()
        for (i in frontHeld.indices) frontHeld[i].let { frontHeld[i] = FrontStroke(it.path, it.paint, m) }
        pushFront()
    }

    /** This view just drew a frame: count down the hold of the finished strokes on the layer. */
    private fun frontDrawn() {
        if (hideAfterFrames <= 0) return
        if (--hideAfterFrames == 0) dropHeld() else postInvalidateOnAnimation()
    }

    /** The pen lifted: the layer shows the stroke as it will be kept, without the predicted tip. */
    private fun finishFront() {
        if (frontInk == null || frontCurrent == null) return
        val g = doc?.currentGeometry((s / density).toDouble(), emptyList())
        val now = g?.let { frontStroke(it) }
        if (now != null) { frontCurrent = now; pushFront() }
    }

    /**
     * The stroke in progress. The core draws it with exactly the smoothing, simplification and
     * outline it will store, so the ink does not change when the pen lifts (it used to be drawn
     * differently while writing). A short predicted piece ahead of the pen hides display latency.
     */
    private fun drawWet(canvas: Canvas) {
        snapPreview?.let { canvas.drawPath(it.path, it.paint); return }
        if (!drawing || fastWet) return
        // On the low-latency layer already: drawing it here too would darken its edges.
        if (frontCurrent != null && frontInk?.working == true) return
        val d = doc ?: return
        val now = android.os.SystemClock.uptimeMillis()
        val ahead = if (predict && guidedStart == null) predictor.predict(now) else DoubleArray(0)
        if (wetDirty || ahead.isNotEmpty() || wetPath == null) {
            wetPath = d.currentGeometry((s / density).toDouble(), ahead.toList())?.let { toPath(it) }
            wetDirty = ahead.isNotEmpty() // drawn ahead: redraw without it if the pen stops
            if (wetDirty) postInvalidateDelayed((2 * predictor.horizonMs + 6).toLong())
        }
        wetPath?.let { canvas.drawPath(it.path, it.paint) }
    }

    /** Base width of an ink tool: its own setting ([toolSettings]). */
    private fun widthFor(t: Tool): Double = toolSettings.size(keyOf(t))

    /** Colour of an ink tool: its own setting. */
    private fun colorFor(t: Tool): Int = toolSettings.color(keyOf(t))

    private fun inkToolOf(t: Tool): InkTool = when (t) {
        Tool.HIGHLIGHTER -> InkTool.HIGHLIGHTER
        Tool.PENCIL -> InkTool.PENCIL
        Tool.BRUSH -> InkTool.BRUSH
        else -> InkTool.PEN
    }

    /** Paper pattern of an infinite canvas, drawn only where visible (none when far out). */
    private fun drawInfiniteTemplate(canvas: Canvas, template: String, v: RectF) {
        val step = when (template) {
            "grid", "dots", "axes" -> 24f
            "graph" -> 794f / 210f * 10f
            "lined" -> 32f
            "squares5", "seyes", "graph_red", "graph_grey" -> Paper.gridStep(template) ?: return
            else -> return
        }
        if (step * s < 6f) return
        rulePaint.strokeWidth = 1f / s * density
        rulePaint.color = if (template == "lined") 0xFFC9D8F0.toInt() else 0xFFDDE3EE.toInt()
        val x0 = kotlin.math.floor(v.left / step) * step
        val y0 = kotlin.math.floor(v.top / step) * step
        if (template == "dots") {
            rulePaint.color = 0xFFB8C0CC.toInt()
            var x = x0
            while (x <= v.right) {
                var y = y0
                while (y <= v.bottom) { canvas.drawCircle(x, y, 1.3f, rulePaint); y += step }
                x += step
            }
            return
        }
        var y = y0
        while (y <= v.bottom) { canvas.drawLine(v.left, y, v.right, y, rulePaint); y += step }
        if (template == "lined") return
        var x = x0
        while (x <= v.right) { canvas.drawLine(x, v.top, x, v.bottom, rulePaint); x += step }
    }

    private fun rotateHandle(b: RectF): Pair<Float, Float> =
        b.centerX() to b.top - 6f / s * density - 28f / s * density

    // ---------- input ----------

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val masked = e.actionMasked
        if (masked == MotionEvent.ACTION_DOWN || masked == MotionEvent.ACTION_POINTER_DOWN) {
            // Diagnostics: how long the event waited before the view saw it (a busy main thread shows here).
            val lag = android.os.SystemClock.uptimeMillis() - e.eventTime
            android.util.Log.i("KahieInput", "down ${MotionEvent.actionToString(masked)} tool=${e.getToolType(e.actionIndex)} t=${e.eventTime} lagMs=$lag pointers=${e.pointerCount}")
        }
        if (masked == MotionEvent.ACTION_DOWN) {
            palm.reset(); ignoreRest = false; fingerTap.cancel(); fingerMovesSelection = false
            if (holdStylus >= 0) { holdStylus = -1; selectAction(MotionEvent.ACTION_CANCEL, 0f, 0f) }
            if (turnIds != null) { turnIds = null; instruments.endTurn() }
        }
        val id = e.getPointerId(e.actionIndex)
        val r = try { handleTouch(e) } finally {
            when (masked) {
                MotionEvent.ACTION_POINTER_UP -> palm.up(id)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { palm.reset(); ignoreRest = false }
            }
        }
        return r
    }

    private fun isStylusTool(t: Int) = t == MotionEvent.TOOL_TYPE_STYLUS || t == MotionEvent.TOOL_TYPE_ERASER

    /**
     * Palm rejection (see [PalmRejection]): classify the pointer that went down, notice a finger
     * that grew into a palm or that Android cancelled, undo what a palm started, let a stylus that
     * lands while a palm rests write at once, and never let a palm cut a stylus stroke.
     * Returns true when the event is fully handled here.
     */
    private fun filterPalms(e: MotionEvent): Boolean {
        val masked = e.actionMasked
        val i = e.actionIndex
        val id = e.getPointerId(i)
        val toolType = e.getToolType(i)
        val isStylus = isStylusTool(toolType)
        when (masked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                palm.down(id, isStylus, toolType == PalmRejection.TOOL_TYPE_PALM, e.getX(i), e.getY(i), e.getTouchMajor(i), e.eventTime)
            MotionEvent.ACTION_MOVE -> for (k in 0 until e.pointerCount) {
                if (!isStylusTool(e.getToolType(k))) palm.move(e.getPointerId(k), e.getTouchMajor(k), e.getX(k), e.getY(k))
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP ->
                if (android.os.Build.VERSION.SDK_INT >= 33 && (e.flags and MotionEvent.FLAG_CANCELED) != 0) palm.markPalm(id)
        }
        // The pen lassoes while a finger holds the page: nothing else happens until it lifts.
        if (holdStylus >= 0) {
            holdSelect(e)
            return true
        }
        // What a finger started turned out to be a palm's: undo it (stroke and erase are transactions).
        if ((drawing || erasing) && !inkByStylus && palm.kindOf(activePointer) == PointerKind.PALM) {
            interruptInk(e)
            ignoreRest = true
        }
        // The same for a finger that had not yet erased or selected, or that was moving the selection.
        if ((fingerTap.pending || fingerMovesSelection) && palm.kindOf(activePointer) == PointerKind.PALM) {
            dropFinger()
            ignoreRest = true
        }
        if (panning && palm.palmDown) {
            panning = false
            ignoreRest = true
        }
        // A stylus landing while a palm (or a finger) is down: that hand is resting; write with the stylus.
        if (masked == MotionEvent.ACTION_POINTER_DOWN && isStylus) {
            if (turnIds != null) { turnIds = null; instruments.endTurn() }
            if ((drawing || erasing) && !inkByStylus) interruptInk(e)
            dropFinger()
            panning = false
            ignoreRest = true
            // A finger of the other hand holds the page still: the pen lassoes ([startHoldSelect]).
            if (palm.holdDown) {
                if (!drawing && !erasing && canHoldSelect(e)) {
                    startHoldSelect(e, i)
                    return true
                }
                palm.dropHold()
            }
            if (!drawing && !erasing && !readOnly && tool in INK_TOOLS) {
                ignoreRest = false
                lineMode = palm.lineHoldDown
                beginInk(e, i, TouchUse.DRAW)
                if (!drawing) lineMode = false
            }
            return true
        }
        // The undecided finger lifted while a palm stays down: still a tap. A selection move is dropped.
        if (masked == MotionEvent.ACTION_POINTER_UP && id == activePointer && (fingerTap.pending || fingerMovesSelection)) {
            if (palm.kindOf(id) != PointerKind.PALM && fingerTap.up(e.eventTime)) tapSelect(e.getX(i), e.getY(i))
            dropFinger()
            ignoreRest = true
            return true
        }
        // The pointer that was writing or erasing lifted while others (palms) stay down.
        if (masked == MotionEvent.ACTION_POINTER_UP && id == activePointer && (drawing || erasing)) {
            if (palm.kindOf(id) == PointerKind.PALM) interruptInk(e) else if (erasing) endErase() else endInk(e)
            ignoreRest = true
            return true
        }
        if (ignoreRest) {
            if (masked == MotionEvent.ACTION_DOWN || masked == MotionEvent.ACTION_POINTER_DOWN)
                android.util.Log.i("KahieInput", "ignored: ignoreRest set t=${e.eventTime}")
            if (masked == MotionEvent.ACTION_CANCEL) cancelInk(e)
            return true
        }
        // A palm (or the finger that held the page) going down or up changes nothing else.
        if ((masked == MotionEvent.ACTION_POINTER_DOWN || masked == MotionEvent.ACTION_POINTER_UP) &&
            palm.resting(id)) return true
        if (masked == MotionEvent.ACTION_DOWN && palm.kindOf(id) == PointerKind.PALM) {
            ignoreRest = true
            return true
        }
        return false
    }

    /**
     * The pen can lasso for the finger holding the page: an ink tool (the other tools already
     * select or place things), an editable page, and the finger not on an instrument (holding a
     * ruler and drawing along it stays as it is).
     */
    private fun canHoldSelect(e: MotionEvent): Boolean {
        if (readOnly || doc == null || tool !in INK_TOOLS) return false
        val hi = palm.holdId?.let { e.findPointerIndex(it) } ?: return false
        if (hi < 0) return false
        if (instruments.spec != null &&
            (instruments.dragging || instruments.contains(toPageX(e.getX(hi)), toPageY(e.getY(hi)), s))) return false
        return true
    }

    /**
     * Finger-hold lasso: the stylus [i] landed while a finger holds the page. On the selection or
     * its handles it moves, scales or turns it; elsewhere it draws a free-form lasso, whatever the
     * select tool's own shape, and what it circles is selected when the pen lifts. The tool
     * does not change: once the pen lifts the next stroke writes again, unless the finger still
     * holds the page.
     */
    private fun startHoldSelect(e: MotionEvent, i: Int) {
        requestUnbufferedDispatch(e)
        holdStylus = e.getPointerId(i)
        eraserCursor = null
        performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        selectAction(MotionEvent.ACTION_DOWN, toPageX(e.getX(i)), toPageY(e.getY(i)), freeform = true)
    }

    /** The rest of a finger-hold lasso, until its stylus lifts. */
    private fun holdSelect(e: MotionEvent) {
        val idx = e.findPointerIndex(holdStylus)
        val masked = e.actionMasked
        when {
            masked == MotionEvent.ACTION_CANCEL -> {
                holdStylus = -1
                ignoreRest = true
                selectAction(MotionEvent.ACTION_CANCEL, 0f, 0f)
            }
            idx < 0 -> {}
            masked == MotionEvent.ACTION_MOVE -> {
                // Every sample, so a quick circle keeps its shape.
                for (h in 0 until e.historySize) {
                    selectAction(MotionEvent.ACTION_MOVE, toPageX(e.getHistoricalX(idx, h)), toPageY(e.getHistoricalY(idx, h)))
                }
                selectAction(MotionEvent.ACTION_MOVE, toPageX(e.getX(idx)), toPageY(e.getY(idx)))
            }
            (masked == MotionEvent.ACTION_POINTER_UP || masked == MotionEvent.ACTION_UP) && e.actionIndex == idx -> {
                holdStylus = -1
                ignoreRest = true
                selectAction(MotionEvent.ACTION_MOVE, toPageX(e.getX(idx)), toPageY(e.getY(idx)))
                selectAction(MotionEvent.ACTION_UP, toPageX(e.getX(idx)), toPageY(e.getY(idx)))
            }
            // The finger lifting, or a palm landing, changes nothing: the lasso goes on with the pen.
        }
    }

    private fun handleTouch(e: MotionEvent): Boolean {
        if ((0 until e.pointerCount).any { isStylusTool(e.getToolType(it)) }) noteStylus(e)
        if (filterPalms(e)) return true
        val toolType = e.getToolType(e.actionIndex)
        val inkTool = tool in INK_TOOLS
        val use = FingerInput.use(toolType == MotionEvent.TOOL_TYPE_FINGER, stylusSeen, fingerAction, inkTool)
        val fingerNavOnly = use == TouchUse.NAVIGATE
        // Two or more real fingers (no palm, no stylus) navigate.
        val fingers = palm.fingerCount >= 2 && !palm.palmDown && !palm.stylusDown
        // A second finger: the first one was the start of a pinch or a two-finger tap, not a tap or an erase.
        if (fingers && (fingerTap.pending || fingerMovesSelection)) dropFinger()

        // A finger on an instrument moves, turns or opens it (E2.10); a second finger with it moves
        // and turns it with both fingers; two fingers elsewhere navigate.
        if (instruments.spec != null && !drawing && !erasing && toolType == MotionEvent.TOOL_TYPE_FINGER) {
            if (handleInstrumentTurn(e, fingers)) {
                invalidate()
                return true
            }
            if (fingers) {
                instruments.cancelDrag()
            } else if ((instruments.dragging || e.actionMasked == MotionEvent.ACTION_DOWN) &&
                instruments.touch(e.actionMasked, toPageX(e.x), toPageY(e.y), s)) {
                invalidate()
                return true
            }
        }

        // Two or more fingers, or fingers while a stylus is in use: pan and zoom.
        if (!drawing && !erasing && (fingers || (toolType == MotionEvent.TOOL_TYPE_FINGER && fingerNavOnly))) {
            return handleGesture(e)
        }
        if ((drawing || erasing) && !inkByStylus && fingers && e.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            // A second finger (not a palm) means the user is navigating: drop the finger's stroke,
            // or keep an erase that has gone on for a while ([interruptInk]). The two fingers are
            // a tap (undo) only if the first one went down a moment ago, not when it was erasing.
            interruptInk(e)
            val handled = handleGesture(e)
            tapStart = inkDownAt
            return handled
        }
        if (panning) return handleGesture(e)
        if (pdfSelecting && !drawing && !erasing && e.pointerCount == 1) { handlePdfSelect(e); return true }
        if (readOnly) return handleGesture(e)

        if (tool == Tool.SELECT && !drawing && !erasing && e.pointerCount == 1) {
            handleSelect(e)
            return true
        }
        if (tool == Tool.PLOT && !drawing && !erasing) {
            handlePlot(e)
            return true
        }
        if (tool == Tool.SHAPE && !drawing && !erasing) {
            handleShape(e)
            return true
        }
        if (tool == Tool.GRAPH && !drawing && !erasing) {
            handleGraph(e)
            return true
        }
        if (tool == Tool.MATH && !drawing && !erasing) {
            if (e.pointerCount == 1) handleMath(e)
            return true
        }
        if (tool == Tool.TEXT && !drawing && !erasing) {
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                val x = toPageX(e.x)
                val y = toPageY(e.y)
                onTextTap(x, y, doc?.textAt(x.toDouble(), y.toDouble()))
            }
            return true
        }
        if (fingerMovesSelection) {
            if (e.findPointerIndex(activePointer) == 0) handleSelect(e)
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) fingerMovesSelection = false
            return true
        }
        when (e.actionMasked) {
            // A finger that erases waits: dragged it erases, tapped it selects ([TapOrDrag]).
            MotionEvent.ACTION_DOWN -> if (use == TouchUse.ERASE) fingerDown(e) else beginInk(e, 0, use)
            MotionEvent.ACTION_MOVE -> {
                val idx = e.findPointerIndex(activePointer)
                if (idx < 0) return true
                if (fingerTap.pending) {
                    eraserCursor = floatArrayOf(e.getX(idx), e.getY(idx))
                    invalidate()
                    if (fingerTap.move(e.getX(idx), e.getY(idx))) {
                        if (selection.isNotEmpty()) clearSelection()
                        startErase(fingerTap.downX, fingerTap.downY, partialEraser)
                        moveErase(e, idx)
                    }
                } else if (erasing) moveErase(e, idx) else if (drawing) moveInk(e, idx)
            }
            MotionEvent.ACTION_UP -> {
                if (fingerTap.pending) {
                    eraserCursor = null
                    invalidate()
                    if (fingerTap.up(e.eventTime)) tapSelect(e.x, e.y)
                }
                else if (erasing) endErase() else if (drawing) endInk(e)
            }
            MotionEvent.ACTION_CANCEL -> { dropFinger(); interruptInk(e) }
        }
        return true
    }

    /** The two fingers moving and turning the instrument (pointer ids), while they do. */
    private var turnIds: Pair<Int, Int>? = null

    private fun fingerPair(e: MotionEvent, a: Int, b: Int): FingerPair? {
        val ia = e.findPointerIndex(a)
        val ib = e.findPointerIndex(b)
        if (ia < 0 || ib < 0) return null
        return FingerPair(
            toPageX(e.getX(ia)).toDouble(), toPageY(e.getY(ia)).toDouble(),
            toPageX(e.getX(ib)).toDouble(), toPageY(e.getY(ib)).toDouble(),
        )
    }

    /**
     * Two fingers on an instrument ([InstrumentGesture]): a second real finger landing while the
     * first one holds the instrument (or rests on it) starts a two-finger move and turn; lifting
     * one of the two ends it, and the other finger goes on moving the instrument. Returns true
     * when the event belongs to that gesture.
     */
    private fun handleInstrumentTurn(e: MotionEvent, fingers: Boolean): Boolean {
        val ids = turnIds
        if (ids == null) {
            if (e.actionMasked != MotionEvent.ACTION_POINTER_DOWN || e.pointerCount != 2 || !fingers) return false
            val firstIdx = if (e.actionIndex == 0) 1 else 0
            val held = instruments.dragging || instruments.contains(toPageX(e.getX(firstIdx)), toPageY(e.getY(firstIdx)), s)
            if (!held) return false
            val a = e.getPointerId(firstIdx)
            val b = e.getPointerId(e.actionIndex)
            val pair = fingerPair(e, a, b) ?: return false
            turnIds = a to b
            instruments.beginTurn(pair)
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val pair = fingerPair(e, ids.first, ids.second)
                if (pair != null) instruments.moveTurn(pair) else {
                    // One of them was lifted unseen (taken for a palm): keep the other one moving it.
                    val other = listOf(ids.first, ids.second).map { e.findPointerIndex(it) }.firstOrNull { it >= 0 }
                    turnIds = null
                    if (other != null) instruments.endTurn(toPageX(e.getX(other)), toPageY(e.getY(other))) else instruments.endTurn()
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val up = e.getPointerId(e.actionIndex)
                if (up == ids.first || up == ids.second) {
                    val other = e.findPointerIndex(if (up == ids.first) ids.second else ids.first)
                    turnIds = null
                    if (other >= 0) instruments.endTurn(toPageX(e.getX(other)), toPageY(e.getY(other))) else instruments.endTurn()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                turnIds = null
                instruments.endTurn()
                instruments.cancelDrag()
            }
        }
        // A third finger going down or up changes nothing.
        return true
    }

    /** One finger that erases went down: on the selection it moves it, elsewhere it waits to be a tap or a drag. */
    private fun fingerDown(e: MotionEvent) {
        requestUnbufferedDispatch(e)
        activePointer = e.getPointerId(0)
        inkByStylus = false
        inkDownAt = e.eventTime
        if (selection.isNotEmpty() && !readOnly && selectionPart(toPageX(e.x), toPageY(e.y)) >= 0) {
            fingerMovesSelection = true
            handleSelect(e)
            return
        }
        fingerTap.down(e.x, e.y, e.eventTime)
        // The eraser's ring shows under the finger at once, before it moves.
        eraserCursor = floatArrayOf(e.x, e.y)
        invalidate()
    }

    /** A finger tap (screen point): select the topmost item under it with its group, or clear the selection. */
    private fun tapSelect(sx: Float, sy: Float) {
        val d = doc ?: return
        val ids = d.selectAt(toPageX(sx).toDouble(), toPageY(sy).toDouble(), (12f * density / s).toDouble())
        if (ids.isEmpty()) clearSelection() else select(ids)
    }

    /** Forget the finger that had not decided yet, and drop a selection move it was making. */
    private fun dropFinger() {
        if (!erasing && eraserCursor != null) { eraserCursor = null; invalidate() }
        fingerTap.cancel()
        if (fingerMovesSelection) {
            fingerMovesSelection = false
            endDrag()
            invalidate()
        }
    }

    /** Which part of the selection is at page point (x, y): 1 scale handle, 2 rotate handle, 0 the box, -1 none. */
    private fun selectionPart(x: Float, y: Float): Int {
        val b = selBounds ?: return -1
        val pad = 12f / s * density
        val grab = 16f / s * density
        val rh = rotateHandle(b)
        return when {
            !readOnly && hypot(x - b.right - pad / 2, y - b.bottom - pad / 2) <= grab -> 1
            !readOnly && hypot(x - rh.first, y - rh.second) <= grab -> 2
            x >= b.left - pad && x <= b.right + pad && y >= b.top - pad && y <= b.bottom + pad -> 0
            else -> -1
        }
    }

    /** Start a stroke or an erase with pointer [i] (ACTION_DOWN, or a stylus landing beside a palm). */
    private fun beginInk(e: MotionEvent, i: Int, use: TouchUse) {
        requestUnbufferedDispatch(e)
        // Writing or erasing ends a selection made with a finger tap.
        if (selection.isNotEmpty()) clearSelection()
        activePointer = e.getPointerId(i)
        inkDownAt = e.eventTime
        val toolType = e.getToolType(i)
        inkByStylus = isStylusTool(toolType)
        val x = e.getX(i)
        val y = e.getY(i)
        // Stylus eraser end and side button (P1-11): mapped in the tool options.
        val side = (e.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
        when {
            tool == Tool.ERASER -> startErase(x, y, partialEraser)
            toolType == MotionEvent.TOOL_TYPE_ERASER -> startErase(x, y, eraserEndPartial)
            side && sideButton != 2 -> startErase(x, y, sideButton == 1)
            // A finger erases (default once a stylus is used), like the eraser tool.
            use == TouchUse.ERASE -> startErase(x, y, partialEraser)
            else -> startInk(e, i)
        }
    }

    /** Maths tool gesture: 0 none, 1 undecided (tap or drag), 2 moving or resizing the selection. */
    private var mathGesture = 0
    private var mathDown: FloatArray? = null
    private var mathDownId: String? = null
    private val mathSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    /**
     * The Maths tool: a tap on a formula edits it, a tap elsewhere writes a new one; a drag on a
     * formula moves it, and the selection handles of the formula resize or turn it, as with the
     * select tool.
     */
    private fun handleMath(e: MotionEvent) {
        val d = doc ?: return
        val x = toPageX(e.x)
        val y = toPageY(e.y)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // A move cut short by a pinch is dropped, not left half done.
                if (dragFrom != null) endDrag()
                mathDown = floatArrayOf(e.x, e.y, x, y)
                mathDownId = d.mathAt(x.toDouble(), y.toDouble())
                val part = if (selection.isNotEmpty()) selectionPart(x, y) else -1
                if (part == 1 || part == 2) {
                    mathGesture = 2
                    selectAction(MotionEvent.ACTION_DOWN, x, y)
                } else {
                    mathGesture = 1
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val from = mathDown ?: return
                if (mathGesture == 1 && hypot(e.x - from[0], e.y - from[1]) > mathSlop) {
                    val id = mathDownId
                    val onSelection = selection.isNotEmpty() && selectionPart(from[2], from[3]) == 0
                    if (id != null || onSelection) {
                        if (id != null && id !in selection) select(listOf(id))
                        mathGesture = 2
                        selectAction(MotionEvent.ACTION_DOWN, from[2], from[3])
                    } else {
                        mathGesture = 0 // a drag on the empty page does nothing
                    }
                }
                if (mathGesture == 2) selectAction(MotionEvent.ACTION_MOVE, x, y)
            }
            MotionEvent.ACTION_UP -> {
                when (mathGesture) {
                    2 -> selectAction(MotionEvent.ACTION_UP, x, y)
                    1 -> {
                        val from = mathDown
                        val id = mathDownId
                        if (id == null) clearSelection()
                        if (from != null) onMathTap(from[2], from[3], id)
                    }
                }
                mathGesture = 0
                mathDown = null
            }
            MotionEvent.ACTION_CANCEL -> {
                if (mathGesture == 2) selectAction(MotionEvent.ACTION_CANCEL, x, y)
                mathGesture = 0
                mathDown = null
            }
        }
        invalidate()
    }

    private fun handleSelect(e: MotionEvent) = selectAction(e.actionMasked, toPageX(e.x), toPageY(e.y))

    /**
     * The select tool's gesture at page point (x, y) for `action` (DOWN, MOVE, UP, CANCEL).
     * [freeform]: a new selection is a lasso (else a rectangle unless [lasso]).
     */
    private fun selectAction(action: Int, x: Float, y: Float, freeform: Boolean = lasso) {
        val d = doc ?: return
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                handle = 0
                tfScale = 1f
                tfAngle = 0f
                selMatrix.reset()
                val part = selectionPart(x, y)
                if (part == 1 || part == 2) {
                    handle = part
                    dragFrom = floatArrayOf(x, y)
                } else if (part == 0) {
                    dragFrom = floatArrayOf(x, y)
                    dragDx = 0f
                    dragDy = 0f
                } else {
                    if (freeform) lassoPts = arrayListOf(x, y) else band = RectF(x, y, x, y)
                    selection = emptyList()
                    selBounds = null
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val from = dragFrom
                val b = selBounds
                if (from != null && b != null) {
                    val cx = b.centerX()
                    val cy = b.centerY()
                    when (handle) {
                        1 -> {
                            val d0 = hypot(from[0] - cx, from[1] - cy).coerceAtLeast(1f)
                            tfScale = (hypot(x - cx, y - cy) / d0).coerceIn(0.05f, 20f)
                            if (snapping && smartGuides) {
                                // An edge of the resized selection snaps to the other objects.
                                val r = d.snapScale(selection, tfScale.toDouble(), 8.0 * density / s)
                                tfScale = r.scale.toFloat().coerceIn(0.05f, 20f)
                                guides = r.guides
                            }
                            selMatrix.setScale(tfScale, tfScale, cx, cy)
                        }
                        2 -> {
                            val a0 = kotlin.math.atan2(from[1] - cy, from[0] - cx)
                            var a = kotlin.math.atan2(y - cy, x - cx) - a0
                            // Snap to multiples of 15° within 3°.
                            val deg = Math.toDegrees(a.toDouble())
                            val snap = Math.round(deg / 15.0) * 15.0
                            if (kotlin.math.abs(deg - snap) < 3) a = Math.toRadians(snap).toFloat()
                            tfAngle = a
                            selMatrix.setRotate(Math.toDegrees(a.toDouble()).toFloat(), cx, cy)
                        }
                        else -> {
                            dragDx = x - from[0]
                            dragDy = y - from[1]
                            if (snapping && smartGuides) {
                                // Smart guides: edges and centres line up with the other objects.
                                val r = d.snapMove(selection, dragDx.toDouble(), dragDy.toDouble(), 8.0 * density / s)
                                dragDx = r.dx.toFloat()
                                dragDy = r.dy.toFloat()
                                guides = r.guides
                            }
                            selMatrix.setTranslate(dragDx, dragDy)
                        }
                    }
                }
                band?.let { it.right = x; it.bottom = y }
                lassoPts?.let { it.add(x); it.add(y) }
            }
            MotionEvent.ACTION_UP -> {
                val b = selBounds
                if (dragFrom != null && handle != 0 && b != null) {
                    if (tfScale != 1f || tfAngle != 0f) {
                        d.transformItems(selection, b.centerX().toDouble(), b.centerY().toDouble(), tfScale.toDouble(), tfAngle.toDouble(), 0.0, 0.0)
                        refresh()
                        onChanged()
                    }
                    endDrag()
                } else if (dragFrom != null) {
                    if (dragDx != 0f || dragDy != 0f) {
                        d.moveItems(selection, dragDx.toDouble(), dragDy.toDouble())
                        refresh()
                        onChanged()
                    } else if (selection.size == 1) {
                        d.attachmentAt(x.toDouble(), y.toDouble())?.let { onAttachmentTap(it) }
                    }
                    endDrag()
                } else {
                    val pts = lassoPts
                    val r = band
                    if (pts != null && pts.size >= 6) {
                        selection = d.selectLasso(pts.map { it.toDouble() })
                    } else if (r != null) {
                        if (kotlin.math.abs(r.width()) < 4f / s * density && kotlin.math.abs(r.height()) < 4f / s * density) {
                            // A tap: open an attached file there, else select what is under it.
                            val att = d.attachmentAt(x.toDouble(), y.toDouble())
                            if (att != null) onAttachmentTap(att)
                        }
                        selection = d.selectRect(r.left.toDouble(), r.top.toDouble(), r.right.toDouble(), r.bottom.toDouble())
                        // Nothing drawn there, but a PDF page underneath: select its text.
                        val place = PdfPages.pageRect(d)
                        val tap = kotlin.math.abs(r.width()) < 4f / s * density && kotlin.math.abs(r.height()) < 4f / s * density
                        if (selection.isEmpty() && place != null && !tap && place.width() > 0f && place.height() > 0f) {
                            fun nx(v: Float) = (v - place.left) / place.width()
                            fun ny(v: Float) = (v - place.top) / place.height()
                            val text = d.pdfTextIn(nx(r.left), ny(r.top), nx(r.right), ny(r.bottom))
                            if (text.isNotBlank()) onPdfTextSelected(text)
                        }
                    }
                    if (pts != null || r != null) {
                        updateSelBounds()
                        onSelectionChanged(selection.size)
                    }
                    band = null
                    lassoPts = null
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                endDrag()
                band = null
                lassoPts = null
            }
        }
        invalidate()
    }

    private fun endDrag() {
        guides = emptyList()
        dragFrom = null
        dragDx = 0f
        dragDy = 0f
        handle = 0
        tfScale = 1f
        tfAngle = 0f
        selMatrix.reset()
        updateSelBounds()
    }

    /** Quick two-finger tap: undo; two fingers held still for about a second: redo (P1-25). */
    var onUndoGesture: () -> Unit = {}
    var onRedoGesture: () -> Unit = {}
    private var tapStart = 0L
    private val REDO_HOLD_MIN_MS = 500L
    private val REDO_HOLD_MAX_MS = 1500L
    private var tapFingers = 0
    private var tapMoved = 0f
    private var tapScale = 1f
    /** The fingers of this tap look like a resting hand ([PalmRejection.looksLikeHand]): no undo or redo. */
    private var tapHand = false

    private fun handleGesture(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) slide?.cancel()
        if (!panning) {
            tapStart = e.eventTime
            tapFingers = 0
            tapMoved = 0f
            tapScale = s
            tapHand = false
        }
        tapFingers = max(tapFingers, e.pointerCount)
        if (e.actionMasked == MotionEvent.ACTION_POINTER_DOWN || e.actionMasked == MotionEvent.ACTION_DOWN) {
            val contacts = (0 until e.pointerCount).filter { !isStylusTool(e.getToolType(it)) }
                .map { PalmRejection.Contact(e.getX(it), e.getY(it), e.getTouchMajor(it)) }
            if (palm.looksLikeHand(contacts, e.eventTime)) tapHand = true
        }
        scaleDetector.onTouchEvent(e)
        // Pan with the centroid of all fingers.
        var cx = 0f
        var cy = 0f
        val up = e.actionMasked == MotionEvent.ACTION_POINTER_UP
        var n = 0
        for (i in 0 until e.pointerCount) {
            if (up && i == e.actionIndex) continue
            cx += e.getX(i); cy += e.getY(i); n++
        }
        if (n == 0) return true
        cx /= n; cy /= n
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                panning = true; lastPanX = cx; lastPanY = cy
            }
            MotionEvent.ACTION_MOVE -> {
                if (tapMoved == 0f) android.util.Log.i("KahieInput", "pan starts moving t=${e.eventTime} fingers=$n")
                tapMoved += hypot(cx - lastPanX, cy - lastPanY)
                ox += cx - lastPanX; oy += cy - lastPanY
                lastPanX = cx; lastPanY = cy
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                panning = false
                val quick = e.eventTime - tapStart < 300 && !tapHand
                val still = tapMoved < 12 * density && kotlin.math.abs(s / tapScale - 1f) < 0.03f
                if (quick && still) {
                    if (tapFingers == 2 && !readOnly) onUndoGesture()
                } else if (tapFingers == 2 && !tapHand && still && !readOnly &&
                    e.eventTime - tapStart in REDO_HOLD_MIN_MS..REDO_HOLD_MAX_MS) {
                    // Two fingers held still on the page, then lifted: redo (three fingers are the tablet's own).
                    onRedoGesture()
                } else if (horizontal) {
                    settleHorizontal()
                } else {
                    settleVertical()
                }
            }
            MotionEvent.ACTION_CANCEL -> panning = false
        }
        return true
    }

    private fun pressureOf(e: MotionEvent, idx: Int, hist: Int = -1): Float {
        val stylus = e.getToolType(idx) == MotionEvent.TOOL_TYPE_STYLUS
        if (!stylus || !pressure) return 0.5f
        return if (hist >= 0) e.getHistoricalPressure(idx, hist) else e.getPressure(idx)
    }

    /** Pen tilt in radians from perpendicular (`AXIS_TILT`), 0 when not reported. */
    private fun tiltOf(e: MotionEvent, idx: Int, hist: Int = -1): Float {
        if (e.getToolType(idx) != MotionEvent.TOOL_TYPE_STYLUS) return 0f
        val t = if (hist >= 0) e.getHistoricalAxisValue(MotionEvent.AXIS_TILT, idx, hist) else e.getAxisValue(MotionEvent.AXIS_TILT, idx)
        return if (t.isNaN()) 0f else t.coerceIn(0f, (Math.PI / 2).toFloat())
    }

    private fun startInk(e: MotionEvent, i: Int = 0) {
        val d = doc ?: return
        val x = toPageX(e.getX(i))
        val y = toPageY(e.getY(i))
        val p = pressureOf(e, i)
        val t = tiltOf(e, i)
        onPen(x, y, true)
        wetTool = if (tool in listOf(Tool.PEN, Tool.PENCIL, Tool.BRUSH, Tool.HIGHLIGHTER)) tool else Tool.PEN
        val hl = wetTool == Tool.HIGHLIGHTER
        d.setInstrument(instruments.forStroke(s))
        val dash = toolSettings.dash(keyOf(wetTool))
        val key = keyOf(wetTool)
        LineStyles.apply(d, dash, toolSettings.dashLength(key), toolSettings.dashGap(key))
        d.beginStrokeTilt(
            inkToolOf(wetTool),
            (colorFor(wetTool) and 0xFFFFFF).toUInt(),
            widthFor(wetTool), x.toDouble(), y.toDouble(), p.toDouble(), t.toDouble(),
        )
        // A stroke along an instrument is moved onto it by the core: draw what it accepts.
        val guided = d.strokeGuided()
        val first = if (guided) d.strokeStart().takeIf { it.size == 2 } else null
        val (wx, wy) = if (first != null) first[0] to first[1] else x to y
        guidedStart = if (guided) d.instrumentReading(wx.toDouble(), wy.toDouble()) else null
        wet.clear()
        wet.add(floatArrayOf(wx, wy, p, t))
        lastPressure = p
        predictor.reset()
        stabilising = Extras.on(kprefs) && kprefs.getBoolean(Settings.PEN_STABILISE, false) && !guided
        stabiliser.reset()
        if (stabilising) stabiliser.next(wx, wy, last = false)
        predictor.horizonMs = InkPredictor.horizonFor(display?.refreshRate ?: 60f)
        predictor.maxDistance = 24f * density / s
        predictor.add(wx, wy, e.eventTime)
        wetPath = null
        wetDirty = true
        snapPreview = null
        dropUnder()
        drawing = true
        // On a variable-refresh screen, ask for the highest rate while writing (API 35).
        if (android.os.Build.VERSION.SDK_INT >= 35) requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
        val color = if (hl) (highlighterColor and 0xFFFFFF) or (90 shl 24) else colorFor(wetTool)
        val sizePx = (widthFor(wetTool) * s).toFloat()
        // Dashed and dotted ink is drawn by the core (its live geometry is already cut into dashes).
        fastWet = if (guided || lineMode || (!pressure && !hl) || dash != ToolSettings.SOLID) false else wetInk?.start(e, activePointer, hl, color, sizePx) ?: false
        holdX = e.getX(i); holdY = e.getY(i)
        if (!guided && !lineMode) armHold()
        updateFront()
        invalidate()
    }

    /**
     * Send the pen's samples in [e] to the core: every historical sample, then the current one,
     * in one FFI call. Fast strokes come as many samples per event; all of them are kept.
     * On the lift ([lifting]) the last sample often reports no pressure: the previous pressure
     * is used so the end of the stroke is not pinched.
     */
    private fun addInkPoints(e: MotionEvent, idx: Int, lifting: Boolean = false) {
        val d = doc ?: return
        val n = e.historySize + 1
        val xypt = ArrayList<Double>(n * 4)
        fun put(x: Float, y: Float, p: Float, t: Float, time: Long, last: Boolean = false) {
            var px = toPageX(x)
            var py = toPageY(y)
            if (stabilising) { val o = stabiliser.next(px, py, last); px = o.first; py = o.second }
            xypt.add(px.toDouble()); xypt.add(py.toDouble()); xypt.add(p.toDouble()); xypt.add(t.toDouble())
            predictor.add(px, py, time)
            lastPressure = p
        }
        for (h in 0 until e.historySize) {
            put(e.getHistoricalX(idx, h), e.getHistoricalY(idx, h), pressureOf(e, idx, h), tiltOf(e, idx, h), e.getHistoricalEventTime(h))
        }
        val p = pressureOf(e, idx)
        put(e.getX(idx), e.getY(idx), if (lifting && p <= 0.01f) lastPressure else p, tiltOf(e, idx), e.eventTime, last = lifting)
        val accepted = d.addPointsTilt(xypt)
        var i = 0
        while (i + 3 < accepted.size) {
            wet.add(floatArrayOf(accepted[i], accepted[i + 1], accepted[i + 2], accepted[i + 3]))
            i += 4
        }
        wetDirty = true
    }

    private fun moveInk(e: MotionEvent, idx: Int) {
        val d = doc ?: return
        addInkPoints(e, idx)
        onPen(toPageX(e.getX(idx)), toPageY(e.getY(idx)), true)
        if (fastWet) wetInk?.add(e, activePointer)
        updateFront()
        if (lineMode) trySnapLine()
        else if (guidedStart == null && hypot(e.getX(idx) - holdX, e.getY(idx) - holdY) > 4 * density) {
            holdX = e.getX(idx); holdY = e.getY(idx)
            if (snapPreview != null) { d.clearSnap(); snapPreview = null }
            armHold()
        }
        invalidate()
    }

    private fun armHold() {
        handler.removeCallbacks(holdRunnable)
        handler.postDelayed(holdRunnable, 550)
    }

    /** Show the stroke as the straight line from its start to the pen (two fingers hold the page). */
    private fun trySnapLine() {
        val d = doc ?: return
        val g = d.snapLineCurrent()
        if (g == null) {
            if (snapPreview != null) { d.clearSnap(); snapPreview = null; updateFront() }
            return
        }
        if (fastWet) { wetInk?.cancel(null); fastWet = false }
        val first = snapPreview == null
        snapPreview = toPath(g)
        updateFront()
        if (first) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        invalidate()
    }

    private fun trySnap() {
        if (!drawing || lineMode) return
        val g = doc?.snapCurrent() ?: return
        // The snapped shape replaces the raw ink, so InkView draws the rest of this stroke itself.
        if (fastWet) { wetInk?.cancel(null); fastWet = false }
        snapPreview = toPath(g)
        updateFront() // the snapped shape is drawn by this view
        performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        invalidate()
    }

    private fun endInk(e: MotionEvent) {
        val started = android.os.SystemClock.uptimeMillis()
        try { endInkInner(e) } finally {
            android.util.Log.i("KahieInput", "endInk took ${android.os.SystemClock.uptimeMillis() - started} ms, t=${e.eventTime}")
        }
    }

    private fun endInkInner(e: MotionEvent) {
        handler.removeCallbacks(holdRunnable)
        // The lift event carries the last samples of the stroke (they used to be dropped, so a
        // fast stroke ended short of where the pen left the screen).
        val idx = e.findPointerIndex(activePointer)
        if (idx >= 0) addInkPoints(e, idx, lifting = true)
        if (lineMode) { doc?.snapLineCurrent(); lineMode = false }
        if (idx >= 0) onPen(toPageX(e.getX(idx)), toPageY(e.getY(idx)), false)
        finishFront()
        drawing = false
        dropUnder()
        if (android.os.Build.VERSION.SDK_INT >= 35) requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_NO_PREFERENCE
        wetPath = null
        if (fastWet) { wetInk?.finish(e, activePointer); fastWet = false }
        val suggested = doc?.endStrokeTidy((s / density).toDouble(), tidyMode, snapping, (12f * density / s).toDouble())
        guidedStart = null
        wet.clear()
        snapPreview = null
        refresh()
        dropFront(afterPage = true) // the kept stroke is drawn by this view in the next frame; the layer goes after it
        onChanged()
        onStrokeEnded()
        suggested?.let { onShapeSuggested(it) }
    }

    private fun cancelInk(e: MotionEvent? = null) {
        handler.removeCallbacks(holdRunnable)
        if (fastWet) { wetInk?.cancel(e); fastWet = false }
        lineMode = false
        dropFront()
        if (drawing) doc?.cancelStroke()
        if (erasing) doc?.cancelErase()
        dropEraseView()
        guidedStart = null
        drawing = false
        dropUnder()
        if (android.os.Build.VERSION.SDK_INT >= 35) requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_NO_PREFERENCE
        wetPath = null
        erasing = false
        wet.clear()
        snapPreview = null
        hidden = emptySet()
        erasePreview = emptyList()
        eraserCursor = null
        refresh()
    }

    /**
     * Something cut the stroke or erase in progress (a second finger, a hand that turned out to
     * be a palm, the stylus landing, Android cancelling the touch). A stroke is dropped. An erase
     * that has gone on for a while is kept: what it took away has already vanished from the
     * screen, and bringing it back (it used to be given up) looked like erased ink returning by
     * itself. A very young erase is still given up, as the start of a pinch or a palm landing.
     */
    private fun interruptInk(e: MotionEvent?) {
        val now = e?.eventTime ?: android.os.SystemClock.uptimeMillis()
        if (erasing && InkInterrupt.keepErase(now - inkDownAt)) endErase() else cancelInk(e)
    }

    private fun startErase(sx: Float, sy: Float, partial: Boolean) {
        val d = doc ?: return
        if (partial) d.beginPartialErase() else d.beginErase()
        partialErasing = partial
        erasing = true
        scribble.reset()
        lastErase = floatArrayOf(toPageX(sx), toPageY(sy))
        eraseTo(sx, sy)
    }

    private fun moveErase(e: MotionEvent, idx: Int) {
        for (h in 0 until e.historySize) eraseTo(e.getHistoricalX(idx, h), e.getHistoricalY(idx, h))
        eraseTo(e.getX(idx), e.getY(idx))
    }

    /**
     * One eraser sample: the core marks what it touches at once (cheap, see `erase_segment`);
     * what the screen shows of it (hidden strokes, the partial eraser's preview) is brought up
     * to date once per frame ([eraseView]), not for every sample. A finger sends samples much
     * faster than the screen refreshes (unbuffered input), and redoing the preview for each one
     * is what made the eraser fall behind the finger.
     */
    private fun eraseTo(sx: Float, sy: Float) {
        val d = doc ?: return
        val a = lastErase ?: return
        val bx = toPageX(sx)
        val by = toPageY(sy)
        if (eraserGrows) scribble.move(sx, sy, android.os.SystemClock.uptimeMillis())
        if (d.eraseSegment(a[0].toDouble(), a[1].toDouble(), bx.toDouble(), by.toDouble(), (erasingRadius() * density / s))) {
            eraseHit = true
        }
        lastErase = floatArrayOf(bx, by)
        eraserCursor = floatArrayOf(sx, sy)
        if (!eraseViewPending) {
            eraseViewPending = true
            postOnAnimation(eraseView)
        }
        invalidate()
    }

    /** New strokes were touched since the last [eraseView]. */
    private var eraseHit = false
    private var eraseViewPending = false
    private val eraseView = Runnable {
        eraseViewPending = false
        val d = doc
        if (erasing && d != null) {
            if (eraseHit) {
                eraseHit = false
                hidden = d.erasingKeys().toHashSet()
            }
            // Partial eraser: show what will be left of the strokes being cut.
            if (partialErasing && hidden.isNotEmpty()) erasePreview = d.erasePreview().map { toPath(it) }
            invalidate()
        }
    }

    /** Forget a pending [eraseView] (the gesture ended or was cancelled). */
    private fun dropEraseView() {
        removeCallbacks(eraseView)
        eraseViewPending = false
        eraseHit = false
    }

    private fun endErase() {
        dropEraseView()
        erasing = false
        val changed = doc?.endErase() ?: false
        hidden = emptySet()
        erasePreview = emptyList()
        eraserCursor = null
        refresh()
        if (changed) onChanged()
    }

    /** Remember where and when the stylus last was (palm rejection) and that a stylus is used. */
    private fun noteStylus(e: MotionEvent) {
        val hover = e.actionMasked == MotionEvent.ACTION_HOVER_MOVE || e.actionMasked == MotionEvent.ACTION_HOVER_ENTER ||
            e.actionMasked == MotionEvent.ACTION_HOVER_EXIT
        for (k in 0 until e.pointerCount) {
            if (isStylusTool(e.getToolType(k))) palm.stylus(e.getX(k), e.getY(k), e.eventTime, hover)
        }
        if (!stylusSeen) { stylusSeen = true; onStylusSeen() }
    }

    override fun onHoverEvent(e: MotionEvent): Boolean {
        // Hovering (and leaving hover) counts as stylus use: the hand is about to rest or just rested.
        if (isStylusTool(e.getToolType(0))) noteStylus(e)
        return super.onHoverEvent(e)
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        // Mouse wheel / trackpad: scroll, Ctrl+wheel zooms.
        if (e.actionMasked == MotionEvent.ACTION_SCROLL) {
            val v = e.getAxisValue(MotionEvent.AXIS_VSCROLL)
            val hz = e.getAxisValue(MotionEvent.AXIS_HSCROLL)
            if ((e.metaState and android.view.KeyEvent.META_CTRL_ON) != 0) zoomAt(e.x, e.y, if (v > 0) 1.1f else 1 / 1.1f)
            else { oy += v * 60 * density; ox -= hz * 60 * density; invalidate() }
            return true
        }
        return super.onGenericMotionEvent(e)
    }

    fun zoomBy(f: Float) = zoomAt(width / 2f, height / 2f, max(0.1f, f))

    /** Keys of everything on the page in the order the replay shows it: pictures and plots, then the ink, then files, text and maths. */
    fun replayKeys(): List<String> =
        images.map { it.key } + plots.map { it.key } + order.filter { paths.containsKey(it) } +
            attachments.map { it.key } + texts.map { it.block.key } + maths.map { it.key }

    /** Page replay (Kahie Extras): leave out the items with these keys; null shows everything again. */
    fun replayHide(keys: Set<String>?) {
        hidden = keys ?: emptySet()
        invalidate()
    }

    /** Centre of the visible part of the page, in page units (where new images go). */
    fun visibleCentre(): FloatArray = floatArrayOf(toPageX(width / 2f), toPageY(height / 2f))

    /** Width of the visible area in page units. */
    fun visibleWidth(): Float = width / s

    /** Scroll (at the current zoom) so the page rectangle x, y, w, h is centred (search results). */
    fun reveal(x: Float, y: Float, w: Float, h: Float) {
        if (width == 0) return
        ox = width / 2f - (x + w / 2) * s
        oy = height / 2f - (y + h / 2) * s
        invalidate()
    }
}
