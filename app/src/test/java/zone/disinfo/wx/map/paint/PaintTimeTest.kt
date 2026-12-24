package zone.disinfo.wx.map.paint

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.ui.RadarBounds
import zone.disinfo.wx.ui.RadarPixels

class PaintTimeTest {
    private val size = 256
    private val at = RadarBounds(-86.0, 32.0, -86.0 + size * .01, 32.0 + size * .01)

    /** Cells the storm goes in a minute, turning and growing faster from scan to scan; its middle at the minute [t]. */
    private fun middle(t: Double) = 60 + 1.6 * t + .006 * t * t to 128 - .5 * t - .004 * t * t

    private fun way(t: Double) = 1.6 + .012 * t to -.5 - .008 * t

    private fun scan(t: Int, age: Int = 0, seen: Int = t - age): PaintScan {
        val (x, y) = middle(seen.toDouble())
        val pixels = ByteArray(size * size * 3)
        for (j in 0 until size) for (i in 0 until size) {
            val d = hypot(i + .5 - x, (j + .5 - y) * .6)
            val dbz = 55 * exp(-d * d / 1300)
            pixels[(j * size + i) * 3] = if (dbz < 2) 0 else ((dbz + 32) * 2).roundToInt().toByte()
        }
        val n = size / 8
        val (u, v) = way(t.toDouble())
        val flow = ByteArray(n * n * 3)
        for (k in 0 until n * n) {
            flow[k * 3] = (128 + u * 16).roundToInt().toByte()
            flow[k * 3 + 1] = (128 + v * 16).roundToInt().toByte()
            flow[k * 3 + 2] = (age * 6).toByte()
        }
        return PaintScan("$t", t * 60L, RadarPixels(size, size, 3, pixels, at), RadarPixels(n, n, 3, flow, at))
    }

    private fun place(m: PaintMoment, reader: PaintReader): Pair<Double, Double> {
        var x = 0.0
        var y = 0.0
        var s = 0.0
        for (j in 8 until size step 3) for (i in 8 until size step 3) {
            val l = (reader.read(m, at.west + (i + .5) * .01, at.north - (j + .5) * .01).level - 2.5).coerceIn(0.0, 1.0)
            x += l * i
            y += l * j
            s += l
        }
        return x / s to y / s
    }

    private fun Float.coerceIn(a: Double, b: Double) = toDouble().coerceIn(a, b)
    private operator fun Float.minus(o: Double) = toDouble() - o

    @Test
    fun atAScanExactlyThatScan() {
        val line = PaintTimeline(listOf(scan(0), scan(6), scan(12)))
        val r = PaintReader(line)
        for (k in 0 until 400) {
            val lon = at.west + .1 + (k * 37 % 230) * .01
            val lat = at.south + .1 + (k * 53 % 230) * .01
            val truth = r.read(PaintMoment(line.scans[1], null, 0f, 0f, 0f), lon, lat).level
            assertEquals(truth, r.at(lon, lat, 360.0)!!.level, 0f)
            assertEquals(truth, r.at(lon, lat, 359.999)!!.level, .01f)
            assertEquals(truth, r.at(lon, lat, 360.001)!!.level, .01f)
        }
    }

    @Test
    fun theStormGoesWithoutAJerkAndIsWhereItWas() {
        val line = PaintTimeline(listOf(0, 6, 12, 18, 24).map { scan(it) })
        val r = PaintReader(line)
        val step = 60.0
        val way = (180..1260 step 60).map { t -> t to place(line.at(t.toDouble())!!, r) }
        for ((t, p) in way) {
            val (x, y) = middle(t / 60.0)
            assertTrue("minute ${t / 60}: ${p.first - x}, ${p.second - y}", hypot(p.first + .5 - x, p.second + .5 - y) < .8)
        }
        val speeds = way.zipWithNext { a, b -> (b.second.first - a.second.first) / step to (b.second.second - a.second.second) / step }
        val typical = speeds.map { hypot(it.first, it.second) }.average()
        speeds.zipWithNext { a, b -> hypot(a.first - b.first, a.second - b.second) / typical }.forEachIndexed { i, k -> assertTrue("a jerk of $k at minute ${i + 4}", k < .15) }
    }

