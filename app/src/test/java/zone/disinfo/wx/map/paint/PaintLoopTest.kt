package zone.disinfo.wx.map.paint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.print.ChipRefused
import zone.disinfo.wx.print.Drawn
import zone.disinfo.wx.ui.RadarBounds
import zone.disinfo.wx.ui.RadarPixels

class PaintLoopTest {
    private class Chip : PaintChip {
        var pictures = ArrayDeque<Long>()
        val drawn = mutableListOf<Pair<PaintCamera, Boolean>>()
        val leads = mutableListOf<Float>()
        var refuse = false
        var closed = false
        override fun window(window: Any?, width: Int, height: Int) = Unit
        override fun land() = pictures.removeFirstOrNull() ?: 0L
        override fun draw(scene: PaintScene, camera: PaintCamera, density: Float, anew: Boolean, from: PaintTimeline?, over: Float): Drawn {
            if (refuse) throw ChipRefused("no")
            drawn += camera to anew
            leads += if (from == null) 1f else over
            return Drawn.Shown
        }
        override fun fills(camera: PaintCamera) = true
        override fun spare() = Unit
        override fun close() {
            closed = true
        }
    }

    private val steps = PaintSteps()
    private val states = mutableListOf<PaintLoop.State>()
    private var now = 1_000_000_000L
    private val chips = mutableListOf<Chip>()
    private var refuse = false
    private val loop = PaintLoop({ Chip().also { it.refuse = refuse; chips += it } }, steps, clock = { now }) { states += it }
    private fun camera(n: Int) = PaintCamera(.2 + n * 1e-6, .4, 9.4, 412f, 892f)
    private fun scan(t: Long) = PaintScan("$t", t, RadarPixels(1, 1, 3, ByteArray(3), RadarBounds(-90.0, 30.0, -80.0, 40.0)))

    @Test
    fun thePaintIsLaidForTheVeryPictureThatLiesOverIt() {
        steps.put(camera(1), 100)
        steps.put(camera(2), 200)
        steps.put(camera(3), 300)
        assertEquals(camera(1), steps.at(150))
        assertEquals(camera(2), steps.at(200))
        assertEquals(camera(3), steps.at(999))
        assertEquals(camera(1), steps.at(5))
        repeat(40) { steps.put(camera(it), 1000L + it) }
        assertEquals(camera(30), steps.at(1030))
        assertEquals(camera(24), steps.at(3))
        assertNull(PaintSteps().at(1))
    }

    @Test
    fun aMapThatRestsCostsNothing() {
        val scene = PaintScene(PaintTimeline(listOf(scan(0))), 0.0)
        loop.resume()
        assertEquals(-1, loop.tick(scene, true))
        loop.window(this, 1080, 2400)
        steps.put(camera(1), 100)
        assertEquals(-1, loop.tick(scene, true))
        val chip = chips.single()
        assertTrue(chip.drawn.isEmpty())
        chip.pictures += 150
        steps.put(camera(2), 200)
        assertEquals(-1, loop.tick(scene, true))
        assertEquals(listOf(camera(1) to true), chip.drawn)
        repeat(5) { assertEquals(-1, loop.tick(scene, true)) }
        assertEquals(1, chip.drawn.size)
        // Only the ink is new: the paint may stay.
        chip.pictures += 170
        loop.tick(scene, true)
        assertEquals(camera(1) to false, chip.drawn.last())
        chip.pictures += 250
        loop.tick(scene, true)
        assertEquals(camera(2) to true, chip.drawn.last())
        assertEquals(listOf<PaintLoop.State>(PaintLoop.State.Live), states)
    }

    @Test
    fun aNewScanFlowsInWithinASecond() {
        val a = scan(0)
        val b = scan(360)
        loop.resume()
        loop.window(this, 1080, 2400)
        steps.put(camera(1), 1)
        loop.tick(PaintScene(PaintTimeline(listOf(a)), 400.0), false)
        val scene = PaintScene(PaintTimeline(listOf(a, b)), 400.0)
        while (loop.tick(scene, false) >= 0) now += 16_000_000
        val leads = chips.single().leads.drop(1)
        assertTrue("${leads.size}", leads.size in 60..80)
        assertEquals(0f, leads.first(), 0f)
        assertEquals(1f, leads.last(), 0f)
        leads.zipWithNext { x, y -> assertTrue(y >= x && y - x < .03f) }
    }

    @Test
    fun aPhoneThatCannotIsAskedTwiceAndThenLeftAlone() {
        refuse = true
        loop.resume()
        loop.window(this, 1080, 2400)
        steps.put(camera(1), 1)
        val scene = PaintScene(PaintTimeline(listOf(scan(0))), 0.0)
        assertTrue(loop.tick(scene, false) > 0)
        assertEquals(-1, loop.tick(scene, false))
        assertEquals(PaintLoop.State.Refused("no"), states.last())
        assertTrue(chips.all { it.closed })
        assertEquals(2, chips.size)
        assertEquals(-1, loop.tick(scene, false))
        assertEquals(2, chips.size)
    }

    @Test
    fun aSlowPhonePaintsMoreCoarselyAndThenEverySecondPicture() {
        val pace = PaintPace()
        var t = 0L
        repeat(200) { pace.shown(t); t += 16_700_000 }
        assertEquals(2f, pace.density, 0f)
        repeat(45) { pace.shown(t); t += 33_000_000 }
        assertEquals(1.5f, pace.density, 0f)
        repeat(300) { pace.shown(t); t += 33_000_000 }
        assertEquals(1.25f, pace.density, 0f)
        assertEquals(2, pace.every)
        val other = PaintPace()
        repeat(200) { other.shown(t); t += 400_000_000 }
        assertEquals(1, other.every)
        assertEquals(2f, other.density, 0f)
    }
}
