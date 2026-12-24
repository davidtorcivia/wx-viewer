package zone.disinfo.wx.map.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapClockTest {
    private val now = 1_704_823_200.0
    private val span = MapSpan(now, now - 180, now - 7380)

    @Test
    fun `the scale runs from two hours ago to an hour after the newest scan`() {
        assertEquals(now - 7200, span.from, 0.0)
        assertEquals(now - 180 + 3600, span.until, 0.0)
        assertTrue(span.fresh)
        assertEquals(now, span.live, 0.0)
        assertEquals(span.from, span.first, 0.0)
    }

    @Test
    fun `an old scan promises nothing`() {
        val old = MapSpan(now, now - 700, now - 7380)
        assertFalse(old.fresh)
        assertEquals(now - 700, old.until, 0.0)
        assertEquals(now - 700, old.live, 0.0)
        val c = MapClock()
        c.tick(0.0, old)
        assertEquals(now - 700, c.shown, 0.0)
        c.seek(now + 1800, old)
        assertEquals(now - 700, c.shown, 0.0)
    }

    @Test
    fun `left alone it follows the clock`() {
        val c = MapClock()
        c.tick(0.0, span)
        assertEquals(now, c.shown, 0.0)
        c.tick(.25, span.copy(now = now + 5))
        assertEquals(now + 5, c.shown, 0.0)
    }

    @Test
    fun `it plays evenly to the end, rests and begins again`() {
        val c = MapClock()
        c.play(span)
        c.tick(0.0, span)
        assertEquals(span.from, c.shown, 0.0)
        val steps = ArrayList<Double>()
        var last = c.shown
        while (c.shown < span.until) {
            c.tick(1 / 60.0, span)
            steps += c.shown - last
            last = c.shown
        }
        steps.dropLast(1).forEach { assertEquals(MapClock.RATE / 60, it, 1e-6) }
        // Three hours in about a quarter of a minute.
        assertEquals(13.3, steps.size / 60.0, .4)
        repeat(60) { c.tick(1 / 60.0, span) }
        assertEquals(span.until, c.shown, 0.0)
        repeat(60) { c.tick(1 / 60.0, span) }
        assertTrue(c.shown < span.from + 1000)
    }

    @Test
    fun `a slow picture does not make the rain jump`() {
        val c = MapClock()
        c.play(span)
        c.tick(5.0, span)
        assertEquals(span.from + 80, c.shown, 1e-6)
    }

    @Test
    fun `playing waits for the first scans, but not for those that never come`() {
        val c = MapClock()
        val half = span.copy(loaded = now - 3000, whole = false)
        c.play(half)
        repeat(30) { c.tick(.1, half) }
        assertEquals(now - 3000, c.shown, 0.0)
        c.tick(.1, span)
        assertEquals(span.from + 80, c.shown, 1e-6)
        val short = span.copy(loaded = now - 3000)
        c.play(short)
        c.pause()
        c.follow()
        c.play(short)
        c.tick(.1, short)
        c.tick(.1, short)
        assertEquals(now - 3000 + 80, c.shown, 1e-6)
    }

    @Test
    fun `with little motion it goes from scan to scan`() {
        val c = MapClock()
        c.play(span)
        val seen = HashSet<Double>()
        repeat(900) {
            c.tick(1 / 60.0, span, still = true)
            seen += c.shown
        }
        assertTrue("${seen.size}", seen.size in 25..33)
    }

    @Test
    fun `a finger holds a minute, and near now lets the clock go on`() {
        val c = MapClock()
        c.seek(now - 1234, span, 150.0)
        assertEquals(MapClock.Mode.HELD, c.mode)
        c.tick(1.0, span)
        assertEquals(now - 1234, c.shown, 0.0)
        c.play(span)
        c.tick(.1, span)
        assertEquals(now - 1234 + 80, c.shown, 1e-6)
        c.seek(now + 90, span, 150.0)
        assertTrue(c.live)
        assertEquals(now, c.shown, 0.0)
        // Held two hours long: gone from the scale.
        c.seek(now - 7000, span)
        c.tick(0.0, MapSpan(now + 3600, now + 3500))
        assertTrue(c.live)
    }

    @Test
    fun `it comes back as it was after the process has died`() {
        val c = MapClock(speed = 1)
        c.seek(now - 600, span)
        val again = MapClock.restored(c.saved())
        assertEquals(c.saved(), again.saved())
        assertEquals(MapClock.Mode.HELD, again.mode)
    }

    @Test
    fun `the closer the map the oftener it moves, a few times a second at most`() {
        assertEquals(250L, MapClock.creep(15.0, 34.0))
        assertTrue(MapClock.creep(9.4, 34.0) in 800..1400)
        assertEquals(5000L, MapClock.creep(4.0, 34.0))
    }
}