    @Test
    fun itGoesOnAfterTheLastScan() {
        val line = PaintTimeline(listOf(scan(0), scan(6), scan(12)))
        val r = PaintReader(line)
        val p = listOf(660.0, 690.0, 720.0, 750.0, 780.0, 1080.0).map { place(line.at(it)!!, r).first }
        val before = (p[2] - p[0]) / 1.0
        val after = (p[4] - p[2]) / 1.0
        assertEquals(before, after, .15 * before)
        assertEquals(middle(18.0).first, p[5] + .5, 2.0)
        assertEquals(0f, line.at(720.0)!!.told, 0f)
        assertTrue(line.at(730.0)!!.told < .01f)
        assertEquals(1f, line.at(1200.0)!!.told, 0f)
    }

    /** The pace of playing is set by this number, so it must be the way that the painted storm really goes. */
    @Test
    fun theSpeedOverTheGlassIsThatOfThePaintedStorm() {
        val line = PaintTimeline(listOf(0, 6, 12, 18, 24).map { scan(it) })
        val r = PaintReader(line)
        for (zoom in listOf(5.0, 9.4, 12.0, 14.6)) for (t in listOf(200.0, 540.0, 900.0, 1500.0, 1800.0)) {
            val a = place(line.at(t - 30)!!, r)
            val b = place(line.at(t + 30)!!, r)
            fun x(p: Pair<Double, Double>) = at.west + (p.first + .5) * .01
            fun y(p: Pair<Double, Double>) = at.north - (p.second + .5) * .01
            val from = PaintCamera.at(y(a), x(a), zoom, 412f, 892f)
            val to = PaintCamera.at(y(b), x(b), zoom, 412f, 892f)
            val seen = hypot(to.x - from.x, to.y - from.y) * from.scale / 60
            assertEquals("zoom $zoom, second $t", seen, r.drift(from, t), .12 * seen)
        }
    }

    @Test
    fun whatStandsStillHasNoSpeedAndADryMiddleTakesThatOfTheSight() {
        val camera = PaintCamera.at(33.28, -84.72, 9.4, 412f, 892f)
        assertEquals(0.0, PaintReader(PaintTimeline(listOf(scan(0), scan(6, age = 6)))).drift(camera, 180.0), 1e-9)
        assertEquals(0.0, PaintReader(PaintTimeline(emptyList())).drift(camera, 0.0), 0.0)
        val s = scan(0)
        val still = s.flow!!.pixels.copyOf().also { p ->
            for (j in 14..17) for (i in 14..17) for (c in 0..1) p[(j * 32 + i) * 3 + c] = 128.toByte()
        }
        val hole = PaintTimeline(listOf(PaintScan("a", 0, s.wide, RadarPixels(32, 32, 3, still, at))))
        val all = PaintReader(PaintTimeline(listOf(s))).drift(camera, 0.0)
        assertTrue(all > 0)
        assertEquals(all, PaintReader(hole).drift(camera, 0.0), .25 * all)
    }

    /** Rain everywhere, and arrows that [turn] (degrees a second, east and south) tells for degrees east and north of the middle. */
    private fun turning(time: Long, turn: ((Double, Double) -> Pair<Double, Double>)?): PaintScan {
        val b = RadarBounds(-83.0, 31.0, -79.0, 35.0)
        val wet = ByteArray(400 * 400 * 3).also { for (i in 0 until 160_000) it[i * 3] = 144.toByte() }
        val n = 80
        val flow = turn?.let { t ->
            ByteArray(n * n * 3).also { f ->
                for (j in 0 until n) for (i in 0 until n) {
                    val (u, v) = t((i + .5) / 20 - 2, 2 - (j + .5) / 20)
                    f[(j * n + i) * 3] = (128 + u / (.01 / 960)).roundToInt().toByte()
                    f[(j * n + i) * 3 + 1] = (128 + v / (.01 / 960)).roundToInt().toByte()
                }
            }
        }
        return PaintScan("$time", time, RadarPixels(400, 400, 3, wet, b), flow?.let { RadarPixels(n, n, 3, it, b) })
    }

