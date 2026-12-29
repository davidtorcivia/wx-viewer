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
        val froms = mutableListOf<PaintScene?>()
        val inkings = mutableListOf<PaintInking>()
        var refuse = false
        var closed = false
        override fun window(window: Any?, width: Int, height: Int) = Unit
        override fun land() = pictures.removeFirstOrNull() ?: 0L
        override fun draw(scene: PaintScene, camera: PaintCamera, density: Float, anew: Boolean, from: PaintScene?, over: Float, inking: PaintInking, roams: Boolean): Drawn {
            if (refuse) throw ChipRefused("no")
            drawn += camera to anew
            if (anew) lies = camera to if (roams) PaintPlan.ROAM else PaintPlan.MARGIN
            leads += if (from == null) 1f else over
            froms += from
            inkings += inking
            return Drawn.Shown
        }
        /** Where the picture was laid, and its rim. */
        private var lies: Pair<PaintCamera, Float>? = null
        override fun fills(camera: PaintCamera) = lies?.let { (from, rim) -> PaintPlan.fills(PaintPlan.fit(camera, from, rim)) } ?: false
        var parts = 0
        var asks = 0
        var gone = false
        override fun ahead(scene: PaintScene): Boolean {
            asks++
            return --parts > 0
        }
        override fun letGo() {
            gone = true
        }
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
    /** The next picture's time: at most sixty a second are shown. */
    private fun tick(scene: PaintScene, captures: Boolean): Long {
        now += 17_000_000
        return loop.tick(scene, captures)
    }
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
        assertEquals(-1, tick(scene, true))
        assertEquals(listOf(camera(1) to true), chip.drawn)
        repeat(5) { assertEquals(-1, tick(scene, true)) }
        assertEquals(1, chip.drawn.size)
        // Only the ink is new: the paint may stay.
        chip.pictures += 170
        tick(scene, true)
        assertEquals(camera(1) to false, chip.drawn.last())
        chip.pictures += 250
        tick(scene, true)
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
        do now += 17_000_000 while (loop.tick(scene, false) >= 0)
        val leads = chips.single().leads.drop(1)
        assertTrue("${leads.size}", leads.size in 60..80)
        assertEquals(0f, leads.first(), 0f)
        assertEquals(1f, leads.last(), 0f)
        leads.zipWithNext { x, y -> assertTrue(y >= x && y - x < .03f) }
    }

    private fun first(scene: PaintScene): Chip {
        loop.resume()
        loop.window(this, 1080, 2400)
        steps.put(camera(1), 1)
        tick(scene, false)
        return chips.single()
    }

    @Test
    fun noMoreThanSixtyPicturesASecond() {
        val line = PaintTimeline(listOf(scan(0)))
        val chip = first(PaintScene(line, 0.0, running = true))
        val before = chip.drawn.size
        // A glass of 120 pictures a second asks twice as often.
        repeat(240) {
            now += 8_333_333
            loop.tick(PaintScene(line, it + 1.0, running = true), false)
        }
        assertTrue("${chip.drawn.size - before}", chip.drawn.size - before in 118..122)
    }

    @Test
    fun whereRunningWeatherBeginsAnewTheStormDoesNotLeap() {
        val line = PaintTimeline(listOf(scan(0), scan(360)))
        val chip = first(PaintScene(line, 3000.0, running = true))
        repeat(10) { tick(PaintScene(line, 3000.0, running = true), false) }
        assertTrue(chip.froms.all { it == null })
        val before = chip.leads.size
        repeat(80) { tick(PaintScene(line, 100.0 + it, running = true), false) }
        val leads = chip.leads.drop(before)
        val froms = chip.froms.drop(before)
        assertEquals(0f, leads.first(), 0f)
        leads.zipWithNext { x, y -> assertTrue(y >= x && y - x < .05f) }
        // Over within some six tenths of a second, and all the while the old minute is the one that goes.
        assertTrue("${leads.count { it < 1 }}", leads.count { it < 1 } in 30..40)
        assertTrue(froms.filterNotNull().all { it.time == 3000.0 } && froms.last() == null)
        // A finger that draws the scale back is followed at once, and so is every step without motion.
        val now = chip.froms.size
        tick(PaintScene(line, 20.0), false)
        repeat(5) { tick(PaintScene(line, 20.0, running = true), false) }
        repeat(5) { tick(PaintScene(line, 3000.0, running = true, still = true), false) }
        repeat(5) { tick(PaintScene(line, 100.0, running = true, still = true), false) }
        assertTrue(chip.froms.drop(now).all { it == null })
    }

    @Test
    fun aScanThatTellsNothingNewOfThisMinuteLeadsNowhere() {
        val a = scan(0)
        val b = scan(360)
        val c = scan(720)
        val chip = first(PaintScene(PaintTimeline(listOf(a, b)), 100.0))
        val scene = PaintScene(PaintTimeline(listOf(a, b, c)), 100.0)
        assertEquals(-1, tick(scene, false))
        assertEquals(listOf(1f, 1f), chip.leads)
    }

    @Test
    fun aThirdScanWaitsUntilTheSecondHasArrived() {
        val a = scan(0)
        val b = scan(360)
        val c = scan(720)
        val chip = first(PaintScene(PaintTimeline(listOf(a)), 800.0))
        repeat(20) { assertTrue(tick(PaintScene(PaintTimeline(listOf(a, b)), 800.0), false) >= 0) }
        val last = PaintScene(PaintTimeline(listOf(a, b, c)), 800.0)
        var n = 0
        while (tick(last, false) >= 0 && n < 500) n++
        assertTrue("$n", n in 100..135)
        val leads = chip.leads.drop(1)
        // Twice from nothing to all, and never a step back but the one between the two.
        assertEquals(1, leads.zipWithNext().count { (x, y) -> y < x - 1e-6f })
        assertEquals(1f, leads.last(), 0f)
    }

    @Test
    fun withLittleMotionANewScanIsThereAtOnce() {
        val a = scan(0)
        val b = scan(360)
        val chip = first(PaintScene(PaintTimeline(listOf(a)), 400.0, still = true))
        assertEquals(-1, tick(PaintScene(PaintTimeline(listOf(a, b)), 400.0, still = true), false))
        assertEquals(1f, chip.leads.last(), 0f)
    }

    @Test
    fun whilePlayingTheNextPicturesAreMadeAheadAndAtRestNot() {
        val line = PaintTimeline(listOf(scan(0), scan(360)))
        val chip = first(PaintScene(line, 0.0, running = true))
        chip.parts = 3
        val scene = PaintScene(line, 1.0, running = true)
        assertTrue(tick(scene, false) >= 0)
        val asks = chip.asks
        tick(PaintScene(line, 2.0), false)
        assertEquals(asks, chip.asks)
    }

    @Test
    fun aSlowPhonePlaysEverySecondPicture() {
        val line = PaintTimeline(listOf(scan(0)))
        val chip = first(PaintScene(line, 0.0, running = true))
        fun run(n: Int, from: Int): Int {
            val before = chip.drawn.size
            repeat(n) {
                now += 34_000_000
                loop.tick(PaintScene(line, from + it.toDouble(), running = true), false)
            }
            return chip.drawn.size - before
        }
        assertTrue(run(400, 1) > 200)
        val late = run(100, 1000)
        assertTrue("$late", late in 48..52)
    }

    @Test
    fun aMapThatWasTakenAwayIsLetGoAndARefusalStays() {
        val scene = PaintScene(PaintTimeline(listOf(scan(0))), 0.0)
        val chip = first(scene)
        loop.letGo()
        assertTrue(chip.gone)
        loop.refuse("no picture")
        assertTrue(chip.closed)
        assertEquals(PaintLoop.State.Refused("no picture"), states.last())
        assertEquals(-1, tick(scene, false))
        assertEquals(1, chips.size)
    }

    @Test
    fun hatchingComesSoftlyOverTheSamePaintAndGoesSo() {
        val ground = PaintHatch.Ground(9, 0, 0, 1, 1)
        val a = PaintHatch(ground, FloatArray(2))
        val b = PaintHatch(ground, FloatArray(2))
        val line = PaintTimeline(listOf(scan(0)))
        fun scene(h: PaintHatch?, still: Boolean = false) = PaintScene(line, 0.0, still = still, hatch = h)
        fun rest(s: PaintScene): List<PaintInking> {
            val from = chips.single().inkings.size
            val start = now
            while (tick(s, false) >= 0) assertTrue("it never ends", now < start + 2_000_000_000)
            // Two ways at most, of .4 seconds each.
            assertTrue(now - start < 1_000_000_000)
            return chips.single().inkings.drop(from)
        }
        loop.resume()
        loop.window(this, 1080, 2400)
        steps.put(camera(1), 1)
        tick(scene(null), false)
        val chip = chips.single()
        assertEquals(PaintInking.None, chip.inkings.single())
        chip.drawn.clear()
        val coming = rest(scene(a))
        assertTrue(coming.all { it.old == null && it.new === a })
        assertTrue(coming.size > 15 && coming.zipWithNext().all { (x, y) -> y.over >= x.over })
        assertEquals(0f, coming.first().over, .01f)
        assertEquals(1f, coming.last().over, 0f)
        // Only the print is made again and again, not the paint.
        assertEquals(1, chip.drawn.count { it.second })
        // Another border: over from the one to the other, and what comes meanwhile waits.
        assertEquals(1L, tick(scene(b), false))
        assertTrue(chip.inkings.last().let { it.old === a && it.new === b })
        val going = rest(scene(null))
        assertTrue(going.first().let { it.old === a && it.new === b })
        assertTrue(going.last().let { it.old === b && it.new == null && it.over == 1f })
        // With little motion it is there at once.
        assertEquals(1f, rest(scene(a, still = true)).single().over, 0f)
        assertEquals(-1, tick(scene(a, still = true), false))
    }

    @Test
    fun theNextPieceOfTheSameHatchingIsNoNews() {
        val areas = listOf(PaintArea(emptyList(), false))
        val line = PaintTimeline(listOf(scan(0)))
        val seen = camera(1)
        fun piece(at: PaintCamera, of: List<PaintArea> = areas) = PaintHatch(PaintHatch.around(at), FloatArray(2), of)
        fun moved(dp: Int) = seen.copy(x = seen.x + dp / seen.scale)
        fun scene(h: PaintHatch?) = PaintScene(line, 0.0, hatch = h)
        fun rest(s: PaintScene) {
            repeat(200) { if (tick(s, false) < 0) return }
            error("it never ends")
        }
        loop.resume()
        loop.window(this, 1080, 2400)
        steps.put(seen, 1)
        tick(scene(null), false)
        val inkings = chips.single().inkings
        val a = piece(seen)
        rest(scene(a))
        inkings.clear()
        // The glass still lies on the old piece: the new one is simply there, and one picture shows it.
        val b = piece(moved(120))
        rest(scene(b))
        assertTrue(inkings.single().let { it.new === b && it.over == 1f })
        inkings.clear()
        // It had gone beyond that: what is new to it comes softly, and a third piece takes the place of the second on the way.
        val c = piece(moved(900))
        val d = piece(seen)
        val gone = scene(piece(moved(1800)))
        rest(gone)
        inkings.clear()
        tick(scene(c), false)
        repeat(5) { tick(scene(c), false) }
        val way = inkings.last().over
        assertTrue(way > 0 && way < 1)
        tick(scene(d), false)
        assertTrue(inkings.last().let { it.old === gone.hatch && it.new === d && it.over >= way && it.over < 1 })
        rest(scene(d))
        inkings.clear()
        // Another warning always comes softly.
        rest(scene(piece(seen, listOf(PaintArea(emptyList(), true)))))
        assertTrue(inkings.size > 15)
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

    private val wind = PaintAir(PaintAir.Kind.WIND, blows = true)

    @Test
    fun theWindMovesThirtyTimesASecondAndThenRests() {
        val scene = PaintScene(PaintTimeline(emptyList()), 0.0, air = wind)
        loop.resume()
        loop.window(Any(), 100, 100)
        steps.put(camera(0), 1)
        tick(scene, false)
        repeat(20) { tick(scene, false) }
        val before = chips.single().drawn.size
        repeat(60) { assertTrue(tick(scene, false) > 0) }
        val drawn = chips.single().drawn.size - before
        assertTrue("$drawn in a second", drawn in 27..33)
        assertTrue(chips.single().drawn.takeLast(drawn).all { it.second })
        // It dies away and then nothing is drawn any more.
        val calm = PaintScene(PaintTimeline(emptyList()), 0.0, air = PaintAir(PaintAir.Kind.WIND))
        var ticks = 0
        while (tick(calm, false) != PaintLoop.NEVER) assertTrue(ticks++ < 200)
        assertTrue("$ticks", ticks in 80..110)
        val rests = chips.single().drawn.size
        repeat(10) { assertEquals(PaintLoop.NEVER, tick(calm, false)) }
        assertEquals(rests, chips.single().drawn.size)
    }

    /**
     * The land goes with the finger in every picture, and the paint upon it is only laid anew where the finger has gone beyond its rim: at 900 dp a second,
     * as a thumb goes over a map, some eight times a second, and not at all for the first hundred dp.
     */
    @Test
    fun underAFingerALayerIsMovedAndSeldomPainted() {
        loop.resume()
        loop.window(Any(), 100, 100)
        var n = 0
        fun thumb(k: Int) = camera(0).let { it.copy(x = it.x + k * 15 / it.scale) }
        for (air in listOf(PaintAir(PaintAir.Kind.WARMTH), PaintAir(PaintAir.Kind.SNOW), wind)) {
            val scene = PaintScene(PaintTimeline(emptyList()), 0.0, air = air)
            // Another layer first comes over the one before.
            steps.put(thumb(++n), n.toLong())
            repeat(60) { tick(scene, false) }
            val before = chips.single().drawn.size
            repeat(60) { steps.put(thumb(++n), n.toLong()); tick(scene, false) }
            val drawn = chips.single().drawn.drop(before)
            assertEquals("each picture shows where the finger is", 60, drawn.map { it.first }.toSet().size)
            assertTrue("${air.kind}: ${drawn.count { it.second }}", drawn.count { it.second } in 8..11)
            // The wind blows and has the narrow rim until the finger comes, so its first dp cost a picture.
            if (air !== wind) assertTrue("${air.kind} holds the finger up", drawn.take(6).none { it.second })
            // And when it rests, all is laid true to the last place.
            repeat(12) { tick(scene, false) }
            assertEquals(thumb(n) to true, chips.single().drawn.last { it.second })
        }
    }

    /** What is new on a layer is seen under a finger too, but not in every picture. */
    @Test
    fun underAFingerNewNumbersComeNowAndThen() {
        loop.resume()
        loop.window(Any(), 100, 100)
        val hour = AirHour.nothing(AirGround.around(camera(0)))
        var n = 0
        fun scene(over: Float) = PaintScene(PaintTimeline(emptyList()), 0.0, air = PaintAir(PaintAir.Kind.WARMTH, listOf(AirMinute(hour, hour, over) to 1f)))
        steps.put(camera(++n), 1)
        repeat(12) { tick(scene(0f), false) }
        val before = chips.single().drawn.size
        repeat(60) { steps.put(camera(++n), n.toLong()); tick(scene(it / 60f), false) }
        val anew = chips.single().drawn.drop(before).count { it.second }
        assertTrue("$anew", anew in 6..9)
    }

    @Test
    fun withoutMotionTheWindStandsStill() {
        val scene = PaintScene(PaintTimeline(emptyList()), 0.0, still = true, air = wind)
        loop.resume()
        loop.window(Any(), 100, 100)
        steps.put(camera(0), 1)
        tick(scene, false)
        assertEquals(PaintLoop.NEVER, tick(scene, false))
        assertEquals(1, chips.single().drawn.size)
    }

    @Test
    fun anotherLayerComesOverTheOneBefore() {
        val rain = PaintScene(PaintTimeline(listOf(scan(0))), 0.0)
        val air = PaintScene(rain.timeline, 0.0, air = PaintAir(PaintAir.Kind.WIND))
        loop.resume()
        loop.window(Any(), 100, 100)
        steps.put(camera(0), 1)
        tick(rain, false)
        assertEquals(PaintLoop.NEVER, tick(rain, false))
        var ticks = 0
        while (tick(air, false) != PaintLoop.NEVER) assertTrue(ticks++ < 60)
        assertTrue("$ticks", ticks in 30..45)
        val chip = chips.single()
        assertTrue(chip.froms[2]!!.air == null)
        assertTrue(chip.leads.drop(1).zipWithNext().all { (a, b) -> b >= a })
        assertEquals(1f, chip.leads.last(), 0f)
    }
}
