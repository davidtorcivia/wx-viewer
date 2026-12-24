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
        PressPrograms.WHOLE, PressPrograms.FLAT, PressPrograms.FOLK, PressPrograms.LOADS, PressPrograms.NUMBERS, PressPrograms.GRAIN, PressPrograms.PAPER, PressPrograms.FIGURE, PressPrograms.FRAME,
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

        override fun close() = Unit
    }

    private val planes = Planes()
    private val stock = object : PressStock {
        override fun grain() = PressPrograms.samplers(PressPrograms.GRAIN).filter { it.length == 2 }.associateWith { Grey(512, if (it == "tS") 4096 else 512, ByteArray(512 * if (it == "tS") 4096 else 512)) }.also { asked += "grain" }
        override fun clouds() = listOf("cu", "dk").associateWith { Grey(8, 8, ByteArray(64)) }.also { asked += "clouds" }
        override fun hairs(seed: Int) = Grey(8, 8, ByteArray(64)).also { asked += "hairs $seed" }
    }

    private var needs = PressNeeds(listOf(0), listOf(1))
    private var turn = 0
    private val mind = object : PressMind {
        private fun box() = floatArrayOf(0f, 0f, 20f, 15f)
        override val city = PressCity(
            "test", 9, FloatArray(PressCity.GRAIN_ROWS * 4 * 4), FloatArray(3), List(4) { PressFlat(it + 1, "f$it", box(), 0f, 0f, IntArray(64)) }, List(3) { PressFigure("p$it", box(), 2, 1, 2, IntArray(64)) },
        )
        private val palette = FloatArray(PressFrame.PALETTE_WIDTH * PressFrame.PALETTE_HEIGHT * 4)
        override fun needs(moment: PressMoment) = needs
        override fun frame(moment: PressMoment, page: PressPage): PressFrame {
            val v = FloatArray(4)
            return PressFrame(
                palette, turn, needs.now.map { FigureAt(it, moment.step.toFloat(), 0f, 1, 1, false, 0f) }, v, v, v, v, v, v, v, v, v, v, FloatArray(3), 0, v, v, FloatArray(68), 0, v, v, v, 0, v,
                v, v, v, v, v, v, v, v, v, v, v, WordInk.Pale, WordInk.Pale, false, false,
            )
        }
    }

    private fun page(w: Int = 100, h: Int = 200) = PressPage(PressLay(w, h, 0f, 0f, 2f, 1f), null, null, null, null)

    private fun hand(tick: Long = 0, worker: Executor = Executor { it.run() }) = PressHand(mind, planes, stock, { w, h -> page(w, h) }, worker, { now += tick; now }) { woken++ }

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
    private val always = 1 + 256 * 24 * 16 + 512 * 512 + 2 * 64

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
        // At least: every plane and the printing of four flats, seven tiles, six programs.
        assertTrue("$works pieces", works >= 4 * 5 + 7 + 6)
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
