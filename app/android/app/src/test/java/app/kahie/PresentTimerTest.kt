package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PresentTimerTest {
    @Test fun countsDownAndBeepsOnceAtZero() {
        val t = PresentTimer(1)
        assertEquals("1:00", t.text())
        assertFalse(t.tick()) // not running yet
        t.toggle()
        var beeps = 0
        repeat(70) { if (t.tick()) beeps++ }
        assertEquals(1, beeps)
        assertEquals("0:00", t.text())
        assertTrue(t.done)
        assertFalse(t.running)
    }

    @Test fun pauseKeepsTimeAndStartAfterZeroRestarts() {
        val t = PresentTimer(2)
        t.toggle(); repeat(5) { t.tick() }
        t.toggle()
        assertEquals("1:55", t.text())
        repeat(10) { t.tick() }
        assertEquals("1:55", t.text())
        t.toggle(); repeat(200) { t.tick() }
        assertTrue(t.done)
        t.toggle()
        assertEquals("2:00", t.text())
        assertTrue(t.running)
    }

    @Test fun lengthStaysBetweenOneAndOneHundredEightyMinutes() {
        val t = PresentTimer(1)
        t.addMinutes(-1)
        assertEquals("1:00", t.text())
        t.addMinutes(500)
        assertEquals("180:00", t.text())
        t.toggle(); t.tick(); t.addMinutes(-1)
        assertFalse(t.running)
        assertEquals("179:00", t.text())
    }
}
