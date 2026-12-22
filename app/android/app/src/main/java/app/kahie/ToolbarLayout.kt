package app.kahie

/** The tools that can stand on the simple toolbar, in their default order. */
enum class BarTool(val key: String, val inserts: Boolean) {
    PEN("pen", false),
    HIGHLIGHTER("highlighter", false),
    ERASER("eraser", false),
    LASSO("lasso", false),
    TEXT("text", true),
    MATH("maths", true),
    PLOT("plot", true),
    SHAPES("shapes", true),
    GRAPH("graph", true),
    IMAGE("image", true),
    INSTRUMENTS("instruments", true),
}

/** One tool on the bar and whether it shows. */
data class BarEntry(val tool: BarTool, val shown: Boolean)

/**
 * Which tools the simple toolbar shows, and in what order (*More → Customize toolbar*). Saved as
 * the pref [PREF], one key per tool in order, hidden ones with a leading `-`
 * (`pen,eraser,-highlighter,…`). Tools added in a later version show, at the end. At least one
 * tool always shows. Plain Kotlin, unit-tested on the JVM (`ToolbarLayoutTest`).
 */
object ToolbarLayout {
    const val PREF = "barTools"

    val DEFAULT: List<BarEntry> = BarTool.entries.map { BarEntry(it, true) }

    fun parse(text: String?): List<BarEntry> {
        if (text.isNullOrBlank()) return DEFAULT
        val seen = HashSet<BarTool>()
        val out = ArrayList<BarEntry>()
        for (raw in text.split(',')) {
            val item = raw.trim()
            val hidden = item.startsWith("-")
            val tool = BarTool.entries.firstOrNull { it.key == item.removePrefix("-") } ?: continue
            if (seen.add(tool)) out += BarEntry(tool, !hidden)
        }
        for (t in BarTool.entries) if (t !in seen) out += BarEntry(t, true)
        return if (out.none { it.shown }) DEFAULT else out
    }

    fun encode(list: List<BarEntry>): String = list.joinToString(",") { (if (it.shown) "" else "-") + it.tool.key }

    /** Show or hide [tool]; hiding the last tool that shows is refused (the list comes back as it was). */
    fun toggle(list: List<BarEntry>, tool: BarTool): List<BarEntry> {
        val next = list.map { if (it.tool == tool) it.copy(shown = !it.shown) else it }
        return if (next.none { it.shown }) list else next
    }

    /** Move the tool at [from] into [gap] (a place between rows, as in [PageDrop]). */
    fun move(list: List<BarEntry>, from: Int, gap: Int): List<BarEntry> {
        if (from !in list.indices || gap !in 0..list.size || !PageDrop.moves(from, gap)) return list
        val out = list.toMutableList()
        val e = out.removeAt(from)
        out.add(PageDrop.newIndex(from, gap), e)
        return out
    }

    fun shown(list: List<BarEntry>): List<BarTool> = list.filter { it.shown }.map { it.tool }

    /** Ways of working that *Set up for* in *Customize toolbar* puts on the bar (the other tools stay in *More*). */
    enum class Preset(val key: String, val tools: List<BarTool>) {
        NOTES("notes", listOf(BarTool.PEN, BarTool.HIGHLIGHTER, BarTool.ERASER, BarTool.LASSO, BarTool.TEXT)),
        MATHS("maths", listOf(BarTool.PEN, BarTool.ERASER, BarTool.LASSO, BarTool.MATH, BarTool.PLOT, BarTool.SHAPES, BarTool.GRAPH, BarTool.INSTRUMENTS)),
        TEACHING("teaching", listOf(BarTool.PEN, BarTool.HIGHLIGHTER, BarTool.ERASER, BarTool.LASSO, BarTool.TEXT, BarTool.SHAPES, BarTool.INSTRUMENTS)),
        SKETCHING("sketching", listOf(BarTool.PEN, BarTool.HIGHLIGHTER, BarTool.ERASER, BarTool.LASSO, BarTool.SHAPES, BarTool.IMAGE)),
    }

    /** [preset]'s tools shown first, in its order, then every other tool hidden in its current relative order. */
    fun apply(list: List<BarEntry>, preset: Preset): List<BarEntry> {
        val rest = list.map { it.tool }.filter { it !in preset.tools }
        return preset.tools.map { BarEntry(it, true) } + rest.map { BarEntry(it, false) }
    }
}