    @Test
    fun aTurningStormSeenFromItsEyeGoesAsFastAsItsWind() {
        // 25 m/s all round the middle, whose mean is nothing.
        val wind = 25 / 111_195.0
        val east = wind / cosine(33.0)
        val round = { x: Double, y: Double -> hypot(x * cosine(33.0), y).coerceAtLeast(1e-6).let { r -> -y / r * east to -x * cosine(33.0) / r * wind } }
        val r = PaintReader(PaintTimeline(listOf(turning(0, round), turning(360, round))))
        for (zoom in listOf(8.4, 9.4, 11.0)) for (bearing in listOf(0.0, 50.0)) {
            val camera = PaintCamera.at(33.0, -81.0, zoom, 412f, 892f, bearing)
            val real = wind * camera.scale / 360 / cosine(33.0)
            assertEquals("zoom $zoom", real, r.drift(camera, 200.0), .08 * real)
            assertTrue(PaintPlan.pace(zoom, r.drift(camera, 200.0)) * real < 1.09 * PaintPlan.GLASS)
        }
    }

    @Test
    fun aRunnerAmongManyThatStandSetsThePace() {
        // A quarter of the sight runs, the rest hardly moves.
        val field = { x: Double, _: Double -> (if (x > .2) .0002 else .00002) to 0.0 }
        val r = PaintReader(PaintTimeline(listOf(turning(0, field))))
        val camera = PaintCamera.at(33.0, -81.0, 8.4, 412f, 892f)
        assertEquals(.0002 * camera.scale / 360, r.drift(camera, 0.0), .1 * .0002 * camera.scale / 360)
    }

    @Test
    fun aScanWithoutMotionDoesNotMakeThePaceLeap() {
        val field = { _: Double, _: Double -> .0002 to .00005 }
        val turned = { _: Double, _: Double -> -.0002 to .00005 }
        val camera = PaintCamera.at(33.0, -81.0, 12.0, 412f, 892f)
        val whole = PaintReader(PaintTimeline(listOf(0L, 360L, 720L, 1080L).map { turning(it, field) }))
        val gap = PaintReader(PaintTimeline(listOf(turning(0, field), turning(360, field), turning(720, null), turning(1080, field))))
        for (t in 0..1080 step 40) assertEquals("$t", whole.drift(camera, t.toDouble()), gap.drift(camera, t.toDouble()), 1e-6)
        assertTrue(whole.drift(camera, 0.0) > 0)
        // Nor does it leap to the full rate where the motions of two scans quarrel, except for the moment in which one turns into the other.
        val quarrel = PaintReader(PaintTimeline(listOf(turning(0, field), turning(360, turned))))
        assertTrue(quarrel.drift(camera, 40.0) > .7 * whole.drift(camera, 0.0) && quarrel.drift(camera, 320.0) > .7 * whole.drift(camera, 0.0))
    }

    private fun cosine(lat: Double) = kotlin.math.cos(Math.toRadians(lat))

    @Test
    fun anOldPictureThatComesAgainStandsStill() {
        // The server's radar at minute 6 is six minutes old, so it is the one of minute 0 again.
        val line = PaintTimeline(listOf(scan(0), scan(6, age = 6)))
        val r = PaintReader(line)
        val a = place(line.at(0.0)!!, r)
        for (t in listOf(60.0, 180.0, 300.0)) assertEquals(a.first, place(line.at(t)!!, r).first, .05)
    }

