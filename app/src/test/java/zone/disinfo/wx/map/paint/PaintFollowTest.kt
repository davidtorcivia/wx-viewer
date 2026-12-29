package zone.disinfo.wx.map.paint

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whether the paint is laid for the very camera of the picture of the land that lies over it, while a finger moves the map. */
class PaintFollowTest {
    // The camera

    /** The map's own answer for spots of the glass, as MapLibre reckons: whole dp, and longitudes within one round of the world. */
    private fun projection(c: PaintCamera): (DoubleArray, DoubleArray) -> Unit = { spots, places ->
        val a = Math.toRadians(c.bearing)
        for (i in spots.indices step 2) {
            val dx = spots[i] - ceil(c.width) / 2
            val dy = spots[i + 1] - ceil(c.height) / 2
            val x = c.x + (dx * cos(a) - dy * sin(a)) / c.scale
            places[i] = PaintCamera.lat(c.y + (dx * sin(a) + dy * cos(a)) / c.scale)
            places[i + 1] = (x - Math.floor(x)) * 360 - 180
        }
    }

    @Test
    fun theLiveCameraIsThatOfTheMapToAThousandthOfADot() {
        val glasses = listOf(1080f / 2.625f to 2400f / 2.625f, 892f to 412f, 360f to 640f)
        val places = listOf(33.785 to -84.374, 61.2 to 179.9999, 51.9 to -179.99999, -16.5 to 180.0, 21.3 to -157.8, 70.0 to 0.0)
        for ((w, h) in glasses) for ((lat, lon) in places) for (zoom in listOf(3.0, 4.37, 7.0, 9.4, 12.999, 15.7, 17.5)) for (bearing in listOf(0.0, 35.0, 90.0, 179.9, -120.0, -1e-3)) {
            val there = PaintCamera.padded(lat, lon, zoom, w, h, bearing, 0.0, 40.0, 0.0, 200.0)
            val c = PaintCamera.live(w, h, zoom, projection(there))
            var east = c.x - there.x
            east -= Math.rint(east)
            assertTrue("$there: $c", hypot(east, c.y - there.y) * c.scale < 1e-3)
            // At the rim of the glass.
            assertTrue("$there: $c", abs(Math.toRadians(c.bearing - there.bearing)) * hypot(w, h) / 2 < 1e-3)
            assertEquals(zoom, c.zoom, 0.0)
            assertEquals(ceil(w), c.width, 0f)
            assertEquals(ceil(h), c.height, 0f)
            assertTrue(c.x in 0.0..1.0)
        }
    }

    @Test
    fun aMapThatWasNotTurnedHasNoBearingAtAll() {
        val there = PaintCamera.at(33.785, -84.374, 9.4, 412f, 892f)
        assertEquals(0.0, PaintCamera.live(412f, 892f, 9.4, projection(there)).bearing, 0.0)
        // The same question twice has the same answer: that is how a map at rest is known.
        assertEquals(PaintCamera.live(412f, 892f, 9.4, projection(there)), PaintCamera.live(412f, 892f, 9.4, projection(there)))
    }

    @Test
    fun theSameGroundOnAnotherGlass() {
        val c = PaintCamera.at(33.785, -84.374, 9.4, 412f, 892f, 179.99)
        assertTrue(c.stands(c.copy(width = 892f, height = 412f, bearing = -179.99, x = c.x + .1 / c.scale)))
        assertTrue(!c.stands(c.copy(x = c.x + 2 / c.scale)) && !c.stands(c.copy(zoom = 9.5)) && !c.stands(c.copy(bearing = 170.0)))
    }

    @Test
    fun theRingsPaperBelongsToTheGround() {
        val x = (-84.374 + 180) / 360
        val c = PaintCamera.at(33.785, -84.374, 9.4, 412f, 892f)
        val gap = PaintGap(x, c.y, 6f, 6f)
        assertEquals(0f, gap.on(c)!![0], 1e-3f)
        val moved = c.copy(x = c.x + 30 / c.scale, y = c.y - 50 / c.scale)
        assertEquals(-30f, gap.on(moved)!![0], 1e-2f)
        assertEquals(50f, gap.on(moved)!![1], 1e-2f)
        // Turned a quarter, what lay in the west lies in the south of the glass.
        val turned = moved.copy(bearing = 90.0)
        assertEquals(50f, gap.on(turned)!![0], 1e-2f)
        assertEquals(30f, gap.on(turned)!![1], 1e-2f)
        assertNull(gap.on(c.copy(x = c.x + 300 / c.scale)))
        // Half of it still reaches into the picture, which is larger than the glass.
        assertNotNull(gap.on(c.copy(x = c.x + 225 / c.scale)))
        assertNotNull(PaintGap(.999999, .4, 6f, 6f).on(PaintCamera(.000001, .4, 9.4, 412f, 892f)))
    }

