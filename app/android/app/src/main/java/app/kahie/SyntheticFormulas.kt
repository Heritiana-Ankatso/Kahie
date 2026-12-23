package app.kahie

import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** One written line, as points in dp. */
typealias Stroke = List<Pair<Double, Double>>

/** The strokes of one written symbol or formula. */
typealias Sample = List<Stroke>

/**
 * Makes training formulas out of the writer's own symbols: each symbol was written a few times
 * on the symbol sheet ([SymbolSheet]); here they are composed into formula layouts (fractions,
 * roots, powers, indices) with some random variation, each result being a pair of strokes and
 * LaTeX in the format of [FormulaCorrections]. Pure Kotlin so that it is unit tested.
 *
 * Sizes are in dp as written; y is measured from the baseline of the symbol cell, going down.
 */
object SyntheticFormulas {

    /** Symbols that make a block of their own in a formula. */
    private const val FRAC = "\\frac"
    private const val SQRT = "\\sqrt"
    private const val DASH = "-"

    // ---- The formula tree -------------------------------------------------------------------

    sealed class Node {
        data class Atom(val sym: String) : Node()
        data class Row(val items: List<Node>) : Node()
        data class Frac(val num: Node, val den: Node) : Node()
        data class Root(val body: Node) : Node()
        data class Script(val base: Node, val sup: Node?, val sub: Node?) : Node()
    }

    /** Parses the small LaTeX subset used here; null when it does not fit. */
    fun parse(latex: String): Node? {
        val toks = tokens(latex) ?: return null
        val p = Parser(toks)
        val n = runCatching { p.row(false) }.getOrNull() ?: return null
        return if (p.pos == toks.size) n else null
    }

