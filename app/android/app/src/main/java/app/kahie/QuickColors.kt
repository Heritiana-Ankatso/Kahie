package app.kahie

import android.content.SharedPreferences

/**
 * The quick colours of the pen and of the highlighter, one tap away on the toolbar: four basic
 * colours that stay where they are, then a few custom ones (two by default, 0 to [MAX_CUSTOM] in
 * the settings).
 *
 * The basic colours are the owner's palette: they only change when one of them is long-pressed
 * and a new colour chosen. A colour picked or captured that is not on the bar goes first among
 * the custom ones and pushes the oldest custom colour out; a colour already on the bar never moves, so the hand
 * keeps finding them where they were. Kept in the preferences (`quickColors.pen`, `quickColors.hl` for the basic ones,
 * `quickCustom.pen`, `quickCustom.hl` for the custom ones, `customColorCount` for how many).
 */
class QuickColors(private val prefs: SharedPreferences) {

    companion object {
        const val SLOTS = 4
        /** Custom colours kept at most, and how many by default (the `customColorCount` setting). */
        const val MAX_CUSTOM = 4
        const val DEFAULT_CUSTOM = 2
        const val PREF_CUSTOM_COUNT = "customColorCount"
        const val OPAQUE = 0xFF shl 24
        /** Black, blue, red, green. */
        val PEN_DEFAULT = intArrayOf(0xFF1D1D1F.toInt(), 0xFF2B59C3.toInt(), 0xFFD1495B.toInt(), 0xFF2A9D8F.toInt())
        /** Yellow, green, blue, pink. */
        val HIGHLIGHTER_DEFAULT = intArrayOf(0xFFFFE066.toInt(), 0xFF9BE564.toInt(), 0xFF7CC6FE.toInt(), 0xFFFF99C8.toInt())

        /** [custom] (newest first) after colour [c] was used: [c] first, no duplicate, at most [max]. */
        fun pushCustom(custom: IntArray, c: Int, max: Int): IntArray {
            val v = c or OPAQUE
            return (listOf(v) + custom.filter { (it or OPAQUE) != v }).take(max.coerceAtLeast(0)).toIntArray()
        }

        private fun parseInts(s: String?, n: Int): IntArray? =
            s?.split(",")?.mapNotNull { it.trim().toIntOrNull() }?.takeIf { it.size == n }?.toIntArray()

        private fun parseLongs(s: String?, n: Int): LongArray? =
            s?.split(",")?.mapNotNull { it.trim().toLongOrNull() }?.takeIf { it.size == n }?.toLongArray()
    }

    private fun key(hl: Boolean) = if (hl) "quickColors.hl" else "quickColors.pen"
    private fun customKey(hl: Boolean) = if (hl) "quickCustom.hl" else "quickCustom.pen"

    /** How many custom colours the bar keeps (settings). */
    val customMax: Int get() = prefs.getInt(PREF_CUSTOM_COUNT, DEFAULT_CUSTOM).coerceIn(0, MAX_CUSTOM)

    /** The four basic colours, left to right. */
    fun basic(hl: Boolean): IntArray =
        parseInts(prefs.getString(key(hl), null), SLOTS) ?: (if (hl) HIGHLIGHTER_DEFAULT else PEN_DEFAULT).copyOf()

    /** The custom colours, newest first (at most [customMax]). */
    fun custom(hl: Boolean): IntArray {
        val all = prefs.getString(customKey(hl), null)?.split(",")?.mapNotNull { it.trim().toIntOrNull() } ?: emptyList()
        return all.take(customMax).toIntArray()
    }

    /** What the bar shows: the basic colours, then the custom ones. Slots are indexes into this. */
    fun colors(hl: Boolean): IntArray = basic(hl) + custom(hl)

    private fun saveCustom(hl: Boolean, custom: IntArray) {
        prefs.edit().putString(customKey(hl), custom.joinToString(",")).apply()
    }

    /** Colour [c] was chosen: nothing moves if it is already on the bar, otherwise it goes first among the custom ones. */
    fun use(hl: Boolean, c: Int) {
        if (colors(hl).any { (it or OPAQUE) == (c or OPAQUE) }) return
        saveCustom(hl, pushCustom(custom(hl), c, customMax))
    }

    /** Put colour [c] in [slot] (long press on a quick colour): a basic slot is redefined, a custom one replaced in place. */
    fun set(hl: Boolean, slot: Int, c: Int) {
        if (slot < SLOTS) {
            val b = basic(hl)
            b[slot] = c or OPAQUE
            prefs.edit().putString(key(hl), b.joinToString(",")).apply()
        } else {
            val cu = custom(hl)
            val i = slot - SLOTS
            if (i in cu.indices) { cu[i] = c or OPAQUE; saveCustom(hl, cu.distinct().toIntArray()) } else use(hl, c)
        }
    }

    /** Make sure the colour in use is on the bar (it may come from an older version or from a capture). */
    fun ensure(hl: Boolean, c: Int) {
        if (colors(hl).none { (it or OPAQUE) == (c or OPAQUE) }) use(hl, c)
    }
}