    @Test
    fun quarrellingSpeedsMeltIntoEachOther() {
        val a = scan(0)
        val b = scan(6)
        val back = b.flow!!.pixels.copyOf().also { p -> for (i in p.indices) if (i % 3 != 2) p[i] = (256 - (p[i].toInt() and 255)).toByte() }
        val line = PaintTimeline(listOf(a, PaintScan("b", b.time, b.wide, RadarPixels(b.flow.width, b.flow.height, 3, back, at))))
        val r = PaintReader(line)
        val m = line.at(180.0)!!
        for (i in 20 until 240 step 11) {
            val lon = at.west + i * .01
            val lat = at.north - 1.28
            val la = r.read(PaintMoment(a, null, 0f, 0f, 0f), lon, lat).level
            val lb = r.read(PaintMoment(b, null, 0f, 0f, 0f), lon, lat).level
            assertEquals((la + lb) / 2, r.read(m, lon, lat).level, .02f)
        }
    }

    @Test
    fun noRadarIsNotDry() {
        val hole = RadarPixels(8, 8, 3, ByteArray(8 * 8 * 3) { if (it % 3 == 0 && it / 3 % 8 < 4) -1 else 0 }, RadarBounds(-90.0, 30.0, -89.0, 31.0))
        val r = PaintReader(PaintTimeline(listOf(PaintScan("a", 0, hole))))
        assertTrue(r.at(-89.9, 30.5, 0.0)!!.covered < .5f)
        assertEquals(1f, r.at(-89.1, 30.5, 0.0)!!.covered, 1e-4f)
        assertEquals(0f, r.at(-80.0, 30.5, 0.0)!!.covered, 0f)
    }

    @Test
    fun groundThatWasNotFetchedIsNeitherDryNorWithoutRadar() {
        val b = RadarBounds(-90.0, 30.0, -89.0, 31.0)
        val nation = RadarBounds(-130.0, 30.0, -60.0, 55.0)
        val r = PaintReader(PaintTimeline(listOf(PaintScan("a", 0, RadarPixels(8, 8, 3, ByteArray(8 * 8 * 3), b), nation = nation))))
        assertTrue(r.at(-89.5, 30.5, 0.0)!!.known)
        // North of the picture nobody has looked yet; south of the nation nobody ever will.
        val north = r.at(-89.5, 33.0, 0.0)!!
        assertTrue(!north.known && north.covered == 0f)
        val south = r.at(-89.5, 28.0, 0.0)!!
        assertTrue(south.known && south.covered == 0f)
    }

    @Test
    fun nothingIsToldBeyondAnHour() {
        val line = PaintTimeline(listOf(scan(12), scan(0), scan(0)))
        assertEquals(listOf(0L, 720L), line.scans.map { it.time })
        assertNull(line.at(-1.0))
        assertNotNull(line.at(720.0 + 3600))
        assertNull(line.at(721.0 + 3600))
        assertNull(PaintTimeline(emptyList()).at(0.0))
    }

    @Test
    fun shoresDryAndNoneJumps() {
        // Close by the shores follow each other faster, so the steps are smaller too.
        for ((zoom, step) in listOf(5.0 to 1.0, 9.4 to .5, 12.0 to .1, 16.0 to .05)) {
            var before = emptyMap<Double, PaintTides.Tide>()
            var t = 100_000.0
            repeat(4000) {
                val now = PaintTides.at(t, zoom).associateBy { it.time }
                assertEquals(3, now.values.map { it.slot }.distinct().size)
                for ((k, v) in now) {
                    assertTrue(k <= t)
                    before[k]?.let { assertTrue(abs(it.strength - v.strength) < .06f && it.slot == v.slot) }
                }
                for ((k, v) in before) if (k !in now) assertTrue("${v.strength}", v.strength < .1f)
                before = now
                t += step
            }
        }
    }
}
