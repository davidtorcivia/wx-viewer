package zone.disinfo.wx.map.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.map.paint.PaintPlan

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
        steps.dropLast(1).forEach { assertEquals(PaintPlan.rate(MapClock.FAR) / 60, it, 1e-6) }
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
    fun `close by it plays slowly around now, and from a chosen minute on`() {
        val c = MapClock()
        c.tick(0.0, span, zoom = 13.0)
        c.play(span, 13.0)
        val begin = c.shown
        c.tick(0.0, span, zoom = 13.0)
        assertTrue(c.shown > span.from + 3600 && c.shown < now)
        var seconds = 0.0
        var last = c.shown
        while (seconds < 60) {
            c.tick(1 / 60.0, span, zoom = 13.0)
            if (c.shown <= last) break
            assertTrue(c.shown - last <= PaintPlan.rate(13.0) / 60 + 1e-6)
            last = c.shown
            seconds += 1 / 60.0
        }
        assertEquals(MapClock.LONGEST, seconds, .2)
        assertTrue("it tells some of the hour to come", last > now + 600)
        assertTrue(begin >= span.from)
        c.seek(now - 5000, span)
        c.play(span, 13.0)
        c.tick(1 / 60.0, span, zoom = 13.0)
        assertEquals(now - 5000, c.shown, 5.0)
    }

    /** dp in a second of weather for a storm of 25 m/s over Atlanta. */
    private fun drift(zoom: Double) = 25 / (40_075_017 * .831 / (512 * Math.pow(2.0, zoom)))

    @Test
    fun `no storm runs over the glass faster than 42 dp a second`() {
        for (zoom in listOf(4.0, 7.0, 9.4, 10.3, 11.8, 13.2, 14.6, 17.0)) {
            val c = MapClock()
            c.tick(0.0, span, zoom = zoom)
            c.play(span, zoom, drift(zoom))
            c.tick(0.0, span, zoom = zoom, drift = drift(zoom))
            var last = c.shown
            var way = 0.0
            repeat(600) {
                c.tick(1 / 60.0, span, zoom = zoom, drift = drift(zoom))
                val gone = (c.shown - last) * drift(zoom)
                assertTrue("zoom $zoom: ${gone * 60} dp a second", gone <= 42.0 / 60 + 1e-6)
                way += gone
                last = c.shown
            }
            // Close by it goes just as fast as it may: ten seconds across a phone.
            if (zoom > 9) assertEquals("$zoom", 420.0, way, 2.0)
        }
    }

    @Test
    fun `at half speed the storm goes half as fast over the glass`() {
        val c = MapClock(speed = 1)
        c.seek(now - 5000, span)
        c.play(span, 12.0, drift(12.0))
        c.tick(.1, span, zoom = 12.0, drift = drift(12.0))
        assertEquals(2.1, (c.shown - now + 5000) * drift(12.0), 1e-3)
    }

    @Test
    fun `close by the short stretch begins again where it started`() {
        for (zoom in listOf(11.8, 14.6)) for (chosen in listOf(null, now - 5000)) {
            val c = MapClock()
            c.tick(0.0, span, zoom = zoom)
            if (chosen != null) c.seek(chosen, span)
            c.play(span, zoom, drift(zoom))
            c.tick(0.0, span, zoom = zoom, drift = drift(zoom))
            val first = c.shown
            if (chosen != null) assertEquals(chosen, first, 1e-6) else assertTrue(first > now - 900 && first < now)
            repeat(3) {
                var seconds = 0.0
                var last = c.shown
                do {
                    last = c.shown
                    c.tick(1 / 60.0, span, zoom = zoom, drift = drift(zoom))
                    seconds += 1 / 60.0
                } while (c.shown >= last && seconds < 60)
                // Two minutes of weather at least, else some twenty seconds before the eye, and the rest.
                assertTrue("$seconds", seconds in 24.0..60.0)
                assertTrue("zoom $zoom: ${last - first}", last - first in 119.0..1200.0)
                assertEquals("zoom $zoom", first, c.shown, 1.0)
            }
        }
    }

    @Test
    fun `whoever has gone nearer sees again what lies around that minute, and not the first scan`() {
        val c = MapClock()
        c.play(span, 7.0, drift(7.0))
        repeat(240) { c.tick(1 / 60.0, span, zoom = 7.0, drift = drift(7.0)) }
        val at = c.shown
        var zoom = 7.0
        repeat(60) {
            zoom += .1
            c.tick(1 / 60.0, span, zoom = zoom, drift = drift(zoom))
        }
        val last = c.shown
        assertTrue(last > at)
        repeat(60 * 60) {
            c.tick(1 / 60.0, span, zoom = zoom, drift = drift(zoom))
            assertTrue(c.shown > at - 600 && c.shown < last + 700)
        }
        assertTrue(at > span.from + 1000)
    }

    @Test
    fun `whoever goes nearer while it plays is not thrown about`() {
        val c = MapClock()
        c.play(span)
        repeat(300) { c.tick(1 / 60.0, span) }
        var last = c.shown
        var zoom = MapClock.FAR
        repeat(120) {
            zoom += .08
            c.tick(1 / 60.0, span, zoom = zoom)
            assertTrue(c.shown - last in 0.0..14.0)
            last = c.shown
        }
    }

    @Test
    fun `when the radar grows old the map goes back to it and does not jump`() {
        val c = MapClock()
        c.tick(0.0, span)
        val scan = span.scan!!
        c.tick(.016, MapSpan(scan + 599, scan, span.loaded))
        val late = MapSpan(scan + 601, scan, span.loaded)
        assertFalse(late.fresh)
        var last = c.shown
        var pictures = 0
        do {
            c.tick(1 / 60.0, late)
            assertTrue(last - c.shown in 0.0..60.0)
            last = c.shown
            pictures++
        } while (c.leading && pictures < 1000)
        assertEquals(scan, c.shown, 0.0)
        assertTrue("$pictures", pictures in 30..150)
        // A map that was away comes back at once.
        val d = MapClock()
        d.tick(0.0, late)
        assertEquals(scan, d.shown, 0.0)
    }

    @Test
    fun `with little motion the map stands at the newest scan`() {
        val c = MapClock()
        c.tick(0.0, span, still = true)
        c.tick(5.0, span.copy(now = now + 60), still = true)
        assertEquals(span.scan!!, c.shown, 0.0)
    }

    @Test
    fun `without the motion of the newest scan there is no hour to come`() {
        val s = span.copy(moves = false)
        assertEquals(span.scan!!, s.until, 0.0)
        assertFalse(s.tells)
        assertTrue(s.fresh)
        assertTrue(span.tells)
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
