package app.kahie.graphs

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.MotionEvent
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.TextView
import android.widget.Toast
import app.kahie.Coords
import app.kahie.GraphMode
import app.kahie.IconMenu
import app.kahie.MenuEntry
import app.kahie.R
import uniffi.nb_ffi.GraphBrush
import uniffi.nb_ffi.GraphHit
import uniffi.nb_ffi.GraphView
import uniffi.nb_ffi.InkTool
import uniffi.nb_ffi.PageDoc
import uniffi.nb_ffi.graphPresets
import kotlin.math.hypot

/**
 * Graph mode (the optional module "Graphs", 2026-12-21): graphs of graph theory drawn and
 * rearranged by touch. The graph engine is in the core (`nb_recog::figure::graph`, calls in
 * `nb-ffi/src/graphs.rs`); this class is the gesture, the overlay and the menus.
 *
 * - Tap an empty spot: a vertex (it joins the graph in use when it is near it, else starts one).
 * - Drag from a vertex to another: an edge (to itself: a loop; to a vertex of another graph:
 *   the two graphs become one). Drag from a vertex to an empty spot: an edge and a new vertex.
 *   Drag from an empty spot: two new vertices and their edge.
 * - Hold a vertex, then drag: it moves, its edges follow. ([GraphGesture.dragMoves] swaps the
 *   two: drag moves, hold then drag draws.)
 * - Drag the middle of an edge: it bends (back near the straight line, it is straight again);
 *   a loop's tip turns and sizes the loop.
 * - Tap a vertex or an edge: its options (hollow/filled, loop, delete; straight/curved, arrow).
 * - Undo and redo are the app's: every change is one step.
 */
class GraphTool(private val ctx: Context) : GraphMode {
    private lateinit var host: GraphMode.Host
    private val density get() = host.density

    /** Options of new vertices and edges, and of the drag (saved in the app's preferences). */
    private var hollow = false
    private var curved = false
    private var dragMoves = false
    /** What new vertices and edges look like (keys of the core: see `GraphBrush`). */
    private var shape = "round"
    private var vsize = 1f
    private var line = "solid"
    private var head = "none"
    private var tail = "none"
    private val directed get() = head != "none"

    /** The graph in use: its bend handles show, and a vertex placed near it joins it. */
    private var activeId: String? = null
    private var active: GraphView? = null
    /** "Start a new graph": the next vertex begins another graph. */
    private var startNew = false

    private var gesture = GraphGesture.Mode.NONE
    private var gid: String? = null
    private var gkey: String? = null
    private var gvertex = -1
    private var gedge = -1
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false
    private var held = false
    private var preview: GraphView? = null
    /** Where a drawn edge would end: a vertex under the pen. */
    private var target: GraphHit? = null
    private var pen = Triple(InkTool.PEN, 0xFF1D1D1F.toInt(), 1.0)
    private val hold = Runnable {
        if (gesture == GraphGesture.Mode.VERTEX && !moved) {
            held = true
            host.haptic()
            host.invalidate()
        }
    }

