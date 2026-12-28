package zone.disinfo.wx.map.paint

import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.ui.RadarBounds
import zone.disinfo.wx.ui.RadarGrid
import zone.disinfo.wx.ui.RadarGridMeta
import zone.disinfo.wx.ui.RadarPixels

/** What is worked out for the washes that have shores, and for the clouds. */
class PaintLayersTest {
    private val ground = AirGround.around(PaintCamera.at(35.0, -85.0, 6.0, 200f, 200f))
    private val middle = ((ground.rows / 2) * ground.columns + ground.columns / 2) * AirHour.EACH
    private fun grid(of: (Int, Int) -> Int, step: Double = .1, west: Double = -95.0, north: Double = 45.0, size: Int = 201) =
        RadarGrid(RadarGridMeta(west, north, step, size, size, .5, "", false, false), ByteArray(size * size) { of(it % size, it / size).toByte() })

    @Test
    fun aLadderHasEvenSteps() {
        val s = AirInks.Smoke.shores!!
        assertEquals(listOf(0f, .5f, 1f, 2f, 5f, 6f, 6f), listOf(-3f, 2f, 4f, 12f, 150f, 300f, 900f).map(s::number))
        for (inks in listOf(AirInks.Snow, AirInks.Smoke, AirInks.Storm)) {
            val dark = (0..24).map { inks.coat(it / 4f).sum() }
            assertTrue("more is never paler", dark.zipWithNext().all { (a, b) -> b >= a - 1e-4 } && dark.last() > dark[4])
            // Close by the streets come first.
            assertTrue(inks.thin(9.0) < inks.thin(6.0) && inks.thin(6.0) < inks.thin(3.0))
        }
    }

    @Test
    fun smokeKnowsWhichWayItsBandsRun() {
        // More to the east: the bands run north and south. More to the south-east: from the south-west to the north-east.
        for ((of, way) in listOf<Pair<(Int, Int) -> Int, Pair<Float, Float>>>({ i: Int, _: Int -> i / 4 + 2 } to (-1f to 0f), { _: Int, j: Int -> j / 4 + 2 } to (1f to 0f), { i: Int, j: Int -> (i + j) / 8 + 2 } to (0f to -1f))) {
            val d = PaintShore.of(ground, grid(of), AirInks.Smoke).data
            assertEquals(1f, hypot(d[middle + 2], d[middle + 3]), 1e-3f)
            assertEquals(way.first, d[middle + 2], .2f)
            assertEquals(way.second, d[middle + 3], .2f)
        }
    }

    @Test
    fun finerNumbersTakeThePlaceOfTheOthersWhereTheyReach() {
        val all = grid({ _, _ -> 10 })
        val near = grid({ _, _ -> 30 }, .05, -86.0, 36.0, 41)
        val d = PaintShore.of(ground, all, AirInks.Smoke, near).data
        assertEquals(AirInks.Smoke.shores!!.number(60f), d[middle], .02f)
        assertEquals(AirInks.Smoke.shores.number(20f), d[0], .02f)
        assertTrue(d[middle + 1] > 0)
        // Beyond the end of all of it nothing is known, and that is no clear air.
        val off = AirGround.around(PaintCamera.at(35.0, -40.0, 6.0, 200f, 200f))
        assertTrue(PaintShore.of(off, all, AirInks.Smoke).data.let { it[1] } < 0)
    }

    private fun sheet(bounds: RadarBounds, of: (Int, Int) -> Int) = CloudSheet(0, RadarPixels(80, 80, 3, ByteArray(80 * 80 * 3) { k ->
        val high = of(k / 3 % 80, k / 3 / 80)
        when (k % 3) { 0 -> high; 1 -> if (high in 1..254) 255 else 0; else -> if (high == 255) 255 else 90 }.toByte()
    }, bounds), null)

    @Test
    fun cloudsKeepTheirEdgeAndWhatWasNotSeenIsNotClear() {
        val hour = PaintCloud.of(ground, sheet(RadarBounds(-95.0, 25.0, -75.0, 45.0)) { i, _ -> if (i < 40) 60 else if (i < 60) 0 else 255 })
        val sky = hour.sky!!
        fun at(i: Int) = List(4) { sky.bytes[(40 * 80 + i) * 4 + it].toInt() and 255 }
        assertEquals("the edge is as sharp as it came", listOf(255, 0), listOf(at(39)[0], at(40)[0]))
        assertEquals(listOf(255, 0), listOf(at(50)[3], at(70)[3]))
        assertEquals(1f, hour.data[middle + 2], 0f)
        // Ground for which nothing was asked is neither clear nor the end of what is known.
        val east = AirGround.around(PaintCamera.at(35.0, -68.0, 6.0, 200f, 200f))
        assertEquals(0f, PaintCloud.of(east, sheet(RadarBounds(-95.0, 25.0, -75.0, 45.0)) { _, _ -> 0 }).data[2], 0f)
        val sea = AirGround.around(PaintCamera.at(35.0, -40.0, 6.0, 200f, 200f))
        val none = PaintCloud.of(sea, sheet(RadarBounds(-95.0, 25.0, -75.0, 45.0)) { _, _ -> 0 }).data
        assertTrue("no satellite looks there, and that is known", none[2] == 1f && none[1] < 0)
        assertTrue(AirHour.nothing(sea).data.let { it[2] == 1f && it[1] < 0 })
    }

    @Test
    fun blurringKeepsTheSumAndHasTheWidthItIsAskedFor() {
        for (wide in listOf(.6, 2.5, 6.0)) {
            val a = FloatArray(101 * 101)
            a[50 * 101 + 50] = 1f
            PaintCloud.blur(a, 101, 101, wide)
            assertEquals(1f, a.sum(), 1e-3f)
            var square = 0.0
            for (j in 0..100) for (i in 0..100) square += a[j * 101 + i] * (i - 50.0) * (i - 50)
            assertTrue("$wide: ${Math.sqrt(square)}", abs(Math.sqrt(square) - wide) < wide * .04)
        }
    }
}
