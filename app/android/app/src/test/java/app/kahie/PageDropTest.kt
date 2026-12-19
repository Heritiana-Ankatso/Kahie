package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageDropTest {
    private val mids = listOf(100f, 300f, 500f)

    @Test fun gapFollowsTheFinger() {
        assertEquals(0, PageDrop.gap(mids, 20f))
        assertEquals(1, PageDrop.gap(mids, 150f))
        assertEquals(2, PageDrop.gap(mids, 450f))
        assertEquals(3, PageDrop.gap(mids, 520f))
        assertEquals(0, PageDrop.gap(emptyList(), 50f))
    }

    @Test fun theGapsBesideAPageLeaveItWhereItIs() {
        assertFalse(PageDrop.moves(1, 1))
        assertFalse(PageDrop.moves(1, 2))
        assertTrue(PageDrop.moves(1, 0))
        assertTrue(PageDrop.moves(1, 3))
        assertNull(PageDrop.anchor(1, 2, 3))
    }

    @Test fun newIndexAfterTheDrop() {
        // Page 0 dropped after the last of three pages becomes the third.
        assertEquals(2, PageDrop.newIndex(0, 3))
        // Page 2 dropped before the first becomes the first.
        assertEquals(0, PageDrop.newIndex(2, 0))
        assertEquals(1, PageDrop.newIndex(0, 2))
    }

    @Test fun anchorIsThePageAtTheGapOrAfterTheLast() {
        assertEquals(0 to false, PageDrop.anchor(2, 0, 3))
        assertEquals(2 to false, PageDrop.anchor(0, 2, 3))
        assertEquals(2 to true, PageDrop.anchor(0, 3, 3))
        // One page, or anything out of range: nothing to move.
        assertNull(PageDrop.anchor(0, 1, 1))
        assertNull(PageDrop.anchor(5, 0, 3))
        assertNull(PageDrop.anchor(0, 9, 3))
    }

    @Test fun outlinePlaceFindsWhereToPutAnEntryBack() {
        // Page A, section S (page B, page C), page D: depths 0, 0, 1, 1, 0.
        val depths = listOf(0, 0, 1, 1, 0)
        assertEquals(OutlinePlace.Before(1), PageDrop.outlinePlace(depths, 0)) // A: before S
        assertEquals(OutlinePlace.Before(4), PageDrop.outlinePlace(depths, 1)) // S skips its pages
        assertEquals(OutlinePlace.Before(3), PageDrop.outlinePlace(depths, 2)) // B: before C
        assertEquals(OutlinePlace.After(2), PageDrop.outlinePlace(depths, 3))  // C: after B
        assertEquals(OutlinePlace.After(1), PageDrop.outlinePlace(depths, 4))  // D: after S
        assertEquals(OutlinePlace.FirstIn(0), PageDrop.outlinePlace(listOf(0, 1), 1))
        assertEquals(OutlinePlace.FirstIn(-1), PageDrop.outlinePlace(listOf(0), 0))
        assertNull(PageDrop.outlinePlace(depths, 9))
    }
}
