package zone.disinfo.wx.map.paint

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.hypot
import kotlin.math.sinh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaintCameraTest {
    private val atlanta = PaintCamera.at(33.785, -84.374, 9.4, 412f, 892f)
    private val cameras = listOf(
        atlanta, PaintCamera.at(33.785, -84.374, 4.0, 412f, 892f), PaintCamera.at(61.2, -149.9, 15.7, 412f, 892f, 35.0),
        PaintCamera.at(21.3, -157.8, 17.9, 900f, 400f, -120.0), PaintCamera.at(47.0, -68.0, 6.999, 412f, 892f, 180.0),
    )

    /** field.frag's way from units to degrees, in floats as on the chip. */
    private fun sky(p: PaintPlan, x: Float, y: Float): Pair<Float, Float> {
        val d = y * p.sky[1]
        val h = d * .5f
        val h2 = h * h
        val sh = h * (1 + h2 / 6 * (1 + h2 / 20 * (1 + h2 / 42)))
        val ch = 1 + h2 * .5f * (1 + h2 / 12 * (1 + h2 / 30))
        val up = 2 * (p.sky[3] * ch + p.sky[2] * sh) * sh
        val q = up / (1 + p.sky[2] * (p.sky[2] + up))
        val q2 = q * q
        val a = if (abs(q) < .4f) q * (1 - q2 * (1f / 3 - q2 * (.2f - q2 / 7))) else atan(q)
        return x * p.sky[0] to -a * 57.29578f
    }

    @Test
    fun aPlaceIsFoundToAFractionOfADot() {
        for (c in cameras) {
            val p = PaintPlan(c)
            for (i in 0..8) for (j in 0..8) {
                val ux = (i / 8f - .5f) * p.columns * 2
                val uy = (j / 8f - .5f) * p.rows * 2
                val (e, s) = sky(p, ux, uy)
                val x = (p.x0 + p.halfColumns * 2 + ux) / p.world
                val y = (p.y0 + p.halfRows * 2 + uy) / p.world
                val lat = Math.toDegrees(atan(sinh(PI * (1 - 2 * y))))
                // In dp of the map; a scan's cell is never finer than some dp where this matters.
                val far = hypot((e - (x * 360 - 180 - p.lon)) * p.unitsEast, (s - (p.lat - lat)) * p.unitsSouth) * p.unit
                assertTrue("$c: $far dp", far < .06)
            }
        }
    }

    @Test
    fun theMapsMiddleLiesInTheNetAndTheNetCoversThePicture() {
        for (c in cameras) {
            val p = PaintPlan(c)
            for (sx in listOf(-1, 1)) for (sy in listOf(-1, 1)) {
                val x = sx * p.width / 2
                val y = sy * p.height / 2
                val ux = p.turned[2] + x * p.turned[0] - y * p.turned[1]
                val uy = p.turned[3] + x * p.turned[1] + y * p.turned[0]
                assertTrue("$c", ux > 2 && ux < p.columns * 2 - 2 && uy > 2 && uy < p.rows * 2 - 2)
            }
        }
    }

    @Test
    fun thePaperBelongsToThePlace() {
        // The same place has the same paper from any camera of a whole zoom, and twice the number one zoom further in.
        for (c in cameras) {
            val a = PaintPlan(c)
            val b = PaintPlan(c.copy(x = c.x + 130 / c.scale, y = c.y - 77 / c.scale))
            fun paper(p: PaintPlan, x: Double) = (p.paperX + (x * p.world - p.x0)).mod(PaintPlan.ROUND)
            assertEquals(paper(a, c.x), paper(b, c.x), 1e-3)
            val out = PaintPlan(c.copy(zoom = a.whole + 1 - 1e-9))
            val inn = PaintPlan(c.copy(zoom = a.whole + 1.0))
            val d = (2 * paper(out, c.x) - paper(inn, c.x)).mod(256.0)
            assertTrue("$d", d < 1e-2 || d > 256 - 1e-2)
            assertEquals(1f, out.between, 1e-6f)
            assertEquals(0f, inn.between, 0f)
        }
    }

    @Test
    fun aMovedPictureLandsWhereTheMapIs() {
        val from = PaintCamera.at(33.785, -84.374, 11.3, 412f, 892f, 20.0)
        val same = PaintPlan.fit(from, from)
        // The picture has a margin of 16 dp on each side.
        assertEquals(16f / 444, same[4], 1e-6f)
        assertEquals(412f / 444, same[0], 1e-6f)
        assertTrue(PaintPlan.fills(same))
        val to = PaintCamera.at(33.787, -84.371, 11.33, 412f, 892f, 21.0)
        val f = PaintPlan.fit(to, from)
        for (u in listOf(0f, .3f, 1f)) for (v in listOf(0f, .8f, 1f)) {
            fun world(c: PaintCamera, x: Double, y: Double): Pair<Double, Double> {
                val a = Math.toRadians(c.bearing)
                return c.x + (x * kotlin.math.cos(a) - y * kotlin.math.sin(a)) / c.scale to c.y + (x * kotlin.math.sin(a) + y * kotlin.math.cos(a)) / c.scale
            }
            val here = world(to, (u - .5) * 412, (.5 - v) * 892)
            val there = world(from, (f[4] + f[0] * u + f[1] * v - .5) * 444, (.5 - (f[5] + f[2] * u + f[3] * v)) * 924)
            assertEquals(here.first, there.first, .02 / from.scale)
            assertEquals(here.second, there.second, .02 / from.scale)
        }
        assertFalse(PaintPlan.fills(PaintPlan.fit(from.copy(x = from.x + 60 / from.scale), from)))
        // One with a wide rim does so for a good way, and no longer.
        val upright = from.copy(bearing = 0.0)
        fun after(dp: Int) = PaintPlan.fills(PaintPlan.fit(upright.copy(x = upright.x + dp / upright.scale), upright, PaintPlan.ROAM))
        assertTrue(after(100))
        assertFalse(after(110))
        assertEquals(412 + 2 * PaintPlan.ROAM, PaintPlan(upright, PaintPlan.ROAM).width, 0f)
        // And the numbers under it reach as far, wherever a finger has taken the map.
        val ground = AirGround.around(upright)
        for (dp in 0..400 step 10) upright.copy(x = upright.x + dp / upright.scale).let { if (ground.serves(it)) assertTrue(ground.beyond(it) >= PaintPlan.ROAM) }
    }

    @Test
    fun paddingMovesTheMiddle() {
        val c = PaintCamera.padded(33.785, -84.374, 10.0, 412f, 892f, 0.0, 0.0, 0.0, 0.0, 200.0)
        assertEquals(PaintCamera.at(33.785, -84.374, 10.0, 412f, 892f).y + 100 / c.scale, c.y, 1e-12)
    }

    @Test
    fun edgesStayWithinAKilometreOrFourteenDp() {
        for (z in 3..18) for (lat in listOf(18.0, 33.785, 64.0)) {
            val p = PaintPlan(PaintCamera.at(lat, -90.0, z.toDouble(), 412f, 892f))
            assertTrue(p.stray <= 14f && p.stray * p.metres <= 1000.01)
        }
        assertEquals(10.39, PaintPlan(atlanta).stray.toDouble(), .05)
    }

    @Test
    fun closeByThePaintIsCalm() {
        assertEquals(0f, PaintPlan.calm(9.4), 0f)
        assertEquals(0f, PaintPlan.calm(9.6), 0f)
        assertEquals(.5f, PaintPlan.calm(10.5), 1e-6f)
        for (z in listOf(11.4, 13.0, 18.0)) assertEquals(1f, PaintPlan.calm(z), 1e-6f)
        assertEquals(1.25f, PaintPlan.gain(9.4), 1e-6f)
        assertEquals(1.28f, PaintPlan.gain(18.0), 1e-6f)
        assertEquals(.8f, PaintPlan.cool(3.0), 1e-6f)
        assertEquals(1f, PaintPlan.cool(12.0), 1e-6f)
    }

    @Test
    fun noStormRunsFasterOverTheGlassThanTheEyeFollows() {
        for (z in 30..180) for (metres in listOf(0.0, .1, 3.0, 15.0, 25.0, 45.0)) {
            val zoom = z / 10.0
            val drift = metres / PaintPlan(PaintCamera.at(33.8, -84.4, zoom, 412f, 892f)).metres
            val pace = PaintPlan.pace(zoom, drift)
            assertTrue("$zoom $metres", pace > 0 && pace <= PaintPlan.rate(zoom) && pace * drift <= PaintPlan.GLASS + 1e-9)
            // Nor slower than it must.
            assertTrue("$zoom $metres", pace == PaintPlan.rate(zoom) || pace * drift > PaintPlan.GLASS - 1e-9)
        }
        // A mark of the pen is seen for some seconds and never flickers.
        for (whole in 3..17) assertTrue(PaintPlan.round(whole) * 60 / PaintPlan.pace(whole.toDouble(), 25 / PaintPlan(PaintCamera.at(38.0, -90.0, whole.toDouble(), 412f, 892f)).metres) in 2.1..2.3)
    }

    @Test
    fun nothingJumpsWhenZooming() {
        var z = 3.0
        while (z < 18) {
            assertTrue(abs(PaintPlan.near(z) - PaintPlan.near(z + .01)) < .003)
            assertTrue(abs(PaintPlan.calm(z) - PaintPlan.calm(z + .01)) < .006)
            assertTrue(abs(PaintPlan.gain(z) - PaintPlan.gain(z + .01)) < .002)
            assertTrue(abs(PaintPlan.cool(z) - PaintPlan.cool(z + .01)) < .002)
            z += .01
        }
    }

    @Test
    fun squaresOfThePenKeepTheirNumbers() {
        val a = PaintPlan(atlanta)
        val b = PaintPlan(atlanta.copy(x = atlanta.x + 40 / atlanta.scale))
        val s = a.squares(16.0)
        val t = b.squares(16.0)
        // The same number at the same place.
        assertEquals((a.x0 + s.x) - s.firstX * 16.0, (b.x0 + t.x) - t.firstX * 16.0, 1e-3)
        assertTrue(s.x <= 0 && s.x + s.across * 16 >= a.columns * 2)
    }
}
