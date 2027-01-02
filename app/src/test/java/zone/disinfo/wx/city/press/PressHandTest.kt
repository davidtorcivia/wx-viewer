package zone.disinfo.wx.city.press

import java.io.IOException
import java.util.concurrent.Executor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.print.ChipRefused

/** The hand at work on a chip of paper: what lies there when, what is asked of the workers, and what a fault becomes. */
class PressHandTest {
    private val paper = PaperChip()
    private val asked = ArrayList<String>()
    private val waiting = ArrayDeque<Runnable>()
    private var woken = 0
    private var now = 0L

    @After
    fun close() = paper.close()

    private val programs = listOf(
        PressPrograms.WHOLE, PressPrograms.FLAT, PressPrograms.FOLK, PressPrograms.LOADS, PressPrograms.NUMBERS, PressPrograms.GRAIN, PressPrograms.PAPER, PressPrograms.FIGURE, PressPrograms.FRAME, PressPrograms.OVER,
        PressPrograms.frame(more = true, panes = false), PressPrograms.frame(more = false, panes = true), PressPrograms.frame(more = true, panes = true),
    )

    private fun plane(w: Int, h: Int) = PressPlane(ByteArray(w * h) { 1 }, 1, 2, w, h)

    private fun block(name: String, vararg planes: PlaneName) = PressBlock(name, 40, 30, Array(PlaneName.entries.size) { i -> if (PlaneName.entries[i] in planes) plane(20, 10) else null })

    private inner class Planes : PressPlanes {
        var broken: Pair<Int, Exception>? = null
        var missing = -1
        override fun flat(number: Int): PressBlock {
            asked += "flat $number"
            broken?.let { if (it.first == number) throw it.second }
            return block("flat", PlaneName.A0, PlaneName.A1, PlaneName.C1, PlaneName.I0)
        }

        override fun figure(figure: Int): PressBlock? {
            asked += "figure $figure"
            return if (figure == missing) null else block("figure", PlaneName.A0, PlaneName.A1, PlaneName.I0, PlaneName.I2)
        }

        override fun cloud(cloud: Int): PressBlock? = null.also { asked += "cloud $cloud" }

        override fun close() = Unit
    }

    private val planes = Planes()
    private val stock = object : PressStock {
        override fun grain() = PressPrograms.samplers(PressPrograms.GRAIN).filter { it.length == 2 }.associateWith { Grey(512, if (it == "tS") 4096 else 512, ByteArray(512 * if (it == "tS") 4096 else 512)) }.also { asked += "grain" }
        override fun clouds() = listOf("cu", "dk").associateWith { Grey(8, 8, ByteArray(64)) }.also { asked += "clouds" }
        override fun hairs(seed: Int) = Grey(8, 8, ByteArray(64)).also { asked += "hairs $seed" }
    }

    private var needs = PressNeeds(listOf(0), listOf(1))
    /** Under a chosen weather. */
    private val wished = PressNeeds(listOf(2), emptyList())
    private var turn = 0
    private val mind = Mind()

    /** With [hasFronts] a city in which a front goes over the sheet from hour 2 on. */
    private inner class Mind(private val hasFronts: Boolean = false, private val late: Int = -1) : PressMind {
        private fun box() = floatArrayOf(0f, 0f, 20f, 15f)
        override val city = PressCity(
            "test", 9, FloatArray(PressCity.GRAIN_ROWS * 4 * 4), FloatArray(3), List(4) { PressFlat(it + 1, "f$it", box(), 0f, 0f, IntArray(64)) }, List(3) { PressFigure("p$it", box(), 2, 1, 2, IntArray(64), isLate = it == late) },
            clouds = if (hasFronts) listOf(PressCloud("c", 0, 0, 8, 8)) else emptyList(), cloudWidth = 8, cloudHeight = 8, hasFronts = hasFronts,
        )
        private val palette = FloatArray(PressFrame.PALETTE_WIDTH * PressFrame.PALETTE_HEIGHT * 4)
        override fun needs(moment: PressMoment) = if (moment.wish != null) wished else needs
        override fun frame(moment: PressMoment, page: PressPage): PressFrame {
            val v = FloatArray(4)
            return PressFrame(
                palette, turn, needs(moment).now.map { FigureAt(it, moment.step.toFloat(), 0f, 1, 1, false, 0f) }, v, v, v, v, v, v, v, 1f, v, v, v, FloatArray(3), 0, v, v, FloatArray(68), 0, v, v, v, 0, v,
                v, v, v, v, v, v, v, v, v, v, v, WordInk.Pale, WordInk.Pale, false, false, fronts = if (hasFronts && moment.hour >= 2) 1 else 0,
            )
        }
    }

