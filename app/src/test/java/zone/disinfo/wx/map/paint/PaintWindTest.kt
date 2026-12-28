package zone.disinfo.wx.map.paint

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.ui.RadarGrid
import zone.disinfo.wx.ui.RadarGridMeta

class PaintWindTest {
    private val camera = PaintCamera.at(37.0, -84.0, 6.0, 412f, 892f)

    /** The server's sheet of the whole land; [of]: east and north in its steps of half a metre a second, null where it knows nothing. */
    private fun wind(of: (Double, Double) -> Pair<Int, Int>?): RadarGrid {
        val m = RadarGridMeta(-161.6, 53.0, .1, 1007, 351, 1.0, "mph", false, true)
        val n = m.nx * m.ny
        val bytes = ByteArray(2 * n)
        for (r in 0 until m.ny) for (c in 0 until m.nx) {
            val v = of(m.west + c * m.step, m.north - r * m.step)
            bytes[r * m.nx + c] = (v?.first ?: -128).toByte()
            bytes[n + r * m.nx + c] = (v?.second ?: -128).toByte()
        }
        return RadarGrid(m, bytes)
    }

    /** Corners of the strokes, one by one. */
    private fun PaintStrokes.each(what: (FloatArray) -> Unit) {
        for (i in 0 until corners) what(data.copyOfRange(i * PaintStrokes.EACH, (i + 1) * PaintStrokes.EACH))
    }

    @Test
    fun strokesLieAlongTheWindAndSwellToTheirHead() {
        // From the west, 20 m/s: to the right on the glass.
        val s = checkNotNull(PaintStrokes.of(AirGround.around(camera), wind { _, _ -> 40 to 0 }))
        assertTrue("${s.count}", s.count > 150)
        assertEquals(s.data.size, s.corners * PaintStrokes.EACH)
        var broad = 0f
        s.each { c ->
            assertEquals(44.7f, c[6], .3f)
            // The way across a stroke is north and south, but for the barbs.
            if (abs(c[2]) < .01f) assertEquals(1f, abs(c[3]), .01f)
            broad = maxOf(broad, abs(c[4]))
        }
        assertEquals(1.75f * (1 + 1.1f * PaintStrokes.near(6.0)), broad, .2f)
        // Within a stroke the tail comes first, and its thickest place is behind the middle.
        val one = ArrayList<FloatArray>()
        s.each { c -> if (c[7] == s.data[7]) one += c }
        val shaft = one.filter { abs(it[2]) < .01f }
        assertTrue(shaft.first()[0] < shaft.last()[0])
        val long = shaft.maxOf { it[5] }
        val belly = shaft.maxBy { abs(it[4]) }[5] / long
        assertTrue("$belly", belly in .6f..<.9f)
        assertEquals(.001f, abs(shaft.first()[4]), .01f)
    }

    @Test
    fun aGaleIsLongBroadAndCloseAndACalmIsBare() {
        fun of(step: Int) = PaintStrokes.of(AirGround.around(camera), wind { _, _ -> 0 to step })!!
        fun PaintStrokes.ink(): Double {
            var sum = 0.0
            each { sum += abs(it[4]) }
            return sum
        }
        val gale = of(36)
        val breeze = of(9)
        assertTrue(gale.ink() > 3 * breeze.ink())
        assertEquals(0, of(1).count)
        // Close by there are fewer, so that the streets stay first.
        val city = PaintStrokes.of(AirGround.around(camera.copy(zoom = 9.5)), wind { _, _ -> 0 to 18 })!!
        val land = of(18)
        assertTrue("${city.count} ${land.count}", city.count < land.count * .6)
    }

    @Test
    fun strokesKeepTheirDistance() {
        val s = PaintStrokes.of(AirGround.around(camera), wind { lon, lat -> (20 + 10 * Math.sin(lon)).roundToInt() to (12 * Math.cos(lat * 2)).roundToInt() })!!
        // Middles of the shafts, one stroke after the other.
        val seen = HashMap<Float, MutableList<FloatArray>>()
        s.each { c -> seen.getOrPut(c[7]) { ArrayList() } += c }
        assertEquals("no two strokes throw the same dice here", s.count, seen.size)
        val middles = seen.values.map { l -> l[l.size / 2] }
        var least = 1e9f
        for (i in middles.indices) for (j in 0 until i) least = minOf(least, hypot(middles[i][0] - middles[j][0], middles[i][1] - middles[j][1]))
        assertTrue("$least", least > 3.5f)
    }

    @Test
    fun whereTheNumbersEndTheStrokesRunOutRagged() {
        // Nothing is known east of the middle.
        val s = PaintStrokes.of(AirGround.around(camera), wind { lon, _ -> if (lon > -84.0) null else 0 to 20 })!!
        val far = FloatArray(12) { -1e9f }
        val ground = s.ground
        s.each { c ->
            assertTrue("a stroke at ${c[0]} where nothing is known", c[0] < 8)
            val row = ((c[1] / (ground.rows * AirGround.CELL) + .5) * far.size).toInt().coerceIn(0, far.size - 1)
            far[row] = maxOf(far[row], c[0])
        }
        assertTrue("the end is a straight line: ${far.toList()}", far.max() - far.min() > 6)
        assertNull(PaintStrokes.of(ground, wind { _, _ -> null }))
        assertNull("beyond the sheet", PaintStrokes.of(AirGround.around(PaintCamera.at(50.0, 10.0, 6.0, 412f, 892f)), wind { _, _ -> 0 to 20 }))
    }

