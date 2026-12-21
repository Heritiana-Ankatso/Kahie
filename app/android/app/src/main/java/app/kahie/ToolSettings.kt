package app.kahie

/**
 * The tools that keep their own settings. Each eraser mode has its own size, so a big area
 * eraser does not make the stroke eraser big.
 */
enum class ToolKey(val pref: String) {
    PEN("pen"), PENCIL("pencil"), BRUSH("brush"), HIGHLIGHTER("highlighter"),
    ERASER_STROKE("eraserStroke"), ERASER_AREA("eraserArea");

    val eraser get() = this == ERASER_STROKE || this == ERASER_AREA

    companion object {
        fun fromPref(s: String): ToolKey? = entries.firstOrNull { it.pref == s }
    }
}

/**
 * Size, colour and line style (solid, dashed, dotted) of every ink tool, each on its own: changing the pen's width never changes the
 * eraser's, the pencil's or the highlighter's (and the other way round). Sizes are in page units:
 * the line width for the ink tools, the radius for the erasers. Colours are ARGB (unused for the
 * erasers). Plain Kotlin, unit tested in `ToolSettingsTest`; saved by `EditingUi` as one string.
 */
class ToolSettings {
    companion object {
        /** The five thicknesses (factors of a tool's base size); the bar shows the middle three. */
        val PRESETS = doubleArrayOf(0.4, 0.6, 1.0, 1.6, 2.5)
        const val DEFAULT_PRESET = 2
        const val PEN_COLOR = 0xFF1D1D1F.toInt()
        const val HIGHLIGHTER_COLOR = 0xFFFFE066.toInt()

        /** Size of the middle thickness: the sizes Kahie has always used (pencil 0.8×, brush 2.5× the pen). */
        fun base(k: ToolKey): Double = when (k) {
            ToolKey.PEN -> 3.0
            ToolKey.PENCIL -> 2.4
            ToolKey.BRUSH -> 7.5
            ToolKey.HIGHLIGHTER -> 20.0
            ToolKey.ERASER_STROKE, ToolKey.ERASER_AREA -> 9.0
        }

        /** Line styles, as the core names them. */
        const val SOLID = "solid"
        val DASHES = listOf(SOLID, "dashed", "dotted")

        /** Advanced line settings: how far the dashes and gaps are stretched (1 is the usual pattern). */
        const val DASH_SCALE_MIN = 0.25f
        const val DASH_SCALE_MAX = 4f
        fun clampScale(v: Float): Float = if (v.isFinite()) v.coerceIn(DASH_SCALE_MIN, DASH_SCALE_MAX) else 1f

        fun preset(k: ToolKey, i: Int): Double = base(k) * PRESETS[i.coerceIn(0, PRESETS.size - 1)]

        /**
         * Settings saved by [encode]. Unknown tools and bad values are skipped (their defaults
         * stay), so an older or damaged string never breaks the pen.
         */
        fun decode(s: String?): ToolSettings {
            val t = ToolSettings()
            if (s.isNullOrBlank()) return t
            for (part in s.split(';')) {
                val f = part.split(',')
                val k = ToolKey.fromPref(f.getOrNull(0) ?: continue) ?: continue
                f.getOrNull(1)?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }?.let { t.sizes[k] = it }
                f.getOrNull(2)?.toLongOrNull(16)?.let { t.colors[k] = it.toInt() }
                f.getOrNull(3)?.takeIf { it in DASHES && !k.eraser }?.let { t.dashes[k] = it }
                if (!k.eraser) {
                    f.getOrNull(4)?.toFloatOrNull()?.takeIf { it.isFinite() }?.let { t.dashLens[k] = clampScale(it) }
                    f.getOrNull(5)?.toFloatOrNull()?.takeIf { it.isFinite() }?.let { t.dashGaps[k] = clampScale(it) }
                }
            }
            return t
        }

