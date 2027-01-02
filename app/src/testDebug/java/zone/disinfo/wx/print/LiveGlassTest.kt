package zone.disinfo.wx.print

import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A window that somebody sees never changes its size: the whole page would slide down and spring back. What is learnt about the chip is for the next window. */
class LiveGlassTest {
    /** Rain on a chip that needs [cost] nanoseconds for a picture on the finest glass. */
    private class Rain(val cost: () -> Long) : LiveChip {
        var size = 0 to 0
        /** The sizes of the pictures that were shown, and when. */
        val shown = mutableListOf<Pair<Int, Int>>()
        val steps = mutableListOf<Double>()
        var rehearsed = 0
        var isReady = true
        private var isWatched = false
        override var isResizing = false
        override val moves = Moves.Falls

        private fun now() = (cost() * size.first.toDouble() * size.first / (FINEST * FINEST)).toLong()

        override fun window(window: Any?, width: Int, height: Int) {
            size = width to height
        }

        override fun work() = false
        override fun rehearse(hour: Float, step: Double): Long = if (!isReady) 0 else now().also { rehearsed++ }
        override fun draw(hour: Float, step: Int) = draw(hour, step.toDouble())
        override fun draw(hour: Float, step: Double): Drawn {
            if (!isReady || isResizing) return Drawn.NotReady
            shown += size
            steps += step
            return Drawn.Shown
        }

        override fun watch() {
            isWatched = true
        }

        override fun took(): Long = if (isWatched) now().also { isWatched = false } else 0

        override fun spare() = Unit
        override fun close() = Unit
    }

    /** A page on a phone, tied together as in [SceneHost], and Android's window: a size that was asked for comes at the next picture, or not at all if it [hangs]. */
    private inner class Page(notes: ChipNotes?, steps: LiveSteps = LiveSteps(), cost: () -> Long) {
        val chip = Rain(cost)
        val told = mutableListOf<LiveLoop.State>()
        /** Every size that the window was asked to have, and how many pictures had been shown in it by then. */
        val asked = mutableListOf<Triple<Int, Int, Int>>()
        var hangs = false
        private var isThere = false
        private var due: Pair<Int, Int>? = null
        private var size = 0 to 0
        private var inWindow = 0
        private val keeper: GlassKeeper = GlassKeeper(2.625f, true, notes) { w, h ->
            asked += Triple(w, h, if (isThere) chip.shown.size - inWindow else 0)
            size = w to h
            if (isThere) due = size
        }
        val loop: LiveLoop = LiveLoop(
            { chip }, told::add, null, { now }, glass = { if (!keeper.learnt(it, loop.isBare)) loop.stays() }, isNew = { keeper.isNew }, steps = steps,
        )

        init {
            keeper.size(1080, 2340)
        }

        fun open() {
            isThere = true
            due = null
            inWindow = chip.shown.size
            loop.window(this, size.first, size.second, keeper.came(size.first))
            loop.resume()
        }

        fun leave() {
            loop.pause()
            isThere = false
            keeper.gone()
            loop.window(null, 0, 0)
        }

        /** The screen asks 60 times a second, and the loop says when it wants to be asked again. */
        fun seconds(many: Int, hour: Float = 3f) {
            val end = now + many * 1_000_000_000L
            var next = 0L
            while (now < end) {
                due?.takeIf { !hangs }?.let {
                    due = null
                    next = 0
                    loop.window(this, it.first, it.second, keeper.came(it.first))
                }
                if (now >= next) {
                    val rest = loop.tick(now, hour, true)
                    next = if (rest < 0) Long.MAX_VALUE else now + (rest - 8).coerceAtLeast(0) * 1_000_000
                }
                now += 16_666_667
            }
        }
    }

    private var now = 0L
    private var stored = Float.NaN

    /** The notes as another start of the app finds them. */
    private fun notes() = ChipNotes({ stored }, { stored = it })

    private fun known(share: Float = 1f) = notes().also { it.share = share }

