package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolbarLayoutTest {
    @Test fun nothingSavedIsEveryToolInTheDefaultOrder() {
        assertEquals(ToolbarLayout.DEFAULT, ToolbarLayout.parse(null))
        assertEquals(ToolbarLayout.DEFAULT, ToolbarLayout.parse(""))
        assertEquals(BarTool.entries.toList(), ToolbarLayout.shown(ToolbarLayout.DEFAULT))
    }

    @Test fun encodeAndParseRoundTrip() {
        val list = ToolbarLayout.toggle(ToolbarLayout.move(ToolbarLayout.DEFAULT, 2, 0), BarTool.PLOT)
        val text = ToolbarLayout.encode(list)
        assertTrue(text.startsWith("eraser,pen,highlighter,"))
        assertTrue(text.contains(",-plot,"))
        assertEquals(list, ToolbarLayout.parse(text))
    }

    @Test fun unknownAndRepeatedKeysAreDroppedAndNewToolsShowAtTheEnd() {
        val list = ToolbarLayout.parse("eraser,laser,-pen,eraser")
        assertEquals(BarEntry(BarTool.ERASER, true), list[0])
        assertEquals(BarEntry(BarTool.PEN, false), list[1])
        assertEquals(BarTool.entries.size, list.size)
        assertTrue(list.drop(2).all { it.shown })
        assertEquals(BarTool.HIGHLIGHTER, list[2].tool)
    }

    @Test fun theLastToolCannotBeHidden() {
        var list = ToolbarLayout.DEFAULT
        for (t in BarTool.entries.drop(1)) list = ToolbarLayout.toggle(list, t)
        assertEquals(listOf(BarTool.PEN), ToolbarLayout.shown(list))
        assertEquals(list, ToolbarLayout.toggle(list, BarTool.PEN))
        // A saved list with nothing shown (edited by hand) falls back to the default.
        assertEquals(ToolbarLayout.DEFAULT, ToolbarLayout.parse(BarTool.entries.joinToString(",") { "-" + it.key }))
    }

    @Test fun moveUsesGaps() {
        val d = ToolbarLayout.DEFAULT
        assertEquals(BarTool.PEN, ToolbarLayout.move(d, 0, d.size)[d.size - 1].tool)
        assertEquals(BarTool.INSTRUMENTS, ToolbarLayout.move(d, d.size - 1, 0)[0].tool)
        assertEquals(d, ToolbarLayout.move(d, 3, 4))
        assertEquals(d, ToolbarLayout.move(d, 3, 99))
    }

    @Test fun presetsShowTheirToolsFirstAndKeepTheRest() {
        for (preset in ToolbarLayout.Preset.entries) {
            val out = ToolbarLayout.apply(ToolbarLayout.DEFAULT, preset)
            assertEquals(BarTool.entries.toSet(), out.map { it.tool }.toSet())
            assertEquals(BarTool.entries.size, out.size)
            assertEquals(preset.tools, ToolbarLayout.shown(out))
            // Saved and read back, nothing changes.
            assertEquals(out, ToolbarLayout.parse(ToolbarLayout.encode(out)))
        }
        assertEquals(listOf(BarTool.PEN, BarTool.ERASER, BarTool.LASSO, BarTool.MATH, BarTool.PLOT, BarTool.SHAPES, BarTool.GRAPH, BarTool.INSTRUMENTS),
            ToolbarLayout.shown(ToolbarLayout.apply(ToolbarLayout.DEFAULT, ToolbarLayout.Preset.MATHS)))
    }
}