    private val accent by lazy { ctx.getColor(R.color.kahie_accent) }
    private val bandPaint by lazy { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND } }
    private val ringPaint by lazy { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent; style = Paint.Style.STROKE } }
    private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.FILL }
    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    override fun attach(host: GraphMode.Host) {
        this.host = host
        val p = host.prefs
        hollow = p.getBoolean(PREF_HOLLOW, false)
        curved = p.getBoolean(PREF_CURVED, false)
        head = p.getString(PREF_HEAD, null) ?: if (p.getBoolean(PREF_DIRECTED, false)) "arrow" else "none"
        tail = p.getString(PREF_TAIL, "none") ?: "none"
        line = p.getString(PREF_LINE, "solid") ?: "solid"
        shape = p.getString(PREF_SHAPE, "round") ?: "round"
        vsize = p.getFloat(PREF_SIZE, 1f)
        dragMoves = p.getBoolean(PREF_DRAG_MOVES, false)
    }

    private fun save() {
        host.prefs.edit()
            .putBoolean(PREF_HOLLOW, hollow)
            .putBoolean(PREF_CURVED, curved)
            .putString(PREF_HEAD, head)
            .putString(PREF_TAIL, tail)
            .putString(PREF_LINE, line)
            .putString(PREF_SHAPE, shape)
            .putFloat(PREF_SIZE, vsize)
            .putBoolean(PREF_DRAG_MOVES, dragMoves)
            .apply()
    }

    override fun hint(): String = ctx.getString(if (dragMoves) R.string.graph_tool_hint_moves else R.string.graph_tool_hint)

    override val hiddenKey: String?
        get() = if (moved && (gesture == GraphGesture.Mode.MOVE || gesture == GraphGesture.Mode.BEND)) gkey else null

    override fun reset() {
        host.removeCallbacks(hold)
        gesture = GraphGesture.Mode.NONE
        preview = null
        target = null
        activeId = null
        active = null
        startNew = false
    }

    override fun sync(d: PageDoc?) {
        if (gesture == GraphGesture.Mode.MOVE || gesture == GraphGesture.Mode.BEND) return
        activate(d, activeId)
    }

    private fun activate(d: PageDoc?, id: String?) {
        activeId = id
        active = id?.let { d?.graphView(it) }
        if (active == null) activeId = null
    }

    private fun changed(d: PageDoc, id: String?) {
        activate(d, id)
        host.changed()
    }

    /** Touch slop in page units at zoom [s]. */
    private fun slop(s: Float) = (8f * density / s).toDouble()

    override fun touch(d: PageDoc, action: Int, x: Float, y: Float, s: Float, snap: Boolean, tool: InkTool, color: Int, width: Double): Boolean {
        pen = Triple(tool, color, width)
        val snapR = (12f * density / s).toDouble()
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                downX = x; downY = y; lastX = x; lastY = y
                moved = false
                held = false
                preview = null
                target = null
                gvertex = -1
                gedge = -1
                gid = null
                // An edge handle of the graph in use comes first (it sits on the edge's middle).
                val handle = active?.let { GraphGesture.nearestEdgeHandle(it.edges.map { e -> e.hx to e.hy }, x, y, 16f * density / s) } ?: -1
                if (handle >= 0) {
                    gesture = GraphGesture.Mode.EDGE
                    gid = activeId
                    gedge = handle
                } else {
                    val hit = d.graphAt(x.toDouble(), y.toDouble(), slop(s))
                    when {
                        hit != null && hit.vertex >= 0 -> {
                            gesture = GraphGesture.Mode.VERTEX
                            gid = hit.id
                            gvertex = hit.vertex
                            host.postDelayed(hold, GraphGesture.HOLD_MS)
                        }
                        hit != null && hit.edge >= 0 -> {
                            gesture = GraphGesture.Mode.EDGE
                            gid = hit.id
                            gedge = hit.edge
                        }
                        else -> gesture = GraphGesture.Mode.EMPTY
                    }
                }
                gkey = gid?.let { d.graphView(it)?.item?.key }
                if (gid != null && gid != activeId) activate(d, gid)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                lastX = x; lastY = y
                if (!moved && hypot(x - downX, y - downY) * s < 8f * density) return false
                if (!moved) {
                    moved = true
                    host.removeCallbacks(hold)
                    gesture = GraphGesture.afterMove(gesture, held, dragMoves)
                }
                when (gesture) {
                    GraphGesture.Mode.MOVE -> preview = d.graphDrag(gid!!, gvertex.toUInt(), x.toDouble(), y.toDouble(), snap, snapR) ?: preview
                    GraphGesture.Mode.BEND -> {
                        val n = active?.vertices?.size ?: return false
                        preview = d.graphDrag(gid!!, (n + gedge).toUInt(), x.toDouble(), y.toDouble(), false, 0.0) ?: preview
                    }
                    GraphGesture.Mode.DRAW, GraphGesture.Mode.NEW -> {
                        target = d.graphAt(x.toDouble(), y.toDouble(), (10f * density / s).toDouble())?.takeIf { it.vertex >= 0 }
                    }
                    else -> {}
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                host.removeCallbacks(hold)
                val m = gesture
                gesture = GraphGesture.Mode.NONE
                preview = null
                val t = target
                target = null
                when (m) {
                    GraphGesture.Mode.VERTEX -> if (!held) vertexMenu(d, gid!!, gvertex)
                    GraphGesture.Mode.EDGE -> edgeMenu(d, gid!!, gedge)
                    GraphGesture.Mode.EMPTY -> addVertex(d, x, y, snap, snapR)
                    GraphGesture.Mode.MOVE -> if (d.graphDrop(gid!!, gvertex.toUInt(), x.toDouble(), y.toDouble(), snap, snapR)) changed(d, gid)
                    GraphGesture.Mode.BEND -> {
                        val n = active?.vertices?.size ?: 0
                        if (d.graphDrop(gid!!, (n + gedge).toUInt(), x.toDouble(), y.toDouble(), false, 0.0)) changed(d, gid)
                    }
                    GraphGesture.Mode.DRAW -> connect(d, gid!!, gvertex, t, x, y, snap, snapR)
                    GraphGesture.Mode.NEW -> {
                        // The new vertex is added after every other one, so the target keeps its number.
                        val start = addVertex(d, downX, downY, snap, snapR) ?: return true
                        connect(d, start.id, start.vertex, t, x, y, snap, snapR)
                    }
                    GraphGesture.Mode.NONE -> {}
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                host.removeCallbacks(hold)
                gesture = GraphGesture.Mode.NONE
                preview = null
                target = null
                return true
            }
        }
        return false
    }

    private fun brush() = GraphBrush(shape, vsize, line, head, tail)

    /** A vertex at (x, y): in the graph in use when it is near, else in a new graph. */
    private fun addVertex(d: PageDoc, x: Float, y: Float, snap: Boolean, snapR: Double): GraphHit? {
        val near = active?.let { a -> GraphGesture.joins(a.vertices.map { it.x to it.y }, x, y) } == true
        val into = if (startNew || !near) null else activeId
        startNew = false
        val (tool, color, width) = pen
        val hit = d.graphAddVertex(into, x.toDouble(), y.toDouble(), hollow, brush(), snap, snapR, tool, color.toUInt(), width) ?: return null
        changed(d, hit.id)
        return hit
    }

    private fun connect(d: PageDoc, id: String, u: Int, t: GraphHit?, x: Float, y: Float, snap: Boolean, snapR: Double) {
        val hit = d.graphConnect(id, u.toUInt(), t?.id, t?.vertex ?: -1, x.toDouble(), y.toDouble(), hollow, curved, directed, brush(), snap, snapR)
        if (hit != null) changed(d, hit.id)
    }

    // ---------- overlay ----------

    override fun draw(canvas: Canvas, s: Float) {
        val u = density / s
        preview?.let { drawGraph(canvas, it) }
        val shown = preview ?: active
        // Bend handles: a small ring on the middle of every edge of the graph in use.
        if (shown != null && gesture != GraphGesture.Mode.DRAW && gesture != GraphGesture.Mode.NEW) {
            ringPaint.strokeWidth = 1.5f * u
            for (e in shown.edges) {
                canvas.drawCircle(e.hx, e.hy, 4.5f * u, handleFill)
                canvas.drawCircle(e.hx, e.hy, 4.5f * u, ringPaint)
            }
        }
        val a = active
        // A vertex held: ready to move (or to draw from, with drag-moves).
        if (held && a != null && gvertex in a.vertices.indices) {
            val v = a.vertices[gvertex]
            ringPaint.strokeWidth = 2.5f * u
            canvas.drawCircle(v.x, v.y, a.radius + 6f * u, ringPaint)
        }
        if (moved && (gesture == GraphGesture.Mode.DRAW || gesture == GraphGesture.Mode.NEW)) {
            val (sx, sy) = if (gesture == GraphGesture.Mode.DRAW && a != null && gvertex in a.vertices.indices) {
                a.vertices[gvertex].x to a.vertices[gvertex].y
            } else downX to downY
            bandPaint.strokeWidth = 2f * u
            val r = a?.radius ?: (6f * u)
            if (gesture == GraphGesture.Mode.NEW) canvas.drawCircle(sx, sy, r, bandPaint)
            val t = target
            val (ex, ey) = t?.let { hitPoint(it) } ?: (lastX to lastY)
            val path = Path().apply {
                moveTo(sx, sy)
                if (curved) {
                    val (cx, cy) = GraphGesture.control(sx, sy, ex, ey, 0.25f)
                    quadTo(cx, cy, ex, ey)
                } else lineTo(ex, ey)
            }
            canvas.drawPath(path, bandPaint)
            if (t != null) {
                ringPaint.strokeWidth = 2.5f * u
                canvas.drawCircle(ex, ey, r + 6f * u, ringPaint)
            } else {
                canvas.drawCircle(ex, ey, r, bandPaint)
            }
        }
    }

    /** Centre of the vertex [h] names (graphs other than the one in use are read from the page). */
    private fun hitPoint(h: GraphHit): Pair<Float, Float>? {
        val g = if (h.id == activeId) active else host.doc()?.graphView(h.id)
        val v = g?.vertices?.getOrNull(h.vertex) ?: return null
        return v.x to v.y
    }

    private fun drawGraph(canvas: Canvas, v: GraphView) {
        val g = v.item
        inkPaint.color = (g.color.toInt() and 0xFFFFFF) or (0xFF shl 24)
        inkPaint.strokeWidth = g.width
        val path = Path()
        Coords.addTo(path, g.coords, g.closed)
        canvas.drawPath(path, inkPaint)
    }

    // ---------- menus ----------

    private fun list(title: String, entries: List<MenuEntry>, checked: Int = -1) {
        AlertDialog.Builder(host.activity)
            .setTitle(title)
            .setAdapter(IconMenu.adapter(host.activity, entries, checked)) { _, i -> entries[i].action() }
            .show()
    }

    private fun toast(text: String) = Toast.makeText(ctx, text, Toast.LENGTH_LONG).show()

    private fun vertexMenu(d: PageDoc, id: String, v: Int) {
        val g = d.graphView(id) ?: return
        val vx = g.vertices.getOrNull(v) ?: return
        val entries = listOf(
            MenuEntry(R.drawable.ic_m_text, ctx.getString(R.string.graph_label) + (if (vx.label.isEmpty()) "" else "\n" + vx.label)) {
                askLabel(vx.label) { if (d.graphSetVertexLabel(id, v, it)) changed(d, id) }
            },
            MenuEntry(shapeIcon(vx.shape), pair(R.string.graph_shape, shapeName(vx.shape))) {
                choose(R.string.graph_shape, SHAPES, vx.shape) { if (d.graphSetVertexStyle(id, v, it, null)) changed(d, id) }
            },
            MenuEntry(R.drawable.ic_m_text_size, pair(R.string.graph_size, sizeName(vx.size))) {
                choose(R.string.graph_size, SIZES.map { it.first.toString() to it.second }, vx.size.toString()) {
                    if (d.graphSetVertexStyle(id, v, null, it.toFloat())) changed(d, id)
                }
            },
            if (vx.hollow) MenuEntry(R.drawable.ic_g_dot, ctx.getString(R.string.graph_vertex_filled)) { if (d.graphSetHollow(id, v, false)) changed(d, id) }
            else MenuEntry(R.drawable.ic_g_ring, ctx.getString(R.string.graph_vertex_hollow)) { if (d.graphSetHollow(id, v, true)) changed(d, id) },
            MenuEntry(R.drawable.ic_g_loop, ctx.getString(R.string.graph_vertex_loop)) {
                if (d.graphConnect(id, v.toUInt(), id, v, 0.0, 0.0, hollow, false, directed, brush(), false, 0.0) != null) changed(d, id)
            },
            MenuEntry(R.drawable.ic_trash, ctx.getString(R.string.graph_vertex_delete), danger = true) { if (d.graphRemoveVertex(id, v.toUInt())) changed(d, id) },
        )
        list(ctx.getString(R.string.graph_vertex_title), entries)
    }

    private fun edgeMenu(d: PageDoc, id: String, e: Int) {
        val g = d.graphView(id) ?: return
        val ed = g.edges.getOrNull(e) ?: return
        val entries = ArrayList<MenuEntry>()
        entries += MenuEntry(R.drawable.ic_m_text, ctx.getString(R.string.graph_label) + (if (ed.label.isEmpty()) "" else "\n" + ed.label)) {
            askLabel(ed.label) { if (d.graphSetEdgeLabel(id, e.toUInt(), it, ed.side)) changed(d, id) }
        }
        if (ed.label.isNotEmpty()) {
            entries += MenuEntry(R.drawable.ic_s_double_arrow, ctx.getString(R.string.graph_label_flip)) {
                if (d.graphSetEdgeLabel(id, e.toUInt(), ed.label, -ed.side)) changed(d, id)
            }
        }
        entries += MenuEntry(R.drawable.ic_s_segment, pair(R.string.graph_line, lineName(ed.line))) {
            choose(R.string.graph_line, LINES, ed.line) { if (d.graphSetEdgeStyle(id, e, it, null, null)) changed(d, id) }
        }
        entries += MenuEntry(R.drawable.ic_s_arrow, pair(R.string.graph_head, tipName(ed.head))) {
            choose(R.string.graph_head, TIPS, ed.head) { if (d.graphSetEdgeStyle(id, e, null, null, it)) changed(d, id) }
        }
        entries += MenuEntry(R.drawable.ic_s_arrow, pair(R.string.graph_tail, tipName(ed.tail))) {
            choose(R.string.graph_tail, TIPS, ed.tail) { if (d.graphSetEdgeStyle(id, e, null, it, null)) changed(d, id) }
        }
        if (!ed.isLoop) {
            entries += if (ed.curved) MenuEntry(R.drawable.ic_s_segment, ctx.getString(R.string.graph_edge_straight)) { if (d.graphSetEdge(id, e.toUInt(), false, ed.directed)) changed(d, id) }
            else MenuEntry(R.drawable.ic_s_quadratic, ctx.getString(R.string.graph_edge_curved)) { if (d.graphSetEdge(id, e.toUInt(), true, ed.directed)) changed(d, id) }
            entries += MenuEntry(R.drawable.ic_s_double_arrow, ctx.getString(R.string.graph_edge_reverse)) { if (d.graphReverseEdge(id, e.toUInt())) changed(d, id) }
        }
        entries += MenuEntry(R.drawable.ic_trash, ctx.getString(R.string.graph_edge_delete), danger = true) { if (d.graphRemoveEdge(id, e.toUInt())) changed(d, id) }
        list(ctx.getString(R.string.graph_edge_title), entries)
    }

    // ---------- choices ----------

    private fun pair(title: Int, value: String) = ctx.getString(R.string.graph_pair, ctx.getString(title), value)

    private fun shapeName(k: String) = ctx.getString(SHAPES.first { it.first == k }.second)
    private fun lineName(k: String) = ctx.getString(LINES.first { it.first == k }.second)
    private fun tipName(k: String) = ctx.getString(TIPS.first { it.first == k }.second)
    private fun sizeName(z: Float) = ctx.getString(SIZES.minBy { kotlin.math.abs(it.first - z) }.second)

    private fun shapeIcon(k: String) = when (k) {
        "square" -> R.drawable.ic_s_square
        "diamond" -> R.drawable.ic_s_polygon
        "plain" -> R.drawable.ic_m_text
        else -> R.drawable.ic_g_dot
    }

    /** A list of choices (key, name) with the current one ticked; `pick` gets the key. */
    private fun choose(title: Int, options: List<Pair<String, Int>>, current: String, pick: (String) -> Unit) {
        val entries = options.map { (key, name) ->
            MenuEntry(when (key) {
                "double", "hook", "filled", "arrow", "bar", "circle" -> R.drawable.ic_s_arrow
                "round", "square", "diamond", "plain" -> shapeIcon(key)
                else -> R.drawable.ic_s_segment
            }, ctx.getString(name)) { pick(key) }
        }
        list(ctx.getString(title), entries, options.indexOfFirst { it.first == current })
    }

    /** A text box for a label; an empty text removes it. */
    private fun askLabel(current: String, set: (String) -> Unit) {
        val box = EditText(host.activity).apply {
            setText(current)
            setSelection(current.length)
            hint = ctx.getString(R.string.graph_label_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine()
        }
        AlertDialog.Builder(host.activity)
            .setTitle(R.string.graph_label_title)
            .setView(box)
            .setPositiveButton(android.R.string.ok) { _, _ -> set(box.text.toString().trim()) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** New vertices: shape and size. */
    private fun vertexBrushMenu(done: () -> Unit) {
        list(ctx.getString(R.string.graph_new_vertices), listOf(
            MenuEntry(shapeIcon(shape), pair(R.string.graph_shape, shapeName(shape))) {
                choose(R.string.graph_shape, SHAPES, shape) { shape = it; save(); done() }
            },
            MenuEntry(R.drawable.ic_m_text_size, pair(R.string.graph_size, sizeName(vsize))) {
                choose(R.string.graph_size, SIZES.map { it.first.toString() to it.second }, vsize.toString()) { vsize = it.toFloat(); save(); done() }
            },
        ))
    }

    /** New edges: line, head and tail. */
    private fun edgeBrushMenu(done: () -> Unit) {
        list(ctx.getString(R.string.graph_new_edges), listOf(
            MenuEntry(R.drawable.ic_s_segment, pair(R.string.graph_line, lineName(line))) {
                choose(R.string.graph_line, LINES, line) { line = it; save(); done() }
            },
            MenuEntry(R.drawable.ic_s_arrow, pair(R.string.graph_head, tipName(head))) {
                choose(R.string.graph_head, TIPS, head) { head = it; save(); done() }
            },
            MenuEntry(R.drawable.ic_s_arrow, pair(R.string.graph_tail, tipName(tail))) {
                choose(R.string.graph_tail, TIPS, tail) { tail = it; save(); done() }
            },
        ))
    }

    override fun options(done: () -> Unit) {
        val d = host.doc()
        val a = activeId
        val entries = ArrayList<MenuEntry>()
        entries += MenuEntry(if (hollow) R.drawable.ic_g_ring else R.drawable.ic_g_dot, ctx.getString(if (hollow) R.string.graph_vertices_hollow else R.string.graph_vertices_filled)) {
            hollow = !hollow; save(); done()
        }
        entries += MenuEntry(if (curved) R.drawable.ic_s_quadratic else R.drawable.ic_s_segment, ctx.getString(if (curved) R.string.graph_edges_curved else R.string.graph_edges_straight)) {
            curved = !curved; save(); done()
        }
        entries += MenuEntry(shapeIcon(shape), ctx.getString(R.string.graph_new_vertices)) { vertexBrushMenu(done) }
        entries += MenuEntry(R.drawable.ic_s_arrow, ctx.getString(R.string.graph_new_edges)) { edgeBrushMenu(done) }
        entries += MenuEntry(R.drawable.ic_m_cursor, ctx.getString(if (dragMoves) R.string.graph_drag_moves else R.string.graph_drag_draws)) {
            dragMoves = !dragMoves; save(); toast(hint()); done()
        }
        entries += MenuEntry(R.drawable.ic_m_graph, ctx.getString(R.string.graph_insert)) { insertMenu(done) }
        entries += MenuEntry(R.drawable.ic_wand, ctx.getString(R.string.graph_layout)) {
            if (d == null || a == null) toast(ctx.getString(R.string.graph_none_active)) else layoutMenu(d, a, done)
        }
        if (d != null && a != null) {
            val g = active
            val allHollow = g != null && g.vertices.all { it.hollow }
            entries += MenuEntry(if (allHollow) R.drawable.ic_g_dot else R.drawable.ic_g_ring, ctx.getString(if (allHollow) R.string.graph_all_filled else R.string.graph_all_hollow)) {
                if (d.graphSetHollow(a, -1, !allHollow)) changed(d, a)
                done()
            }
            entries += MenuEntry(R.drawable.ic_m_latex, ctx.getString(R.string.graph_tikz)) {
                val tikz = d.graphTikz(a) ?: return@MenuEntry
                val cb = ctx.getSystemService(ClipboardManager::class.java)
                cb?.setPrimaryClip(ClipData.newPlainText("TikZ", tikz))
                toast(ctx.getString(R.string.graph_tikz_copied))
            }
            entries += MenuEntry(R.drawable.ic_m_latex, ctx.getString(R.string.graph_xymatrix)) {
                val xy = d.graphXymatrix(a)
                if (xy == null) toast(ctx.getString(R.string.graph_not_matrix))
                else {
                    val cb = ctx.getSystemService(ClipboardManager::class.java)
                    cb?.setPrimaryClip(ClipData.newPlainText("xymatrix", xy))
                    toast(ctx.getString(R.string.graph_xymatrix_copied))
                }
            }
        }
        entries += MenuEntry(R.drawable.ic_plus, ctx.getString(R.string.graph_new)) {
            startNew = true
            activate(d, null)
            host.invalidate()
            done()
        }
        list(ctx.getString(R.string.graph_menu_title), entries)
    }

    private fun layoutMenu(d: PageDoc, id: String, done: () -> Unit) {
        val kinds = listOf(
            Triple("tidy", R.drawable.ic_wand, R.string.graph_layout_tidy),
            Triple("circle", R.drawable.ic_s_circle, R.string.graph_layout_circle),
            Triple("grid", R.drawable.ic_grid, R.string.graph_layout_grid),
            Triple("tree", R.drawable.ic_g_tree, R.string.graph_layout_tree),
            Triple("bipartite", R.drawable.ic_g_bipartite, R.string.graph_layout_bipartite),
            Triple("align", R.drawable.ic_grid, R.string.graph_layout_align),
        )
        list(ctx.getString(R.string.graph_layout), kinds.map { (k, icon, label) ->
            MenuEntry(icon, ctx.getString(label)) {
                if (d.graphLayout(id, k)) changed(d, id)
                else if (k == "bipartite") toast(ctx.getString(R.string.graph_not_bipartite))
                else if (k == "align") toast(ctx.getString(R.string.graph_not_matrix))
                done()
            }
        })
    }

    private fun insertMenu(done: () -> Unit) {
        val labels = mapOf(
            "complete" to R.string.graph_preset_complete,
            "cycle" to R.string.graph_preset_cycle,
            "path" to R.string.graph_preset_path,
            "complete_bipartite" to R.string.graph_preset_complete_bipartite,
            "star" to R.string.graph_preset_star,
            "wheel" to R.string.graph_preset_wheel,
            "cube" to R.string.graph_preset_cube,
            "petersen" to R.string.graph_preset_petersen,
        )
        val presets = graphPresets().filter { it.key in labels }
        list(ctx.getString(R.string.graph_insert), presets.map { p ->
            MenuEntry(R.drawable.ic_m_graph, ctx.getString(labels.getValue(p.key))) {
                if (p.n == 0u) insert(p.key, 0, 0, done) else askCounts(p.key, p.n.toInt(), p.m.toInt(), done)
            }
        })
    }

    private fun askCounts(kind: String, n: Int, m: Int, done: () -> Unit) {
        val a = host.activity
        val pad = (16 * density).toInt()
        val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(pad, pad, pad, 0) }
        fun picker(label: Int, value: Int, range: IntRange): NumberPicker {
            val p = NumberPicker(a).apply { minValue = range.first; maxValue = range.last; this.value = value.coerceIn(range); wrapSelectorWheel = false }
            row.addView(LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(pad, 0, pad, 0)
                addView(TextView(a).apply { text = ctx.getString(label) })
                addView(p)
            })
            return p
        }
        val first = picker(GraphGesture.countLabel(kind, 0), n, GraphGesture.countRange(kind))
        val second = if (m > 0) picker(GraphGesture.countLabel(kind, 1), m, GraphGesture.countRange(kind)) else null
        AlertDialog.Builder(a)
            .setTitle(R.string.graph_insert)
            .setView(row)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ -> insert(kind, first.value, second?.value ?: 0, done) }
            .show()
    }

    private fun insert(kind: String, n: Int, m: Int, done: () -> Unit) {
        val d = host.doc() ?: return
        val c = host.viewCentre()
        val (tool, color, width) = host.pen()
        val size = GraphGesture.presetSize(kind, n, m)
        val id = d.insertGraph(kind, n.toUInt(), m.toUInt(), c[0].toDouble(), c[1].toDouble(), size, hollow, tool, color.toUInt(), width)
        if (id != null) changed(d, id)
        done()
    }

    companion object {
        val SHAPES = listOf("round" to R.string.graph_shape_round, "square" to R.string.graph_shape_square, "diamond" to R.string.graph_shape_diamond, "plain" to R.string.graph_shape_plain)
        val SIZES = listOf(0.6f to R.string.graph_size_small, 1f to R.string.graph_size_normal, 2f to R.string.graph_size_large, 3f to R.string.graph_size_huge)
        val LINES = listOf("solid" to R.string.graph_line_solid, "dashed" to R.string.graph_line_dashed, "dotted" to R.string.graph_line_dotted, "double" to R.string.graph_line_double, "wavy" to R.string.graph_line_wavy)
        val TIPS = listOf("none" to R.string.graph_tip_none, "arrow" to R.string.graph_tip_arrow, "filled" to R.string.graph_tip_filled, "double" to R.string.graph_tip_double, "hook" to R.string.graph_tip_hook, "bar" to R.string.graph_tip_bar, "circle" to R.string.graph_tip_circle)
        const val PREF_HOLLOW = "graphHollow"
        const val PREF_CURVED = "graphCurved"
        const val PREF_DIRECTED = "graphDirected"
        const val PREF_HEAD = "graphHead"
        const val PREF_TAIL = "graphTail"
        const val PREF_LINE = "graphLine"
        const val PREF_SHAPE = "graphShape"
        const val PREF_SIZE = "graphSize"
        const val PREF_DRAG_MOVES = "graphDragMoves"
    }
}

