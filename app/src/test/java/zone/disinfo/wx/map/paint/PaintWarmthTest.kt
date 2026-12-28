package zone.disinfo.wx.map.paint

import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.ui.RadarGrid
import zone.disinfo.wx.ui.RadarGridMeta

class PaintWarmthTest {
    private val camera = PaintCamera.at(37.0, -84.0, 6.0, 412f, 892f)

    /** The server's sheet of the whole land in whole degrees, null where it knows nothing. */
    private fun warmth(of: (Double, Double) -> Double?): RadarGrid {
        val m = RadarGridMeta(-161.6, 53.0, .1, 1007, 351, 1.0, "°", false, false)
        return RadarGrid(m, ByteArray(m.nx * m.ny) { (of(m.west + it % m.nx * m.step, m.north - it / m.nx * m.step)?.roundToInt() ?: -128).toByte() })
    }

    private fun PaintWarmth.at(i: Int, j: Int, n: Int) = data[(j * ground.columns + i) * PaintWarmth.EACH + n]

    @Test
    fun aCellHoldsItsDegreesAndHowTheyRise() {
        val g = AirGround.around(camera)
        // Three degrees warmer for each degree to the east.
        val w = PaintWarmth.of(g, warmth { lon, _ -> 40 + (lon + 84) * 3 })
        val i = g.columns / 2
        val j = g.rows / 2
        val lon = (g.left + i) * AirGround.CELL / g.world * 360 - 180
        assertEquals(40 + (lon + 84) * 3, w.at(i, j, 0).toDouble(), .3)
        assertEquals(3 * 360 / g.world, w.at(i, j, 1).toDouble(), 3 * 360 / g.world * .25)
        assertEquals(0f, w.at(i, j, 2), .002f)
        assertEquals(AirNet.HORIZON, w.at(i, j, 3), 0f)
        assertTrue(w.least < w.at(i, j, 0))
    }

    @Test
    fun whereTheNumbersEndTheBrushIsTold() {
        val g = AirGround.around(camera)
        val w = PaintWarmth.of(g, warmth { lon, _ -> if (lon > -84) null else 50.0 })
        val row = (0 until g.columns).map { w.at(it, g.rows / 2, 3) }
        assertTrue(row.first() > 100 && row.last() < -100)
        assertTrue(row.zipWithNext().all { (a, b) -> b <= a + .01f })
        // The nearest number stands beyond the end, so that the wash can run out over it.
        assertEquals(50f, w.at(g.columns - 1, g.rows / 2, 0), .01f)
        val none = PaintWarmth.of(g, warmth { _, _ -> null })
        assertTrue((0 until g.columns).all { none.at(it, 3, 3) < 0 })
    }

    @Test
    fun linesAreRoundNumbersAndFreezingIsAlwaysOne() {
        val far = Ladder.of(4.0, false)
        assertEquals(listOf(10f, 20f, 32f, 40f), (1..4).map(far::line))
        assertEquals(listOf(25f, 32f, 35f), (5..7).map(Ladder.of(7.5, false)::line))
        assertEquals(32f, Ladder.of(9.0, false).line(16))
        for (zoom in listOf(4.0, 7.5, 9.0)) {
            val c = Ladder.of(zoom, true)
            for (k in -8..12) {
                val degrees = (c.line(k) - 32) * 5 / 9
                assertEquals(degrees.roundToInt().toFloat(), degrees, 1e-3f)
            }
            assertEquals(32f, c.line(0))
        }
        // A number lies in the wash that begins at the line below it, also around the line that was moved.
        for (l in listOf(far, Ladder.of(7.5, false), Ladder.of(9.0, false), Ladder.of(7.5, true))) for (t in -40..240) {
            val x = t / 2f + .13f
            val k = l.wash(x)
            assertTrue("$x in $l", l.line(k) <= x && x < l.line(k + 1))
        }
        assertEquals(32f, far.between(31f, 33f))
        assertNull(far.between(33f, 39f))
    }

    @Test
    fun aWashIsNotTakenForRainSnowIceOrAWarning() {
        for (t in -40..120) {
            val (r, g, b) = PaintPalette.warmth(t.toFloat()).toList()
            // Rain is green, snow blue, ice violet: none of these leads here; and a warning's red is far stronger.
            assertTrue("$t is green", g <= r + .04f)
            assertTrue("$t is blue", b <= r + .04f)
            assertTrue("$t is a warning", r - g < .42f)
        }
        // Warmer is never the same as colder.
        assertEquals(Ladder.WASHES * 3, Ladder.of(9.0, false).tints(-10).size)
        val far = Ladder.of(4.0, false)
        for (k in -3..10) assertTrue((0..2).any { abs(far.tints(k)[it] - far.tints(k + 1)[it]) > .02f })
    }

    @Test
    fun numbersStandOnTheirLines() {
        val g = AirGround.around(camera)
        // Warmer to the south: the lines run from west to east.
        val a = PaintWarmth.of(g, warmth { _, lat -> 45 + (37 - lat) * 4 })
        val lines = Warm(a, null, 0f).spots(Ladder.of(6.0, false))
        assertTrue(lines.size >= 3)
        assertEquals("${lines.map { it.first().level to it.size }}", 32f, lines.first().first().level)
        for (s in lines.flatten()) {
            val lat = PaintCamera.lat(s.y)
            assertEquals("$s", s.level.toDouble(), 45 + (37 - lat) * 4, .6)
            assertTrue("$s", abs(s.turn) < 12)
        }
        // Between two hours a line lies between.
        val b = PaintWarmth.of(g, warmth { _, lat -> 49 + (37 - lat) * 4 })
        for (s in Warm(a, b, .5f).spots(Ladder.of(6.0, false)).flatten()) assertEquals(s.level.toDouble(), 47 + (37 - PaintCamera.lat(s.y)) * 4, .6)
    }

    @Test
    fun aSpeckHasNoLineOfItsOwn() {
        val g = AirGround.around(camera)
        fun patch(wide: Double) = PaintWarmth.of(g, warmth { lon, lat -> if (abs(lon + 84) < wide && abs(lat - 37) < wide) 26.0 else 38.0 })
        // A quarter of a degree is 46 dp here; the eighth of one is a speck.
        assertTrue(Warm(patch(.6), null, 0f).a.least < 30)
        assertTrue("${patch(.12).least}", patch(.12).least > 32)
        // What goes on beyond the ground is no speck.
        val t = FloatArray(400) { if (it % 20 < 2) 20f else 40f }
        PaintWarmth.fill(t, 20, 20, Ladder.of(6.0, false))
        assertEquals(20f, t[0], 0f)
    }

    @Test
    fun noWashIsBarePaper() {
        val paper = PaintPalette.Approved.paper
        for (t in -40..115) assertTrue("$t", (0..2).any { paper[it] - PaintPalette.warmth(t.toFloat())[it] > .09f })
    }

    @Test
    fun twoLinesOfTheSameDegreesAreTwoAndFreezingComesFirst() {
        // Warm in the middle, colder to both sides: 40 twice, 50 twice, and freezing far in the west.
        val lines = Warm(PaintWarmth.of(AirGround.around(camera), warmth { lon, _ -> 53 - abs(lon + 84) * 8 - (if (lon < -84) 4 * abs(lon + 84) else 0.0) }), null, 0f).spots(Ladder.of(6.0, false))
        assertEquals(2, lines.count { it.first().level == 40f })
        assertEquals(1, lines.filter { it.first().level == 40f }.map { l -> l.map { it.x > 96 / 360.0 }.toSet().size }.distinct().single())
        assertEquals(32f, lines.first().first().level, .01f)
    }
}
