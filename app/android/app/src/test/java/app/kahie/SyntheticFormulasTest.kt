package app.kahie

import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyntheticFormulasTest {
    private fun box(w: Double, top: Double, bottom: Double): Sample =
        listOf(listOf(0.0 to top, w to top, w to bottom, 0.0 to bottom))

    /** Every needed symbol as three little boxes of different sizes. */
    private fun library(): Map<String, List<Sample>> {
        val syms = SymbolSheet.SYMBOLS.map { it.tex }
        return syms.associateWith { listOf(box(12.0, -20.0, 0.0), box(14.0, -22.0, 1.0), box(10.0, -18.0, 0.0)) }
    }

    @Test fun parsesStructure() {
        val n = SyntheticFormulas.parse("\\frac{a}{b}+x^{2}_{i}") as SyntheticFormulas.Node.Row
        assertTrue(n.items[0] is SyntheticFormulas.Node.Frac)
        assertTrue(n.items[2] is SyntheticFormulas.Node.Script)
        assertNull(SyntheticFormulas.parse("\\frac{a}{b"))
        assertNull(SyntheticFormulas.parse("x^"))
    }

    @Test fun needsIncludesLayoutPieces() {
        val n = SyntheticFormulas.parse("\\sqrt{x}")!!
        assertEquals(setOf("x", "\\sqrt", "-"), SyntheticFormulas.needs(n))
    }

    @Test fun missingSymbolGivesNull() {
        assertNull(SyntheticFormulas.compose("x+y", mapOf("x" to listOf(box(5.0, -5.0, 0.0))), Random(1)))
    }

    @Test fun composedFormulaIsWiderThanOneSymbolAndInsidePositiveSpace() {
        val st = SyntheticFormulas.compose("a+b=c", library(), Random(3))!!
        val xs = st.flatMap { s -> s.map { it.first } }
        val ys = st.flatMap { s -> s.map { it.second } }
        assertTrue(xs.max() - xs.min() > 40)
        assertTrue(xs.min() > 0 && ys.min() > 0)
    }

    @Test fun fractionPutsNumeratorAboveDenominator() {
        val lib = mapOf("a" to listOf(box(10.0, -20.0, 0.0)), "b" to listOf(box(10.0, -20.0, 0.0)), "-" to listOf(listOf(listOf(0.0 to -5.0, 10.0 to -5.0))))
        val st = SyntheticFormulas.compose("\\frac{a}{b}", lib, Random(5))!!
        val centres = st.filter { it.size == 4 }.map { s -> s.map { it.second }.average() }.sorted()
        assertEquals(2, centres.size)
        assertTrue(centres[1] - centres[0] > 20)
    }

    @Test fun generateIsDeterministicAndSized() {
        val a = SyntheticFormulas.generate(library(), 50, 7, SyntheticFormulas.FIXED)
        val b = SyntheticFormulas.generate(library(), 50, 7, SyntheticFormulas.FIXED)
        assertEquals(50, a.size)
        assertEquals(a, b)
        assertTrue(a.all { it.startsWith("{\"latex\":") })
        assertEquals(50, a.toSet().size)
    }

    @Test fun everyRandomFormulaParses() {
        val r = Random(11)
        repeat(300) { val l = SyntheticFormulas.randomLatex(r); assertNotNull(l, SyntheticFormulas.parse(l)) }
    }

    @Test fun normaliseMovesToBaselineAndLeftEdge() {
        val s = SymbolSheet.normalise(listOf(listOf(10.0 to 30.0, 14.0 to 56.0)), 56.0)
        assertEquals(listOf(listOf(0.0 to -26.0, 4.0 to 0.0)), s)
    }

    @Test fun symbolsAreDistinct() = assertEquals(SymbolSheet.SYMBOLS.size, SymbolSheet.SYMBOLS.map { it.tex }.toSet().size)
}
