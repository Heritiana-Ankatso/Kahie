package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickToolsTest {
    private fun tools(list: List<QuickSlot>) = list.map { it.tool }

    @Test fun aFreshInstallSuggestsTheEverydayTools() {
        val shown = QuickTools.shown(emptyList(), QuickTools.parseUsage(null), QuickTools.DEFAULT_SLOTS, true)
        assertEquals(
            listOf(QuickTool.PEN, QuickTool.HIGHLIGHTER, QuickTool.ERASER, QuickTool.LASSO, QuickTool.TEXT, QuickTool.MATH),
            tools(shown),
        )
        assertTrue(shown.none { it.pinned })
    }

    @Test fun usageIsLearnedAndOutranksTheSeeds() {
        var s = QuickTools.parseUsage(null)
        repeat(12) { s = QuickTools.record(s, QuickTool.PLOT) }
        repeat(12) { s = QuickTools.record(s, QuickTool.INSTRUMENTS) }
        val shown = tools(QuickTools.shown(emptyList(), s, 6, true))
        assertTrue(QuickTool.PLOT in shown)
        assertTrue(QuickTool.INSTRUMENTS in shown)
        // Shown in the default order, not by score.
        assertEquals(shown.sortedBy { it.ordinal }, shown)
    }

    @Test fun recentUseCountsMoreThanOldUse() {
        var s = emptyMap<QuickTool, Double>()
        repeat(20) { s = QuickTools.record(s, QuickTool.TEXT) }
        repeat(20) { s = QuickTools.record(s, QuickTool.MATH) }
        assertTrue(s.getValue(QuickTool.MATH) > s.getValue(QuickTool.TEXT))
    }

    @Test fun pinnedToolsAlwaysStayFirstAndInTheirOrder() {
        val pins = listOf(QuickTool.PAPER, QuickTool.PEN)
        val shown = QuickTools.shown(pins, QuickTools.parseUsage(null), 3, true)
        assertEquals(QuickSlot(QuickTool.PAPER, true), shown[0])
        assertEquals(QuickSlot(QuickTool.PEN, true), shown[1])
        assertEquals(3, shown.size)
        // More pins than places: every pin still shows, no suggestion.
        val many = QuickTool.entries.take(5)
        assertEquals(many, tools(QuickTools.shown(many, emptyMap(), 3, true)))
    }

    @Test fun suggestionsOffShowsOnlyPins() {
        assertEquals(listOf(QuickTool.LAYERS), tools(QuickTools.shown(listOf(QuickTool.LAYERS), QuickTools.seeds(), 6, false)))
    }

    @Test fun missingToolsNeverShow() {
        val noMaths: (QuickTool) -> Boolean = { it != QuickTool.MATH && it != QuickTool.PLOT }
        val shown = tools(QuickTools.shown(listOf(QuickTool.MATH, QuickTool.PEN), QuickTools.seeds(), 6, true, noMaths))
        assertTrue(QuickTool.MATH !in shown && QuickTool.PLOT !in shown)
        assertEquals(QuickTool.PEN, shown[0])
        assertEquals(6, shown.size)
    }

    @Test fun aShownSuggestionKeepsItsPlaceUntilClearlyBeaten() {
        val s = mapOf(QuickTool.PEN to 5.0, QuickTool.TEXT to 2.0, QuickTool.MATH to 2.3)
        val cand = listOf(QuickTool.PEN, QuickTool.TEXT, QuickTool.MATH)
        assertEquals(listOf(QuickTool.PEN, QuickTool.MATH), QuickTools.suggest(s, cand, 2))
        assertEquals(listOf(QuickTool.PEN, QuickTool.TEXT), QuickTools.suggest(s, cand, 2, setOf(QuickTool.PEN, QuickTool.TEXT)))
        val s2 = s + (QuickTool.MATH to 3.0)
        assertEquals(listOf(QuickTool.PEN, QuickTool.MATH), QuickTools.suggest(s2, cand, 2, setOf(QuickTool.PEN, QuickTool.TEXT)))
    }

    @Test fun encodeAndParseRoundTrip() {
        var s = QuickTools.seeds()
        s = QuickTools.record(s, QuickTool.SHAPES)
        val back = QuickTools.parseUsage(QuickTools.encodeUsage(s))
        for ((t, v) in s) assertEquals(v, back.getValue(t), 0.006)
        assertEquals(emptyMap<QuickTool, Double>(), QuickTools.parseUsage("laser:3,pen:x,eraser:-1,:2"))
        val pins = listOf(QuickTool.MATH, QuickTool.PEN)
        assertEquals(pins, QuickTools.parsePins(QuickTools.encodePins(pins)))
        assertEquals(listOf(QuickTool.PEN), QuickTools.parsePins("pen,laser,pen"))
    }

    @Test fun pinsToggleAndMove() {
        var p = QuickTools.togglePin(emptyList(), QuickTool.TEXT)
        p = QuickTools.togglePin(p, QuickTool.PEN)
        assertEquals(listOf(QuickTool.TEXT, QuickTool.PEN), p)
        assertEquals(listOf(QuickTool.PEN, QuickTool.TEXT), QuickTools.movePin(p, 1, -1))
        assertEquals(p, QuickTools.movePin(p, 0, -1))
        assertEquals(listOf(QuickTool.PEN), QuickTools.togglePin(p, QuickTool.TEXT))
        assertEquals(QuickTools.MIN_SLOTS, QuickTools.clampSlots(0))
        assertEquals(QuickTools.MAX_SLOTS, QuickTools.clampSlots(99))
    }
}