    private fun page(w: Int = 100, h: Int = 200) = PressPage(PressLay(w, h, 0f, 0f, 2f, 1f), null, null, null, null)

    private fun hand(tick: Long = 0, mind: PressMind = this.mind, worker: Executor = Executor { it.run() }) = PressHand(mind, planes, stock, { w, h -> page(w, h) }, worker, { now += tick; now }) { woken++ }

    /** Works until the picture is there, as the loop does. */
    private fun PressHand.printed(w: Int = 100, h: Int = 200, step: Int = 0): Int {
        var tries = 0
        while (!print(0f, step, w, h)) {
            work()
            check(++tries < 500) { "no picture" }
        }
        while (woken > 0) {
            woken = 0
            work()
        }
        print(0f, step, w, h)
        return tries
    }

    private fun sheet(w: Int = 100, h: Int = 200) = w * h * 4
    /** Four planes of a figure. */
    private val somebody = 4 * 200
    /** One dot, the palette, the fleck, the clouds: they lie there always. */
    private val always = 1 + 256 * PressFrame.PALETTE_HEIGHT * 16 + 512 * 512 + 2 * 64

    @Test
    fun noProgramReadsMoreThanSixteenTexturesAndAllIsReckonedFully() {
        for (text in programs) {
            assertTrue(text.startsWith("#version 300 es\n"))
            assertTrue(PressPrograms.samplers(text).size <= 16)
            assertFalse(Regex("""\b(mediump|lowp)\b""").containsMatchIn(text))
            assertTrue("a shader is read as plain letters", text.all { it.code < 128 })
        }
        assertEquals(listOf(8, 9, 15, 11), listOf(PressPrograms.LOADS, PressPrograms.NUMBERS, PressPrograms.GRAIN, PressPrograms.FRAME).map { PressPrograms.samplers(it).size })
    }

    /** What only later engines print is not in the text that a city like Boston gives to the chip. */
    @Test
    fun theLastPassHasOnlyTheWordsThatAPrintNeeds() {
        val plain = PressPrograms.FRAME
        assertEquals(listOf("A2", "B2", "I2", "J2", "FA", "FB", "pap", "pal", "cu", "dk", "tK"), PressPrograms.samplers(plain))
        assertEquals(plain, PressPrograms.frame(more = false, panes = false))
        val new = listOf("pm", "nk", "nf", "skz", "corner", "front", "lay", "side", "pq")
        fun words(text: String) = new.filter { Regex("""\b$it\b""").containsMatchIn(text.replace(Regex("//.*"), "")) }
        assertEquals(emptyList<String>(), words(plain))
        assertEquals(new - setOf("pm", "corner", "pq"), words(PressPrograms.frame(more = true, panes = false)))
        assertEquals(listOf("pm", "corner", "pq"), words(PressPrograms.frame(more = false, panes = true)))
        assertEquals(new, words(PressPrograms.frame(more = true, panes = true)))
        assertEquals(PressPrograms.samplers(plain).toSet() + "pm" + "sk", PressPrograms.samplers(PressPrograms.frame(more = true, panes = true)).toSet())
        for (text in programs) assertFalse(Regex("^#(ifdef|else|endif)", RegexOption.MULTILINE).containsMatchIn(text))
    }

