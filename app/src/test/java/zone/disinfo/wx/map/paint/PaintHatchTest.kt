package zone.disinfo.wx.map.paint

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaintHatchTest {
    private val lon = -73.6
    private val lat = 40.7
    /** Degrees for a kilometre there. */
    private val north = 1 / 111.2
    private val east = north / cos(Math.toRadians(lat))
    private val near = PaintCamera.at(lat, lon, 10.0, 412f, 892f)

    /** Corners in km east and north of the middle. */
    private fun ring(vararg km: Double) = DoubleArray(km.size) { if (it % 2 == 0) lon + km[it] * east else lat + km[it] * north }
    private fun box(x0: Double, y0: Double, x1: Double, y1: Double) = ring(x0, y0, x1, y0, x1, y1, x0, y1, x0, y0)
    private fun area(vararg rings: DoubleArray, grave: Boolean = false) = PaintArea(rings.toList(), grave)
    private fun hatch(camera: PaintCamera, vararg areas: PaintArea) = PaintHatch.of(PaintHatch.around(camera), areas.toList())

    /** How deep a spot lies in the hatched ground, km, read as the chip does; [grave] counts only the warnings. */
    private fun PaintHatch.deep(x: Double, y: Double, camera: PaintCamera = near, grave: Boolean = false): Double {
        val plan = PaintPlan(camera)
        val at = PaintCamera.at(lat + y * north, lon + x * east, 10.0, 1f, 1f)
        val place = ground.place(plan)
        val u = (place[0] + (at.x - camera.x) * plan.world * place[2]) * ground.columns - .5
        val v = (place[1] + (at.y - camera.y) * plan.world * place[3]) * ground.rows - .5
        val i = u.toInt().coerceIn(0, ground.columns - 2)
        val j = v.toInt().coerceIn(0, ground.rows - 2)
        fun cell(a: Int, b: Int) = far[((j + b) * ground.columns + i + a) * 2 + if (grave) 1 else 0].toDouble()
        val p = u - i
        val q = v - j
        val dp = (cell(0, 0) * (1 - p) + cell(1, 0) * p) * (1 - q) + (cell(0, 1) * (1 - p) + cell(1, 1) * p) * q
        return dp / (ground.world / 40_075 / cos(Math.toRadians(lat)))
    }

    @Test
    fun `a straight border stays where it is, a little wider and as deep as it says`() {
        val h = hatch(near, area(box(-40.0, -60.0, 0.0, 60.0)))!!
        for (y in listOf(-8.0, 0.0, 11.0)) {
            assertEquals(.2, h.deep(0.0, y), .15)
            assertEquals(5.2, h.deep(-5.0, y), .2)
            assertEquals(-4.8, h.deep(5.0, y), .2)
        }
        // Nothing is grave here.
        assertTrue(h.deep(-5.0, 0.0, grave = true) < -5)
    }

    @Test
    fun `islands become one ground without gaps`() {
        // As the server sends a coast: many small pieces, each a triangle, with sounds of one to two km between.
        val islands = (-4..4).flatMap { i -> (-4..4).map { j -> ring(i * 5.0 - 2, j * 5.0 - 2, i * 5.0 + 2.4, j * 5.0 - 1.6, i * 5.0 - 1.8, j * 5.0 + 2.2) } }
        val h = hatch(near, area(*islands.toTypedArray()))!!
        for (x in -10..10) for (y in -10..10) assertTrue("$x $y", h.deep(x.toDouble(), y.toDouble()) > 0)
        assertTrue(h.deep(32.0, 0.0) < 0)
    }

    @Test
    fun `a spike is no spike, but its ground is not left out`() {
        val h = hatch(near, area(box(-30.0, -10.0, 0.0, 10.0), ring(0.0, -1.0, 14.0, 0.0, 0.0, 1.0)))!!
        // As wide at its end as at its root, and round there.
        for (x in listOf(3.0, 8.0, 13.0)) assertTrue("$x", h.deep(x, 0.0) > .5)
        assertTrue(h.deep(16.0, 0.0) < 0)
        for (x in listOf(5.0, 13.0)) assertTrue("$x", h.deep(x, 2.6) < 0 && h.deep(x, -2.6) < 0)
        // Elsewhere the border is as it would be without.
        assertEquals(.2, h.deep(0.0, 7.0), .2)
    }

    @Test
    fun `no warning is lost because its ground is narrow or small`() {
        val grounds = mapOf(
            "strip of 1.5 km" to box(-.75, -20.0, .75, 20.0), "slanting strip of 1 km" to ring(-14.7, -14.0, -13.3, -14.0, 14.7, 14.0, 13.3, 14.0),
            "island of 8 km" to box(-4.0, -4.0, 4.0, 4.0), "island of 2 km" to box(-1.0, -1.0, 1.0, 1.0), "speck" to ring(-.3, -.3, .4, -.2, 0.0, .4),
        )
        // Somewhat wider than it is, but not everywhere.
        val advisory = area(box(-400.0, -400.0, 400.0, 400.0))
        for ((name, ring) in grounds) for (zoom in listOf(5.0, 6.0, 7.0, 7.9, 9.0, 10.0, 12.0, 14.0)) for (off in listOf(0.0, .37)) {
            val camera = near.copy(zoom = zoom, x = near.x + off * PaintHatch.CELL / (PaintCamera.TILE * 2.0.pow(zoom)))
            val far = 1.4 + 11 / (PaintCamera.TILE * 2.0.pow(zoom.coerceAtMost(10.0)) / 40_075 / cos(Math.toRadians(lat)))
            for ((h, grave) in listOf(hatch(camera, area(ring)) to false, hatch(camera, area(ring, grave = true)) to true, hatch(camera, advisory, area(ring, grave = true)) to true)) {
                assertNotNull("$name at zoom $zoom", h)
                assertTrue("$name at zoom $zoom", h!!.deep(0.0, 0.0, camera, grave) > .1)
                for (i in h.far.indices step 2) assertTrue(h.far[i + 1] <= h.far[i])
                if (zoom < 12) assertTrue("$name at zoom $zoom is too wide", h.deep(4.0 + far, 0.0, camera, grave) < 0)
            }
            if ("strip of 1.5" in name && zoom in 7.0..10.0) for (y in listOf(-19.0, -9.0, 7.0, 19.0)) assertTrue("$zoom $y", hatch(camera, area(ring))!!.deep(0.0, y, camera) > .1)
        }
    }

    @Test
    fun `a barrier beach keeps its lines beside a mainland`() {
        val h = hatch(near.copy(zoom = 8.0), area(box(-60.0, -60.0, -10.0, 60.0), box(0.0, -60.0, .8, 60.0)))!!
        for (y in listOf(-40.0, 0.0, 33.0)) {
            assertTrue(h.deep(.4, y, near.copy(zoom = 8.0)) > .5)
            assertTrue("the sound is not land", h.deep(-5.0, y, near.copy(zoom = 8.0)) < 0)
        }
    }

    @Test
    fun `free land between two warned counties stays free from afar`() {
        val h = hatch(near.copy(zoom = 6.0), area(box(-90.0, -60.0, -10.0, 60.0)), area(box(10.0, -60.0, 90.0, 60.0)))!!
        assertTrue(h.deep(0.0, 0.0, near.copy(zoom = 6.0)) < 0)
        assertTrue(h.deep(-40.0, 0.0, near.copy(zoom = 6.0)) > 0)
    }

    @Test
    fun `a hole larger than a bay stays, a smaller one is closed`() {
        val h = hatch(near, area(box(-30.0, -30.0, 30.0, 30.0), box(-14.0, -7.0, 0.0, 7.0), box(6.0, -1.5, 9.0, 1.5)))!!
        assertTrue(h.deep(-7.0, 0.0) < -2)
        assertTrue(h.deep(7.5, 0.0) > 0)
        assertTrue(h.deep(3.0, 9.0) > 0)
    }

    @Test
    fun `a warning within an advisory shows its own border, and never beyond it`() {
        val h = hatch(near, area(box(-30.0, -30.0, 30.0, 30.0)), area(box(-30.0, -30.0, 0.0, 30.0), grave = true))!!
        assertTrue(h.deep(0.0, 0.0) > 8)
        assertEquals(.2, h.deep(0.0, 0.0, grave = true), .15)
        for (i in h.far.indices step 2) assertTrue(h.far[i + 1] <= h.far[i] + .01f)
        val all = hatch(near, area(box(-30.0, -30.0, 30.0, 30.0), grave = true))!!
        for (i in all.far.indices step 2) assertEquals(all.far[i], all.far[i + 1], 0f)
    }

    @Test
    fun `over the 180th meridian it goes the short way`() {
        fun around(x: Double) = PaintCamera.at(52.0, x, 7.0, 412f, 892f)
        fun box(w: Double, e: Double) = PaintArea(listOf(doubleArrayOf(w, 50.0, e, 50.0, e, 54.0, w, 54.0)), false)
        val split = listOf(box(178.0, 180.0), box(-180.0, -178.0))
        val whole = listOf(box(178.0, -178.0))
        for (camera in listOf(around(179.9), around(-179.9))) {
            val ground = PaintHatch.around(camera)
            assertTrue(ground.serves(camera) && ground.serves(around(-179.95)) && ground.serves(around(179.95)))
            val a = PaintHatch.of(ground, split)!!
            val b = PaintHatch.of(ground, whole)!!
            assertArrayEquals(a.far, b.far, .1f)
            val middle = (ground.rows / 2 * ground.columns + ground.columns / 2) * 2
            assertTrue(a.far[middle] > 30)
            // The first cells lie beyond its western end.
            assertTrue(a.far[ground.rows / 2 * ground.columns * 2] < 0)
            assertNull(PaintHatch.of(ground, listOf(box(-2.0, 2.0))))
        }
    }

    @Test
    fun `broken rings do no harm`() {
        val good = area(box(-20.0, -20.0, 20.0, 20.0))
        val broken = listOf(
            area(), area(doubleArrayOf()), area(doubleArrayOf(lon, lat)), area(ring(0.0, 0.0, 1.0, 1.0)),
            area(doubleArrayOf(lon, Double.NaN, lon + 1, lat, lon, lat + 1)), area(doubleArrayOf(Double.POSITIVE_INFINITY, 0.0, 1.0, 1.0, 2.0, 2.0)),
            area(DoubleArray(9) { lon }), area(doubleArrayOf(lon, 90.0, lon + 1e9, -90.0, lon - 1e9, 400.0)),
        )
        val alone = hatch(near, good)!!
        for (b in broken.dropLast(1)) assertArrayEquals(alone.far, hatch(near, good, b)!!.far, 0f)
        for (b in broken) hatch(near, b)
        assertNotNull(hatch(near, good, broken.last()))
    }

    @Test
    fun `without a warning, or with none in sight, there is nothing`() {
        assertNull(hatch(near))
        assertNull(hatch(near, area(box(900.0, 0.0, 950.0, 50.0))))
    }

    @Test
    fun `the ground is nailed, so that a pan changes nothing`() {
        val coast = area(ring(-30.0, -25.0, 6.0, -31.0, 9.0, -3.0, -4.0, 4.0, 11.0, 12.0, 3.0, 30.0, -33.0, 28.0))
        val a = hatch(near, coast)!!
        val moved = near.copy(x = near.x + 37 / near.scale, y = near.y - 61 / near.scale)
        assertTrue("37 dp need no new picture", a.ground.serves(moved))
        val b = hatch(moved, coast)!!
        for (x in -12..12) for (y in -20..20)
            assertEquals("$x $y", a.deep(x.toDouble(), y.toDouble()), b.deep(x.toDouble(), y.toDouble(), moved), .02)
    }

    @Test
    fun `the next piece is begun before the glass is at the end of this one`() {
        val g = PaintHatch.around(near)
        fun moved(dp: Double) = near.copy(x = near.x + dp / near.scale)
        assertTrue(g.serves(moved(95.0)) && g.serves(moved(-95.0)))
        assertFalse(g.serves(moved(120.0)) || g.serves(moved(-120.0)))
        assertTrue(g.covers(moved(180.0)) && g.covers(moved(-180.0)))
        assertFalse(g.covers(moved(210.0)) || g.covers(moved(-210.0)))
        // Farther away the glass shows more than the ground has.
        assertFalse(PaintHatch.around(near.copy(zoom = 9.4)).covers(near.copy(zoom = 7.0)))
        val a = area(box(-20.0, -20.0, 20.0, 20.0))
        val b = area(box(-20.0, -20.0, 20.0, 21.0))
        assertTrue(hatch(near, a)!!.agrees(hatch(moved(120.0), area(a.rings.single()))!!))
        assertFalse(hatch(near, a)!!.agrees(hatch(near, b)!!) || hatch(near, a)!!.agrees(hatch(near.copy(zoom = 9.0), a)!!))
    }

    @Test
    fun `what the print is told`() {
        val c = near.copy(zoom = 9.4, bearing = 25.0)
        val a = hatch(c.copy(zoom = 9.0), area(box(-20.0, -20.0, 20.0, 20.0)))!!
        val b = hatch(near, area(box(-20.0, -20.0, 20.0, 20.0)))!!
        assertNull(PaintLines.of(c, PaintInking.None, 2f))
        assertNull("gone", PaintLines.of(c, PaintInking(a, null, 1f), 2f))
        fun of(old: PaintHatch?, new: PaintHatch?, over: Float, camera: PaintCamera = c) = PaintLines.of(camera, PaintInking(old, new, over), 2.5f)!!
        val coming = of(null, b, .25f)
        assertTrue(coming.old === b && coming.new === b)
        assertEquals(.25f, coming.strength, 0f)
        assertEquals(1f, coming.over, 0f)
        val going = of(a, null, .25f)
        assertTrue(going.old === a && going.new === a)
        assertEquals(.75f, going.strength, 0f)
        assertEquals(1f, going.over, 0f)
        val both = of(a, b, .25f)
        assertTrue(both.old === a && both.new === b)
        assertEquals(1f, both.strength, 0f)
        assertEquals(.25f, both.over, 0f)
        // Each picture with its own place and measure, the new one first.
        val p = PaintPlan(c)
        assertArrayEquals(a.ground.place(p), both.oldAt, 0f)
        assertArrayEquals(b.ground.place(p), both.newAt, 0f)
        assertArrayEquals(floatArrayOf(2f.pow(-.6f), 2f.pow(.4f)), both.dp, 1e-4f)
        assertTrue(of(a, b, 1f).let { it.old === b && it.new === b && it.over == 1f && it.strength == 1f })
        assertEquals(PaintHatch.GAP.toFloat(), both.ruling[0], 0f)
        assertEquals(p.unit.toFloat(), both.ruling[2], 0f)
        assertEquals(2.5f, both.ruling[3], 0f)
        // From afar the storm comes first: a narrower border and paler lines; from the approved picture on it is as approved.
        assertEquals(27f, of(null, b, 1f, near.copy(zoom = 7.9)).band, 0f)
        assertEquals(1f, of(null, b, 1f, near.copy(zoom = 7.9)).strength, 0f)
        assertEquals(38f, of(null, b, 1f, near.copy(zoom = 13.0)).band, 0f)
        assertEquals(13f, of(null, b, 1f, near.copy(zoom = 4.0)).band, 0f)
        assertEquals(.7f, of(null, b, 1f, near.copy(zoom = 4.0)).strength, 0f)
    }

    @Test
    fun `a picture serves the glass and some more, and one zoom`() {
        for (zoom in listOf(3.0, 4.49, 7.9, 9.51, 10.4, 13.0, 17.5)) for (bearing in listOf(0.0, 33.0, -90.0)) {
            val c = PaintCamera.at(lat, lon, zoom, 412f, 892f, bearing)
            val g = PaintHatch.around(c)
            assertTrue("$zoom $bearing", g.serves(c))
            assertTrue("$zoom is a picture of ${g.columns} x ${g.rows}", g.columns * g.rows * 4 < 1_000_000)
            assertFalse(g.serves(c.copy(x = c.x + 900 / c.scale)) && zoom < 11)
            if (zoom in 3.6..9.4) assertFalse(g.serves(c.copy(zoom = zoom + 1.2)))
            // A hand that trembles where one step ends and the next begins asks for nothing.
            assertTrue(g.serves(c.copy(zoom = zoom + .04)))
        }
        // Close by the ground only grows.
        assertTrue(PaintHatch.around(near).serves(near.copy(zoom = 17.0)))
    }

    /** The lines, reckoned as the shaders do it: how far a spot of the ground lies from the nearest line up and the nearest line down, dp. */
    private fun off(camera: PaintCamera, x: Double, y: Double, gap: Double): Pair<Double, Double> {
        val p = PaintPlan(camera)
        val past = p.past(gap)
        val gx = (x - camera.x) * p.world
        val gy = (y - camera.y) * p.world
        fun off(v: Double) = abs((v / gap + .5).mod(1.0) - .5) * gap * p.unit
        return off((gx + gy) * .70710678 + past[0]) to off((gx - gy) * .70710678 + past[1])
    }

    @Test
    fun `lines lie on the ground, and those between them are the lines of the next zoom`() {
        val gap = PaintHatch.GAP
        assertEquals(6.2, gap, .1)
        val spots = (1..40).map { near.x + (it * 7.3 - 150) / near.scale to near.y + (it * 11.9 - 240) / near.scale }
        val moved = near.copy(x = near.x + 37 / near.scale, y = near.y + 5 / near.scale, bearing = 40.0)
        for ((x, y) in spots) {
            val a = off(near, x, y, gap)
            val b = off(moved, x, y, gap)
            assertEquals(a.first, b.first, .01)
            assertEquals(a.second, b.second, .01)
            // Just before a whole zoom the lines and those half way between them, just behind it the lines alone.
            val before = off(near.copy(zoom = 10 - 1e-9), x, y, gap / 2)
            val behind = off(near, x, y, gap)
            assertEquals(before.first, behind.first, .01)
            assertEquals(before.second, behind.second, .01)
        }
        // Round the world and there again.
        val end = off(near.copy(x = 0.0), .001, .4, gap)
        val again = off(near.copy(x = 1.0), 1.001, .4, gap)
        assertEquals(end.first, again.first, .02)
        assertEquals(end.second, again.second, .02)
    }

    @Test
    fun `the window finds its ground`() {
        val c = near.copy(zoom = 9.4, bearing = 25.0)
        val p = PaintPlan(c)
        // The upper right corner, once by the shader's way and once by the way of the paint.
        val x = p.spread[0] / 2 + p.spread[1] / 2
        val y = p.spread[2] / 2 + p.spread[3] / 2
        val t = p.turned
        assertEquals(t[0] * 206 + t[1] * 446, x, .01f)
        assertEquals(t[1] * 206 - t[0] * 446, y, .01f)
        assertEquals(hypot(206.0, 446.0) / 2.0.pow(.4), hypot(x, y).toDouble(), .01)
    }

    @Test
    fun `the same answer again is the same ground`() {
        assertEquals(area(box(0.0, 0.0, 1.0, 1.0)), area(box(0.0, 0.0, 1.0, 1.0)))
        assertFalse(area(box(0.0, 0.0, 1.0, 1.0)) == area(box(0.0, 0.0, 1.0, 2.0)))
        assertFalse(area(box(0.0, 0.0, 1.0, 1.0)) == area(box(0.0, 0.0, 1.0, 1.0), grave = true))
    }
}
