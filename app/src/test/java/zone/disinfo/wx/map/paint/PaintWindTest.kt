package zone.disinfo.wx.map.paint

import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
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

    /** A corner of the way of a hair: its place, dp from the middle of the ground; how far along; how long the hair is and how far it runs, dp; its turn; half its width; strength; dice. */
    private class Corner(val x: Float, val y: Float, val along: Float, val long: Float, val goes: Float, val turn: Double, val half: Float, val strong: Float, val dice: Int)

    /** The hairs, each as the corners of its whole way. */
    private fun PaintHairs.each(): List<List<Corner>> {
        val d = data.duplicate().order(ByteOrder.nativeOrder())
        val all = (0 until corners).map { i ->
            val o = i * PaintHairs.EACH
            fun dp(n: Int) = d.getShort(o + 2 * n) / 16f
            Corner(dp(0), dp(1), dp(2), dp(3), dp(4), d.getShort(o + 10) * Math.PI / 32767, d.get(o + 12) * 4 / 127f, d.get(o + 13) / 127f, d.get(o + 14).toInt())
        }
        // Between two hairs a corner stands twice, and the next way begins.
        val out = ArrayList<List<Corner>>()
        var from = 0
        for (i in 1..all.size) if (i == all.size || all[i].along == 0f && all[i - 1].along > 0f) {
            out += all.subList(from, i)
            from = i
        }
        return out
    }

    private fun hairs(camera: PaintCamera = this.camera, of: (Double, Double) -> Pair<Int, Int>?) = PaintWind.of(AirGround.around(camera), wind(of)).hairs

    private fun List<Corner>.long() = first().long

    @Test
    fun hairsLieAlongTheWindAndArePressedAtTheirHead() {
        // From the west, 20 m/s: to the right on the glass.
        val h = checkNotNull(hairs { _, _ -> 40 to 0 })
        assertTrue("${h.count}", h.count > 1500)
        assertEquals(h.data.capacity(), h.corners * PaintHairs.EACH)
        val all = h.each()
        assertEquals(h.count, all.size)
        for (one in all) {
            // Its way lies level and leads onwards, never back, and is as long as the hair and all that it runs.
            for ((a, b) in one.zipWithNext()) assertTrue(b.x >= a.x && b.along >= a.along && b.x - a.x <= PaintHairs.PACE + .1f)
            for (c in one) assertTrue(abs(c.y - one[0].y) < .2f && abs(c.turn) < .02 && abs(c.x - one[0].x - c.along) < .3f)
            assertEquals(one.long() + one[0].goes, one.last().along, .5f)
            // Both sides of it, and one hair is the same all along.
            assertTrue(one.any { it.half > 0 } && one.any { it.half < 0 })
            assertEquals(1, one.map { listOf(it.long, it.goes, abs(it.half), it.strong, it.dice) }.toSet().size)
        }
        // Ink and light ones, which lift the wash; more of the ink.
        val light = all.count { it.last().strong < 0 }
        assertTrue("$light of ${all.size}", light in all.size / 10..all.size / 2)
    }

    /** The chip gets few corners where the way is straight, and the thread that paints gets little to carry: it did stutter with 600,000. */
    @Test
    fun aStraightWindIsLittleWork() {
        val h = checkNotNull(PaintWind.of(AirGround.around(PaintCamera.at(40.72, -74.0, 9.45, 412f, 892f)), wind { _, _ -> 20 to 12 }).hairs)
        assertTrue("${h.count}", h.count > 5000)
        // Two for every whole step from corner to corner of its way, two for its end, and two that part it from the next.
        val near = PaintHairs.PACE - PaintHairs.step(9.5)
        for (one in h.each()) assertTrue("${one.size} corners on ${one.last().along} dp", one.size <= 2 * (one.last().along / near + 2) + 2)
        // Half of what a corner every fourteen dp did cost.
        val once = h.each().sumOf { 2 * (Math.ceil(it.last().along / 14.0) + 1) + 2 }
        assertTrue("${h.corners} of $once", h.corners < once / 2)
    }

    /** Where winds run against each other, or round a point, the ways end, and no corner is without a number. */
    @Test
    fun windsThatMeetHeadOnEndTheHairs() {
        for (of in listOf<(Double, Double) -> Pair<Int, Int>>({ lon, _ -> (if (lon < -84.0) 30 else -30) to 0 }, { lon, lat -> (-8 * (lon + 84)).roundToInt() to (-8 * (lat - 37)).roundToInt() }, { lon, lat -> ((lon * 97 + lat * 31).toInt() % 60 - 30) to ((lon * 13 - lat * 71).toInt() % 60 - 30) })) {
            val h = checkNotNull(hairs(of = of))
            assertTrue(h.count > 100)
            for (one in h.each()) for ((a, b) in one.zipWithNext()) assertTrue(b.along >= a.along && hypot(b.x - a.x, b.y - a.y) <= PaintHairs.PACE + 1)
        }
    }

    @Test
    fun halfNumbersAreNearEnough() {
        fun whole(h: Short): Float {
            val size = Math.scalb(1f + (h.toInt() and 0x3ff) / 1024f, (h.toInt() shr 10 and 31) - 15)
            return if (h.toInt() and 0x7fff == 0) 0f else if (h < 0) -size else size
        }
        for (v in listOf(0f, 1f, -1f, 32f, 103.7f, -40.2f, .013f, 2048f, 65504f)) assertEquals(v, whole(AirHour.half(v)), abs(v) / 1500)
    }

    @Test
    fun aGaleIsLongBroadAndCloseAndACalmIsBare() {
        fun of(step: Int) = hairs { _, _ -> 0 to step }!!
        fun PaintHairs.ink() = each().sumOf { h -> h.long().toDouble() * h.maxOf { abs(it.half) } * h.maxOf { abs(it.strong) } }
        val gale = of(34)
        val breeze = of(9)
        assertTrue("${gale.ink()} ${breeze.ink()}", gale.ink() > 5 * breeze.ink())
        assertTrue(gale.each().map { it.long() }.average() > 2 * breeze.each().map { it.long() }.average())
        assertEquals(0, of(2).count)
        // The wash grows with it, from bare paper on.
        assertEquals(0f, AirInks.Wind.coat(3f).max(), 0f)
        for (mph in 6..44 step 2) assertTrue("$mph", AirInks.Wind.coat(mph + 6f)[0] > AirInks.Wind.coat(mph.toFloat())[0])
        // And over a city it is thinner, for there the streets come first.
        assertTrue(AirInks.Wind.thin(9.5) < .8f && AirInks.Wind.thin(3.6) == 1f)
    }

    @Test
    fun whereTheNumbersEndTheHairsEnd() {
        // Nothing is known east of the middle.
        val ground = AirGround.around(camera)
        val h = hairs { lon, _ -> if (lon > -84.0) null else 0 to 20 }!!
        for (one in h.each()) for (c in one) assertTrue("a hair at ${c.x} where nothing is known", c.x < -14)
        assertNull(PaintWind.of(ground, wind { _, _ -> null }).hairs)
        val beyond = PaintWind.of(AirGround.around(PaintCamera.at(50.0, 10.0, 6.0, 412f, 892f)), wind { _, _ -> 0 to 20 })
        assertNull("beyond the sheet", beyond.hairs)
        assertTrue((beyond.data.indices step AirHour.EACH).all { beyond.data[it + 1] < 0 })
    }

    /** The next piece of the same ground has the same hairs, so that nothing jumps under the finger. */
    @Test
    fun theHairsBelongToTheGround() {
        val of = { lon: Double, lat: Double -> (20 + 10 * Math.sin(lon)).roundToInt() to (12 * Math.cos(lat * 2)).roundToInt() }
        val moved = camera.copy(x = camera.x + 90 / camera.scale)
        fun set(c: PaintCamera): Set<String> {
            val g = AirGround.around(c)
            val x = (g.middleX - AirGround.around(camera).middleX).toFloat()
            // Those well within both pieces.
            return hairs(c, of)!!.each().filter { h -> h.all { it.x + x in -120f..200f && abs(it.y) < 300 } }
                .map { h -> "${Math.round((h.last().x + x) * 4)} ${Math.round(h.last().y * 4)} ${h.last().dice}" }.toSet()
        }
        val here = set(camera)
        val there = set(moved)
        assertTrue("${here.size}", here.size > 200)
        assertTrue("${here.intersect(there).size} of ${here.size}", here.intersect(there).size > here.size * .9)
    }

    @Test
    fun aHairRunsAsFastAsTheWindAndGustsRunAhead() {
        fun paces(step: Int) = hairs { _, _ -> step to 0 }!!.each().map { h -> h[0].goes / PaintHairs.ROUND }
        for ((step, least, most) in listOf(Triple(6, 8f, 22f), Triple(18, 22f, 50f), Triple(34, 40f, 80f))) {
            val all = paces(step)
            assertTrue("$step: ${all.average()}", all.average() in least.toDouble()..most.toDouble())
            // All of one wind go equally fast, but for one in five that all run ahead; and those whose way ends at the rim of the ground go less far.
            val most = all.max()
            val gusts = all.filter { it > most * .9f }
            val usual = all.filter { it in most / 1.55f..most / 1.2f }
            assertTrue("$step: ${gusts.size} and ${usual.size} of ${all.size}", gusts.size > all.size / 20 && usual.size > 2 * gusts.size)
        }
    }

    /** It turns with the wind: where this goes round, so does the way of a hair, and each corner knows how. */
    @Test
    fun aHairRunsRoundTheBend() {
        val h = hairs { lon, lat -> (-30 * (lat - 34.0)).roundToInt().coerceIn(-90, 90) to (30 * (lon + 84.0)).roundToInt().coerceIn(-90, 90) }!!
        val bent = h.each().filter { abs(it.first().turn - it.last().turn) > .5 }
        assertTrue("${bent.size}", bent.size > 50)
        for (one in bent) for ((a, b) in one.distinctBy { it.along }.zipWithNext()) {
            if (hypot(b.x - a.x, b.y - a.y) < 4) continue
            val way = kotlin.math.atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())
            assertTrue(kotlin.math.cos(way - a.turn) > .8 && kotlin.math.cos(way - b.turn) > .8)
        }
    }

    @Test
    fun aPieceOfGroundServesUntilTheFingerHasGoneBeyondIt() {
        val g = AirGround.around(camera)
        assertTrue(g.serves(camera))
        assertTrue(g.serves(camera.copy(x = camera.x + 100 / camera.scale)))
        assertFalse(g.serves(camera.copy(x = camera.x + 120 / camera.scale)))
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

    /** Where the net of the rain and a piece of the air's ground meet: both know the same spot of the world. */
    @Test
    fun theNetReadsTheNumbersWhereTheyStand() {
        for (c in listOf(camera, camera.copy(zoom = 6.2, bearing = 30.0), PaintCamera.at(20.0, 179.9, 5.4, 412f, 892f))) {
            val g = AirGround.around(c)
            val p = PaintPlan(c)
            val at = g.place(p)
            for ((i, j) in listOf(10 to 20, g.columns / 2 to g.rows / 2, g.columns - 9 to 30)) {
                val x = ((g.left + i) * AirGround.CELL / g.world * p.world - p.x0).let { it - p.world * Math.rint(it / p.world) }
                val y = (g.top + j) * AirGround.CELL / g.world * p.world - p.y0
                assertEquals((i + .5) / g.columns, at[0] + x * at[2], 2e-3 / g.columns * 50)
                assertEquals((j + .5) / g.rows, at[1] + y * at[3], 2e-3 / g.rows * 50)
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