    // The pairing

    private fun camera(n: Int) = PaintCamera(.2 + n * 1e-5, .4, 9.4, 412f, 892f)

    private enum class Way { REMEMBERED, LIVE, WAITS }

    /** When the names of the land are asked for once the map is idle: never, when MapLibre tells it, or in a message of their own, as the page does. */
    private enum class Names { NONE, AT_ONCE, AFTERWARDS }

    /**
     * MapLibre in small, with its two real threads: the camera changes within a message of the main thread, is handed over in the turn after it
     * (AndroidRendererFrontend.update), and the drawing thread takes events first, then draws once if it was asked to (TextureViewRenderThread).
     */
    private inner class SmallMap(private val way: Way, private val names: Names = Names.NONE) {
        val steps = PaintSteps(4096)
        /** When each picture was handed over, and with what it was drawn. */
        val pictures = ArrayList<Pair<Long, PaintCamera>>()
        private val lock = Object()
        private val events = ArrayDeque<Runnable>()
        private var asked = false
        private var ends = false
        @Volatile private var params: PaintCamera? = null
        private var state = camera(0)
        private var remembered = camera(0)
        /** The camera has changed and is still to be handed over. */
        private var waits = false
        private val front = ArrayDeque<Runnable>()
        private val later = ArrayDeque<() -> Unit>()
        private val notes = PaintNotes(steps, ::queue, { front.addFirst(it) })
        /** A picture was finished, and MapLibre has not told it yet. */
        private val idle = AtomicBoolean()
        /** How often the main thread asked, and how often it did so before the camera was handed over. */
        var questions = 0
            private set
        var early = 0
            private set

        private fun queue(what: Runnable) = synchronized(lock) {
            events += what
            lock.notifyAll()
        }

        private val drawing = Thread {
            while (true) {
                val event = synchronized(lock) {
                    while (events.isEmpty() && !asked && !ends) lock.wait()
                    if (events.isEmpty() && !asked) return@Thread
                    events.removeFirstOrNull().also { if (it == null) asked = false }
                }
                if (event != null) {
                    event.run()
                    continue
                }
                val with = params ?: continue
                Thread.sleep(6)
                pictures += System.nanoTime() to with
                idle.set(true)
            }
        }.apply { start() }

        /** MapLibre's own queue, between two messages of the main thread. */
        private fun between() {
            // Its letters first, and only then the camera (RunLoop::runOnce).
            if (idle.getAndSet(false)) when (names) {
                Names.NONE -> Unit
                Names.AT_ONCE -> ask()
                Names.AFTERWARDS -> later += ::ask
            }
            if (!waits) return
            waits = false
            params = state
            again()
        }

        /** Which names stand on the map: the main thread waits until the map's has answered. */
        private fun ask() {
            questions++
            if (waits) early++
            val told = CountDownLatch(1)
            queue { told.countDown() }
            assertTrue("the two threads wait for each other", told.await(10, TimeUnit.SECONDS))
        }

        /** A name fades in, a tile has come: another picture of the same camera. */
        fun again() = synchronized(lock) {
            asked = true
            lock.notifyAll()
        }

        fun message(what: () -> Unit) {
            what()
            between()
            while (true) {
                val next = front.removeFirstOrNull()
                if (next != null) next.run() else (later.removeFirstOrNull() ?: break)()
                between()
            }
            remembered = state
        }

        fun move(to: PaintCamera) {
            state = to
            waits = true
            when (way) {
                Way.REMEMBERED -> remembered.let { queue { steps.put(it, System.nanoTime()) } }
                Way.LIVE -> queue { steps.put(to, System.nanoTime()) }
                Way.WAITS -> notes.note(to)
            }
        }

        fun end() {
            synchronized(lock) {
                ends = true
                lock.notifyAll()
            }
            drawing.join(20_000)
            assertTrue("the drawing thread hangs", !drawing.isAlive)
        }

        fun wrong() = pictures.count { (at, with) -> steps.at(at) != with }
    }