    /** `\name`, `\{`-style escapes and single characters; spaces and `\,` dropped. */
    fun tokens(s: String): List<String>? {
        val out = ArrayList<String>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == ' ' -> i++
                c == '\\' -> {
                    if (i + 1 >= s.length) return null
                    var j = i + 1
                    if (s[j].isLetter()) { while (j < s.length && s[j].isLetter()) j++ } else j++
                    val t = s.substring(i, j)
                    if (t != "\\,") out.add(t)
                    i = j
                }
                else -> { out.add(c.toString()); i++ }
            }
        }
        return out
    }

    private class Parser(val t: List<String>) {
        var pos = 0

        fun row(inGroup: Boolean): Node {
            val items = ArrayList<Node>()
            while (pos < t.size && !(inGroup && t[pos] == "}")) items.add(scripted())
            return if (items.size == 1) items[0] else Node.Row(items)
        }

        fun group(): Node {
            if (t.getOrNull(pos) != "{") return atomOrBlock()
            pos++
            val n = row(true)
            check(t.getOrNull(pos) == "}"); pos++
            return n
        }

        fun scripted(): Node {
            val base = atomOrBlock()
            var sup: Node? = null
            var sub: Node? = null
            while (pos < t.size && (t[pos] == "^" || t[pos] == "_")) {
                val up = t[pos] == "^"; pos++
                val s = group()
                if (up) sup = s else sub = s
            }
            return if (sup == null && sub == null) base else Node.Script(base, sup, sub)
        }

        fun atomOrBlock(): Node {
            val tok = t[pos++]
            return when (tok) {
                FRAC -> { val a = group(); val b = group(); Node.Frac(a, b) }
                SQRT -> Node.Root(group())
                "{", "}", "^", "_" -> error("unexpected $tok")
                else -> Node.Atom(tok)
            }
        }
    }

    /** The symbols a formula needs, including the pieces that the layout draws with other symbols. */
    fun needs(n: Node): Set<String> = when (n) {
        is Node.Atom -> setOf(n.sym)
        is Node.Row -> n.items.flatMap { needs(it) }.toSet()
        is Node.Frac -> needs(n.num) + needs(n.den) + DASH
        is Node.Root -> needs(n.body) + SQRT + DASH
        is Node.Script -> needs(n.base) + (n.sup?.let { needs(it) } ?: emptySet()) + (n.sub?.let { needs(it) } ?: emptySet())
    }

    // ---- Layout -----------------------------------------------------------------------------

    /** A laid-out block: strokes relative to its left edge and baseline (y down), with its extent. */
    class Box(val w: Double, val up: Double, val down: Double, val strokes: List<Stroke>) {
        fun moved(dx: Double, dy: Double) = Box(w, up, down, strokes.map { st -> st.map { (x, y) -> x + dx to y + dy } })
    }

    class Settings(val rnd: Random, val library: Map<String, List<Sample>>, val em: Double = 30.0)

    private fun bounds(s: Sample): DoubleArray {
        var x0 = Double.MAX_VALUE; var x1 = -Double.MAX_VALUE; var y0 = Double.MAX_VALUE; var y1 = -Double.MAX_VALUE
        for (st in s) for ((x, y) in st) { x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y) }
        return doubleArrayOf(x0, x1, y0, y1)
    }

    private fun pick(cfg: Settings, sym: String): Sample = cfg.library.getValue(sym).let { it[cfg.rnd.nextInt(it.size)] }

    private fun gauss(r: Random, sd: Double) = r.nextGaussian() * sd

    /** One written symbol scaled by `k`, with its own small random size, tilt and baseline shift. */
    private fun glyph(cfg: Settings, sym: String, k: Double): Box {
        val s = pick(cfg, sym)
        val b = bounds(s)
        val r = cfg.rnd
        val sc = k * (1 + gauss(r, 0.05)).coerceIn(0.8, 1.2)
        val a = gauss(r, 2.0) * PI / 180
        val dy = gauss(r, 0.03) * cfg.em * k
        val cx = (b[0] + b[1]) / 2; val cy = (b[2] + b[3]) / 2
        val moved = s.map { st ->
            st.map { (x, y) ->
                val rx = (x - cx) * cos(a) - (y - cy) * sin(a)
                val ry = (x - cx) * sin(a) + (y - cy) * cos(a)
                rx * sc to ry * sc + cy * sc + dy
            }
        }
        val nb = bounds(moved)
        val w = (nb[1] - nb[0])
        // Left edge at x = 0.
        val shifted = moved.map { st -> st.map { (x, y) -> x - nb[0] to y } }
        return Box(w, max(0.0, -nb[2]), max(0.0, nb[3]), shifted)
    }

    /** A horizontal stroke of `w` made from the writer's own dash, flattened; its middle at y = `yMid`. */
    private fun bar(cfg: Settings, w: Double, yMid: Double, k: Double): List<Stroke> {
        val s = pick(cfg, DASH)
        val b = bounds(s)
        val bw = max(1e-6, b[1] - b[0])
        val cy = (b[2] + b[3]) / 2
        val sx = w / bw
        return s.map { st -> st.map { (x, y) -> (x - b[0]) * sx to yMid + (y - cy) * 0.4 * k } }
    }

    private fun row(cfg: Settings, items: List<Box>, gap: Double): Box {
        var x = 0.0
        val out = ArrayList<Stroke>()
        var up = 0.0; var down = 0.0
        items.forEachIndexed { i, b ->
            if (i > 0) x += gap * (0.6 + cfg.rnd.nextDouble() * 0.8)
            b.moved(x, 0.0).strokes.forEach { out.add(it) }
            x += b.w
            up = max(up, b.up); down = max(down, b.down)
        }
        return Box(x, up, down, out)
    }

    fun layout(cfg: Settings, n: Node, k: Double = 1.0): Box {
        val em = cfg.em * k
        return when (n) {
            is Node.Atom -> glyph(cfg, n.sym, k)
            is Node.Row -> row(cfg, n.items.map { layout(cfg, it, k) }, 0.12 * em)
            is Node.Script -> {
                val base = layout(cfg, n.base, k)
                val sup = n.sup?.let { layout(cfg, it, k * 0.7) }
                val sub = n.sub?.let { layout(cfg, it, k * 0.7) }
                val sx = base.w + 0.04 * em
                var w = base.w; var up = base.up; var down = base.down
                val strokes = ArrayList<Stroke>(base.strokes)
                if (sup != null) {
                    val dy = -max(0.4 * em, base.up - 0.3 * sup.up)
                    val placed = sup.moved(sx, dy)
                    strokes.addAll(placed.strokes); w = max(w, sx + sup.w); up = max(up, sup.up - dy)
                }
                if (sub != null) {
                    val dy = 0.25 * em
                    val placed = sub.moved(sx, dy)
                    strokes.addAll(placed.strokes); w = max(w, sx + sub.w); down = max(down, sub.down + dy)
                }
                Box(w, up, down, strokes)
            }
            is Node.Frac -> {
                val num = layout(cfg, n.num, k * 0.9)
                val den = layout(cfg, n.den, k * 0.9)
                val pad = 0.15 * em
                val w = max(num.w, den.w) + 2 * pad
                val axis = -0.3 * em
                val gap = 0.12 * em
                val nb = num.moved((w - num.w) / 2, axis - gap - num.down)
                val db = den.moved((w - den.w) / 2, axis + gap + den.up)
                val strokes = nb.strokes + db.strokes + bar(cfg, w, axis, k)
                Box(w, num.up + num.down + gap - axis, den.up + den.down + gap + axis, strokes)
            }
            is Node.Root -> {
                val body = layout(cfg, n.body, k)
                val gap = 0.1 * em
                val h = body.up + body.down + gap
                val rad = pick(cfg, SQRT)
                val rb = bounds(rad)
                val rh = max(1e-6, rb[3] - rb[2])
                val sc = (h + 0.1 * em) / rh
                val rw = (rb[1] - rb[0]) * sc
                val ry = -body.up - gap
                val radical = rad.map { st -> st.map { (x, y) -> (x - rb[0]) * sc to ry + (y - rb[2]) * sc } }
                val line = bar(cfg, body.w + 0.1 * em, ry, k)
                    .map { st -> st.map { (x, y) -> x + rw - 0.05 * em to y } }
                val inner = body.moved(rw + 0.05 * em, 0.0)
                Box(rw + 0.05 * em + body.w + 0.1 * em, body.up + gap + 0.05 * em, body.down + 0.1 * em,
                    radical + line + inner.strokes)
            }
        }
    }

    /** Lays out a formula as the writer's strokes, with a random overall size and slant; null if a symbol is missing. */
    fun compose(latex: String, library: Map<String, List<Sample>>, rnd: Random): List<Stroke>? {
        val tree = parse(latex) ?: return null
        if (needs(tree).any { library[it].isNullOrEmpty() }) return null
        val cfg = Settings(rnd, library)
        val k = 0.8 + rnd.nextDouble() * 0.45
        val box = layout(cfg, tree, k)
        val slant = gauss(rnd, 1.5) * PI / 180
        val noise = 0.15
        val out = box.strokes.map { st ->
            st.map { (x, y) ->
                val rx = x * cos(slant) - y * sin(slant)
                val ry = x * sin(slant) + y * cos(slant)
                rx + gauss(rnd, noise) + 12 to ry + gauss(rnd, noise) + box.up + 12
            }
        }
        return if (out.isEmpty()) null else out
    }

    // ---- Which formulas ---------------------------------------------------------------------

    private val LETTERS = ('a'..'z').map { it.toString() }
    private val SMALL = listOf("a", "b", "c", "n", "k", "x", "y", "z", "t", "u", "f", "g", "h", "m", "p", "q", "r", "s")
    private val GREEK = listOf("\\alpha", "\\beta", "\\gamma", "\\delta", "\\theta", "\\lambda", "\\mu", "\\pi", "\\sigma", "\\phi", "\\omega")
    private val OPS = listOf("+", "-", "=", "<", ">", "\\pm", "\\times", "\\cdot")

    /** Formulas of the kind school notebooks hold, mixed in with the random ones. */
    val FIXED = listOf(
        "x^{2}+2x+1", "a^{2}+b^{2}=c^{2}", "\\frac{a}{b}", "\\sqrt{2}", "\\sum_{k=1}^{n}k", "\\int_{0}^{1}x",
        "f(x)=3x^{2}", "\\Delta=b^{2}-4ac", "x\\in[0,1]", "u_{n+1}=2u_{n}", "\\forall x\\in R", "\\alpha+\\beta=\\gamma",
        "x=\\frac{-b\\pm\\sqrt{\\Delta}}{2a}", "A\\subset B", "f:E\\to F",
    )

    private fun <T> Random.of(l: List<T>): T = l[nextInt(l.size)]

    private fun number(r: Random): String = if (r.nextInt(3) == 0) r.nextInt(10).toString() + r.nextInt(10) else r.nextInt(10).toString()
    private fun variable(r: Random): String = if (r.nextInt(5) == 0) r.of(GREEK) else r.of(SMALL)

    private fun term(r: Random, depth: Int): String {
        val choice = r.nextInt(if (depth >= 2) 6 else 10)
        return when (choice) {
            0, 1 -> variable(r)
            2 -> number(r)
            3 -> number(r) + variable(r)
            4 -> variable(r) + "^{" + (if (r.nextBoolean()) number(r) else variable(r)) + "}"
            5 -> variable(r) + "_{" + (if (r.nextBoolean()) number(r) else variable(r)) + "}"
            6, 7 -> "\\frac{" + expr(r, depth + 1) + "}{" + expr(r, depth + 1) + "}"
            8 -> "\\sqrt{" + expr(r, depth + 1) + "}"
            else -> "(" + expr(r, depth + 1) + ")^{" + number(r) + "}"
        }
    }

    private fun expr(r: Random, depth: Int): String {
        val n = 1 + r.nextInt(if (depth == 0) 4 else 2)
        val sb = StringBuilder(term(r, depth))
        repeat(n - 1) { sb.append(r.of(OPS.take(if (depth == 0) 5 else 2))).append(term(r, depth)) }
        return sb.toString()
    }

    /** A random formula, with an equals sign half of the time. */
    fun randomLatex(r: Random): String {
        val e = expr(r, 0)
        return if (r.nextBoolean()) variable(r) + "=" + e else e
    }

    /** `count` training lines (the [FormulaCorrections] format) from random formulas and the given ones. */
    fun generate(library: Map<String, List<Sample>>, count: Int, seed: Long, fixed: List<String> = emptyList()): List<String> {
        val r = Random(seed)
        val out = ArrayList<String>()
        var tries = 0
        while (out.size < count && tries < count * 20) {
            tries++
            val latex = if (fixed.isNotEmpty() && r.nextInt(4) == 0) r.of(fixed) else randomLatex(r)
            val strokes = compose(latex, library, r) ?: continue
            out.add(FormulaCorrections.line(strokes, latex))
        }
        return out
    }
}
