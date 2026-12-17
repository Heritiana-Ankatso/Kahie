package app.kahie

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import uniffi.nb_ffi.GeometryKind
import uniffi.nb_ffi.PageDoc
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Tile cache for the ink of a page with many strokes (P0-05).
 *
 * The page is cut into square tiles of [TILE] pixels at the zoom of the current *epoch*. Each tile
 * is drawn once into a bitmap from the core's display list (`PageDoc.inkTile`, built by
 * `nb-render`: only the strokes that touch the tile, with level-of-detail geometry), and then the
 * bitmaps are redrawn while the user pans or zooms. A change to the page only dirties the tiles
 * it touches. Tiles are built on the UI thread within a small time budget per frame; whatever is
 * not ready yet is covered by up-to-date tiles of another zoom (stretched) or drawn directly, so
 * the page is always correct and never blank. A dirty tile's old bitmap is never shown: it can
 * hold ink that was erased since (it used to be shown for a few frames, so erased strokes
 * flashed back while erasing on a full page).
 *
 * Highlighter and pencil strokes (alpha below 1) go to a second bitmap per tile that is blended
 * with MULTIPLY, as they are on the paper and PDF below the ink. Everything else is drawn with
 * normal blending. Text, maths, plots, images, selections and the wet stroke are not in tiles.
 */
class InkTiles {
    companion object {
        const val TILE = 512
        /** Time the UI thread may spend building tiles in one frame, after the first tile. */
        private const val BUDGET_MS = 8.0
        /** A zoom is "settled" after this long without change; then tiles are rebuilt for it. */
        private const val SETTLE_MS = 120L
        private const val MAX_BYTES = 96L * 1024 * 1024
        /** Antialiasing reaches about this far (screen pixels) outside a stroke's outline. */
        private const val EDGE_PX = 2f
    }

    private class Tile(val epoch: Int, val tx: Int, val ty: Int, val scale: Float, val world: Float) {
        var ink: Bitmap? = null
        var mult: Bitmap? = null
        var dirty = false
        var usedFrame = 0L
        val rect = RectF(tx * world, ty * world, (tx + 1) * world, (ty + 1) * world)
        fun bytes() = (ink?.allocationByteCount ?: 0).toLong() + (mult?.allocationByteCount ?: 0)
    }

    private val tiles = LinkedHashMap<Long, Tile>(64, 0.75f, true)
    private var epoch = 0
    private var epochScale = 0f
    private var lastScale = 0f
    private var changedAt = 0L
    private var frame = 0L
    private var spare = ArrayList<Bitmap>()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val blit = Paint(Paint.FILTER_BITMAP_FLAG)
    private val blitMultiply = Paint(Paint.FILTER_BITMAP_FLAG).apply { blendMode = BlendMode.MULTIPLY }
    private val path = Path()
    private val m = Matrix()
    private val dst = RectF()

    /** Statistics for the problem report. */
    var built = 0L
        private set

    private fun key(epoch: Int, tx: Int, ty: Int): Long =
        ((epoch.toLong() and 0xFFFF) shl 48) or (((tx + 0x800000).toLong() and 0xFFFFFF) shl 24) or ((ty + 0x800000).toLong() and 0xFFFFFF)

    fun clear() {
        for (t in tiles.values) release(t)
        tiles.clear()
        spare.clear()
        epochScale = 0f
    }

    fun invalidateAll() {
        for (t in tiles.values) t.dirty = true
    }

    /**
     * The ink in `r` (page units) changed. Each tile also takes the antialiased edge it drew
     * around `r` ([EDGE_PX] screen pixels at the tile's zoom; far out that is more than the
     * caller's padding), so no faint outline of erased ink is left in a neighbouring tile.
     */
    fun invalidate(r: RectF) {
        for (t in tiles.values) {
            if (t.dirty) continue
            val pad = EDGE_PX / t.scale
            if (t.rect.left < r.right + pad && r.left - pad < t.rect.right && t.rect.top < r.bottom + pad && r.top - pad < t.rect.bottom) t.dirty = true
        }
    }

    private fun release(t: Tile) {
        t.ink?.let { spare.add(it) }
        t.mult?.let { spare.add(it) }
        t.ink = null
        t.mult = null
        if (spare.size > 8) spare.subList(8, spare.size).clear()
    }

    private fun bitmap(): Bitmap {
        val b = if (spare.isNotEmpty()) spare.removeAt(spare.size - 1) else Bitmap.createBitmap(TILE, TILE, Bitmap.Config.ARGB_8888)
        b.eraseColor(0)
        return b
    }

    private fun build(t: Tile, doc: PageDoc, excluded: List<String>) {
        val t0 = System.nanoTime()
        val items = doc.inkTile(t.rect.left.toDouble(), t.rect.top.toDouble(), t.rect.right.toDouble(), t.rect.bottom.toDouble(),
            t.scale.toDouble(), excluded)
        t.ink?.eraseColor(0) ?: run { t.ink = bitmap() }
        t.mult?.let { spare.add(it); t.mult = null }
        m.setTranslate(-t.rect.left, -t.rect.top)
        m.postScale(t.scale, t.scale)
        val inkCanvas = Canvas(t.ink!!).also { it.concat(m) }
        var multCanvas: Canvas? = null
        for (g in items) {
            val c = g.coords
            if (c.size < 2) continue
            path.rewind()
            path.moveTo(c[0], c[1])
            var i = 2
            while (i + 1 < c.size) { path.lineTo(c[i], c[i + 1]); i += 2 }
            if (g.closed) path.close()
            val p = if (g.kind == GeometryKind.FILL) fill else line.also { it.strokeWidth = g.width }
            p.color = (g.color.toInt() and 0xFFFFFF) or (0xFF shl 24)
            p.alpha = (g.alpha * 255).toInt()
            val target = if (g.alpha < 1f) {
                multCanvas ?: Canvas(bitmap().also { t.mult = it }).also { it.concat(m); multCanvas = it }
            } else inkCanvas
            target.drawPath(path, p)
        }
        t.dirty = false
        built++
        Diagnostics.time("tile build", (System.nanoTime() - t0) / 1e6)
    }