    /** A fast finger: on a phone whose map needs longer for a picture than the glass, or on a [quick] one. */
    private fun drag(way: Way, quick: Boolean = false, names: Names = Names.NONE): SmallMap {
        val map = SmallMap(way, names)
        val dice = Random(7)
        var n = 0
        map.message { map.move(camera(0)) }
        repeat(if (quick) 80 else 250) {
            map.message {
                // Two fingers move the map and zoom it: two cameras in one message, and only the second is drawn.
                repeat(1 + it % 2) { map.move(camera(++n)) }
                // The rest of the screen's picture is drawn in the same message.
                Thread.sleep(dice.nextLong(1, 5))
            }
            if (it % 3 == 0 && !quick) map.again()
            Thread.sleep(if (quick) 14 else dice.nextLong(0, 4))
        }
        map.end()
        assertTrue("${map.pictures.size} pictures", map.pictures.size > 60)
        return map
    }

    @Test
    fun everyPictureOfAFastDragHasItsOwnCamera() {
        for (quick in listOf(false, true)) assertEquals("quick: $quick", 0, drag(Way.WAITS, quick).wrong())
        // What the map remembers is the camera of the step before, so on a quick phone nearly every picture had a neighbour's.
        val old = drag(Way.REMEMBERED, quick = true)
        assertTrue("${old.wrong()} of ${old.pictures.size}", old.wrong() > old.pictures.size * 3 / 4)
        // The live camera noted without waiting: pictures that begin while the main thread is still at work get the next one's.
        val early = drag(Way.LIVE)
        assertTrue("${early.wrong()} of ${early.pictures.size}", early.wrong() > 0)
    }

    @Test
    fun aMainThreadThatIsBusyForLongGivesNoPictureItsNeighboursCamera() {
        val map = SmallMap(Way.WAITS)
        val dice = Random(11)
        map.message { map.move(camera(0)) }
        repeat(100) {
            map.message {
                map.move(camera(it + 1))
                // A name fades, so the map's thread would gladly draw the old camera once more while the main thread is at work: up to sixty
                // milliseconds, and most of all a little over forty.
                map.again()
                Thread.sleep(if (it % 2 == 0) dice.nextLong(1, 60) else dice.nextLong(40, 46))
            }
            Thread.sleep(8)
        }
        map.end()
        assertTrue("${map.pictures.size} pictures", map.pictures.size >= 95)
        assertEquals(0, map.wrong())
    }

    @Test
    fun theNamesOfTheLandMayBeAskedForInTheMiddleOfADrag() {
        // Also where MapLibre itself asks in the worst moment, the question comes through and every picture has its own camera.
        val worst = drag(Way.WAITS, names = Names.AT_ONCE)
        assertTrue("${worst.early} of ${worst.questions}", worst.early > 10)
        assertEquals(0, worst.wrong())
        // In a message of their own they never meet a note that is still open.
        val own = drag(Way.WAITS, names = Names.AFTERWARDS)
        assertTrue("${own.questions}", own.questions > 10)
        assertEquals(0, own.early)
        assertEquals(0, own.wrong())
    }

    @Test
    fun whereTheMainThreadIsLateThePictureAfterwardsIsStillRight() {
        val steps = PaintSteps()
        var now = 100L
        // The map's thread draws only when this is empty.
        val queue = ArrayDeque<Runnable>()
        val front = ArrayDeque<Runnable>()
        val notes = PaintNotes(steps, { queue += it }, { front.addFirst(it) }, { now }, patience = 0)
        notes.note(camera(1))
        // The main thread has a question. It gets its answer, but the map's thread does not come to a picture.
        var told = false
        queue += Runnable { told = true }
        queue.removeFirst().run()
        queue.removeFirst().run()
        assertTrue(told)
        assertEquals(1, queue.size)
        queue.removeFirst().run()
        assertEquals(1, queue.size)
        assertNull(steps.last())
        now = 200
        // Within MapLibre's own turn comes one more step: that one is handed over one turn later.
        front.removeFirst().run()
        notes.note(camera(2))
        now = 300
        front.removeFirst().run()
        queue.removeFirst().run()
        assertNull(steps.last())
        assertEquals(1, queue.size)
        now = 400
        front.removeFirst().run()
        assertTrue(front.isEmpty())
        // The next step comes before the map's thread has looked again: the notes stay in their order.
        notes.note(camera(3))
        now = 450
        queue.removeFirst().run()
        assertEquals(camera(2), steps.at(450))
        repeat(2) { front.removeFirst().run() }
        now = 500
        queue.removeFirst().run()
        assertTrue(front.isEmpty() && queue.isEmpty())
        assertEquals(camera(2), steps.at(499))
        assertEquals(camera(3), steps.at(500))
    }

