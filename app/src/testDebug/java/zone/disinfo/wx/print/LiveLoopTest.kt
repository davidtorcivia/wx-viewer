package zone.disinfo.wx.print

import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the river is printed, and what becomes of it when the chip or the window goes away. */
class LiveLoopTest {
    private class FakeChip : LiveChip {
        var answer = Drawn.Shown
        var piece = false
        var refuse: String? = null
        var closed = false
        var thrifty = 0
        /** What happens elsewhere while the picture of this number is printed. */
        var meanwhile: (Int) -> Unit = {}
        val windows = mutableListOf<Any?>()
        val drawn = mutableListOf<Pair<Float, Int>>()

        override fun window(window: Any?, width: Int, height: Int) {
            windows += window
        }

        override fun work(): Boolean = piece.also { piece = false }

        override fun draw(hour: Float, step: Int): Drawn {
            refuse?.let { throw ChipRefused(it) }
            drawn += hour to step
            return answer.also { meanwhile(drawn.size) }
        }

        override fun spare() {
            refuse?.let { throw ChipRefused(it) }
            thrifty++
        }

        override fun close() {
            closed = true
        }
    }

    private val chips = mutableListOf<FakeChip>()
    private var next: () -> FakeChip = { FakeChip() }
    private val told = mutableListOf<LiveLoop.State>()
    private val meter = LiveMeter()
    private var clock = 0L
    private val loop = LiveLoop({ next().also(chips::add) }, told::add, meter, { clock })
    private val window = Any()

    private fun begin() {
        loop.resume()
        loop.window(window, 1080, 2400)
    }

    @Test
    fun nothingHappensWithoutAWindowOrWhilePaused() {
        assertEquals(LiveLoop.NEVER, loop.tick(0, 3f, true))
        loop.window(window, 1080, 2400)
        assertEquals("not resumed", LiveLoop.NEVER, loop.tick(0, 3f, true))
        assertTrue(chips.isEmpty())
        loop.resume()
        loop.tick(0, 3f, false)
        assertEquals(listOf<Any?>(window), chips.single().windows)
        loop.pause()
        assertEquals(LiveLoop.NEVER, loop.tick(0, 4f, true))
        assertEquals(1, chips.single().drawn.size)
        loop.resume()
        loop.tick(0, 4f, false)
        assertEquals("the wood stayed", 1, chips.size)
        assertEquals(2, chips.single().drawn.size)
    }

    @Test
    fun aStillRiverIsPrintedOnce() {
        begin()
        assertEquals(LiveLoop.NEVER, loop.tick(0, 3f, false))
        assertEquals(LiveLoop.NEVER, loop.tick(16_000_000, 3f, false))
        loop.tick(32_000_000, 3.01f, false)
        assertEquals(listOf(3f to -1, 3.01f to -1), chips.single().drawn)
        assertEquals(listOf<LiveLoop.State>(LiveLoop.State.Live), told)
    }

    @Test
    fun aMovingRiverTakesSevenStepsASecond() {
        begin()
        for (ms in 0L until 1000L) loop.tick(ms * 1_000_000, 3f, true)
        assertEquals(7, chips.single().drawn.size)
        val rest = loop.tick(1_000_000_000L, 3f, true)
        assertTrue("$rest", rest in 1..143)
    }

    @Test
    fun aNewPieceOfWoodIsShownAtOnce() {
        next = { FakeChip().apply { answer = Drawn.NotReady } }
        begin()
        loop.tick(0, 3f, false)
        loop.tick(1, 3f, false)
        val chip = chips.single()
        assertEquals("asked again until it is there", 2, chip.drawn.size)
        assertTrue(told.isEmpty())
        chip.answer = Drawn.Shown
        chip.piece = true
        loop.tick(2, 3f, false)
        assertEquals(listOf<LiveLoop.State>(LiveLoop.State.Live), told)
        chip.answer = Drawn.NotReady
        loop.tick(3, 30f, false)
        assertEquals("a finished picture comes over the old print", LiveLoop.State.Stale, told.last())
    }

