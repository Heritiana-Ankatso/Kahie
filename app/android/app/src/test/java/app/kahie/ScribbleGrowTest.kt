package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScribbleGrowTest {
    @Test fun straightStrokeNeverGrows() {
        val s = ScribbleGrow()
        for (i in 0 until 60) s.move(i * 10f, 0f, i * 16L)
        assertEquals(1.0, s.scale, 0.0)
    }

    @Test fun franticRubbingGrowsToTheCapThenCalmsDown() {
        val s = ScribbleGrow()
        var t = 0L
        for (i in 0 until 80) s.move(if (i % 2 == 1) 0f else 40f, 0f, 16L.let { t += it; t })
        assertTrue(s.scale > 1.5)
        for (i in 0 until 400) s.move(if (i % 2 == 1) 0f else 40f, 0f, 16L.let { t += it; t })
        assertEquals(ScribbleGrow.MAX, s.scale, 0.0)
        for (i in 0 until 300) s.move(1000f + i * 10f, 0f, 16L.let { t += it; t })
        assertEquals(1.0, s.scale, 0.0)
    }

    @Test fun slowWigglesDoNotCount() {
        val s = ScribbleGrow()
        for (i in 0 until 10) s.move(if (i % 2 == 1) 0f else 40f, 0f, i * 400L)
        assertEquals(1.0, s.scale, 0.0)
    }
}
