package app.kahie

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PenStabiliserTest {
    @Test fun firstPointAndLiftAreExact() {
        val s = PenStabiliser()
        assertEquals(10f to 20f, s.next(10f, 20f, last = false))
        s.next(50f, 20f, last = false)
        assertEquals(80f to 33f, s.next(80f, 33f, last = true))
    }

    @Test fun shakeIsReducedAndAStraightLineIsKept() {
        // A straight stroke along x with +-3 units of shake across it.
        val raw = (0..200).map { i -> i * 2f to (if (i % 2 == 0) 3f else -3f) }
        val s = PenStabiliser()
        val out = raw.mapIndexed { i, (x, y) -> s.next(x, y, last = i == raw.lastIndex) }
        val tail = out.subList(20, 150)
        assertTrue(tail.maxOf { abs(it.second) } < 1.8f)
        // Follows along x with a lag, never ahead of the pen.
        for ((i, o) in out.withIndex()) assertTrue(o.first <= raw[i].first + 0.001f)
    }

    @Test fun resetStartsAgain() {
        val s = PenStabiliser()
        s.next(0f, 0f, false); s.next(100f, 0f, false)
        s.reset()
        assertEquals(5f to 5f, s.next(5f, 5f, false))
    }
}