    /** The thread of the river by hand: what is posted waits in [due], a picture of the screen comes with [frame]. */
    private inner class Hand(private val hour: () -> Float, private val moving: Boolean) : LiveBeat.Clock {
        val due = ArrayDeque<Runnable>()
        val later = mutableListOf<Pair<Runnable, Long>>()
        var frames = 0
        val beat = LiveBeat(this) { loop.tick(it, hour(), moving) }

        override fun post(what: Runnable) {
            due += what
        }

        override fun postDelayed(what: Runnable, millis: Long) {
            later += what to millis
        }

        override fun remove(what: Runnable) {
            due.removeAll { it === what }
            later.removeAll { it.first === what }
        }

        override fun postFrame() {
            frames++
        }

        override fun removeFrame() {
            frames = 0
        }

        /** Until the thread sleeps with nobody to wake it. */
        fun run() {
            while (true) {
                while (due.isNotEmpty()) due.removeFirst().run()
                if (frames == 0) return
                assertEquals("asked for once", 1, frames)
                frames = 0
                beat.frame(0)
            }
        }
    }

    @Test
    fun whatComesDuringAPictureIsPrintedNext() {
        lateinit var hand: Hand
        var hour = 3f
        // The worker has the next piece ready, or somebody turns to another hour, while this picture is on the press.
        next = {
            FakeChip().apply {
                answer = Drawn.NotReady
                meanwhile = { picture ->
                    if (picture == 2) answer = Drawn.Shown
                    if (picture == 3) hour = 4f
                    if (picture < 4) hand.beat.wake()
                }
            }
        }
        hand = Hand({ hour }, moving = false)
        begin()
        hand.beat.wake()
        hand.run()
        assertEquals(listOf(3f, 3f, 3f, 4f), chips.single().drawn.map { it.first })
        assertEquals(listOf<LiveLoop.State>(LiveLoop.State.Live), told)
        assertTrue("nothing to wait for", hand.later.isEmpty())
    }

    @Test
    fun aMovingRiverWaitsForOneStepAtATime() {
        val hand = Hand({ 3f }, moving = true)
        begin()
        hand.beat.wake()
        hand.run()
        hand.beat.wake()
        hand.run()
        assertEquals(1, hand.later.size)
        hand.beat.wake()
        while (hand.due.isNotEmpty()) hand.due.removeFirst().run()
        hand.beat.stop()
        assertEquals("sleeps", 0, hand.due.size + hand.later.size + hand.frames)
    }

    @Test
    fun aLostChipIsOpenedAgain() {
        begin()
        loop.tick(0, 3f, false)
        chips[0].answer = Drawn.Lost
        val again = loop.tick(1, 4f, false)
        assertTrue(chips[0].closed)
        assertTrue("$again", again > 0)
        loop.tick(2, 4f, false)
        assertEquals(listOf<Any?>(window), chips[1].windows)
        assertEquals("the last print still stands there", listOf(LiveLoop.State.Live, LiveLoop.State.Stale, LiveLoop.State.Live), told)
    }

    @Test
    fun aChipThatRefusesTwiceIsLeftAlone() {
        next = { FakeChip().apply { refuse = "No 16 texture units" } }
        begin()
        assertTrue(loop.tick(0, 3f, true) > 0)
        assertEquals(LiveLoop.NEVER, loop.tick(1, 3f, true))
        assertEquals(LiveLoop.State.Refused("No 16 texture units"), told.last())
        assertTrue(chips.all { it.closed })
        loop.tick(2, 3f, true)
        loop.window(null, 0, 0)
        loop.window(window, 1080, 2400)
        loop.tick(3, 3f, true)
        assertEquals(2, chips.size)
        assertEquals(LiveLoop.State.Refused("No 16 texture units"), told.last())
    }

    @Test
    fun lossesFarApartAreForgiven() {
        begin()
        repeat(5) { loss ->
            for (i in 0 until 130) loop.tick(0, loss + i / 1000f, false)
            chips.last().answer = Drawn.Lost
            loop.tick(0, loss + .5f, false)
        }
        assertTrue(told.none { it is LiveLoop.State.Refused })
        assertEquals(5, chips.size)
    }

