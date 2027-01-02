package zone.disinfo.wx.map.screen

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.ui.RadarBounds
import zone.disinfo.wx.ui.RadarFrame
import zone.disinfo.wx.ui.RadarFrames
import zone.disinfo.wx.ui.RadarImageHttpException
import zone.disinfo.wx.ui.RadarPixels

class MapRainTest {
    private val now = 1_704_823_200L
    private val atlanta = RadarBounds(-84.65, 33.4, -84.1, 34.2)

    private fun frames(last: Long = now - 120, nx: Long? = 7) =
        (0..75).map { last - it * 120L }.reversed()
            .filter { it % 360 == 0L || it == last }
            .map { RadarFrame(it, "mrms", nx) } +
            (6..60 step 6).map { RadarFrame(last + it * 60L, "mrms", nx, leadMinutes = it) }

    @Test
    fun `one scan for six minutes, the newest first, nothing of the forecast`() {
        val plan = RainPlan.scans(frames(), now)
        assertEquals(now - 120, plan.first().time)
        assertTrue(plan.all { it.time <= now - 120 })
        assertTrue(plan.last().time <= now - 7200)
        assertTrue(plan.size in 21..23)
        plan.zipWithNext { a, b -> assertTrue(a.time - b.time in 1..360) }
        assertEquals(listOf(7L), plan.map { it.revision }.distinct())
        assertTrue(RainPlan.scans(frames(), now, thin = true).size in 11..13)
    }

    @Test
    fun `the same scans are chosen two minutes later`() {
        val plan = RainPlan.scans(frames(now), now)
        val next = RainPlan.scans(frames(now + 120), now + 120)
        assertEquals(plan.map { it.time }, next.map { it.time }.drop(1))
        assertTrue(RainPlan.scans(frames().map { it.copy(source = "librewxr") }, now).isEmpty())
    }

    @Test
    fun `the ground fetched is wide enough for an hour of motion and stays for small moves`() {
        val area = RainPlan.area(atlanta, 9.4)!!
        assertEquals(1, area.crop.step)
        assertTrue(area.near!!.bounds.contains(atlanta))
        assertTrue(area.crop.bounds.contains(area.near!!.bounds))
        assertTrue(area.crop.bounds.contains(RadarBounds(-85.65, 32.4, -83.1, 35.2)))
        val moved = RadarBounds(-84.4, 33.2, -83.85, 34.0)
        assertTrue(RainPlan.serves(area, moved, 9.6))
        assertTrue(RainPlan.serves(area, RadarBounds(-84.4, 33.79, -84.39, 33.81), 15.0))
        assertFalse(RainPlan.serves(area, RadarBounds(-83.2, 33.2, -82.6, 34.0), 9.4))
        // From the city inwards the brush gets every cell the near radars see.
        assertEquals(1, area.near!!.step)
        assertEquals(1, RainPlan.area(RadarBounds(-84.4, 33.79, -84.39, 33.81), 15.0)!!.near!!.step)
        // Afar the picture is coarser and does without the near radars.
        val far = RainPlan.area(RadarBounds(-110.0, 25.0, -75.0, 50.0), 3.4)!!
        assertTrue(far.crop.step >= 7 && far.near == null)
        assertFalse(RainPlan.serves(far, atlanta, 9.4))
        val hawaii = RainPlan.area(RadarBounds(-158.5, 21.0, -157.5, 21.8), 9.4)!!
        assertEquals(.005, hawaii.cell, 0.0)
        assertTrue(hawaii.crop.step in 1..2)
        // Anchorage is on neither picture.
        assertNull(RainPlan.area(RadarBounds(-150.2, 60.8, -149.5, 61.5), 9.4))
    }

    @Test
    fun `no picture is larger than the phone takes`() {
        for (zoom in listOf(3.0, 5.0, 6.0, 6.5, 7.6, 9.0, 13.0)) {
            val w = 412 * 360 / (512 * Math.pow(2.0, zoom))
            val view = RadarBounds((-96 - w / 2).coerceAtLeast(-179.0), (39 - w).coerceAtLeast(1.0), (-96 + w / 2).coerceAtMost(0.0), (39 + w).coerceAtMost(70.0))
            val a = RainPlan.area(view, zoom)!!
            val side = maxOf(a.crop.bounds.east - a.crop.bounds.west, a.crop.bounds.north - a.crop.bounds.south)
            assertTrue(side / (.01 * a.crop.step) <= 512.5)
            val local = RainPlan.local("https://x", a, ScanPlan(1, 2)) ?: continue
            val step = Regex("step=(\\d+)").find(local)!!.groupValues[1].toInt()
            val n = a.near!!.bounds
            assertTrue(n.contains(view))
            assertTrue(maxOf(n.east - n.west, n.north - n.south) / (.0025 * step) <= 640.5)
        }
    }

