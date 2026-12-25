package zone.disinfo.wx.print

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StrokesTest {
    private val s = Strokes(.5, .1, doubleArrayOf(-130.0, 48.0, 329.0, 640.0), 0.0, 0.0, 1.0, Strokes.BY_DAY)

    @Test
    fun asManyAsTheWebPageHas() = assertEquals(listOf(14, 37, 60), listOf(0.0, .5, 1.0).map { Strokes(it, 0.0, s.air, 0.0, 0.0, 1.0, 0).count })

    @Test
    fun moreRainFallsInLongerAndThickerStrokes() {
        fun line(amount: Double) = Strokes(amount, .1, s.air, 0.0, 0.0, 1.0, Strokes.BY_DAY).line(2, 1.0)
        val (little, much) = line(.2) to line(.9)
        assertTrue(much.toY - much.y > little.toY - little.y && much.width > little.width && much.alpha > little.alpha && line(1.0).alpha <= 1)
    }

    @Test
    fun theyFallAtThreePacesAndComeBackElsewhere() {
        for (i in 0 until s.count) {
            val a = s.line(i, 1.0)
            val b = s.line(i, 1.01)
            assertEquals("a slant to the left", a.x - (a.toY - a.y) * .1, a.toX, 1e-9)
            if (b.y > a.y) {
                assertEquals(listOf(1.9, 2.6, 3.4)[i % 3], b.y - a.y, 1e-6)
                assertEquals(a.x, b.x, 1e-9)
            } else assertTrue(abs(a.x - b.x) > 1)
            assertTrue("above or in the air", a.y >= -12 && a.y <= 700 && a.x in -150.0..469.0)
        }
    }
}