    @Test
    fun aPictureThatIsTakenLateStillHasItsOwnCamera() {
        // Three pictures wait in the map's glass while a slow chip paints, and a finger makes a hundred and twenty steps a second.
        val steps = PaintSteps(PaintSteps.MANY)
        repeat(2000) { steps.put(camera(it), it * 8_333_333L) }
        val n = 2000 - 8 * 120
        assertEquals(camera(n), steps.at(n * 8_333_333L + 1))
    }

    @Test
    fun theMapsThreadWaitsUntilTheCameraHasCome() {
        val steps = PaintSteps()
        val queue = ArrayDeque<Runnable>()
        val front = ArrayDeque<Runnable>()
        val notes = PaintNotes(steps, { queue += it }, { front.addFirst(it) }, patience = 10_000)
        notes.note(camera(1))
        notes.note(camera(2))
        assertEquals(1, queue.size)
        assertEquals(1, front.size)
        val done = CountDownLatch(1)
        Thread {
            queue.removeFirst().run()
            done.countDown()
        }.start()
        front.removeFirst().run()
        assertTrue("it did not wait", !done.await(50, TimeUnit.MILLISECONDS))
        assertNull(steps.last())
        front.removeFirst().run()
        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertEquals(camera(2), steps.last())
        assertTrue(front.isEmpty())
    }

    // Words and lines, which the screen draws

    private class Apart(val live: Double, val glass: Double, val flight: Double, val most: Int)

    /**
     * How many steps of the finger the words are away from their ground when both are seen, on the mean: where they are laid for the live camera, for
     * that on the glass, and for the one [PaintFlight] gives. Milliseconds: from beat to beat, of the main thread's picture, of the map's, of the
     * paint's.
     */
    private fun apart(beat: Double, main: Double, map: Double, paint: Double): Apart {
        fun ns(ms: Double) = (ms * 1e6).toLong()
        val dice = Random(3)
        fun jitter() = .8 + dice.nextDouble() * .4
        val flight = PaintFlight()
        val cameras = List(400) { camera(it) }
        // What the map has been given, what it draws and what it has drawn; what is painted and what is on the glass; -1 is nothing.
        var given = -1
        var drawing = -1
        var land = -1
        var painting = -1
        var glass = -1
        var last = -1
        var mapReady = 0.0
        var paintReady = 0.0
        var due = 0.0
        // The camera of the words by each of the three ways, seen from the next beat on.
        var words = IntArray(3) { -1 }
        val off = Array(3) { ArrayList<Int>() }
        var beats = 0
        var t = 0.0
        while (beats < cameras.size) {
            if (t >= beats * beat) {
                if (beats > 60) words.forEachIndexed { i, n -> off[i] += abs(n - glass) }
                val k = beats++
                flight.left(cameras[k], ns(t))
                words = intArrayOf(k, glass, cameras.indexOf(flight.at(ns(t + beat))))
            }
            if (t >= (beats - 1) * beat + main) given = beats - 1
            if (drawing >= 0 && t >= mapReady) land = drawing.also { drawing = -1 }
            if (drawing < 0 && given > maxOf(land, last)) {
                drawing = given
                last = given
                mapReady = t + map * jitter()
            }
            if (painting >= 0 && t >= paintReady) {
                glass = painting
                painting = -1
                flight.shown(cameras[glass], ns(t))
            }
            // At most sixty a second, and always the newest picture of the land.
            if (painting < 0 && land > glass && t >= due - 4) {
                painting = land
                due = maxOf(due, t - 4) + 16.67
                paintReady = t + paint * jitter()
            }
            t += .05
        }
        return Apart(off[0].average(), off[1].average(), off[2].average(), off[2].max())
    }

    @Test
    fun wordsLieOnTheGroundThatIsSeenWithThem() {
        val phones = listOf(
            "60 a second, quick" to apart(16.7, 4.0, 5.0, 3.0), "60 a second, slow" to apart(16.7, 5.0, 12.0, 6.0),
            "120 a second, quick" to apart(8.33, 2.5, 4.0, 2.5), "120 a second, slow" to apart(8.33, 3.0, 11.0, 5.0),
        )
        for ((name, a) in phones) {
            println("words and ground, $name: live ${a.live}, on the glass ${a.glass}, flight ${a.flight} (most ${a.most}) steps apart")
            assertTrue("$name: ${a.flight}, live ${a.live}, glass ${a.glass}", a.flight <= minOf(a.live, a.glass) + .15)
        }
    }