    /** What Boston gives to the chip and binds there has nothing of later engines in it. */
    @Test
    fun aCityWithoutCloudsAndFrontsOfItsOwnHasSevenProgramsAndNoMore() {
        val hand = hand()
        hand.open()
        hand.printed()
        assertEquals(PressPrograms.FRAME, paper.printed)
        assertEquals(7, paper.texts().count { "void main" in it && "gl_Position" !in it })
        assertTrue(paper.texts().none { "PANES" in it || "MORE" in it || "uniform sampler2D sk" in it || "uniform sampler2D pm" in it })
        assertTrue(listOf("pm", "sk", "nk", "nf", "skz", "corner").none(paper.said::containsKey))
    }

    private val longer = PressPrograms.frame(more = true, panes = false)

    /** Most pictures of a city with fronts have none: they do not wait for the longer text, nor for the clouds. */
    @Test
    fun theFirstPictureWaitsForCloudsAndFrontsOnlyIfItHasAny() {
        val hand = hand(tick = 5_000_000, mind = Mind(hasFronts = true))
        hand.open()
        while (!hand.go()) hand.work()
        assertEquals(PressPrograms.FRAME, paper.printed)
        assertFalse(longer in paper.texts())
        assertFalse("cloud 0" in asked)
        // It comes behind the first picture, and nobody has to ask for it.
        assertTrue("nobody would go on", woken > 0)
        var tries = 0
        while (woken > 0) { woken = 0; hand.work(); check(++tries < 99) }
        assertTrue(longer in paper.texts() && "cloud 0" in asked)
        val pictures = paper.pictures
        assertTrue("ready before it is needed", hand.go(2.0))
        assertEquals(pictures + 1, paper.pictures)
        assertEquals(longer, paper.printed)
    }

    @Test
    fun aPictureWithAFrontWaitsForTheLongerText() {
        // The first of all.
        val hand = hand(tick = 5_000_000, mind = Mind(hasFronts = true))
        hand.open()
        while (!hand.go(2.0)) hand.work()
        assertEquals(1, paper.pictures)
        assertEquals(longer, paper.printed)
    }

    @Test
    fun aFrontThatIsTurnedToBeforeItsTextIsThereLeavesTheGlassAsItIs() {
        val hand = hand(tick = 5_000_000, mind = Mind(hasFronts = true))
        hand.open()
        while (!hand.go()) hand.work()
        assertFalse(hand.go(2.0))
        assertEquals("nothing is drawn", 1, paper.pictures)
        assertTrue("another hour goes on", hand.go(1.0))
        assertFalse(hand.go(2.0))
        var shows = false
        var tries = 0
        while (!shows) { shows = hand.work(); check(++tries < 99) }
        assertTrue("and is told when it can be printed", hand.go(2.0))
        assertEquals(longer, paper.printed)
    }

    @Test
    fun aLaidPageIsSevenSheetsAndWhoIsInThePicture() {
        hand().apply { open() }.printed()
        assertEquals((7 * sheet() + always + 2 * somebody).toLong(), paper.bytes)
        assertEquals(7 + 5 + 2 * 4, paper.alive)
        // Loads, numbers and grain never lie there all at once with the finished sheets.
        assertTrue("${paper.mostDrawn}", paper.mostDrawn <= 8 * sheet() + sheet() / 2 + always + 6 * 512 * 512 + 4096 * 512 + 256 * 64 + 2 * somebody)
    }

    @Test
    fun flatsAreReadFromBackToFrontAndNeverAllAtOnce() {
        val hand = hand(worker = { waiting += it })
        hand.open()
        val taken = ArrayList<String>()
        var most = 0
        while (!hand.print(0f, -1, 100, 200)) {
            now += 1_000_000_000
            hand.work()
            most = maxOf(most, waiting.size)
            waiting.removeFirstOrNull()?.let { asked.clear(); it.run(); taken += asked }
        }
        assertEquals(listOf("flat 1", "flat 2", "flat 3", "flat 4"), taken.filter { it.startsWith("flat") })
        // Two flats, two people, clouds, grain and hairs.
        assertTrue("$most", most <= 7)
        assertTrue("hairs 9" in taken)
    }

