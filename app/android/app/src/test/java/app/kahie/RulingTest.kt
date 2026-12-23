package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RulingTest {
    @Test fun papersWithoutLinesHaveNoRuling() {
        assertNull(Ruling.of("blank"))
        assertNull(Ruling.of("dots"))
    }

    @Test fun nearestLineNeverGoesAboveTheFirst() {
        val r = Ruling.of("lined")!!
        assertEquals(96f, r.nearest(10f), 0.01f)
        assertEquals(128f, r.nearest(121f), 0.01f)
        assertEquals(128f, r.nearest(130f), 0.01f)
    }

    @Test fun firstBaselineLandsOnALine() {
        val r = Ruling.of("lined")!!
        assertEquals(128f - 14f, r.topFor(125f, 14f), 0.01f)
    }

    @Test fun tallBlocksTakeWholeLines() {
        val r = Ruling.of("lined")!!
        assertEquals(32f, r.wholeLines(20f), 0.01f)
        assertEquals(64f, r.wholeLines(33f), 0.01f)
        assertEquals(64f, r.wholeLines(64f), 0.01f)
        assertNotNull(Ruling.of("seyes"))
    }
}
