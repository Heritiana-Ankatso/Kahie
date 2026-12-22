package app.kahie

/**
 * Every tool by category, for *More → All tools* (the counterpart of Kahie Web's *Tools* panel, `src/tools.js`):
 * Write, Erase and select, Insert, Maths and shapes, Geometry and, with Kahie Extras, Presenting. Plain Kotlin,
 * unit-tested on the JVM; [Toolbar] gives each id its icon, name and action.
 */
object ToolCatalog {
    enum class Cat(val key: String) { WRITE("write"), ERASE("erase"), INSERT("insert"), MATHS("maths"), GEOMETRY("geometry"), PRESENT("present") }

    /** [id] is a [BarTool] key, or one of the presenting tools (`laser`, `curtain`, `timer`, `replay`); [extra] ones need Kahie Extras. */
    class Entry(val id: String, val cat: Cat, val extra: Boolean = false)

    val all: List<Entry> = listOf(
        Entry("pen", Cat.WRITE),
        Entry("highlighter", Cat.WRITE),
        Entry("eraser", Cat.ERASE),
        Entry("lasso", Cat.ERASE),
        Entry("text", Cat.INSERT),
        Entry("image", Cat.INSERT),
        Entry("maths", Cat.MATHS),
        Entry("plot", Cat.MATHS),
        Entry("shapes", Cat.MATHS),
        Entry("graph", Cat.MATHS),
        Entry("instruments", Cat.GEOMETRY),
        Entry("laser", Cat.PRESENT, extra = true),
        Entry("curtain", Cat.PRESENT, extra = true),
        Entry("timer", Cat.PRESENT, extra = true),
        Entry("replay", Cat.PRESENT, extra = true),
    )

    /** The categories that have a tool, in order, each with its tools (the extra ones only when [extras] is on). */
    fun byCategory(extras: Boolean): List<Pair<Cat, List<Entry>>> =
        Cat.entries.map { c -> c to all.filter { it.cat == c && (extras || !it.extra) } }.filter { it.second.isNotEmpty() }
}
