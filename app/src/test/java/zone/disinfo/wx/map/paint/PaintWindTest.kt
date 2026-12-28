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

    /** A corner of a hair: its place at first and in the end, dp from the middle of the ground; half its width; strength; dice. */
    private class Corner(val x: Float, val y: Float, val toX: Float, val toY: Float, val half: Float, val strong: Float, val dice: Int)

    /** The hairs, each as its corners from tail to head. */
    private fun PaintHairs.each(): List<List<Corner>> {
        val d = data.duplicate().order(ByteOrder.nativeOrder())
        val all = (0 until corners).map { i ->
            val o = i * PaintHairs.EACH
            Corner(d.getShort(o) / 16f, d.getShort(o + 2) / 16f, d.getShort(o + 8) / 16f, d.getShort(o + 10) / 16f, d.get(o + 12) * 4 / 127f, d.get(o + 13) / 127f, d.get(o + 14).toInt())
        }
        // Between two hairs a corner stands twice.
        val out = ArrayList<List<Corner>>()
        var from = 0
        for (i in 1..all.size) if (i == all.size || i > from + 2 && all[i - 1].let { a -> all[i].x == a.x && all[i].y == a.y && all[i].half < 0 && a.half < 0 }) {
            val end = if (i == all.size) i else i + 1
            if (end > from) out += all.subList(from, minOf(end, all.size))
            from = end
        }
        return out
    }

    private fun hairs(camera: PaintCamera = this.camera, of: (Double, Double) -> Pair<Int, Int>?) = PaintWind.of(AirGround.around(camera), wind(of)).hairs

    private fun List<Corner>.long() = hypot(last().x - first().x, last().y - first().y)

    @Test
    fun hairsLieAlongTheWindAndArePressedAtTheirHead() {
        // From the west, 20 m/s: to the right on the glass.
        val h = checkNotNull(hairs { _, _ -> 40 to 0 })
        assertTrue("${h.count}", h.count > 1500)
        assertEquals(h.data.capacity(), h.corners * PaintHairs.EACH)
        val all = h.each()
        assertEquals(h.count, all.size)
        for (one in all) {
            assertTrue(one.first().x < one.last().x)
            // It lies level and goes level, onwards and never back.
            for (c in one) assertTrue(abs(c.y - one[0].y) < .2f && abs(c.toY - c.y) < .2f && c.toX > c.x + 2)
            // A thin pale tail, and the broadest place shortly before the head.
            assertTrue(abs(one.first().half) < .12f && abs(one.first().strong) < .02f)
            val broad = one.maxBy { abs(it.half) }
            assertTrue((broad.x - one.first().x) / one.long() in .7f.. .97f)
            assertTrue(abs(one.last().half) < .14f)
        }
        // Ink and light ones, which lift the wash; more of the ink.
        val light = all.count { it.last().strong < 0 }
        assertTrue("$light of ${all.size}", light in all.size / 10..all.size / 2)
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
        for (one in h.each()) for (c in one) assertTrue("a hair at ${c.x} where nothing is known", max(c.x, c.toX) < -14)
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
            return hairs(c, of)!!.each().filter { h -> h.all { it.x + x in -120f..200f && it.toX + x in -120f..200f && abs(it.y) < 300 && abs(it.toY) < 300 } }
                .map { h -> "${Math.round((h.last().x + x) * 4)} ${Math.round(h.last().y * 4)} ${h.last().dice}" }.toSet()
        }
        val here = set(camera)
        val there = set(moved)
        assertTrue("${here.size}", here.size > 200)
        assertTrue("${here.intersect(there).size} of ${here.size}", here.intersect(there).size > here.size * .9)
    }

    @Test
    fun aHairDriftsAFewDpASecond() {
        for ((step, least, most) in listOf(Triple(6, .8f, 3f), Triple(34, 3f, 11f))) {
            val all = hairs { _, _ -> step to 0 }!!.each().map { h -> (h[2].toX - h[2].x) / PaintHairs.ROUND }
            assertTrue("$step: ${all.min()} to ${all.max()}", all.average() in least.toDouble()..most.toDouble())
        }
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
