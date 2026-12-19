package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class FolderStyleTest {
    @Test fun iconsAndTextStayReadableOnAnyFolderColour() {
        val colours = FolderColors.PALETTE.toList() + List(3000) { 0xFF000000.toInt() or Random(7 + it).nextInt(0x1000000) } +
            listOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF808080.toInt(), 0xFF777777.toInt())
        for (c in colours) {
            val on = FolderColors.onColor(c)
            assertTrue("%08X on %08X".format(on, c), FolderColors.contrast(on, c) >= 4.5)
        }
    }

    @Test fun thePaletteHasTwentyDistinctOpaqueColours() {
        assertEquals(20, FolderColors.PALETTE.toSet().size)
        assertTrue(FolderColors.PALETTE.all { (it ushr 24) == 0xFF })
    }

    @Test fun theTabIsDarkerThanTheFront() {
        for (c in FolderColors.PALETTE) assertTrue(FolderColors.luminance(FolderColors.tab(c)) < FolderColors.luminance(c))
    }
}