    /** Mostly between half as much again and half of [middle], now and then four times as much. */
    private fun noisy(middle: Long, seed: Long): () -> Long {
        val chance = Random(seed)
        return { (middle * (.6 + .8 * chance.nextDouble()) * if (chance.nextInt(20) == 0) 4 else 1).toLong() }
    }

    @Test
    fun inTwoHoursOfRainNoWindowThatIsSeenGetsAnotherSize() {
        for ((number, middle) in listOf(12L, 30L, 45L, 90L, 300L).withIndex()) {
            val page = Page(known(), cost = noisy(middle * 1_000_000, number.toLong()))
            page.open()
            page.seconds(7200)
            assertEquals("$middle ms", listOf(Triple(FINEST, 1783, 0)), page.asked)
            assertEquals("$middle ms", setOf(FINEST to 1783), page.chip.shown.toSet())
            assertEquals("$middle ms: nothing is ever held or covered", listOf<LiveLoop.State>(LiveLoop.State.Live), page.told)
            assertEquals("$middle ms: nothing was tried under somebody's eyes", 0, page.chip.rehearsed)
            val often = page.chip.shown.size / 7200.0
            // It rains on, seldomer where the chip is slow.
            assertTrue("$middle ms: $often a second", often in (if (middle < 100) 4.0 else .8)..24.5)
            if (middle >= 90) assertTrue("$middle ms: $often a second", often < 7.5)
        }
    }

    @Test
    fun whatWasLearntComesWithTheNextWindowAndAfterARestart() {
        val slow = { 64_000_000L }
        val page = Page(known(), cost = slow)
        page.open()
        page.seconds(60)
        assertEquals(1, page.asked.size)
        page.leave()
        assertEquals("asked for while there is no window", Triple(535, 1159, 0), page.asked.last())
        page.chip.shown.clear()
        page.open()
        page.seconds(60)
        assertEquals(setOf(535 to 1159), page.chip.shown.toSet())
        assertEquals(2, page.asked.size)

        val later = Page(notes(), cost = slow)
        later.open()
        later.seconds(10)
        assertEquals("right from the first picture", listOf(Triple(535, 1159, 0)), later.asked)
        assertEquals(0, later.chip.rehearsed)
    }

    @Test
    fun aChipThatWasOnlyWarmGetsTheFineGlassBack() {
        val page = Page(known(.5f)) { 6_000_000 }
        page.open()
        page.seconds(30)
        assertEquals("not while it is seen", 1, page.asked.size)
        page.leave()
        assertEquals(FINEST, page.asked.last().first)
    }

    @Test
    fun aChipOnTheEdgeDoesNotChangeItsGlassAtEveryOpening() {
        for (seed in 1L..5L) {
            val chance = Random(seed)
            val page = Page(known()) { (32_000_000 * (.85 + .3 * chance.nextDouble())).toLong() }
            repeat(40) {
                page.open()
                page.seconds(120)
                page.leave()
            }
            assertTrue("${page.asked}", page.asked.size <= 2)
        }
    }

    @Test
    fun aVerySlowChipThatNobodyKnowsGetsItsGlassBeforeAnythingIsShown() {
        val page = Page(notes()) { 200_000_000 }
        page.open()
        page.seconds(120)
        assertEquals("one change, before the first picture", listOf(FINEST to 0, 329 to 0), page.asked.map { it.first to it.third })
        assertEquals(setOf(329), page.chip.shown.map { it.first }.toSet())
        assertEquals(listOf<LiveLoop.State>(LiveLoop.State.Live), page.told)
        assertEquals("written down", .4f, stored, 0f)
    }

    @Test
    fun aGoodChipThatNobodyKnowsIsTriedOnceAndPrintsAtOnce() {
        val page = Page(notes()) { 9_000_000 }
        page.chip.isReady = false
        page.open()
        page.seconds(1)
        page.chip.isReady = true
        page.loop.tick(now, 3f, true)
        assertEquals("in the same picture of the screen", 1, page.chip.shown.size)
        assertEquals(1, page.chip.rehearsed)
        page.seconds(20)
        assertEquals(1, page.chip.rehearsed)
        assertEquals(1, page.asked.size)
        assertEquals(1f, stored, 0f)
    }

