package app.kahie

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class QuickColorsTest {
    private val red = 0xFFFF0000.toInt()
    private val green = 0xFF00FF00.toInt()
    private val blue = 0xFF0000FF.toInt()
    private val purple = 0xFF8E44AD.toInt()

    @Test fun newColourGoesFirst() {
        assertArrayEquals(intArrayOf(purple, red), QuickColors.pushCustom(intArrayOf(red), purple, 2))
    }

    @Test fun oldestCustomColourIsPushedOut() {
        assertArrayEquals(intArrayOf(blue, purple), QuickColors.pushCustom(intArrayOf(purple, red), blue, 2))
    }

    @Test fun sameColourIsNotKeptTwiceAndAlphaIsIgnored() {
        assertArrayEquals(intArrayOf(red, green), QuickColors.pushCustom(intArrayOf(green, red), red and 0xFFFFFF, 2))
    }

    @Test fun noCustomSlotsKeepsNothing() {
        assertArrayEquals(intArrayOf(), QuickColors.pushCustom(intArrayOf(red), blue, 0))
    }
}
