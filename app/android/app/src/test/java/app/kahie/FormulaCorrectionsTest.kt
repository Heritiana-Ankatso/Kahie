package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Test

class FormulaCorrectionsTest {
    @Test fun lineHoldsStrokesAndLatex() {
        val s = listOf(listOf(1.04 to 2.0, 3.26 to 4.5), listOf(5.0 to 6.0))
        assertEquals("{\"latex\":\"\\\\frac{a}{b}\",\"strokes\":[[[1,2],[3.3,4.5]],[[5,6]]]}", FormulaCorrections.line(s, "\\frac{a}{b}"))
    }

    @Test fun quotesAreEscaped() {
        assertEquals("{\"latex\":\"a\\\"b\\nc\",\"strokes\":[]}", FormulaCorrections.line(emptyList(), "a\"b\nc"))
    }
}