    @Test
    fun aWindowThatGoesTakesNothingElseWithIt() {
        begin()
        loop.tick(0, 3f, false)
        chips.single().answer = Drawn.NoWindow
        loop.tick(1, 4f, false)
        assertEquals(LiveLoop.State.Blank, told.last())
        assertNull(chips.single().windows.last())
        chips.single().answer = Drawn.Shown
        val other = Any()
        loop.window(other, 1080, 2400)
        loop.tick(2, 4f, false)
        assertEquals(other, chips.single().windows.last())
        assertEquals(LiveLoop.State.Live, told.last())
    }

    @Test
    fun littleMemoryTakesFirstWhatIsNotSeenAndOutOfSightAll() {
        begin()
        loop.tick(0, 3f, false)
        loop.trim(all = false)
        assertEquals(1, chips.single().thrifty)
        assertEquals(false, chips.single().closed)
        loop.trim(all = true)
        assertTrue(chips.single().closed)
        loop.tick(1, 3f, false)
        assertEquals("comes back by itself", 2, chips.size)
    }

    @Test
    fun aChipThatRefusesWhileItMakesRoomIsMadeAnew() {
        begin()
        loop.tick(0, 3f, false)
        chips.single().refuse = "no"
        loop.trim(all = false)
        assertTrue(chips.single().closed)
        loop.tick(1, 3f, false)
        assertEquals(LiveLoop.State.Live, told.last())
        assertEquals(2, chips.size)
    }

    @Test
    fun theMeterCountsPicturesOnlyWhileTheyFollowEachOther() {
        assertNull(meter.read())
        meter.begin()
        var t = 0L
        repeat(100) { meter.shown(t.also { t += 16_666_667 }) }
        meter.rest()
        t += 5_000_000_000
        repeat(100) { meter.shown(t.also { t += 16_666_667 }) }
        val r = checkNotNull(meter.read())
        assertEquals(198, r.pictures)
        assertEquals(60.0, r.perSecond, .01)
        assertEquals(16.7, r.slowest, .1)
        repeat(LiveMeter.ALL + 3) { meter.shown(t.also { t += 8_333_333 }) }
        assertEquals("only the last ones", 120.0, checkNotNull(meter.read()).perSecond, .01)
        assertEquals(LiveMeter.ALL, checkNotNull(meter.read(LiveMeter.ALL)).pictures)
        meter.reset()
        assertNull(meter.read())
    }

    /**
     * Runs the page and the river side by side, in steps of a sixtieth of a second. The page sets [hour] in each of its
     * pictures, but not while it [hangs]; the river goes on by itself all the time.
     */
    private fun page(pictures: Int, resting: Boolean, hangs: (Int) -> Boolean = { false }, hour: (Int) -> Float) = runBlocking {
        begin()
        meter.reset()
        val frames = BroadcastFrameClock()
        var now = hour(0)
        val job = CoroutineScope(coroutineContext + Job() + frames + Dispatchers.Unconfined).launch { meter.count({ now }, resting) }
        for (i in 0 until pictures) {
            if (!hangs(i)) {
                now = hour(i)
                frames.sendFrame(clock)
                yield()
            }
            loop.tick(clock, now, true)
            clock += 16_666_667
        }
        job.cancelAndJoin()
        meter.read(LiveMeter.ALL)
    }

    @Test
    fun aRestingHandIsNotASlowPicture() {
        assertNull("only reeds moved", page(400, resting = true) { 3f })
        // Moves for a third of a second, rests for two, and moves on.
        val r = checkNotNull(page(420, resting = true) { i -> i / 140 + minOf(i % 140, 20) / 100f })
        assertEquals(60.0, r.perSecond, .01)
        assertEquals(16.7, r.slowest, .1)
        assertTrue("${r.pictures}", r.pictures in 55..63)
    }