/** The graph mode's choices in plain Kotlin (unit-tested on the JVM, `GraphGestureTest`). */
object GraphGesture {
    enum class Mode { NONE, VERTEX, EDGE, EMPTY, DRAW, NEW, MOVE, BEND }

    /** How long a vertex is held before a drag moves it (or, with drag-moves, draws from it). */
    const val HOLD_MS = 350L

    /** Page units per centimetre (A4 is 794 units across 21 cm). */
    const val UNITS_PER_CM = 794.0 / 21.0

    /** A new vertex joins the graph in use when it is within this of one of its vertices. */
    const val JOIN_CM = 6.0

    /** What a gesture becomes once the pen moves: from a vertex it draws an edge or moves the vertex. */
    fun afterMove(m: Mode, held: Boolean, dragMoves: Boolean): Mode = when (m) {
        Mode.VERTEX -> if (held != dragMoves) Mode.MOVE else Mode.DRAW
        Mode.EDGE -> Mode.BEND
        Mode.EMPTY -> Mode.NEW
        else -> m
    }

    /** Index of the handle within [r] of (x, y), the nearest, else -1. */
    fun nearestEdgeHandle(handles: List<Pair<Float, Float>>, x: Float, y: Float, r: Float): Int {
        var best = -1
        var bestD = r
        handles.forEachIndexed { i, (hx, hy) ->
            val d = hypot(hx - x, hy - y)
            if (d <= bestD) { best = i; bestD = d }
        }
        return best
    }

