package zone.disinfo.wx.map.paint

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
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

    private fun AirHour.at(i: Int, j: Int, n: Int) = data[(j * ground.columns + i) * AirHour.EACH + n]

    @Test
    fun aCellHoldsItsDegreesAndHowTheyRise() {
        val g = AirGround.around(camera)
        // Three degrees warmer for each degree to the east.
        val w = PaintWarmth.of(g, warmth { lon, _ -> 40 + (lon + 84) * 3 })
        val i = g.columns / 2
        val j = g.rows / 2
        val lon = (g.left + i) * AirGround.CELL / g.world * 360 - 180
        assertEquals(40 + (lon + 84) * 3, w.at(i, j, 0).toDouble(), .3)
        assertEquals(3 * 360 / g.world, w.at(i, j, 2).toDouble(), 3 * 360 / g.world * .25)
        assertEquals(0f, w.at(i, j, 3), .002f)
        assertEquals(AirNet.HORIZON, w.at(i, j, 1), 0f)
    }

    @Test
    fun whereTheNumbersEndTheBrushIsTold() {
        val g = AirGround.around(camera)
        val w = PaintWarmth.of(g, warmth { lon, _ -> if (lon > -84) null else 50.0 })
        val row = (0 until g.columns).map { w.at(it, g.rows / 2, 1) }
        assertTrue(row.first() > 100 && row.last() < -100)
        assertTrue(row.zipWithNext().all { (a, b) -> b <= a + .01f })
        // The nearest number stands beyond the end, so that the wash can run out over it.
        assertEquals(50f, w.at(g.columns - 1, g.rows / 2, 0), .01f)
        val none = PaintWarmth.of(g, warmth { _, _ -> null })
        assertTrue((0 until g.columns).all { none.at(it, 3, 1) < 0 })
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

    /** Laid on paper, red, green and blue. */
    private fun wash(t: Float) = AirInks.Warmth.coat(t).let { c -> FloatArray(3) { PaintPalette.Approved.paper[it] * exp(-c[it]) } }

    @Test
    fun coldIsBlueWarmIsRedAndNoWashIsTakenForTheRainOrAWarning() {
        for (t in -40..120) {
            val (r, g, b) = wash(t.toFloat()).toList()
            // Rain is green: here that is never more than a breath, where blue goes over into yellow. And a warning's red is far stronger.
            assertTrue("$t is green", g <= max(r, b) + .07f)
            assertTrue("$t is a warning", r - g < .42f)
            if (t <= 28) assertTrue("$t is not cold", b > r)
            if (t >= 45) assertTrue("$t is not warm", r > b + .12f)
        }
        // From thirty degrees to seventy it warms with every step, so that two washes side by side are never the same.
        for (t in 0..88 step 4) assertTrue("$t", (0..2).any { abs(wash(t.toFloat())[it] - wash(t + 10f)[it]) > .03f })
    }

    @Test
    fun aWordHasTheColourItStandsOnMostOfTheWayBackToPaper() {
        val paper = PaintPalette.Approved.paper
        for (t in listOf(-10f, 32f, 70f, 95f)) for (i in 0..2) {
            assertEquals(wash(t)[i] + (paper[i] - wash(t)[i]) * .62f, AirInks.Warmth.ground(t)[i], .002f)
            assertEquals(paper[i], AirInks.Warmth.ground(t, 1f)[i], 1e-6f)
        }
        // Hairs would run into a figure: that of the wind has bare paper round it.
        assertEquals(paper.toList(), AirInks.Wind.ground(40f).toList())
    }

    @Test
    fun numbersStandOnTheirLines() {
        val g = AirGround.around(camera)
        // Warmer to the south: the lines run from west to east.
        val a = PaintWarmth.of(g, warmth { _, lat -> 45 + (37 - lat) * 4 })
        val lines = WarmLines.spots(AirMinute(a, null, 0f), Ladder.of(6.0, false))
        assertTrue(lines.size >= 3)
        assertEquals("${lines.map { it.first().level to it.size }}", 32f, lines.first().first().level)
        for (s in lines.flatten()) {
            val lat = PaintCamera.lat(s.y)
            assertEquals("$s", s.level.toDouble(), 45 + (37 - lat) * 4, .6)
            assertTrue("$s", abs(s.turn) < 12)
        }
        // Of them all only freezing is written along its line; any other number stands upright on the ground of which it tells.
        assertEquals(setOf(32f), WarmLines.freezing(AirMinute(a, null, 0f)).flatten().map { it.level }.toSet())
        // Between two hours a line lies between.
        val b = PaintWarmth.of(g, warmth { _, lat -> 49 + (37 - lat) * 4 })
        for (s in WarmLines.spots(AirMinute(a, b, .5f), Ladder.of(6.0, false)).flatten()) assertEquals(s.level.toDouble(), 47 + (37 - PaintCamera.lat(s.y)) * 4, .6)
    }

    @Test
    fun aSpeckHasNoLineOfItsOwn() {
        val g = AirGround.around(camera)
        fun patch(wide: Double) = PaintWarmth.of(g, warmth { lon, lat -> if (abs(lon + 84) < wide && abs(lat - 37) < wide) 26.0 else 38.0 })
        // A quarter of a degree is 46 dp here; the eighth of one is a speck.
        fun AirHour.least() = (data.indices step AirHour.EACH).filter { data[it + 1] > 0 }.minOf { data[it] }
        assertTrue(patch(.6).least() < 30)
        assertTrue("${patch(.12).least()}", patch(.12).least() > 32)
        // What goes on beyond the ground is no speck.
        val t = FloatArray(400) { if (it % 20 < 2) 20f else 40f }
        PaintWarmth.fill(t, 20, 20, Ladder.of(6.0, false))
        assertEquals(20f, t[0], 0f)
    }

    @Test
    fun noWashIsBarePaper() {
        val paper = PaintPalette.Approved.paper
        for (t in -40..115) assertTrue("$t", (0..2).any { paper[it] - wash(t.toFloat())[it] > .09f })
    }

    @Test
    fun twoLinesOfTheSameDegreesAreTwoAndFreezingComesFirst() {
        // Warm in the middle, colder to both sides: 40 twice, 50 twice, and freezing far in the west.
        val lines = WarmLines.spots(AirMinute(PaintWarmth.of(AirGround.around(camera), warmth { lon, _ -> 53 - abs(lon + 84) * 8 - (if (lon < -84) 4 * abs(lon + 84) else 0.0) }), null, 0f), Ladder.of(6.0, false))
        assertEquals(2, lines.count { it.first().level == 40f })
        assertEquals(1, lines.filter { it.first().level == 40f }.map { l -> l.map { it.x > 96 / 360.0 }.toSet().size }.distinct().single())
        assertEquals(32f, lines.first().first().level, .01f)
    }
}