    @Test
    fun aPageThatHangsShowsInTheNumbers() {
        // 60 new hours, then nothing for 24 pictures, which is 0.4 s, while the river takes its steps. Three times.
        for (resting in listOf(true, false)) {
            val r = checkNotNull(page(84 * 3, resting, { it % 84 >= 60 }) { it / 100f })
            assertEquals("resting $resting", 1000.0 * 25 / 60, r.slowest, .1)
            assertEquals("resting $resting", 60.0 * 179 / (179 + 2 * 24), r.perSecond, .01)
        }
    }

    @Test
    fun nothingCountsUnlessThePageAsksForIt() {
        begin()
        for (i in 0 until 40) loop.tick(i * 16_666_667L, i / 10f, true)
        assertNull(meter.read())
    }

    @Test
    fun theWorkerBeginsWithoutBeingAskedAgain() {
        val orders = ArrayDeque<Runnable>()
        val done = mutableListOf<Any?>()
        var wakes = 0
        val making = Making(orders::add) { wakes++ }
        assertEquals(false, making.work())
        // As when another hour needs the other wood: a river at rest comes by only when something wakes it.
        making.add({ "a" }, done::add)
        making.add({ "b" }, done::add)
        assertEquals("one at a time", 1, orders.size)
        while (orders.isNotEmpty()) {
            orders.removeFirst().run()
            assertTrue(making.work())
        }
        assertEquals(listOf<Any?>("a", "b"), done)
        assertEquals(2, wakes)
        making.add({ error("gone") }, done::add)
        orders.removeFirst().run()
        assertTrue(runCatching { making.work() }.exceptionOrNull() is ChipRefused)
    }

    @Test
    fun lowMemoryTakesTheUnseenCuttingAtOnce() {
        val news = mutableListOf<String>()
        val bench = Cuttings(10f, .35f, { news += "lay $it" }, { news += "drop $it" })
        fun said(vararg what: String) {
            assertEquals(what.toList(), news)
            news.clear()
        }
        bench.turnTo(2f)
        said("lay 1")
        bench.turnTo(2f)
        said()
        bench.isLaid(1)
        bench.turnTo(6f)
        said("lay 0")
        bench.isLaid(0)
        said()
        bench.spare()
        said("drop 0")
        bench.turnTo(7f)
        said()
        // Around the change both are seen.
        bench.turnTo(9.8f)
        said("lay 0")
        bench.isLaid(0)
        bench.spare()
        said()
        bench.turnTo(10.5f)
        said("drop 1")
        assertTrue(bench.needs(0) && !bench.needs(1))
    }

    @Test
    fun aCuttingThatComesTooLateGoesAtOnceWhenMemoryIsLow() {
        val news = mutableListOf<String>()
        val bench = Cuttings(10f, .35f, { news += "lay $it" }, { news += "drop $it" })
        bench.turnTo(6f)
        bench.isLaid(1)
        bench.spare()
        bench.isLaid(0)
        assertEquals("what is seen is made first", listOf("lay 1", "lay 0", "drop 0"), news)
    }

    @Test
    fun withRoomTheOtherCuttingStaysUntilItIsFar() {
        val news = mutableListOf<String>()
        val bench = Cuttings(10f, .35f, { news += "lay $it" }, { news += "drop $it" })
        bench.turnTo(10f)
        bench.isLaid(0)
        bench.isLaid(1)
        news.clear()
        bench.turnTo(16.4f)
        assertEquals(emptyList<String>(), news)
        bench.turnTo(16.6f)
        assertEquals(listOf("drop 1"), news)
    }

    @Test
    fun theWindowHasTheUsualColours() {
        fun bits(vararg b: Int) = b
        val ten = bits(10, 10, 10, 2)
        assertEquals("the chip lists the finest first", 3, LiveStage.usual(listOf(ten, bits(10, 10, 10, 0), bits(8, 8, 8, 0), bits(8, 8, 8, 8))))
        assertEquals(1, LiveStage.usual(listOf(ten, bits(8, 8, 8, 0))))
        assertEquals("better than none", 0, LiveStage.usual(listOf(ten, ten)))
    }