    /** Whether a vertex at (x, y) belongs with the graph whose vertices are [vertices]. */
    fun joins(vertices: List<Pair<Float, Float>>, x: Float, y: Float): Boolean =
        vertices.any { (vx, vy) -> hypot((vx - x).toDouble(), (vy - y).toDouble()) <= JOIN_CM * UNITS_PER_CM }

    /** Control point of the curve the core draws for a bend of [bend] (to the right of a→b on screen). */
    fun control(ax: Float, ay: Float, bx: Float, by: Float, bend: Float): Pair<Float, Float> {
        val dx = bx - ax
        val dy = by - ay
        // perp(d) = (-dy, dx): +90° in page coordinates (y down), as in the core.
        return ((ax + bx) / 2 - dy * bend) to ((ay + by) / 2 + dx * bend)
    }

    /** The counts a ready graph can have. */
    fun countRange(kind: String): IntRange = when (kind) {
        "complete" -> 1..20
        "cycle", "star", "wheel" -> 3..30
        "path" -> 2..30
        "complete_bipartite" -> 1..12
        else -> 0..0
    }

    /** The name of count [i] (0: n, 1: m) of a ready graph. */
    fun countLabel(kind: String, i: Int): Int = when {
        kind == "complete_bipartite" -> if (i == 0) R.string.graph_count_top else R.string.graph_count_bottom
        kind == "star" -> R.string.graph_count_leaves
        kind == "wheel" -> R.string.graph_count_spokes
        else -> R.string.graph_count_vertices
    }

    /** How wide a ready graph is drawn (page units): 5 cm, more for many vertices. */
    fun presetSize(kind: String, n: Int, m: Int): Double {
        val count = when (kind) {
            "complete_bipartite" -> maxOf(n, m)
            "cube" -> 4
            "petersen" -> 5
            else -> n
        }
        return (5.0 + 0.35 * maxOf(0, count - 5)) * UNITS_PER_CM
    }
}
