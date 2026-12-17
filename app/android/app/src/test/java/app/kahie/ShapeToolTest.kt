package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class ShapeToolTest {
    @Test fun firstCornerIsAlwaysAdded() {
        assertEquals(PointShape.Step.ADD, PointShape.next("free_polygon", emptyList(), 10.0, 10.0, 5.0))
    }

    @Test fun tappingTheFirstCornerClosesAPolygonOfThree() {
        val placed = listOf(0.0, 0.0, 100.0, 0.0, 50.0, 80.0)
        assertEquals(PointShape.Step.FINISH, PointShape.next("free_polygon", placed, 2.0, 1.0, 5.0))
        // Two corners are not a polygon yet: the tap on the first one is a new corner far from the last.
        assertEquals(PointShape.Step.ADD, PointShape.next("free_polygon", placed.take(4), 2.0, 1.0, 5.0))
    }

    @Test fun tappingTheLastCornerFinishes() {
        val two = listOf(0.0, 0.0, 100.0, 0.0)
        assertEquals(PointShape.Step.FINISH, PointShape.next("polyline", two, 101.0, 1.0, 5.0))
        assertEquals(PointShape.Step.IGNORE, PointShape.next("free_polygon", two, 101.0, 1.0, 5.0))
        assertEquals(PointShape.Step.IGNORE, PointShape.next("polyline", two.take(2), 1.0, 1.0, 5.0))
    }

    @Test fun aPolylineIsNotClosedByItsFirstCorner() {
        val placed = listOf(0.0, 0.0, 100.0, 0.0, 50.0, 80.0)
        assertEquals(PointShape.Step.ADD, PointShape.next("polyline", placed, 1.0, 1.0, 5.0))
    }

    @Test fun measuresReadWithTheLanguagesDecimals() {
        assertEquals("3.5 cm", FigureText.format(3.5, "cm", Locale.US))
        assertEquals("3,5 cm", FigureText.format(3.5, "cm", Locale.FRANCE))
        assertEquals("12.57 cm²", FigureText.format(12.566, "cm2", Locale.US))
        assertEquals("60°", FigureText.format(60.0004, "deg", Locale.US))
        assertEquals("5", FigureText.format(5.0, "count", Locale.US))
        assertEquals("0 cm", FigureText.format(-0.0001, "cm", Locale.US))
    }

    @Test fun typedNumbersTakeAPointOrAComma() {
        assertEquals(3.5, FigureText.parse("3,5")!!, 1e-9)
        assertEquals(3.5, FigureText.parse(" 3.5 ")!!, 1e-9)
        assertEquals(1200.0, FigureText.parse("1 200")!!, 1e-9)
        assertNull(FigureText.parse(""))
        assertNull(FigureText.parse("abc"))
    }

    @Test fun theReadingByThePenShowsTheMainMeasures() {
        val v = listOf(
            FigureText.Value("length", 5.0, "cm"),
            FigureText.Value("angle", 30.0, "deg"),
            FigureText.Value("area", 1.0, "cm2"),
        )
        assertEquals("5 cm · 30°", FigureText.reading("segment", v, Locale.US))
        assertNull(FigureText.reading("unknown", v, Locale.US))
        assertNull(FigureText.reading("circle", v, Locale.US))
    }
}