    @Test
    fun theFirstPictureOfAllIsSlowOnEveryChipAndDoesNotCount() {
        var pictures = 0
        val page = Page(notes()) { if (pictures++ == 0) 400_000_000 else 10_000_000 }
        page.open()
        page.seconds(5)
        assertEquals(2, page.chip.rehearsed)
        assertEquals(1, page.asked.size)
    }

    @Test
    fun aWindowThatDoesNotComeKeepsNobodyWaiting() {
        val page = Page(notes()) { 200_000_000 }
        page.hangs = true
        page.open()
        page.seconds(1)
        assertTrue(page.chip.shown.isEmpty())
        page.seconds(3)
        assertEquals(LiveLoop.State.Live, page.told.last())
    }

    /** The home screen gives the live wallpaper its window. */
    @Test
    fun aWindowThatCannotHaveOtherDotsIsNeverAskedAndTheChipNeverTried() {
        val page = Page(null) { 200_000_000 }
        repeat(3) {
            page.open()
            page.seconds(120)
            page.leave()
        }
        assertEquals(1, page.asked.size)
        assertEquals(0, page.chip.rehearsed)
        assertTrue("nothing is written of it", stored.isNaN())
        assertTrue(page.chip.shown.size > 300)
    }

    @Test
    fun whileTheWindowIsOnItsWayToAnotherSizeTheOldPictureStands() {
        val page = Page(known()) { 9_000_000 }
        page.open()
        page.seconds(2)
        page.chip.isResizing = true
        val before = page.chip.shown.size
        page.seconds(1)
        assertEquals(before, page.chip.shown.size)
        page.chip.isResizing = false
        page.seconds(1)
        assertTrue(page.chip.shown.size > before)
        assertEquals("no finished picture came over it", listOf<LiveLoop.State>(LiveLoop.State.Live), page.told)
    }

    @Test
    fun notesAreReadOnceAndNonsenseIsNone() {
        var reads = 0
        val notes = ChipNotes({ reads++; .65f }, { stored = it })
        assertEquals(0, reads)
        repeat(3) { assertEquals(.65f, notes.share) }
        assertEquals(1, reads)
        notes.share = .65f
        assertTrue("nothing new", stored.isNaN())
        for (bad in listOf(0f, -1f, 7f, Float.NaN)) assertNull(ChipNotes({ bad }, {}).share)
    }

    private val second = 1_000_000_000L

    @Test
    fun theStepsCountFromTheOpeningSoThatTheyDoNotBeginAgainSoonAfterIt() {
        // The phone has been on for 39 minutes but for five seconds: here the count since then would begin again.
        val round = LiveSteps.STEP * LiveSteps.ROUND
        now = round - 5 * second
        val page = Page(known()) { 5_000_000 }
        page.open()
        page.seconds(1200)
        assertEquals(0.0, page.chip.steps.first(), .1)
        // A picture that is timed is the same one once more.
        assertTrue("without a break", page.chip.steps.zipWithNext().all { (a, b) -> b >= a && b - a < 1.2 })
        assertEquals("seven a second", 8400.0, page.chip.steps.last(), 3.0)
        // Away for a minute: nobody has seen where the clouds were.
        page.leave()
        now += 60 * second
        page.chip.steps.clear()
        page.open()
        page.seconds(1)
        assertEquals(0.0, page.chip.steps.first(), .1)
    }

    @Test
    fun aSceneThatFollowsAnotherOnThePageGoesOnWithItsSteps() {
        val steps = LiveSteps()
        now = 77 * second
        Page(known(), steps) { 5_000_000 }.run { open(); seconds(100); leave() }
        now += second
        val next = Page(known(), steps) { 5_000_000 }
        next.open()
        next.seconds(1)
        assertEquals(707.0, next.chip.steps.first(), 2.0)
        assertFalse(next.chip.steps.isEmpty())
    }

    private companion object {
        /** Two dots a dp on a phone of 1080 px and 2.625 px a dp. */
        const val FINEST = 823
    }
}