    @Test
    fun theMakingStopsAfterEveryPieceWhenTimeIsUp() {
        // Every look at this clock takes a tenth of a second: so each call does one piece, and says that there is more.
        val hand = hand(tick = 100_000_000)
        hand.open()
        var works = 0
        while (!hand.print(0f, -1, 100, 200)) {
            val draws = paper.draws
            val textures = paper.made
            woken = 0
            hand.work()
            assertTrue("nobody would go on", woken > 0)
            // The grain goes over the page in eight bands; nothing else is more than a few draws.
            assertTrue("${paper.draws - draws} draws at once", paper.draws - draws <= 8)
            assertTrue("${paper.made - textures} textures at once", paper.made - textures <= 7)
            assertTrue(++works < 500)
        }
        // At least: every plane and the printing of four flats, seven tiles, seven programs.
        assertTrue("$works pieces", works >= 4 * 5 + 7 + 7)
    }

    @Test
    fun anotherWindowIsLaidAnewAndTheOldSheetsGoFirst() {
        val hand = hand()
        hand.open()
        hand.printed()
        val before = paper.most
        hand.printed(100, 220)
        assertEquals((7 * sheet(100, 220) + always + 2 * somebody).toLong(), paper.bytes)
        assertTrue("both pages lay there at once", paper.most <= before + 9L * (sheet(100, 220) - sheet()))
        // And in the middle of the laying.
        assertFalse(hand.print(0f, 0, 100, 240))
        hand.work()
        hand.printed()
        assertEquals((7 * sheet() + always + 2 * somebody).toLong(), paper.bytes)
    }

    @Test
    fun peopleAreOnlyPrintedAgainWhenTheyMove() {
        val hand = hand()
        hand.open()
        hand.printed()
        val before = paper.draws
        hand.print(0f, 0, 100, 200)
        assertEquals(before + 1, paper.draws)
        hand.print(0f, 5, 100, 200)
        // Loads, rims and bodies of one figure, and the picture.
        assertEquals(before + 1 + 4, paper.draws)
    }

    @Test
    fun whoComesLaterDoesNotHoldUpAPicture() {
        val hand = hand(worker = { waiting += it })
        hand.open()
        while (!hand.print(0f, 0, 100, 200)) {
            hand.work()
            waiting.removeFirstOrNull()?.run()
        }
        needs = PressNeeds(listOf(0, 2), listOf(1))
        assertTrue(hand.print(0f, 0, 100, 200))
        assertFalse(hand.shows(2))
        var shows = false
        repeat(20) {
            waiting.removeFirstOrNull()?.run()
            shows = hand.work() || shows
        }
        assertTrue("a new picture is wanted now", shows)
        assertTrue(hand.shows(2))
    }

    /** A holiday must not cost a city the time to its first picture. */
    @Test
    fun whoBelongsToADayIsNotReadBeforeTheFirstPictureAndThenComesInSoftly() {
        needs = PressNeeds(listOf(0, 2), listOf(1))
        val hand = hand(mind = Mind(late = 2))
        hand.open()
        while (!hand.go()) {
            hand.work()
            assertFalse("$asked", "figure 2" in asked)
        }
        assertTrue(hand.shows(0))
        assertFalse("somebody is still to come", hand.isWhole)
        // A new picture is asked for without anybody touching the page, and it brings him.
        repeat(20) { if (hand.work()) hand.go() }
        assertEquals(1, asked.count { it == "figure 2" })
        assertTrue(hand.shows(2))
        now += 1_000_000_000
        hand.go()
        hand.go()
        assertTrue(hand.isWhole)
    }

    /** Works and prints, with somebody missing or not, until [end]; gives what every picture on the glass was made of. */
    private fun PressHand.go(hour: Double = 0.0, wish: Wish? = null, moving: Boolean = true) = print(PressMoment(hour, 0.0, moving, wish), page())

