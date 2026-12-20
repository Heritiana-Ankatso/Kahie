package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayStateTest {
    @Test fun stepsThroughEveryItemThenStops() {
        val r = ReplayState(3)
        r.play()
        assertTrue(r.playing)
        assertEquals(0, r.shown)
        assertTrue(r.step()); assertTrue(r.step()); assertTrue(r.step())
        assertEquals(3, r.shown)
        assertFalse(r.playing)
        assertFalse(r.step())
    }

    @Test fun playingFromTheEndStartsAgain() {
        val r = ReplayState(2)
        r.show(2)
        r.play()
        assertEquals(0, r.shown)
        assertTrue(r.playing)
    }

    @Test fun backAndShowStayInRange() {
        val r = ReplayState(4)
        r.back()
        assertEquals(0, r.shown)
        r.show(99)
        assertEquals(4, r.shown)
        r.back()
        assertEquals(3, r.shown)
        r.restart()
        assertEquals(0, r.shown)
    }

    @Test fun emptyPageDoesNotPlay() {
        val r = ReplayState(0)
        r.play()
        assertFalse(r.playing)
    }

    @Test fun hidesTheItemsAfterTheShownOnes() {
        val r = ReplayState(3)
        r.show(1)
        assertEquals(setOf("b", "c"), r.hiddenKeys(listOf("a", "b", "c")))
        r.show(3)
        assertTrue(r.hiddenKeys(listOf("a", "b", "c")).isEmpty())
    }
}
