package zone.disinfo.wx.map.paint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.map.paint.PaintWay.Way

class PaintWayTest {
    private val way = PaintWay(4000)
    private var now = 1000L

    /** Looks for [millis]; the milliseconds after which the way changed, or -1. */
    private fun wait(millis: Long, front: Boolean = true): Long {
        for (t in 0..millis step PaintWay.LOOK) {
            now += PaintWay.LOOK
            if (way.look(now, front)) return t
        }
        return -1
    }

    @Test
    fun aPictureOnOurGlassEndsTheWaiting() {
        assertEquals(-1, wait(3000))
        way.came()
        assertEquals(-1, wait(60_000))
        assertEquals(Way.GLASS, way.way)
        assertFalse(way.waiting)
    }

    @Test
    fun aDeadGlassIsPartedAndThenGivenUp() {
        assertTrue(wait(10_000) in 3800..4200)
        assertEquals(Way.APART, way.way)
        assertTrue(way.waiting)
        assertTrue(wait(10_000) in 3800..4200)
        assertEquals(Way.NONE, way.way)
        assertFalse(way.waiting)
        assertEquals(-1, wait(10_000))
        assertFalse(way.next())
    }

    @Test
    fun aSleepingMapIsNotAtFault() {
        wait(3000)
        assertEquals(-1, wait(3_600_000, front = false))
        assertEquals(Way.GLASS, way.way)
        // Nor is a main thread that stood still for a while.
        now += 60_000
        assertFalse(way.look(now, true))
        assertTrue(wait(10_000) in 200..1400)
    }

    @Test
    fun aMapThatShowsNothingGetsItsGlassAgainOnceASecond() {
        var asked = 0
        for (t in 0 until 3600 step PaintWay.LOOK.toInt()) {
            now += PaintWay.LOOK
            assertFalse(way.look(now, true))
            if (way.ask()) asked++
        }
        assertEquals(3, asked)
        way.came()
        now += 5000
        way.look(now, true)
        assertFalse(way.ask())
        way.again()
        assertFalse(way.ask())
    }

    @Test
    fun anotherGlassIsWaitedForAnew() {
        way.came()
        way.again()
        assertTrue(way.waiting)
        assertTrue(wait(10_000) in 3800..4200)
        assertEquals(Way.APART, way.way)
        way.came()
        assertEquals(-1, wait(20_000))
    }
}