    @Test
    fun nobodyIsMissingInTheFirstPictureHoweverLittleTimeThereIs() {
        // Each look at the clock takes 5 ms, so a call of `work` lays one piece: somebody has been read, but only half of his planes lie there.
        val hand = hand(tick = 5_000_000)
        hand.open()
        while (!hand.print(0f, 0, 100, 200)) hand.work()
        assertTrue(needs.now.all(hand::shows))
        assertEquals(1, paper.pictures)
    }

    @Test
    fun anotherWeatherWaitsForItsSheetsAndThenGoesOverSoftly() {
        val hand = hand(worker = { waiting += it })
        hand.open()
        while (!hand.go()) { hand.work(); waiting.removeFirstOrNull()?.run() }
        repeat(20) { waiting.removeFirstOrNull()?.run(); hand.work() }
        hand.go()
        assertFalse(hand.hurries)
        val before = paper.bytes
        val rain = Wish(Weather.Rain, 12.0)
        // The old weather is printed on, with whom it shows, while the new one is on its way.
        now += 100_000_000
        assertTrue(hand.go(wish = rain))
        assertTrue(hand.hurries && hand.shows(0) && !hand.shows(2) && !hand.isWhole)
        assertEquals("nothing goes over yet", 0, paper.overs)
        repeat(8) { waiting.removeFirstOrNull()?.run(); hand.work() }
        assertTrue(hand.shows(2))
        now += 50_000_000
        val strengths = ArrayList<Float>()
        while (true) {
            val overs = paper.overs
            hand.go(wish = rain)
            if (paper.overs == overs) break
            strengths += paper.strength
            assertTrue(hand.hurries && !hand.isWhole)
            now += 16_000_000
        }
        assertEquals("the first picture looks like the last one", 1f, strengths.first(), 0f)
        assertTrue("$strengths", strengths.zipWithNext().all { (a, b) -> b < a } && strengths.size in 14..22 && strengths.last() < .02f)
        assertTrue(!hand.hurries && hand.isWhole)
        // Two planes of numbers more or fewer: the finished picture itself is gone.
        assertTrue("${paper.bytes - before}", paper.bytes <= before + somebody)
    }

    @Test
    fun noWeatherWaitsLongerThanItMay() {
        val hand = hand(worker = { waiting += it })
        hand.open()
        while (!hand.go()) { hand.work(); waiting.removeFirstOrNull()?.run() }
        val rain = Wish(Weather.Rain, 12.0)
        hand.go(wish = rain)
        now += 299_000_000
        hand.go(wish = rain)
        assertEquals(0, paper.overs)
        now += 2_000_000
        hand.go(wish = rain)
        assertEquals(1, paper.overs)
        assertFalse("somebody is still on his way", hand.shows(2) || hand.isWhole)
    }

    @Test
    fun withoutMotionAnotherWeatherIsThereAtOnceWhenItIsReady() {
        val hand = hand()
        hand.open()
        while (!hand.go(moving = false)) hand.work()
        val rain = Wish(Weather.Rain, 12.0)
        hand.go(wish = rain, moving = false)
        repeat(20) { hand.work() }
        hand.go(wish = rain, moving = false)
        assertEquals(0, paper.overs)
        assertTrue(hand.shows(2) && !hand.hurries && hand.isWhole)
    }

    @Test
    fun whoIsLateComesInSoftlyWhileTheHoursTurnSlowly() = late(1.001, 1.002, 1)

    @Test
    fun whoIsLateIsThereAtOnceWhenTheHoursFly() = late(1.1, 1.2, 0)

    private fun late(next: Double, after: Double, overs: Int) {
        needs = PressNeeds(listOf(0), listOf(1))
        val hand = hand(worker = { waiting += it })
        hand.open()
        while (!hand.go()) { hand.work(); waiting.removeFirstOrNull()?.run() }
        needs = PressNeeds(listOf(0, 2), listOf(1))
        hand.go(1.0)
        assertFalse("somebody is missing", hand.isWhole)
        repeat(20) { waiting.removeFirstOrNull()?.run(); hand.work() }
        assertTrue(hand.shows(2))
        hand.go(next)
        assertEquals(overs, paper.overs)
        now += 151_000_000
        hand.go(after)
        assertTrue(hand.isWhole && !hand.hurries)
    }