        /**
         * First run after the update: the settings as the shared presets left them, so nothing
         * looks different until a tool is changed. [pen], [highlighter] and [eraser] are the old
         * shared widths (pencil and brush followed the pen at 0.8× and 2.5×).
         */
        fun migrate(pen: Double, highlighter: Double, eraser: Double, penColor: Int, highlighterColor: Int): ToolSettings {
            val t = ToolSettings()
            t.sizes[ToolKey.PEN] = pen
            t.sizes[ToolKey.PENCIL] = pen * 0.8
            t.sizes[ToolKey.BRUSH] = pen * 2.5
            t.sizes[ToolKey.HIGHLIGHTER] = highlighter
            t.sizes[ToolKey.ERASER_STROKE] = eraser
            t.sizes[ToolKey.ERASER_AREA] = eraser
            for (k in listOf(ToolKey.PEN, ToolKey.PENCIL, ToolKey.BRUSH)) t.colors[k] = penColor
            t.colors[ToolKey.HIGHLIGHTER] = highlighterColor
            return t
        }
    }

    private val sizes = HashMap<ToolKey, Double>()
    private val colors = HashMap<ToolKey, Int>()
    private val dashes = HashMap<ToolKey, String>()
    private val dashLens = HashMap<ToolKey, Float>()
    private val dashGaps = HashMap<ToolKey, Float>()

    /** Called after any change (the app saves the settings). */
    var onChanged: () -> Unit = {}

    fun size(k: ToolKey): Double = sizes[k] ?: base(k)

    fun setSize(k: ToolKey, v: Double) {
        if (!v.isFinite() || v <= 0 || v == size(k)) return
        sizes[k] = v
        onChanged()
    }

    fun color(k: ToolKey): Int = colors[k] ?: if (k == ToolKey.HIGHLIGHTER) HIGHLIGHTER_COLOR else PEN_COLOR

    fun setColor(k: ToolKey, c: Int) {
        if (k.eraser || c == color(k)) return
        colors[k] = c
        onChanged()
    }

    /** Line style of [k]: `solid`, `dashed` or `dotted` (erasers are always solid). */
    fun dash(k: ToolKey): String = if (k.eraser) SOLID else dashes[k] ?: SOLID

    fun setDash(k: ToolKey, d: String) {
        if (k.eraser || d !in DASHES || d == dash(k)) return
        dashes[k] = d
        onChanged()
    }

    /** Advanced: stretch of the dashes of [k] (dots ignore it), 1 by default. */
    fun dashLength(k: ToolKey): Float = if (k.eraser) 1f else dashLens[k] ?: 1f

    /** Advanced: stretch of the gaps between the dashes or dots of [k], 1 by default. */
    fun dashGap(k: ToolKey): Float = if (k.eraser) 1f else dashGaps[k] ?: 1f

    fun setDashPattern(k: ToolKey, length: Float, gap: Float) {
        if (k.eraser) return
        val l = clampScale(length)
        val g = clampScale(gap)
        if (l == dashLength(k) && g == dashGap(k)) return
        dashLens[k] = l
        dashGaps[k] = g
        onChanged()
    }

    /** Apply thickness [i] of [PRESETS] to [k] only. */
    fun setPreset(k: ToolKey, i: Int) = setSize(k, preset(k, i))

    /** The thickness [k] is at, or -1 when its size was set exactly (slider, style editor). */
    fun presetIndex(k: ToolKey): Int =
        PRESETS.indices.firstOrNull { kotlin.math.abs(size(k) - preset(k, it)) < 1e-6 } ?: -1

    fun encode(): String = ToolKey.entries.joinToString(";") { k ->
        when {
            k.eraser -> "${k.pref},${size(k)}"
            dash(k) == SOLID && dashLength(k) == 1f && dashGap(k) == 1f -> "${k.pref},${size(k)},${Integer.toHexString(color(k))}"
            dashLength(k) == 1f && dashGap(k) == 1f -> "${k.pref},${size(k)},${Integer.toHexString(color(k))},${dash(k)}"
            else -> "${k.pref},${size(k)},${Integer.toHexString(color(k))},${dash(k)},${dashLength(k)},${dashGap(k)}"
        }
    }
}
