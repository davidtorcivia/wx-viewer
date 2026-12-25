package zone.disinfo.wx.sheet.press

import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.print.Moves
import zone.disinfo.wx.sheet.SheetPlace

/** The living press on a chip of paper, which refuses every call that a real one would print wrong. */
class SheetPressTest {
    /** Whoever reads for the press does it only when somebody lets it. */
    private class Reader : Executor {
        val jobs = ArrayDeque<Runnable>()
        override fun execute(job: Runnable) = jobs.addLast(job)
        fun all() { while (jobs.isNotEmpty()) jobs.removeFirst().run() }
    }

    private class Stage(file: ByteArray = SheetKit.sample(), val hours: (Float) -> SheetHour = { hour(clock = it.toDouble()) }) {
        val reader = Reader()
        var place: SheetPlace? = SheetKit.PLACE
        val file = SheetKit.open(file)
        val press = SheetPress(this.file, { hours(it) }, { _, _ -> place }, reader, {})

        fun work(): Boolean {
            var isNew = false
            repeat(60) {
                reader.all()
                isNew = press.work() || isNew
            }
            return isNew
        }

        /** As the loop does it: until there is a picture. */
        fun print(hour: Float, step: Double = 0.0) {
            if (press.printBetween(hour, step, W, H)) return
            work()
            assertTrue("no picture of $hour", press.printBetween(hour, step, W, H))
        }
    }

    private companion object {
        const val W = 206
        const val H = 376
    }

    private fun SheetPaper.count(fragment: String, vararg said: Pair<String, Any>) = draws.count { d -> d.isOnGlass && d.fragment == fragment && said.all { d.said[it.first] == it.second } }

    @Test
    fun theFirstPictureIsWhole() = SheetPaper().use { paper ->
        val s = Stage()
        s.press.open()
        assertFalse(s.press.printBetween(12f, 0.0, W, H))
        assertTrue(paper.draws.isEmpty())
        assertTrue(s.work())
        assertTrue(s.press.printBetween(12f, 0.0, W, H))
        // The land and the woman; nothing falls, so nothing moves.
        assertEquals(1, paper.count(SheetShaders.LAND_F))
        assertEquals(1, paper.count(SheetShaders.LAY_F))
        assertEquals(0, paper.count(SheetShaders.RAIN_F))
        assertEquals(Moves.Nothing, s.press.moves)
        assertEquals(0, s.press.sort)
        assertFalse(s.press.hurries)
    }

    @Test
    fun twoLandsWithATreeEachAreMixedOfFive() = SheetPaper().use { paper ->
        val s = Stage(SheetKit.twoTrees(), hours = { hour(white = .4) })
        s.press.open()
        s.print(12f)
        val mix = paper.draws.single { it.fragment == SheetShaders.MIX_F }
        assertEquals(1, mix.said["pair"])
        assertEquals(0, mix.said["bare"])
        // Whoever reads the letters' ground later does not wait.
        s.work()
        assertEquals(SheetKit.open(SheetKit.twoTrees()).table.lights.map { it.plate }.toSet() + 6, s.file.smalls.keys)
    }

    @Test
    fun theLandIsMixedOnlyWhenTheHourMoves() = SheetPaper().use { paper ->
        val s = Stage(hours = { hour(clock = it.toDouble(), rain = .8, cloud = 1.0) })
        s.press.open()
        s.print(12f)
        s.work()
        s.press.printBetween(12f, 1.0, W, H)
        paper.forget()
        for (i in 0..20) s.print(12f, 1 + i * .23)
        assertEquals(0, paper.draws.count { !it.isOnGlass })
        assertEquals(21, paper.count(SheetShaders.LAND_F))
        assertEquals(Moves.Lives, s.press.moves)
        s.print(12.1f, 6.0)
        assertEquals(1, paper.draws.count { it.fragment == SheetShaders.MIX_F })
    }

    /** Rain never stands still while the clock runs, and no pause makes it jump. */
    @Test
    fun theClockGoesOnlyWithTheSteps() = SheetPaper().use { paper ->
        val s = Stage(hours = { hour(rain = .8, cloud = 1.0) })
        s.press.open()
        s.print(12f, -1.0)
        fun at(step: Double): Float {
            paper.forget()
            s.print(12f, step)
            return paper.draws.last { it.fragment == SheetShaders.RAIN_F }.said.getValue("t") as Float
        }
        assertEquals(10f, at(-1.0), 0f)
        assertEquals(10f, at(100.0), 0f)
        assertEquals(10 + 1 / 7f, at(101.0), 1e-5f)
        // The steps begin again after 16384.
        assertEquals(10.25f + 1 / 7f, at(16383.0), 1e-5f)
        assertEquals(10.25f + 2.5f / 7, at(.5), 1e-5f)
        // Nothing may move: the marked moment.
        assertEquals(10f, at(-1.0), 0f)
        assertEquals(10f, at(5.0), 0f)
    }