    @Test
    fun `it asks the server as the old radar does`() {
        val a = RainPlan.area(atlanta, 9.4)!!
        val s = ScanPlan(now, 5)
        assertEquals("https://x/api/radar/mrms/$now/crop.png?w=-85.7500&s=32.2500&e=-83.0000&n=35.2500&step=1&v=rg", RainPlan.wide("https://x", a, s))
        assertTrue(RainPlan.flow("https://x", a, s, true).endsWith("step=1&mean=1"))
        assertTrue("/api/radar/nexrad/$now/crop.png?" in RainPlan.local("https://x", a, s)!!)
        assertTrue(RainPlan.local("https://x", a, s)!!.endsWith("&r=5"))
        assertNull(RainPlan.local("https://x", a, ScanPlan(now, null)))
    }

    private val sheet = RadarPixels(4, 4, 3, ByteArray(48), RadarBounds(-86.0, 32.0, -83.0, 35.0))

    /** A server that answers when it is told to. */
    private class Server(val list: List<RadarFrame>, val sheet: RadarPixels) {
        val asked = LinkedHashMap<String, CompletableDeferred<RadarPixels>>()
        var changes = 0
        val job = Job()

        suspend fun get(url: String) = asked.getOrPut(url) { CompletableDeferred() }.await()

        fun answer(all: (String) -> Boolean = { true }) {
            // Every answer lets the next question come.
            repeat(100) { asked.filter { all(it.key) && !it.value.isCompleted }.values.toList().forEach { it.complete(sheet) } }
        }

        fun fail(part: String) =
            asked.filter { part in it.key }.values.forEach { it.completeExceptionally(RadarImageHttpException(404)) }

        /** The next question for [part] is a new one. */
        fun forget(part: String) = asked.keys.removeAll { part in it }
    }

    private fun rain(s: Server, now: () -> Long = { this.now }) =
        MapRain(
            CoroutineScope(Dispatchers.Unconfined + s.job),
            { saved -> if (saved) throw IOException("none") else RadarFrames(s.list) },
            { s.get(it) }, "https://x", now,
        ) { s.changes++ }

    @Test
    fun `the newest scan is shown first and the older ones join without a hole`() = runBlocking {
        val s = Server(frames(), sheet)
        val r = rain(s)
        assertTrue(r.refresh())
        r.look(atlanta, 9.4)
        assertNull(r.rain)
        // The second and third are here, the newest is not: nothing to show yet.
        s.answer { "/${now - 120}/" !in it && s.asked.size < 100 && "/${now}/" !in it }
        r.shown = now.toDouble()
        assertNull(r.rain)
        s.answer()
        assertNotNull(r.rain)
        assertTrue(r.whole)
        assertEquals(RainPlan.scans(s.list, now).size, r.timeline.scans.size)
        assertNotNull(r.timeline.scans.last().mean)
        assertNull(r.timeline.scans.first().mean)
        // The same list again: the very same scans, nothing asked anew.
        val before = r.timeline.scans
        val asked = s.asked.size
        r.refresh()
        assertEquals(asked, s.asked.size)
        before.zip(r.timeline.scans) { a, b -> assertSame(a, b) }
        r.close()
    }

    @Test
    fun `what the server does not have is left out, motion too`() = runBlocking {
        val s = Server(frames(), sheet)
        val r = rain(s)
        r.refresh()
        r.look(atlanta, 9.4)
        s.fail("/mrms/${now - 120}/flow")
        s.fail("nexrad/${now - 120}")
        s.answer { "/mrms/${now - 120}/crop" !in it }
        s.asked.filter { "/mrms/${now - 120}/crop" in it.key }.values.single().complete(sheet)
        s.answer()
        val newest = r.timeline.scans.last()
        assertEquals(now - 120, newest.time)
        assertNull(newest.flow)
        assertNull(newest.local)
        r.close()
    }

