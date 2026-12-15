package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Test

class QuickColorsTest {
    private val black = 0xFF000000.toInt()
    private val blue = 0xFF0000FF.toInt()
    private val red = 0xFFFF0000.toInt()
    private val green = 0xFF00FF00.toInt()
    private val purple = 0xFF8E44AD.toInt()

    @Test fun knownColourKeepsItsSlot() {
        val colors = intArrayOf(black, blue, red, green)
        assertEquals(2, QuickColors.slotFor(colors, longArrayOf(4, 3, 1, 2), red))
    }

    @Test fun alphaIsIgnoredWhenMatching() {
        val colors = intArrayOf(black, blue, red, green)
        assertEquals(1, QuickColors.slotFor(colors, longArrayOf(0, 0, 0, 0), blue and 0xFFFFFF))
    }

    @Test fun newColourReplacesLeastRecentlyUsed() {
        val colors = intArrayOf(black, blue, red, green)
        assertEquals(2, QuickColors.slotFor(colors, longArrayOf(4, 3, 1, 2), purple))
    }

    @Test fun tieGoesToFirstSlot() {
        val colors = intArrayOf(black, blue, red, green)
        assertEquals(0, QuickColors.slotFor(colors, longArrayOf(0, 0, 0, 0), purple))
    }
}