    @Test
    fun aStormBringsItsCutsInOrder() = SheetPaper().use { paper ->
        val s = Stage(hours = { hour(clock = it.toDouble(), storm = 1.0, rain = .9, cloud = 1.0) })
        s.press.open()
        s.print(12f, 0.0)
        val on = paper.draws.filter { it.isOnGlass }
        val cuts = on.filter { it.fragment == SheetShaders.CUT_F }
        assertEquals(listOf(2, 0, 0), cuts.map { it.said["mode"] })
        assertEquals(SheetShaders.LEAF_V, cuts.last().vertex)
        val rain = on.filter { it.fragment == SheetShaders.RAIN_F }
        assertEquals(listOf(0, 1, 2, 1, 1), rain.map { it.said["act"] })
        // The far rain falls behind the cuts, the near before all of them.
        assertTrue(on.indexOf(rain[1]) < on.indexOf(cuts[0]) && on.indexOf(rain.last()) > on.indexOf(cuts.last()))
        // What the ground answers lies on the wet yard, and under whatever stands on it.
        assertEquals(70, rain[0].count)
        assertEquals(2f, cuts[0].said["near"])
        assertEquals(1 + 4 + 8, s.press.sort)
    }

    /** What stands nearest never fades and never changes between two beats. */
    @Test
    fun theNearestThingsTurnOnABeat() = SheetPaper().use { paper ->
        val s = Stage(hours = { hour(clock = 12.0, storm = it / 100.0, rain = .8, cloud = 1.0) })
        s.press.open()
        s.print(20f, 0.0)
        s.work()
        s.print(40f, .01)
        val seen = ArrayList<Pair<Float, Any?>>()
        for (i in 1..60) {
            paper.forget()
            s.print(20f + i, i * .23)
            seen += paper.draws.first { it.fragment == SheetShaders.RAIN_F }.said.let { (it.getValue("t") as Float) to it["near"] }
        }
        assertEquals(listOf(0f, 1f, 2f), seen.map { it.second }.distinct())
        for ((a, b) in seen.zipWithNext()) if (a.second != b.second) assertTrue(((b.first - 10) * 15 + .001).toInt() > ((a.first - 10) * 15 + .001).toInt())
    }

    /** Under the finger there is always a picture, if only of small plates, and what lies on the chip stays within its room. */
    @Test
    fun theWholeDayFitsAndNothingIsLeftBehind() = SheetPaper().use { paper ->
        val s = Stage(hours = { h -> hour(sun = 60 - kotlin.math.abs(12.0 - h % 24) * 8, clock = h % 24.0, cloud = if (h % 24 in 13f..20f) .7 else 0.0, storm = ((h % 24 - 15.0).coerceIn(0.0, 1.0)), rain = if (h % 24 in 15f..18f) .8 else 0.0, white = if (h > 30) .5 else 0.0) })
        s.press.open()
        s.print(6f)
        for (i in 0..480) {
            s.reader.all()
            s.press.work()
            s.print(6 + i / 10f, i.toDouble())
        }
        assertTrue("${paper.most}", paper.most < 70_000_000)
        val before = paper.alive
        s.press.spare()
        s.print(54.1f, 500.0)
        s.work()
        s.print(54.1f, 501.0)
        assertTrue("$before textures, ${paper.alive} after", paper.alive < before)
    }

    @Test
    fun aWindowOfAnotherSizeIsAnotherPicture() = SheetPaper().use { paper ->
        val s = Stage()
        s.press.open()
        s.place = null
        assertFalse(s.press.printBetween(12f, 0.0, W, H))
        s.place = SheetKit.PLACE
        s.print(12f)
        s.place = SheetPlace(-20f, 9f, 515f, 731f, SheetKit.PLACE.words, 740f)
        s.print(12f)
        assertEquals(listOf(-20f, 9f, 1 / 515f, 1 / 731f), (paper.draws.last { it.fragment == SheetShaders.LAND_F }.said["view"] as FloatArray).toList())
        val alive = paper.alive
        assertTrue(s.press.printBetween(12f, 1.0, 180, 256))
        assertEquals("the old land is let go", alive, paper.alive)
    }

    /** A part is measured when the pack is opened but read much later: what is wrong with it comes out of the next work. */
    @Test
    fun aBrokenPartComesOutOfTheWork() = SheetPaper().use {
        val s = Stage(SheetKit.sample { getJSONArray("parts").getJSONObject(0).put("w", 139) })
        s.press.open()
        assertFalse(s.press.printBetween(12f, 0.0, W, H))
        try {
            s.work()
            fail("nobody said it")
        } catch (e: PackRefused) {
            assertEquals(Refusal.Damaged, e.why)
        }
    }

    @Test
    fun aLandWithoutCutsPaysNothingForThem() = SheetPaper().use { paper ->
        val s = Stage(SheetKit.sample { getJSONArray("lights").getJSONObject(4).remove("cuts") }, hours = { hour(storm = 1.0, rain = .9, cloud = 1.0) })
        s.press.open()
        s.print(12f)
        assertEquals(0, paper.corners - 2)
        assertEquals(0, paper.count(SheetShaders.CUT_F))
    }
}
