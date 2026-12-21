package app.kahie

/**
 * The tools the quick toolbox ([QuickToolbox]) can hold. [seed] is the starting score on a fresh
 * install, so the toolbox suggests sensible tools before it has learned anything: pen, eraser,
 * highlighter, lasso, maths and text come first.
 */
enum class QuickTool(val key: String, val seed: Double) {
    PEN("pen", 6.0),
    HIGHLIGHTER("highlighter", 4.0),
    ERASER("eraser", 5.0),
    LASSO("lasso", 3.0),
    SELECT("select", 0.4),
    TEXT("text", 2.0),
    MATH("maths", 2.5),
    PLOT("plot", 1.0),
    IMAGE("image", 0.6),
    INSTRUMENTS("instruments", 1.5),
    SHAPES("shapes", 0.8),
    SHAPE("shape", 0.7),
    GRAPH("graph", 0.3),
    LAYERS("layers", 0.2),
    PAPER("paper", 0.3),
    ;

    companion object {
        fun of(key: String): QuickTool? = entries.firstOrNull { it.key == key }
    }
}

/** One place in the quick toolbox: a tool and whether the user pinned it there. */
data class QuickSlot(val tool: QuickTool, val pinned: Boolean)

/**
 * The quick toolbox's choices, in plain Kotlin (unit-tested on the JVM, `QuickToolsTest`).
 *
 * - **Usage** is learned as the user works: every time a tool is picked, every score fades a
 *   little ([DECAY]) and the picked tool gains 1, so what is used *lately* counts most. Saved as
 *   `pen:4.21,eraser:2.3`. Nothing saved means the [QuickTool.seed] scores.
 * - **Pins** are the tools the user keeps in the toolbox whatever the scores say, in their order
 *   (`pen,maths`).
 * - **What shows**: the pinned tools, then the most used of the others until [slots] places are
 *   filled (pinned tools never drop out, even past [slots]). Suggested tools are drawn in the
 *   default order, not by score, and a suggestion already showing keeps its place until another
 *   tool beats it by [HYSTERESIS], so buttons do not jump around under the pen.
 */
object QuickTools {
    const val DECAY = 0.96
    const val HYSTERESIS = 0.75
    const val DEFAULT_SLOTS = 6
    const val MIN_SLOTS = 3
    const val MAX_SLOTS = 10
    /** Scores below this are dropped when saved. */
    private const val FLOOR = 0.05

    fun seeds(): Map<QuickTool, Double> = QuickTool.entries.associateWith { it.seed }

    fun parseUsage(text: String?): Map<QuickTool, Double> {
        if (text == null) return seeds()
        val out = HashMap<QuickTool, Double>()
        for (part in text.split(',')) {
            val i = part.indexOf(':')
            if (i <= 0) continue
            val t = QuickTool.of(part.substring(0, i).trim()) ?: continue
            val v = part.substring(i + 1).trim().toDoubleOrNull() ?: continue
            if (v.isFinite() && v > 0) out[t] = v
        }
        return out
    }

    fun encodeUsage(scores: Map<QuickTool, Double>): String =
        QuickTool.entries.mapNotNull { t -> scores[t]?.takeIf { it >= FLOOR }?.let { "${t.key}:${"%.2f".format(java.util.Locale.ROOT, it)}" } }
            .joinToString(",")

    /** The scores after one more use of [tool]. */
    fun record(scores: Map<QuickTool, Double>, tool: QuickTool): Map<QuickTool, Double> {
        val out = HashMap<QuickTool, Double>()
        for ((t, v) in scores) { val d = v * DECAY; if (d >= FLOOR) out[t] = d }
        out[tool] = (out[tool] ?: 0.0) + 1.0
        return out
    }

    fun parsePins(text: String?): List<QuickTool> {
        if (text.isNullOrBlank()) return emptyList()
        return text.split(',').mapNotNull { QuickTool.of(it.trim()) }.distinct()
    }

    fun encodePins(pins: List<QuickTool>): String = pins.distinct().joinToString(",") { it.key }

    fun clampSlots(n: Int) = n.coerceIn(MIN_SLOTS, MAX_SLOTS)

    /** Pin [tool] (at the end) or unpin it. */
    fun togglePin(pins: List<QuickTool>, tool: QuickTool): List<QuickTool> =
        if (tool in pins) pins - tool else pins + tool

    /** Move the pin at [from] one place up ([by] = -1) or down ([by] = 1). */
    fun movePin(pins: List<QuickTool>, from: Int, by: Int): List<QuickTool> {
        val to = from + by
        if (from !in pins.indices || to !in pins.indices) return pins
        val out = pins.toMutableList()
        out.add(to, out.removeAt(from))
        return out
    }

    /**
     * The tools to suggest: the [n] best-scored tools of [candidates], where a tool in [current]
     * (shown now) counts [HYSTERESIS] more. Returned in the default order.
     */
    fun suggest(scores: Map<QuickTool, Double>, candidates: List<QuickTool>, n: Int, current: Set<QuickTool> = emptySet()): List<QuickTool> {
        if (n <= 0) return emptyList()
        fun score(t: QuickTool) = (scores[t] ?: 0.0) + if (t in current) HYSTERESIS else 0.0
        val best = candidates.sortedWith(compareByDescending<QuickTool> { score(it) }.thenBy { it.ordinal }).take(n).toSet()
        return candidates.filter { it in best }.sortedBy { it.ordinal }
    }

    /**
     * What the toolbox shows: the available pins in their order, then (when [suggestOn]) the
     * suggestions that fill the rest of [slots]. [available] leaves out tools that are not
     * installed (an optional module that is missing).
     */
    fun shown(
        pins: List<QuickTool>,
        scores: Map<QuickTool, Double>,
        slots: Int,
        suggestOn: Boolean,
        available: (QuickTool) -> Boolean = { true },
        current: Set<QuickTool> = emptySet(),
    ): List<QuickSlot> {
        val pinned = pins.filter(available)
        val out = pinned.map { QuickSlot(it, true) }.toMutableList()
        if (suggestOn) {
            val others = QuickTool.entries.filter { it !in pinned && available(it) }
            out += suggest(scores, others, clampSlots(slots) - pinned.size, current).map { QuickSlot(it, false) }
        }
        return out
    }
}
