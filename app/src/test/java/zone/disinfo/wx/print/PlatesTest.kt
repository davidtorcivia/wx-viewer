package zone.disinfo.wx.print

import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlatesTest {
    @Test
    fun aFieldIsTheNoiseItReplaces() {
        val f = Field(40, 30, 2)
        f.add(1, 1.5, .37, 21.4, .61, -3.2)
        f.add(1, .5, 1.3, 0.0, .05, 7.0)
        for (y in 0 until 30) for (x in 0 until 40) {
            val direct = (noise(x * .37 + 21.4, y * .61 - 3.2) - .5) * 1.5 + (noise(x * 1.3, y * .05 + 7.0) - .5) * .5
            assertEquals(direct, f.data[(y * 40 + x) * 2 + 1].toDouble(), 1e-5)
            assertEquals(0f, f.data[(y * 40 + x) * 2], 0f)
        }
    }

    @Test
    fun tilesAreEvenAndAlwaysTheSame() {
        val a = Tiles.make(BoxCutter())
        val b = Tiles.make(BoxCutter())
        for ((x, y) in listOf(a.streak to b.streak, a.fleck to b.fleck, a.teeth to b.teeth, a.felt to b.felt)) {
            assertArrayEquals(x, y, 0f)
            val mean = x.sumOf { it.toDouble() } / x.size
            assertEquals("no tile makes a block lighter or darker as a whole", 0.0, mean, .01)
            assertEquals(1.0, sqrt(x.sumOf { it.toDouble() * it } / x.size), .05)
        }
    }

    @Test
    fun theBrushDragsInkAlongTheRowButAddsNone() {
        val w = 40
        val load = FloatArray(w * 10) { if (it % w < 20) 1f else 0f }
        val wash = Wash(0, 0, w, 10, FloatArray(w), load, BooleanArray(load.size) { true }, 12f, .5f, 0, 1f)
        val p = WashPlate(wash, block(floatArrayOf(1f, 1f, 1f)))
        val row = FloatArray(w) { p.grid[(5 * w + it) * 2] }
        assertTrue("the edge is soft now", row[19] in .05f..<.95f && row[20] in .05f..<.95f)
        assertEquals("far from it nothing changed", 1f, row[1], .01f)
        assertEquals(0f, row[w - 2], .01f)
        assertTrue("never more than was put on", row.all { it in -.001f..1.001f })
        assertTrue(row.asList().zipWithNext().all { (a, b) -> b <= a + 1e-4f })
        assertTrue("the grade as put on is kept beside it", abs(p.grid[(5 * w + 5) * 2 + 1] - 1f) < .01f)
    }

    @Test
    fun aChanceThatGoesAheadIsTheSameRow() {
        for (many in listOf(0, 1, 7, 786_432)) {
            val row = PrintRandom(90211)
            val split = PrintRandom(90211)
            val first = split.ahead(many)
            repeat(many) { assertEquals(row.next(), first.next(), 0.0) }
            repeat(20) { assertEquals("after $many", row.next(), split.next(), 0.0) }
        }
        // And it is the one that the web press has.
        var z = 90211 * 7919L % 2147483647
        val row = PrintRandom(90211)
        repeat(1000) { z = z * 16807 % 2147483647; assertEquals(z / 2147483647.0, row.next(), 0.0) }
    }
}
