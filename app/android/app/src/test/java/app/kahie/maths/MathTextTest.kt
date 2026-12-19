package app.kahie.maths

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MathTextTest {
    @Test fun insertPutsTheCursorInTheFirstSlot() {
        val e = MathText.insert("", 0, 0, "\\frac{}{}")
        assertEquals("\\frac{}{}", e.text)
        assertEquals(6, e.start) // inside the numerator
    }

    @Test fun nextSlotWalksThroughTheStructureAndWraps() {
        val t = "\\frac{1}{}+\\sqrt{}"
        val denominator = t.indexOf("{}") + 1
        assertEquals(denominator, MathText.nextSlot(t, 0))
        val root = t.lastIndexOf("{}") + 1
        assertEquals(root, MathText.nextSlot(t, denominator))
        assertEquals(denominator, MathText.nextSlot(t, root)) // wraps round
        assertNull(MathText.nextSlot("x+1", 1))
        assertEquals(denominator, MathText.prevSlot(t, root))
    }

    @Test fun keepAddingAfterAStructure() {
        var e = MathText.insert("", 0, 0, "\\frac{}{}")
        e = MathText.insert(e.text, e.start, e.end, "1")
        e = MathText.Edit(e.text, MathText.nextSlot(e.text, e.start)!!)
        e = MathText.insert(e.text, e.start, e.end, "x")
        assertEquals("\\frac{1}{x}", e.text)
        e = MathText.insert(e.text, e.text.length, e.text.length, "+")
        e = MathText.insert(e.text, e.start, e.end, "\\sqrt{}")
        assertEquals("\\frac{1}{x}+\\sqrt{}", e.text)
        assertEquals(e.text.length - 1, e.start)
    }

    @Test fun aSelectionGoesInsideTheStructure() {
        val e = MathText.insert("x+1", 0, 3, "\\sqrt{}")
        assertEquals("\\sqrt{x+1}", e.text)
        assertEquals(e.text.length, e.start)
        val f = MathText.insert("x+1", 0, 3, "\\frac{}{}")
        assertEquals("\\frac{x+1}{}", f.text)
        assertEquals(f.text.length - 1, f.start) // straight to the denominator
    }

    @Test fun aPowerKeepsItsBase() {
        val e = MathText.insert("x", 0, 1, "^{}", wrap = false)
        assertEquals("x^{}", e.text)
        assertEquals(3, e.start)
    }

    @Test fun commandsAreSeparatedFromLetters() {
        val e = MathText.insert("2\\pi", 4, 4, "x")
        assertEquals("2\\pi x", e.text)
        assertEquals(6, e.start)
        assertEquals("\\pi+", MathText.insert("\\pi", 3, 3, "+").text)
    }

    @Test fun backspaceRemovesAWholeCommand() {
        val e = MathText.backspace("2\\alpha", 7, 7)
        assertEquals("2", e.text)
        assertEquals(1, e.start)
        assertEquals("2", MathText.backspace("2\\pi ", 5, 5).text)
    }

    @Test fun backspaceKeepsBracesBalanced() {
        // After a closing brace: step inside, delete nothing.
        val e = MathText.backspace("\\sqrt{2}", 8, 8)
        assertEquals("\\sqrt{2}", e.text)
        assertEquals(7, e.start)
        // In a filled slot, just after its opening brace: step out.
        val f = MathText.backspace("\\frac{1}{2}", 6, 6)
        assertEquals("\\frac{1}{2}", f.text)
        assertEquals(5, f.start)
    }

    @Test fun backspaceInAnEmptyStructureRemovesIt() {
        assertEquals(MathText.Edit("x+", 2), MathText.backspace("x+\\frac{}{}", 8, 8))
        assertEquals(MathText.Edit("x", 1), MathText.backspace("x^{}", 3, 3))
        assertEquals(MathText.Edit("", 0), MathText.backspace("\\int_{}^{}", 6, 6))
        // Partly filled: only the cursor moves.
        val e = MathText.backspace("\\frac{1}{}", 9, 9)
        assertEquals("\\frac{1}{}", e.text)
        assertEquals(8, e.start)
    }

    @Test fun backspaceDeletesTheSelectionAndEscapedCharacters() {
        assertEquals(MathText.Edit("x", 1), MathText.backspace("x+1", 1, 3))
        assertEquals(MathText.Edit("a", 1), MathText.backspace("a\\,", 3, 3))
        assertEquals(MathText.Edit("", 0), MathText.backspace("", 0, 0))
    }

    @Test fun arrowsJumpOverCommands() {
        val t = "x\\alpha+1"
        assertEquals(7, MathText.right(t, 1))
        assertEquals(1, MathText.left(t, 7))
        assertEquals(8, MathText.right(t, 7))
        assertEquals(0, MathText.left(t, 0))
        assertEquals(t.length, MathText.right(t, t.length))
    }

    @Test fun previewShowsSlotsAndCursor() {
        assertEquals(
            "\\frac{" + MathText.CARET + "}{" + MathText.SLOT + "}",
            MathText.preview("\\frac{}{}", 6),
        )
        assertEquals("x" + MathText.CARET + "+1", MathText.preview("x+1", 1))
        assertEquals(MathText.CARET, MathText.preview("", 0))
        assertEquals(MathText.SLOT, MathText.preview("", null))
    }

    @Test fun previewNeverBreaksTheFormula() {
        // No cursor bar inside a command name, between a command and its group, or after ^.
        assertEquals("\\alpha", MathText.preview("\\alpha", 3))
        assertEquals("\\sqrt{2}", MathText.preview("\\sqrt{2}", 5))
        assertEquals("x^2", MathText.preview("x^2", 2))
        assertEquals("\\left(x\\right)", MathText.preview("\\left(x\\right)", 5))
        val m = "\\begin{pmatrix} {} & {} \\end{pmatrix}"
        assertFalse(MathText.preview(m, 10).contains(MathText.CARET))
        assertTrue(MathText.preview(m, null).startsWith("\\begin{pmatrix} {" + MathText.SLOT + "}"))
        // Nothing but the source inside \text{}.
        assertEquals("\\text{}", MathText.preview("\\text{}", 6))
        assertEquals("\\text{ab}", MathText.preview("\\text{ab}", 7))
    }

    @Test fun everyPaletteTemplateIsBalanced() {
        for (key in MathPalette.categories.flatMap { it.keys }) {
            var depth = 0
            for ((i, ch) in key.latex.withIndex()) {
                val esc = i > 0 && key.latex[i - 1] == '\\'
                if (!esc && ch == '{') depth++
                if (!esc && ch == '}') depth--
                assertTrue("unbalanced: ${key.latex}", depth >= 0)
            }
            assertEquals("unbalanced: ${key.latex}", 0, depth)
        }
    }

    @Test fun sizeSteps() {
        assertEquals(28f, MathSizes.step(24f, 1))
        assertEquals(20f, MathSizes.step(24f, -1))
        assertEquals(28f, MathSizes.step(26.3f, 1)) // after a resize by hand
        assertEquals(24f, MathSizes.step(26.3f, -1))
        assertEquals(72f, MathSizes.step(72f, 1))
        assertEquals(14f, MathSizes.step(14f, -1))
        assertEquals(14f, MathSizes.step(9f, 1))
    }
}