    @Test
    fun wordsNeverGoBackAndArriveWithTheGround() {
        val flight = PaintFlight()
        assertNull(flight.at(5))
        val ms = 1_000_000L
        val cameras = List(20) { camera(it) }
        var last = -1
        for (k in cameras.indices) {
            flight.left(cameras[k], k * 16 * ms)
            if (k > 1) flight.shown(cameras[k - 2], (k * 16 + 3) * ms)
            val n = cameras.indexOf(flight.at((k * 16 + 16) * ms)!!)
            assertTrue(n >= last)
            last = n
        }
        assertTrue("the words run ahead of a ground that needs ${flight.lag / ms} ms", last < 19 && flight.behind)
        // The finger rests: a few pictures later all is one, whether or not the map still draws.
        assertSame(cameras[19], flight.at((19 * 16 + 60) * ms))
        assertTrue(!flight.behind)
    }

    // A map that shows itself

    private class Glass : PaintChip {
        val pictures = ArrayDeque<Long>()
        var drawn = 0
        override fun window(window: Any?, width: Int, height: Int) = Unit
        override fun land() = pictures.removeFirstOrNull() ?: 0L
        override fun draw(scene: PaintScene, camera: PaintCamera, density: Float, anew: Boolean, from: PaintScene?, over: Float, inking: PaintInking, roams: Boolean): zone.disinfo.wx.print.Drawn {
            drawn++
            return zone.disinfo.wx.print.Drawn.Shown
        }
        override fun fills(camera: PaintCamera) = true
        override fun ahead(scene: PaintScene) = false
        override fun letGo() = Unit
        override fun spare() = Unit
        override fun close() = Unit
    }

    @Test
    fun afterALongDragOnAFastGlassTheWeatherGoesOnAtOnce() {
        for (captures in listOf(true, false)) {
            var now = 1_000_000_000L
            val steps = PaintSteps()
            val alone = PaintSteps()
            val chip = Glass()
            val loop = PaintLoop({ chip }, steps, clock = { now }, alone = alone) {}
            loop.resume()
            loop.window(this, 1080, 2400)
            fun scene(minute: Int) = PaintScene(PaintTimeline(emptyList()), minute * 60.0)
            // Five seconds at 120 a second.
            repeat(600) {
                now += 8_333_333
                steps.put(camera(it), now)
                if (captures) chip.pictures += now + 1 else alone.put(camera(it), now)
                loop.tick(scene(0), captures)
            }
            // The map stands still, and the weather is another one with each beat: sixty pictures in a second, from the beginning.
            val before = chip.drawn
            var first = -1
            repeat(120) {
                now += 8_333_333
                loop.tick(scene(it + 1), captures)
                if (first < 0 && chip.drawn > before) first = it
            }
            assertTrue("captures $captures: the first after $first beats", first in 0..2)
            assertTrue("captures $captures: ${chip.drawn - before}", chip.drawn - before in 58..62)
        }
    }

    @Test
    fun onAFastGlassTheLandNeverMovesWithoutItsPaint() {
        val scene = PaintScene(PaintTimeline(emptyList()), 0.0)
        fun run(captures: Boolean): Pair<Int, Int> {
            var now = 1_000_000_000L
            var pictures = ArrayDeque<Long>()
            val steps = PaintSteps(64)
            val alone = PaintSteps()
            var drawn = 0
            val seen = ArrayList<PaintCamera>()
            val chip = object : PaintChip {
                override fun window(window: Any?, width: Int, height: Int) = Unit
                override fun land() = pictures.removeFirstOrNull() ?: 0L
                override fun draw(scene: PaintScene, camera: PaintCamera, density: Float, anew: Boolean, from: PaintScene?, over: Float, inking: PaintInking, roams: Boolean): zone.disinfo.wx.print.Drawn {
                    drawn++
                    return zone.disinfo.wx.print.Drawn.Shown
                }
                override fun fills(camera: PaintCamera) = true
                override fun ahead(scene: PaintScene) = false
                override fun letGo() = Unit
                override fun spare() = Unit
                override fun close() = Unit
            }
            val loop = PaintLoop({ chip }, steps, clock = { now }, alone = alone, shown = { seen += it }) {}
            loop.resume()
            loop.window(this, 1080, 2400)
            repeat(120) {
                now += 8_333_333
                steps.put(camera(it), now)
                if (captures) pictures += now + 1 else alone.put(camera(it), now)
                loop.tick(scene, captures)
                // What the glass shows is laid for the newest picture taken, or it is the picture before with its own land.
                if (!captures) assertEquals(camera(it), seen.last())
            }
            assertEquals(drawn, seen.size)
            return drawn to seen.zipWithNext().count { (a, b) -> b.x <= a.x }
        }
        val (one, back) = run(true)
        assertTrue("$one", one in 58..62)
        assertEquals(0, back)
        assertEquals(120 to 0, run(false))
    }
}
