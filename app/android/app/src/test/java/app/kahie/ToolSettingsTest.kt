package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolSettingsTest {
    @Test fun defaultsAreTheSizesKahieAlwaysUsed() {
        val t = ToolSettings()
        assertEquals(3.0, t.size(ToolKey.PEN), 1e-9)
        assertEquals(2.4, t.size(ToolKey.PENCIL), 1e-9)
        assertEquals(7.5, t.size(ToolKey.BRUSH), 1e-9)
        assertEquals(20.0, t.size(ToolKey.HIGHLIGHTER), 1e-9)
        assertEquals(9.0, t.size(ToolKey.ERASER_STROKE), 1e-9)
        assertEquals(9.0, t.size(ToolKey.ERASER_AREA), 1e-9)
        for (k in ToolKey.entries) assertEquals(ToolSettings.DEFAULT_PRESET, t.presetIndex(k))
    }

    @Test fun changingOneToolLeavesEveryOtherAlone() {
        for (k in ToolKey.entries) {
            val t = ToolSettings()
            t.setSize(k, 42.0)
            t.setColor(k, 0xFF2B59C3.toInt())
            for (o in ToolKey.entries) {
                if (o == k) continue
                assertEquals("$k changed $o", ToolSettings.base(o), t.size(o), 1e-9)
                assertEquals("$k changed the colour of $o", ToolSettings().color(o), t.color(o))
            }
            assertEquals(42.0, t.size(k), 1e-9)
        }
    }

    @Test fun bigEraserSmallPen() {
        val t = ToolSettings()
        t.setPreset(ToolKey.ERASER_AREA, 4)
        t.setPreset(ToolKey.PEN, 0)
        assertEquals(4, t.presetIndex(ToolKey.ERASER_AREA))
        assertEquals(0, t.presetIndex(ToolKey.PEN))
        assertEquals(ToolSettings.DEFAULT_PRESET, t.presetIndex(ToolKey.ERASER_STROKE))
        assertEquals(ToolSettings.DEFAULT_PRESET, t.presetIndex(ToolKey.HIGHLIGHTER))
        assertEquals(9.0 * 2.5, t.size(ToolKey.ERASER_AREA), 1e-9)
        assertEquals(3.0 * 0.4, t.size(ToolKey.PEN), 1e-9)
    }

    @Test fun anExactSizeIsNoPreset() {
        val t = ToolSettings()
        t.setSize(ToolKey.PEN, 3.3)
        assertEquals(-1, t.presetIndex(ToolKey.PEN))
    }

    @Test fun savedAndReadBack() {
        val t = ToolSettings()
        t.setSize(ToolKey.PEN, 1.5)
        t.setSize(ToolKey.ERASER_AREA, 30.0)
        t.setColor(ToolKey.PENCIL, 0xFFD1495B.toInt())
        t.setColor(ToolKey.HIGHLIGHTER, 0xFF9BE564.toInt())
        val u = ToolSettings.decode(t.encode())
        for (k in ToolKey.entries) {
            assertEquals(t.size(k), u.size(k), 1e-9)
            assertEquals(t.color(k), u.color(k))
        }
    }

    @Test fun badOrOldStringsKeepTheDefaults() {
        for (s in listOf(null, "", "garbage", "pen,abc,zz;nib,4", "pen,-3", "pen,NaN", ";;;", "pen")) {
            val t = ToolSettings.decode(s)
            for (k in ToolKey.entries) assertEquals(ToolSettings.base(k), t.size(k), 1e-9)
        }
        // A good entry among bad ones is kept.
        assertEquals(5.0, ToolSettings.decode("x,1;pen,5.0,ff000000;y").size(ToolKey.PEN), 1e-9)
    }

    @Test fun migrationKeepsWhatTheOldSharedPresetDrew() {
        // The old "thick" preset (1.6) with a blue pen.
        val t = ToolSettings.migrate(3.0 * 1.6, 20.0 * 1.6, 9.0 * 1.6, 0xFF2B59C3.toInt(), 0xFF7CC6FE.toInt())
        assertEquals(3.0 * 1.6, t.size(ToolKey.PEN), 1e-9)
        assertEquals(3.0 * 1.6 * 0.8, t.size(ToolKey.PENCIL), 1e-9)
        assertEquals(3.0 * 1.6 * 2.5, t.size(ToolKey.BRUSH), 1e-9)
        assertEquals(9.0 * 1.6, t.size(ToolKey.ERASER_STROKE), 1e-9)
        assertEquals(9.0 * 1.6, t.size(ToolKey.ERASER_AREA), 1e-9)
        for (k in ToolKey.entries) if (!k.eraser) assertEquals(3, t.presetIndex(k))
        assertEquals(0xFF2B59C3.toInt(), t.color(ToolKey.BRUSH))
        assertEquals(0xFF7CC6FE.toInt(), t.color(ToolKey.HIGHLIGHTER))
    }

    @Test fun changesAreReported() {
        val t = ToolSettings()
        var n = 0
        t.onChanged = { n++ }
        t.setSize(ToolKey.PEN, 4.0)
        t.setSize(ToolKey.PEN, 4.0) // same value: nothing to save
        t.setColor(ToolKey.ERASER_AREA, 0) // erasers have no colour
        t.setSize(ToolKey.PEN, -1.0) // refused
        assertEquals(1, n)
        assertTrue(t.encode().contains("pen,4.0"))
    }

    @Test
    fun lineStylesArePerToolAndSurviveEncoding() {
        val t = ToolSettings()
        assertEquals("solid", t.dash(ToolKey.PEN))
        t.setDash(ToolKey.PEN, "dashed")
        t.setDash(ToolKey.HIGHLIGHTER, "dotted")
        t.setDash(ToolKey.ERASER_AREA, "dashed")
        t.setDash(ToolKey.PENCIL, "wavy")
        assertEquals("solid", t.dash(ToolKey.PENCIL))
        assertEquals("solid", t.dash(ToolKey.ERASER_AREA))
        val u = ToolSettings.decode(t.encode())
        assertEquals("dashed", u.dash(ToolKey.PEN))
        assertEquals("dotted", u.dash(ToolKey.HIGHLIGHTER))
        assertEquals("solid", u.dash(ToolKey.BRUSH))
        // Settings saved before line styles existed still read.
        assertEquals("solid", ToolSettings.decode("pen,5.0,ff000000").dash(ToolKey.PEN))
    }

    @Test fun theAdvancedDashPatternIsKeptPerToolSavedAndClamped() {
        val t = ToolSettings()
        assertEquals(1f, t.dashLength(ToolKey.PEN), 0f)
        t.setDash(ToolKey.PEN, "dashed")
        t.setDashPattern(ToolKey.PEN, 2f, 0.5f)
        t.setDashPattern(ToolKey.BRUSH, 99f, 0f)
        t.setDashPattern(ToolKey.ERASER_AREA, 2f, 2f)
        assertEquals(1f, t.dashGap(ToolKey.ERASER_AREA), 0f)
        assertEquals(1f, t.dashLength(ToolKey.PENCIL), 0f)
        val u = ToolSettings.decode(t.encode())
        assertEquals(2f, u.dashLength(ToolKey.PEN), 0f)
        assertEquals(0.5f, u.dashGap(ToolKey.PEN), 0f)
        assertEquals(ToolSettings.DASH_SCALE_MAX, u.dashLength(ToolKey.BRUSH), 0f)
        assertEquals(ToolSettings.DASH_SCALE_MIN, u.dashGap(ToolKey.BRUSH), 0f)
        assertEquals("dashed", u.dash(ToolKey.PEN))
        // A usual pattern adds nothing to the saved text, and bad values read as the usual one.
        assertEquals("pen,3.0,ff1d1d1f", ToolSettings().encode().split(';')[0])
        assertEquals(1f, ToolSettings.decode("pen,5.0,ff000000,dashed,abc,NaN").dashLength(ToolKey.PEN), 0f)
    }

    @Test fun smallMediumLargeAreSetPerTool() {
        val t = ToolSettings()
        assertTrue(t.setBarMm(ToolKey.PEN, listOf(0.5, 0.8, 1.5)))
        assertEquals(listOf(0.5, 0.8, 1.5), t.barMm(ToolKey.PEN).map { Math.round(it * 100) / 100.0 })
        // Other tools keep the usual sizes.
        for (k in ToolKey.entries.filter { it != ToolKey.PEN }) assertEquals(ToolSettings.base(k) * ToolSettings.PRESETS[2], t.preset(k, 2), 1e-9)
        assertTrue(t.setBarMm(ToolKey.ERASER_AREA, listOf(5.0, 10.0, 30.0)))
        assertEquals(10.0 * ToolSettings.UNITS_PER_MM / 2, t.preset(ToolKey.ERASER_AREA, 2), 1e-9)
        assertEquals(ToolSettings.base(ToolKey.ERASER_STROKE), t.preset(ToolKey.ERASER_STROKE, 2), 1e-9)
    }

    @Test fun theDotInUseStaysInUseAndBadValuesAreRefused() {
        val t = ToolSettings()
        t.setPreset(ToolKey.PEN, 3)
        assertTrue(t.setBarMm(ToolKey.PEN, listOf(0.5, 0.8, 1.5)))
        assertEquals(3, t.presetIndex(ToolKey.PEN))
        assertEquals(1.5, t.size(ToolKey.PEN) / ToolSettings.UNITS_PER_MM, 1e-9)
        assertTrue(!t.setBarMm(ToolKey.PEN, listOf(0.0, 0.8, 1.5)))
        assertTrue(!t.setBarMm(ToolKey.PEN, listOf(0.8, 0.5, 1.5)))
        assertTrue(!t.setBarMm(ToolKey.PEN, listOf(0.5, 0.8, 9.0)))
        assertTrue(!t.setBarMm(ToolKey.PEN, listOf(0.5, Double.NaN, 1.5)))
        assertEquals(1.5, t.barMm(ToolKey.PEN)[2], 1e-9)
        t.resetBar(ToolKey.PEN)
        assertEquals(3, t.presetIndex(ToolKey.PEN))
        assertEquals(3.0 * 1.6, t.size(ToolKey.PEN), 1e-9)
    }

    @Test fun barSizesAreRememberedAndOldStringsStillLoad() {
        val t = ToolSettings()
        t.setBarMm(ToolKey.HIGHLIGHTER, listOf(4.0, 6.0, 9.0))
        val back = ToolSettings.decode(t.encode())
        assertEquals(t.barMm(ToolKey.HIGHLIGHTER), back.barMm(ToolKey.HIGHLIGHTER))
        assertEquals(t.size(ToolKey.PEN), back.size(ToolKey.PEN), 1e-9)
        // A string saved before this existed, and a damaged entry, give the usual sizes.
        assertEquals(ToolSettings.base(ToolKey.PEN) * 1.0, ToolSettings.decode("pen,3.0,ff1d1d1f").preset(ToolKey.PEN, 2), 1e-9)
        assertEquals(ToolSettings.base(ToolKey.PEN) * 0.6, ToolSettings.decode("@pen,1,x,3").preset(ToolKey.PEN, 1), 1e-9)
    }
}