    @Test
    fun `the motion of a young scan is asked for again, and until it comes there is no forecast`() = runBlocking {
        val s = Server(frames(), sheet)
        val r = rain(s)
        r.refresh()
        r.look(atlanta, 9.4)
        repeat(100) {
            s.fail("/flow")
            s.answer { "/flow" !in it }
        }
        assertTrue(r.whole)
        assertFalse(r.moves)
        assertEquals(r.rain!!.lastScan, r.rain!!.until)
        val scans = r.timeline.scans
        assertTrue(scans.all { it.flow == null })
        s.forget("/flow")
        r.refresh()
        // Only the scans of the last quarter of an hour are worth another question.
        assertTrue("${s.asked.keys.filter { "/flow" in it }}", s.asked.keys.count { "/flow" in it && "mean" !in it } in 1..3)
        s.answer()
        assertTrue(r.moves)
        assertEquals(r.rain!!.lastScan + 3_600_000, r.rain!!.until)
        val after = r.timeline.scans
        assertEquals(scans.map { it.time }, after.map { it.time })
        assertTrue(scans.last() !== after.last())
        assertSame(scans.last().wide, after.last().wide)
        assertSame(scans.first(), after.first())
        r.close()
    }

    @Test
    fun `beyond the picture of the nation there is no radar, and that is said`() = runBlocking {
        val s = Server(frames(), sheet)
        val r = rain(s)
        r.refresh()
        r.look(RadarBounds(-150.2, 60.8, -149.5, 61.5), 9.4)
        assertTrue(r.timeline.nobody)
        assertNull(r.rain)
        r.look(atlanta, 9.4)
        s.answer()
        assertFalse(r.timeline.nobody)
        val scan = r.timeline.scans.last()
        assertEquals(-130.0, scan.nation!!.west, 0.0)
        r.close()
    }

    @Test
    fun `over a long hole nothing is made up`() {
        val times = listOf(10_000L, 9_640L, 9_280L, 6_000L, 5_640L)
        assertEquals(listOf(10_000L, 9_640L, 9_280L), RainPlan.row(times) { it })
        assertEquals(emptyList<Long>(), RainPlan.row(emptyList<Long>()) { it })
    }

    @Test
    fun `an answer that fails is counted though the pictures stay`() = runBlocking {
        val s = Server(frames(), sheet)
        var up = true
        val r = MapRain(
            CoroutineScope(Dispatchers.Unconfined + s.job),
            { saved -> if (saved || !up) throw IOException("none") else RadarFrames(s.list) },
            { s.get(it) }, "https://x", { now },
        ) { s.changes++ }
        assertTrue(r.refresh())
        r.look(atlanta, 9.4)
        s.answer()
        assertEquals(0, r.missed)
        up = false
        val before = s.changes
        assertFalse(r.refresh())
        assertFalse(r.refresh())
        // The page hears of it each time, and what is on the glass stays there.
        assertEquals(2, r.missed)
        assertTrue(s.changes >= before + 2)
        assertEquals(MapRain.Trouble.NONE, r.trouble)
        assertTrue(r.timeline.scans.isNotEmpty())
        up = true
        assertTrue(r.refresh())
        assertEquals(0, r.missed)
        r.close()
    }

    @Test
    fun `when the list comes and none of its pictures, the radar is out of reach and not dry`() = runBlocking {
        val s = Server(frames(), sheet)
        val r = MapRain(
            CoroutineScope(Dispatchers.Unconfined + s.job),
            { saved -> if (saved) throw IOException("none") else RadarFrames(s.list) },
            { throw RadarImageHttpException(502) }, "https://x", { now },
        ) { s.changes++ }
        assertTrue(r.refresh())
        r.look(atlanta, 9.4)
        assertTrue(r.whole)
        assertEquals(MapRain.Trouble.OUT_OF_REACH, r.trouble)
        assertNull(r.rain)
        assertTrue(r.timeline.scans.isEmpty())
        r.close()
    }

    @Test
    fun `without a server it says so, and another source is not taken for this one`() = runBlocking {
        val s = Server(emptyList(), sheet)
        val dead = MapRain(CoroutineScope(Dispatchers.Unconfined + s.job), { throw IOException() }, { s.get(it) }, "https://x", { now }) {}
        assertFalse(dead.refresh())
        assertEquals(MapRain.Trouble.OUT_OF_REACH, dead.trouble)
        val other = rain(Server(frames().map { it.copy(source = "librewxr") }, sheet))
        other.refresh()
        assertEquals(MapRain.Trouble.OTHER_SOURCE, other.trouble)
        assertNull(other.rain)
    }
}