    /** A chip with something that falls, and the nanoseconds it needs for a picture on the finest glass. */
    private class CityChip(var cost: Long, override var moves: Moves = Moves.Falls) : LiveChip {
        val steps = mutableListOf<Double>()
        var width = 0
        var asked = 0
        var answer = Drawn.Shown
        var piece = false
        override var hurries = false
        override var sort = 0
        /** What each sort costs, if not [cost]. */
        val costs = HashMap<Int, Long>()
        val hours = mutableListOf<Float>()
        private var watched = false
        var knows = true
        override fun window(window: Any?, width: Int, height: Int) {
            this.width = width
        }

        override fun work() = piece.also { piece = false }
        override fun draw(hour: Float, step: Int) = draw(hour, step.toDouble())
        override fun draw(hour: Float, step: Double): Drawn = answer.also {
            if (it != Drawn.Shown) watched = false else {
                steps += step
                hours += hour
                meanwhile()
            }
        }

        var meanwhile = {}
        override fun watch() {
            watched = true
            asked++
        }

        override fun took(): Long = if (watched && knows) (costs[sort] ?: cost) * width * width / (800 * 800) else 0L.also { watched = false }

        override fun spare() = Unit
        override fun close() = Unit
    }

    private fun city(cost: Long, moves: Moves = Moves.Falls, work: LiveLoop.(CityChip, MutableList<Float>) -> Unit) {
        val chip = CityChip(cost, moves)
        val shares = mutableListOf<Float>()
        LiveLoop({ chip }, told::add, null, { clock }, shares::add).apply { resume(); window(window, 800, 1400) }.work(chip, shares)
    }

    private fun LiveLoop.seconds(from: Int, to: Int, moving: Boolean = true, hour: (Int) -> Float = { 3f }) {
        // The screen asks 60 times a second.
        for (i in from * 60 until to * 60) tick(i * 16_666_667L, hour(i), moving)
    }

    @Test
    fun rainIsPrintedOftenerWhereTheChipHasTimeAndAlwaysAtTheSamePace() {
        for ((millis, often) in listOf(3 to 24, 12 to 14, 30 to 14)) city(millis * 1_000_000L) { chip, shares ->
            seconds(0, 1)
            chip.steps.clear()
            seconds(1, 3)
            assertEquals("$millis ms", often * 2.0, chip.steps.size.toDouble(), 2.0)
            assertEquals("seven steps a second", 14.0, chip.steps.last() - chip.steps.first(), .8)
            assertTrue(chip.steps.zipWithNext().all { (a, b) -> b > a && b - a < 1.2 })
            assertTrue(shares.isEmpty())
            assertEquals("asked once", 1, chip.asked)
        }
    }

    @Test
    fun aSheetIsPrintedThirtyTimesASecondOrHalfAsOftenAtTheSamePace() {
        for ((millis, often) in listOf(4 to 30, 14 to 15)) city(millis * 1_000_000L, Moves.Lives) { chip, shares ->
            seconds(0, 1)
            chip.steps.clear()
            seconds(1, 3)
            assertEquals("$millis ms", often * 2.0, chip.steps.size.toDouble(), 2.0)
            assertEquals("seven steps a second", 14.0, chip.steps.last() - chip.steps.first(), .8)
            assertTrue(shares.isEmpty())
            // What moves is timed again and again, as rain is.
            assertEquals(1, chip.asked)
            seconds(3, 50)
            assertEquals(2, chip.asked)
        }
    }

    /** A chip that has nothing else to do runs slowly and then takes twice as long: the edges of the picture must not pay for that. */
    @Test
    fun aChipAtRestKeepsTheFineGlass() = city(30_000_000, Moves.Steps) { chip, shares ->
        seconds(0, 60)
        assertTrue(shares.isEmpty())
        assertTrue("${chip.asked}", chip.asked in 1..2)
    }

