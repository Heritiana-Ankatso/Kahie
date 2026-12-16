package app.kahie

import android.content.SharedPreferences
import kotlin.math.abs
import kotlin.math.ln

/**
 * Text sizes for typed and converted text, in page units (1 cm = 794/21 ≈ 37.8 units, so 16
 * units is about 12 pt). Sizes come from one short scale, so blocks line up in size instead of
 * landing on any value, and a heading (1.15× to 1.6× the body size, [RichText.HeadingSpan])
 * stays readable next to its body text.
 */
object TextSizes {
    /** The scale offered by *Text size* and used for converted handwriting. */
    val STEPS = floatArrayOf(12f, 14f, 16f, 18f, 20f, 24f, 28f, 32f, 40f, 48f)

    /** Converted handwriting: 0 matches the handwriting, otherwise a fixed body size. */
    const val PREF_CONVERT = "convertTextSize"

    /** Choices of the setting: match the handwriting, small, medium, large, extra large. */
    val CONVERT_CHOICES = floatArrayOf(0f, 16f, 20f, 24f, 32f)
    val CONVERT_LABELS = listOf(
        R.string.text_size_match, R.string.text_size_small, R.string.text_size_medium,
        R.string.text_size_large, R.string.text_size_extra_large,
    )

    /** Converted text matching the handwriting never goes outside this range. */
    private const val MIN_MATCHED = 14f
    private const val MAX_MATCHED = 40f

    /** A body size close to an existing one on the page reuses it, within this factor. */
    private const val SAME_PAGE_FACTOR = 1.4f

    /** The step nearest `v` (compared as ratios, so 15 goes to 14 or 16, not by a fixed amount). */
    fun nearest(v: Float): Float = STEPS.minByOrNull { abs(ln(it / v.coerceAtLeast(1f))) } ?: 20f

    /** The next step up (`dir` > 0) or down from `size`, or `size` itself at the end of the scale. */
    fun step(size: Float, dir: Int): Float {
        val i = STEPS.indexOfFirst { abs(it - nearest(size)) < 0.01f }.coerceAtLeast(0)
        return STEPS[(i + dir.coerceIn(-1, 1)).coerceIn(0, STEPS.lastIndex)]
    }

    /** The size shown to people: page units as points, rounded (16 → "12 pt"). */
    fun label(size: Float): String = "${Math.round(size * 0.75f)} pt"

    /**
     * Body size for handwriting turned into text.
     *
     * - A fixed size from the setting wins.
     * - Otherwise the size follows the handwriting: a line's box spans ascenders and descenders,
     *   about 1.65 times the font size, so the body size is the median line height / 1.65,
     *   snapped to [STEPS] and kept within 14 to 40 units.
     * - When the page already has text of a close size (within 1.4×), that size is reused, so
     *   text converted after each pause does not come out a little bigger or smaller each time.
     */
    fun forHandwriting(prefs: SharedPreferences, lineHeights: List<Float>, pageSizes: List<Float>): Float =
        forHandwriting(prefs.getFloat(PREF_CONVERT, 0f), lineHeights, pageSizes)

    /** [forHandwriting] with the setting's value: `fixed` > 0 is a fixed size, 0 matches the handwriting. */
    fun forHandwriting(fixed: Float, lineHeights: List<Float>, pageSizes: List<Float>): Float {
        if (fixed > 0f) return fixed
        val med = lineHeights.filter { it > 0f }.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }
        if (med <= 0f) return 20f
        val estimate = nearest((med / 1.65f).coerceIn(MIN_MATCHED, MAX_MATCHED))
        val common = mostCommon(pageSizes) ?: return estimate
        val r = estimate / common
        return if (r <= SAME_PAGE_FACTOR && r >= 1f / SAME_PAGE_FACTOR) common else estimate
    }

    /** The body size used by the most text blocks (ties: the larger). */
    private fun mostCommon(sizes: List<Float>): Float? =
        sizes.filter { it > 0f }
            .groupingBy { Math.round(it * 2) / 2f }.eachCount()
            .maxWithOrNull(compareBy<Map.Entry<Float, Int>> { it.value }.thenBy { it.key })?.key
}
