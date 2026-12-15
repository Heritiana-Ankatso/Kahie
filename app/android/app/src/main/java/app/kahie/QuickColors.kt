package app.kahie

import android.content.SharedPreferences

/**
 * The four quick colours of the pen and of the highlighter, one tap away on the toolbar.
 *
 * They follow use: a colour picked from the colour picker that is not one of the four takes the
 * place of the quick colour used least recently, in its slot, so the others do not move and the
 * hand keeps finding them where they were. A long press on a quick colour changes that one slot.
 * Kept in the preferences (`quickColors.pen`, `quickColors.hl`, with their last-use stamps).
 */
class QuickColors(private val prefs: SharedPreferences) {

    companion object {
        const val SLOTS = 4
        const val OPAQUE = 0xFF shl 24
        /** Black, blue, red, green. */
        val PEN_DEFAULT = intArrayOf(0xFF1D1D1F.toInt(), 0xFF2B59C3.toInt(), 0xFFD1495B.toInt(), 0xFF2A9D8F.toInt())
        /** Yellow, green, blue, pink. */
        val HIGHLIGHTER_DEFAULT = intArrayOf(0xFFFFE066.toInt(), 0xFF9BE564.toInt(), 0xFF7CC6FE.toInt(), 0xFFFF99C8.toInt())

        /**
         * Where colour [c] goes among [colors] (with last-use [stamps]): its own slot if it is
         * there, otherwise the slot used least recently (the first of them on a tie).
         */
        fun slotFor(colors: IntArray, stamps: LongArray, c: Int): Int {
            val i = colors.indexOfFirst { (it or OPAQUE) == (c or OPAQUE) }
            if (i >= 0) return i
            var lru = 0
            for (k in 1 until colors.size) if (stamps[k] < stamps[lru]) lru = k
            return lru
        }

        private fun parseInts(s: String?, n: Int): IntArray? =
            s?.split(",")?.mapNotNull { it.trim().toIntOrNull() }?.takeIf { it.size == n }?.toIntArray()

        private fun parseLongs(s: String?, n: Int): LongArray? =
            s?.split(",")?.mapNotNull { it.trim().toLongOrNull() }?.takeIf { it.size == n }?.toLongArray()
    }

    private fun key(hl: Boolean) = if (hl) "quickColors.hl" else "quickColors.pen"
    private fun stampKey(hl: Boolean) = if (hl) "quickColorsUse.hl" else "quickColorsUse.pen"

    /** The four colours, left to right. */
    fun colors(hl: Boolean): IntArray =
        parseInts(prefs.getString(key(hl), null), SLOTS) ?: (if (hl) HIGHLIGHTER_DEFAULT else PEN_DEFAULT).copyOf()

    private fun stamps(hl: Boolean): LongArray =
        // Untouched defaults: the first is the most used, so a new colour replaces the last one.
        parseLongs(prefs.getString(stampKey(hl), null), SLOTS) ?: LongArray(SLOTS) { (SLOTS - it).toLong() }

    private fun save(hl: Boolean, colors: IntArray, stamps: LongArray) {
        prefs.edit()
            .putString(key(hl), colors.joinToString(","))
            .putString(stampKey(hl), stamps.joinToString(","))
            .apply()
    }

    private fun nextStamp(stamps: LongArray) = (stamps.maxOrNull() ?: 0L) + 1

    /** Colour [c] was chosen: mark its slot as used, or put it in the least recently used slot. */
    fun use(hl: Boolean, c: Int): Int {
        val colors = colors(hl)
        val stamps = stamps(hl)
        val i = slotFor(colors, stamps, c)
        colors[i] = c or OPAQUE
        stamps[i] = nextStamp(stamps)
        save(hl, colors, stamps)
        return i
    }

    /** Put colour [c] in slot [slot] (long press on a quick colour). */
    fun set(hl: Boolean, slot: Int, c: Int) {
        val colors = colors(hl)
        val stamps = stamps(hl)
        colors[slot] = c or OPAQUE
        stamps[slot] = nextStamp(stamps)
        save(hl, colors, stamps)
    }

    /** Make sure the colour in use is one of the four (it may come from an older version). */
    fun ensure(hl: Boolean, c: Int) {
        if (colors(hl).none { (it or OPAQUE) == (c or OPAQUE) }) use(hl, c)
    }
}