    @Test
    fun aStrokeIsAsBroadAsTheWindUnderIt() {
        // It blows from the west, and harder and harder: a stroke that begins in a breeze ends in a gale.
        val s = PaintStrokes.of(AirGround.around(camera), wind { lon, _ -> (22 + (lon + 84) * 7).roundToInt().coerceIn(6, 40) to 0 })!!
        var weak = 0f
        var strong = 0f
        s.each { c -> if (c[6] < 11) weak = maxOf(weak, abs(c[4])) else if (c[6] > 34) strong = maxOf(strong, abs(c[4])) }
        assertTrue("$weak under a breeze", weak in .1f.. .7f)
        assertTrue("$strong under a gale", strong > 1.3f)
    }

    @Test
    fun aStrokeWithACornerIsNotDrawn() {
        fun line(bend: Double) = FloatArray(80).also { p ->
            var way = 0.0
            for (i in 1 until 40) {
                if (i == 20) way += bend
                p[2 * i] = p[2 * i - 2] + (1.5 * Math.cos(way)).toFloat()
                p[2 * i + 1] = p[2 * i - 1] + (1.5 * Math.sin(way)).toFloat()
            }
        }
        assertFalse(PaintStrokes.kinked(line(0.0)))
        assertFalse(PaintStrokes.kinked(line(.4)))
        assertTrue(PaintStrokes.kinked(line(1.2)) && PaintStrokes.kinked(line(-2.5)))
        assertFalse("too short to have one", PaintStrokes.kinked(FloatArray(8)))
    }

    @Test
    fun overACityNoTwoStrokesAreAlikeAndThereAreRests() {
        val s = PaintStrokes.of(AirGround.around(camera.copy(zoom = 9.5)), wind { _, _ -> 16 to 16 })!!
        val long = HashMap<Float, Float>()
        s.each { c -> long[c[7]] = maxOf(long[c[7]] ?: 0f, c[5]) }
        val all = long.values.sorted()
        assertTrue("${all[all.size / 10]} to ${all[all.size * 9 / 10]}", all[all.size * 9 / 10] > 2.2 * all[all.size / 10])
        // Of squares of 32 dp some have no ink at all.
        val ground = s.ground
        val inked = HashSet<Pair<Int, Int>>()
        s.each { c -> inked += Math.floorDiv(c[0].toInt(), 32) to Math.floorDiv(c[1].toInt(), 32) }
        val squares = ground.columns * AirGround.CELL * ground.rows * AirGround.CELL / 32 / 32
        assertTrue("${inked.size} of $squares", inked.size / squares in .45.. .88)
    }

    @Test
    fun aPieceOfGroundServesUntilTheFingerHasGoneBeyondIt() {
        val g = AirGround.around(camera)
        assertTrue(g.serves(camera))
        assertTrue(g.serves(camera.copy(x = camera.x + 80 / camera.scale)))
        assertFalse(g.serves(camera.copy(x = camera.x + 100 / camera.scale)))
        assertTrue(g.serves(camera.copy(zoom = 6.3)))
        assertFalse(g.serves(camera.copy(zoom = 6.4)))
        assertTrue(AirGround.around(camera.copy(bearing = 40.0)).serves(camera.copy(bearing = 40.0)))
        assertTrue(g.fits(camera) > AirGround.around(camera.copy(x = camera.x + 200 / camera.scale)).fits(camera))
    }

    /** The strokes lie on the land: a spot of the ground goes where the map puts it, moved, zoomed and turned. */
    @Test
    fun aPieceOfGroundGoesWithTheMap() {
        val g = AirGround.around(camera)
        for (c in listOf(camera, camera.copy(x = camera.x + 1e-3, y = camera.y - 2e-3), camera.copy(zoom = 6.25, bearing = 33.0))) {
            val m = g.move(c)
            for ((ax, ay) in listOf(0f to 0f, 100f to -40f, -150f to 210f)) {
                val x = ax * m[0] + ay * m[1] + m[2]
                val y = ay * m[0] - ax * m[1] + m[3]
                val at = PaintGap((g.middleX + ax) / g.world, (g.middleY + ay) / g.world, 1f, 1f).on(c)!!
                assertEquals(at[0], x, .02f)
                assertEquals(at[1], y, .02f)
            }
        }
    }

    @Test
    fun betweenTheServersCellsThereIsNoCrease() {
        // Close by one cell of the server is wider than a finger.
        val net = AirNet.of(AirGround.around(camera.copy(zoom = 10.0)), wind { lon, _ -> ((lon + 84) * 100).roundToInt().coerceIn(-100, 100) to 0 }, 3.0)
        assertNotNull(net)
        val row = net!!.ground.rows / 2 * net.ground.columns
        val steps = (1 until net.ground.columns).map { net.layers[0][row + it] - net.layers[0][row + it - 1] }
        val even = steps.average()
        for (s in steps) assertEquals(even, s.toDouble(), abs(even) * .05)
    }
}
