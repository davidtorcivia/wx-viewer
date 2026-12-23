package zone.disinfo.wx.print

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SheetTest {
    @Test
    fun aBoxHoldsTheWholeStrokeAndStaysInsideTheWindow() {
        val cut = Cut(box(10f, 20f, 30f, 25f).shape, stroke = 4f)
        val b = checkNotNull(boxOf(listOf(cut), 2f, 0, 0, 1000, 1000))
        // Two dp of stroke on every side, at two pixels per dp.
        assertEquals(true, b[0] <= 16 && b[1] <= 36 && b[2] >= 64 && b[3] >= 54)
        assertEquals("not much larger than it must be", true, b[2] - b[0] <= 56)
        assertArrayEquals(intArrayOf(30, 40, 50, 45), boxOf(listOf(cut), 2f, 30, 40, 50, 45))
    }

    @Test
    fun whatIsOutsideOrOnlyTakenAwayHasNoBox() {
        assertNull(boxOf(listOf(box(10f, 20f, 30f, 25f)), 1f, 100, 100, 200, 200))
        assertNull(boxOf(listOf(Cut(box(10f, 20f, 30f, 25f).shape, erase = true)), 1f, 0, 0, 200, 200))
        assertNull(boxOf(emptyList(), 1f, 0, 0, 200, 200))
    }

    @Test
    fun aMaskKnowsWhereEveryRowHoldsInk() {
        val m = Mask(10, 5, 4, 2, byteArrayOf(0, 1, -1, 0, 0, 0, 0, 0))
        assertEquals(11 to 13, m.from[0] to m.to[0])
        assertEquals(true, m.from[1] >= m.to[1])
    }
}
