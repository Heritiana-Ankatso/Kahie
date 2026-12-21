package app.kahie

import uniffi.nb_ffi.LineStyle

/**
 * The three line styles (solid, dashed, dotted), by the name [ToolSettings] and the shape tool
 * save them under, with their icon and label for the pen settings, the shape menu and the
 * selection menu. The core cuts the dashes, so every renderer draws them the same way.
 */
object LineStyles {
    data class Entry(val name: String, val style: LineStyle, val icon: Int, val label: Int)

    val ENTRIES = listOf(
        Entry(ToolSettings.SOLID, LineStyle.SOLID, R.drawable.ic_line_solid, R.string.line_solid),
        Entry("dashed", LineStyle.DASHED, R.drawable.ic_line_dashed, R.string.line_dashed),
        Entry("dotted", LineStyle.DOTTED, R.drawable.ic_line_dotted, R.string.line_dotted),
    )

    /** The core's style for [name]; anything unknown is solid. */
    fun of(name: String): LineStyle = ENTRIES.firstOrNull { it.name == name }?.style ?: LineStyle.SOLID

    /** The saved name of [style]. */
    fun name(style: LineStyle): String = ENTRIES.first { it.style == style }.name

    /** Make the line style [name], with the advanced stretch of its dashes and gaps, the one of the strokes [d] draws next. */
    fun apply(d: uniffi.nb_ffi.PageDoc, name: String, length: Float, gap: Float) =
        d.setLineStyleScaled(of(name), ToolSettings.clampScale(length).toDouble(), ToolSettings.clampScale(gap).toDouble())

    fun entry(name: String): Entry = ENTRIES.firstOrNull { it.name == name } ?: ENTRIES[0]
}
