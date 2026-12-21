package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolCatalogTest {
    @Test fun withoutExtrasThereIsNoPresentingCategory() {
        val cats = ToolCatalog.byCategory(false).map { it.first }
        assertEquals(listOf(ToolCatalog.Cat.WRITE, ToolCatalog.Cat.ERASE, ToolCatalog.Cat.INSERT, ToolCatalog.Cat.MATHS, ToolCatalog.Cat.GEOMETRY), cats)
    }

    @Test fun extrasAddPresenting() {
        val present = ToolCatalog.byCategory(true).last()
        assertEquals(ToolCatalog.Cat.PRESENT, present.first)
        assertEquals(listOf("laser", "curtain", "timer", "replay"), present.second.map { it.id })
    }

    @Test fun everyBarToolIsListedOnce() {
        val ids = ToolCatalog.all.map { it.id }
        for (t in BarTool.entries) assertEquals("${t.key} listed once", 1, ids.count { it == t.key })
        assertTrue(ToolCatalog.all.filter { !it.extra }.all { e -> BarTool.entries.any { it.key == e.id } })
        assertFalse(ids.size != ids.toSet().size)
    }
}