    private fun drawTile(canvas: Canvas, t: Tile, ox: Float, oy: Float, s: Float, clip: RectF? = null) {
        // Edges on whole screen pixels, shared by neighbours: no seams, and 1:1 when settled.
        dst.set(
            (Math.round(ox + t.rect.left * s) - ox) / s, (Math.round(oy + t.rect.top * s) - oy) / s,
            (Math.round(ox + t.rect.right * s) - ox) / s, (Math.round(oy + t.rect.bottom * s) - oy) / s,
        )
        if (clip != null) { canvas.save(); canvas.clipRect(clip) }
        t.mult?.let { canvas.drawBitmap(it, null, dst, blitMultiply) }
        t.ink?.let { canvas.drawBitmap(it, null, dst, blit) }
        if (clip != null) canvas.restore()
        t.usedFrame = frame
    }

    /**
     * Draw the ink visible in `view` (page units; the canvas already maps page units to the
     * screen with scale `s` and offset `ox`, `oy`). `excluded` are keys of strokes the caller
     * draws itself. `direct` draws the strokes inside a page rectangle without tiles; it is used
     * only where nothing else is ready. Returns true when some tiles are still to be built or
     * refreshed, so the caller should draw again.
     */
    fun draw(canvas: Canvas, view: RectF, s: Float, ox: Float, oy: Float, doc: PageDoc, excluded: List<String>,
             direct: (Canvas, RectF) -> Unit): Boolean {
        frame++
        val now = android.os.SystemClock.uptimeMillis()
        if (s != lastScale) { lastScale = s; changedAt = now }
        val settled = now - changedAt >= SETTLE_MS
        var pending = false
        if (epochScale == 0f) { epochScale = s }
        else if (abs(s / epochScale - 1f) > 0.002f) {
            if (settled) { epoch++; epochScale = s } else pending = true // check again after the zoom stops
        }
        val world = TILE / epochScale
        val x0 = floor(view.left / world).toInt()
        val x1 = ceil(view.right / world).toInt() - 1
        val y0 = floor(view.top / world).toInt()
        val y1 = ceil(view.bottom / world).toInt() - 1
        if ((x1 - x0 + 1).toLong() * (y1 - y0 + 1) > 96) { // mid-zoom far out: tiles of another scale would be mostly empty
            direct(canvas, view)
            return true
        }
        val start = System.nanoTime()
        var builtNow = 0
        for (ty in y0..y1) for (tx in x0..x1) {
            val k = key(epoch, tx, ty)
            var t = tiles[k]
            if (t == null) { t = Tile(epoch, tx, ty, epochScale, world); tiles[k] = t; t.dirty = true }
            if (t.dirty) {
                val elapsed = (System.nanoTime() - start) / 1e6
                if (builtNow == 0 || elapsed < BUDGET_MS) { build(t, doc, excluded); builtNow++ }
            }
            if (!t.dirty) { drawTile(canvas, t, ox, oy, s); continue }
            // Not ready: cover it with up-to-date tiles of another zoom that cover it whole, else
            // draw the strokes directly. Never its own old bitmap or another dirty tile: those
            // can show ink that was erased since.
            pending = true
            var covered = false
            if (coveredByClean(t)) for (o in tiles.values) {
                if (o === t || o.dirty || o.ink == null || !RectF.intersects(o.rect, t.rect)) continue
                drawTile(canvas, o, ox, oy, s, t.rect)
                covered = true
            }
            if (!covered) {
                canvas.save()
                canvas.clipRect(t.rect)
                direct(canvas, t.rect)
                canvas.restore()
            }
        }
        if (!pending) { // everything shown is current: older zoom levels are no longer needed
            val it = tiles.values.iterator()
            while (it.hasNext()) {
                val t = it.next()
                if (t.epoch != epoch && t.usedFrame != frame) { release(t); it.remove() }
            }
        }
        trim()
        return pending
    }

    /** Clean tiles with bitmaps cover all of `t` (else a part would be left blank or stale). */
    private fun coveredByClean(t: Tile): Boolean {
        var area = 0f
        for (o in tiles.values) {
            if (o === t || o.dirty || o.ink == null) continue
            val w = minOf(o.rect.right, t.rect.right) - maxOf(o.rect.left, t.rect.left)
            val h = minOf(o.rect.bottom, t.rect.bottom) - maxOf(o.rect.top, t.rect.top)
            if (w > 0f && h > 0f) area += w * h
        }
        // Tiles of one zoom never overlap; tiles of two older zooms rarely do. When the area is
        // short, part of `t` would show nothing, so it is drawn directly instead.
        return area >= t.rect.width() * t.rect.height() * 0.999f
    }

    private fun trim() {
        var total = 0L
        for (t in tiles.values) total += t.bytes()
        if (total <= MAX_BYTES) return
        val it = tiles.values.iterator() // least recently used first
        while (total > MAX_BYTES && it.hasNext()) {
            val t = it.next()
            if (t.usedFrame == frame) continue
            total -= t.bytes()
            release(t)
            it.remove()
        }
    }

    fun count() = tiles.size
}