    @Test
    fun aSlowChipGetsACoarserGlassAndTheOldPictureStaysMeanwhile() = city(64_000_000) { chip, shares ->
        seconds(0, 1)
        assertTrue("a bad reading is asked again first", shares.isEmpty() && chip.asked in 2..4)
        seconds(1, 3)
        assertEquals(listOf(.65f), shares)
        told.clear()
        chip.answer = Drawn.NotReady
        window(window, 520, 910, .65f)
        seconds(3, 4)
        assertEquals(listOf<LiveLoop.State>(LiveLoop.State.Held), told)
        chip.answer = Drawn.Shown
        chip.piece = true
        chip.steps.clear()
        seconds(4, 6)
        assertEquals(LiveLoop.State.Live, told.last())
        assertEquals("14 a second now", 28.0, chip.steps.size.toDouble(), 3.0)
        // It was only busy: asked again later, it gets the fine glass back.
        chip.cost = 4_000_000
        seconds(6, 12)
        assertEquals(listOf(.65f, 1f), shares)
    }

    @Test
    fun aChipThatIsTooSlowForAnyGlassPrintsSeldomerAtTheSamePace() = city(2_000_000_000) { chip, _ ->
        seconds(0, 3)
        window(window, 320, 560, .4f)
        seconds(3, 4)
        chip.steps.clear()
        seconds(4, 14)
        assertTrue("${chip.steps.size}", chip.steps.size in 8..13)
        assertEquals("seven steps a second", 7.0, (chip.steps.last() - chip.steps.first()) / (chip.steps.size - 1) / 10 * chip.steps.size, 1.0)
    }

    @Test
    fun aPictureInWhichNothingMovesIsPrintedOnce() = city(3_000_000, Moves.Nothing) { chip, _ ->
        seconds(0, 5)
        assertEquals("once, and the same once more to time it", listOf(0.0, 0.0), chip.steps)
        assertEquals("and nobody asks again", LiveLoop.NEVER, tick(6_000_000_000L, 3f, true))
        tick(6_100_000_000L, 3f, false)
        assertEquals("without motion it stands", -1.0, chip.steps.last(), 0.0)
        tick(6_200_000_000L, 3f, false)
        assertEquals(3, chip.steps.size)
    }

    @Test
    fun withoutMotionRainStandsAndNobodyTimesTheChip() = city(64_000_000) { chip, _ ->
        seconds(0, 3, moving = false)
        assertEquals(listOf(-1.0), chip.steps)
        assertEquals(0, chip.asked)
    }

    @Test
    fun anotherShapeOfWindowIsNoCoarserGlass() = city(64_000_000) { chip, shares ->
        seconds(0, 3)
        assertEquals(1, shares.size)
        chip.answer = Drawn.NotReady
        window(window, 910, 520)
        seconds(3, 4)
        assertEquals(LiveLoop.State.Blank, told.last())
    }

    /** The glass becomes coarser, and nothing is laid for it yet. */
    private fun relay(work: LiveLoop.(CityChip, MutableList<Float>) -> Unit) = city(64_000_000) { chip, shares ->
        seconds(0, 3)
        assertEquals(listOf(.65f), shares)
        told.clear()
        chip.answer = Drawn.NotReady
        window(window, 520, 910, .65f)
        seconds(3, 4)
        assertEquals(listOf<LiveLoop.State>(LiveLoop.State.Held), told)
        work(chip, shares)
    }

    @Test
    fun aHandThatSwipesWhileThePictureIsHeldSeesItsHour() = relay { chip, _ ->
        // The held print is of 3 o'clock.
        tick(4_100_000_000L, 3.01f, true)
        assertEquals("the finished picture of the right hour comes over it", listOf(LiveLoop.State.Held, LiveLoop.State.Stale), told)
        chip.answer = Drawn.Shown
        tick(4_200_000_000L, 3.02f, true)
        assertEquals(LiveLoop.State.Live, told.last())
        assertEquals(3.02f, chip.hours.last())
    }

    @Test
    fun aHeldPictureIsNoneForAWindowOfAnotherShape() = relay { _, _ ->
        window(window, 910, 520)
        assertEquals(LiveLoop.State.Blank, told.last())
    }

    @Test
    fun nobodyTimesAChipWhileTheHandIsOnThePage() = city(64_000_000) { chip, shares ->
        seconds(0, 1) { 3f }
        val before = chip.asked
        seconds(1, 8) { it / 600f }
        assertEquals(before, chip.asked)
        seconds(8, 9) { 5f }
        assertEquals("nor in the second after it", before, chip.asked)
        seconds(9, 13) { 5f }
        assertTrue(chip.asked > before)
        assertEquals(listOf(.65f), shares)
    }