    @Test
    fun aFigureThatIsDroppedWhileItArrivesLeavesNothingBehind() {
        // One plane at a time: the hours go on when half of him lies there.
        val hand = hand(tick = 5_000_000)
        hand.open()
        while (!hand.print(0f, 0, 100, 200)) hand.work()
        repeat(200) { hand.work() }
        val before = paper.bytes
        needs = PressNeeds(listOf(0), listOf(1, 2))
        hand.print(0f, 0, 100, 200)
        var tries = 0
        while (paper.bytes == before) { hand.work(); check(++tries < 99) }
        assertTrue("${paper.bytes - before}", paper.bytes < before + somebody)
        needs = PressNeeds(listOf(0), listOf(1))
        hand.print(0f, 0, 100, 200)
        repeat(20) { hand.work() }
        assertFalse(hand.shows(2))
        assertEquals(before, paper.bytes)
    }

    @Test
    fun aFaultOfTheChipComesOutOfTheMaking() {
        val hand = hand()
        hand.open()
        paper.fault = 0x505
        assertThrows(ChipRefused::class.java) { hand.printed() }
    }

    @Test
    fun whatIsReadBackComesWhenTheChipIsReadyAndLeavesNothingBehind() {
        val hand = hand()
        hand.open()
        hand.printed()
        paper.isDone = false
        val reading = hand.chip.read(100, 200)
        assertFalse(hand.chip.isThere(reading))
        paper.isDone = true
        assertTrue(hand.chip.isThere(reading))
        assertEquals(sheet(), hand.chip.taken(reading)!!.remaining())
        assertEquals(0, paper.left)
    }

    @Test
    fun aLateSheetThatIsBrokenIsLeftOut() {
        planes.missing = 0
        val hand = hand()
        hand.open()
        hand.printed()
        hand.print(1f, 0, 100, 200)
        assertEquals(1, asked.count { it == "figure 0" })
        assertEquals((7 * sheet() + always + somebody).toLong(), paper.bytes)
    }

    @Test
    fun whatTheCityCannotBeWithoutComesOutAsItWasThrown() {
        for ((thrown, seen) in listOf(PackRefused(Refusal.Checksum, "x") to PackRefused::class.java, IOException("x") to IOException::class.java, IllegalStateException("x") to ChipRefused::class.java)) {
            planes.broken = 3 to thrown
            assertThrows(seen) { hand().apply { open() }.printed() }
        }
    }

    @Test
    fun whenMemoryIsShortWhoIsNotInThePictureGoes() {
        val hand = hand()
        hand.open()
        hand.printed()
        hand.spare()
        assertEquals((7 * sheet() + always + somebody).toLong(), paper.bytes)
        assertTrue(hand.print(0f, 0, 100, 200))
        hand.printed()
        assertEquals((7 * sheet() + always + somebody).toLong(), paper.bytes)
    }

    @Test
    fun thePaletteGoesToTheChipOnlyWhenItIsAnother() {
        val hand = hand()
        hand.open()
        hand.printed()
        val before = paper.refills
        hand.print(0f, 1, 100, 200)
        assertEquals(before, paper.refills)
        turn = 1
        hand.print(0f, 1, 100, 200)
        assertEquals(before + 1, paper.refills)
    }

    @Test
    fun theReckonedTilesAreThoseOfTheKit() {
        // Checksums of `values.json`, engine.stock: golden prints of the kit.
        val sums = PressStock.reckoned().mapValues { (_, it) -> it.bytes.fold(-2128831035) { h, v -> (h xor (v.toInt() and 255)) * 16777619 }.toUInt() }
        assertEquals(mapOf("tS" to 3874753858u, "tK" to 3754622758u, "tF" to 2939957321u), sums - "tQ")
    }
}