    @Test
    fun rainIsTimedAgainAndAgainForAChipGetsWarm() = city(5_000_000) { chip, shares ->
        seconds(0, 40)
        assertEquals(1, chip.asked)
        chip.cost = 90_000_000
        seconds(40, 60)
        assertEquals("slow by now, and nobody would have known", listOf(.5f), shares)
        assertTrue(chip.asked >= 5)
    }

    @Test
    fun anotherWeatherIsAnotherQuestionAndTheHeaviestSaysHowFine() = city(4_000_000, Moves.Steps) { chip, shares ->
        chip.costs[1] = 55_000_000
        seconds(0, 3)
        assertEquals(1, chip.asked)
        chip.sort = 1
        chip.moves = Moves.Falls
        chip.piece = true
        seconds(3, 8)
        assertEquals(listOf(.65f), shares)
        window(window, 520, 910, .65f)
        seconds(8, 9)
        // Back in the sun: it would have time for the finest glass, but the next rain would take it away again.
        chip.sort = 0
        chip.moves = Moves.Steps
        chip.piece = true
        seconds(9, 70)
        assertEquals(listOf(.65f), shares)
    }

    @Test
    fun picturesThatAreLateAskByThemselves() = city(5_000_000) { chip, _ ->
        seconds(0, 3)
        assertEquals(1, chip.asked)
        chip.meanwhile = { clock += 60_000_000 }
        seconds(3, 5)
        assertTrue("${chip.asked}", chip.asked in 2..12)
    }

    @Test
    fun aChipThatWillNotSayIsNotAskedAtEveryPicture() = city(5_000_000) { chip, _ ->
        chip.knows = false
        seconds(0, 10)
        assertTrue("${chip.asked}", chip.asked in 1..3)
    }

    @Test
    fun aWindowThatKeepsItsDotsHoldsNothing() = city(64_000_000) { chip, shares ->
        seconds(0, 3)
        assertEquals(1, shares.size)
        // As few dots as it may have already: there will be no other window.
        stays()
        chip.answer = Drawn.NotReady
        window(window, 800, 1400)
        chip.piece = true
        seconds(3, 4)
        assertEquals(LiveLoop.State.Stale, told.last())
    }

    @Test
    fun aPictureThatGoesOverIsPrintedAtEveryChanceEvenWithoutMotion() = city(3_000_000, Moves.Steps) { chip, _ ->
        seconds(0, 2)
        for (moving in listOf(true, false)) {
            chip.steps.clear()
            chip.hurries = true
            for (i in 0 until 20) assertTrue(tick(3_000_000_000L + i * 16_666_667L, 3f, moving) in 0..16)
            assertEquals(20, chip.steps.size)
            chip.hurries = false
        }
    }

    @Test
    fun noWindowHasMoreDotsThanTheChipHasRoomFor() {
        assertEquals("a phone: two dots a dp", 823 to 1783, Glass.of(1080, 2340, 2.625f, true).size(1f))
        for ((w, h) in listOf(1600 to 2560, 2560 to 1600, 2048 to 2732, 1440 to 3120)) for (density in listOf(1f, 1.5f, 2f, 3.5f)) {
            val glass = Glass.of(w, h, density, true)
            var before = Int.MAX_VALUE
            for (share in listOf(1f, .8f, .65f, .5f, .4f)) {
                val (x, y) = glass.size(share)
                assertTrue("$x x $y", x.toLong() * y <= Glass.MOST * 1.001 && x <= w && x <= before)
                assertEquals("the shape stays", w.toDouble() / h, x.toDouble() / y, .002)
                assertTrue("not coarser than .8 dots a dp, or the window itself", x >= minOf(glass.finest, (w / density * .8f).toInt()))
                before = x
            }
            assertEquals(glass.finest, glass.size(1f).first)
        }
        assertEquals("the river takes what it always took", 1080 to 2340, Glass.of(1440, 3120, 3.5f, false).size(.4f))
    }
}
