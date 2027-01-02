package zone.disinfo.wx.sheet.press

import java.util.concurrent.Executor
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.print.Moves
import zone.disinfo.wx.sheet.SheetDress
import zone.disinfo.wx.sheet.SheetPlace

/** The dress of a day over a land: who is there, what moves, when it is read, and that without it nothing is other than it was. The numbers are those of the web press for the same land and dress. */
class SheetRobeTest {
    private val day = """{"kind":"dress","need":[],"land":"sample","day":"fourth","version":1,"over":{"id":"sample","version":1,"sha256":"sha"},"months":[7],"quiet":[16.5,2],"stay":["snowbank"],"gone":[],"company":[
        {"id":"fourth.shell","who":"fourth.shell","step":0,"tint":0,"turns":[{"part":13,"at":[300,200,40,40],"beats":5},{"part":14,"at":[290,190,60,60],"beats":2},{"beats":10},{"part":13,"at":[300,210,40,40],"beats":7}],
         "rest":[3,40],"seed":7,"still":1,"when":[{"hours":[21,23.5],"rain":0.1}]},
        {"id":"fourth.glow","who":"fourth.glow","part":14,"at":[100,600,60,60],"step":1,"tint":0,"when":[{"of":"fourth.shell"}]},
        {"id":"fourth.man","who":"woman","part":13,"at":[200,500,40,60],"step":2,"when":[{"hours":[14,16]}]},
        {"id":"fourth.kid","who":"fourth.kid","part":13,"at":[240,520,30,40],"step":2,"frame":"tall","when":[{"hours":[10,22],"unless":"fourth.man"}]},
        {"id":"fourth.dark","who":"snowbank","when":[{"hours":[3,6]}]}],
        "shadows":[{"id":"fourth.shade","part":15,"at":[190,550,60,20],"ink":[0.5,0.5,0.6],"sun":[5,90],"of":"fourth.man"}]}"""

    private fun dress(version: Int = 2, change: JSONObject.() -> Unit = {}): ByteArray = SheetKit().apply {
        picture(20, 20, 0xff4020ff.toInt()) // 13, behind the thirteen of the land
        picture(30, 30, 0xffe080ff.toInt()) // 14
        picture(30, 10, 0xffffffff.toInt()) // 15: a mask
    }.file(JSONObject(day), version, change)

    private fun worn(file: ByteArray = dress(), land: ByteArray = SheetKit.sample()): SheetFile = SheetKit.open(land).also { it.wear(SheetDress("") { file }); assertTrue(it.dressed()) }

    private val short = SheetPlace(-20f, 9f, 515f, 731f, SheetKit.PLACE.words, 740f)

    @Test
    fun whatMovesShowsTheSameDrawingAsTheWebPress() {
        val shell = checkNotNull(checkNotNull(worn().robe).company[0].turns)
        fun row(from: Long, many: Int) = (from until from + many).joinToString("") { b -> shell.at(b)?.let { s -> shell.all.indexOfFirst { it.sheet === s }.toString() } ?: "." }
        fun gap(n: Int) = ".".repeat(n)
        val one = "0000011" + gap(10) + "3333333"
        assertEquals("11" + gap(10) + "3333333" + listOf(42, 74, 28, 23).joinToString("") { gap(it) + one } + gap(18), row(0, 300))
        assertEquals(gap(63) + one + gap(15) + one + gap(66) + "0000011.", row(100_000, 200))
        assertEquals("the marked moment", 290f, checkNotNull(shell.at(0)).at[0], 0f)
    }

    /** From each half hour on at which it changes. */
    private fun who(pack: SheetFile, place: SheetPlace, dress: Boolean): List<String> {
        val all = (0 until 48).map { q -> q / 2.0 to pack.mix(hour(clock = q / 2.0, white = .5).copy(dress = dress), place).wants().values.map { it.id }.sorted().joinToString(" ") }
        return all.filterIndexed { i, (_, w) -> i == 0 || all[i - 1].second != w }.map { (c, w) -> "$c: $w" }
    }

    @Test
    fun whoIsThereIsWhoTheWebPressSays() {
        val pack = worn()
        assertEquals(
            listOf(
                "0.0: snowbank", "3.0: fourth.dark", "6.5: snowbank", "9.0: snowbank woman", "10.0: fourth.kid snowbank woman", "14.0: fourth.man snowbank", "16.5: fourth.kid snowbank", "21.0: fourth.glow fourth.kid fourth.shell snowbank",
                "22.5: fourth.glow fourth.shell snowbank",
            ),
            who(pack, SheetKit.PLACE, true),
        )
        assertEquals(listOf("0.0: snowbank", "3.0: fourth.dark", "6.5: snowbank", "9.0: snowbank woman", "14.0: fourth.man snowbank", "16.5: snowbank", "21.0: fourth.glow fourth.shell snowbank"), who(pack, short, true))
        assertEquals("gone is gone all day", listOf("0.0: ", "3.0: fourth.dark", "6.5: "), who(worn(dress { put("gone", JSONArray(listOf("snowbank"))) }), short, true).take(3))
    }

    @Test
    fun anHourThatIsNotKeptIsThatOfTheLand() {
        val bare = SheetKit.open(SheetKit.sample())
        val pack = worn()
        assertEquals(listOf("0.0: snowbank", "9.0: snowbank woman", "17.5: snowbank"), who(bare, SheetKit.PLACE, false))
        assertEquals(who(bare, SheetKit.PLACE, false), who(pack, SheetKit.PLACE, false))
        assertEquals("a yes without a dress is none", who(bare, SheetKit.PLACE, false), who(bare, SheetKit.PLACE, true))
        for (h in listOf(hour(clock = 15.0), hour(clock = 21.5, sun = -12.0, white = .4), hour(clock = 15.0, storm = .5, rain = .8, cloud = 1.0))) {
            val was = bare.still(h, SheetKit.PLACE, 103, 188).dots
            assertArrayEquals(was, pack.still(h, SheetKit.PLACE, 103, 188).dots)
            assertArrayEquals(was, bare.still(h.copy(dress = true), SheetKit.PLACE, 103, 188).dots)
        }
    }

    @Test
    fun aKeptHourIsPrintedWithItsCompanyAndShadows() {
        val pack = worn()
        fun dot(h: SheetHour, x: Int, y: Int) = SheetKit.colour(pack.still(h.copy(dress = true), SheetKit.PLACE, 412, 752).dots[y * 412 + x])
        // The still drawing of the shell stands in the sky in its own ink, also by night.
        assertEquals("ffe080", dot(hour(clock = 21.5, sun = -12.0), 320, 220))
        assertEquals("ffe080", dot(hour(clock = 21.5, sun = -12.0), 130, 630))
        val man = hour(clock = 15.0)
        assertEquals("ff4020", dot(man, 220, 530))
        assertEquals(1, pack.mix(man.copy(dress = true), SheetKit.PLACE).shadows { it == "fourth.man" }.size)
        assertEquals(0, pack.mix(man, SheetKit.PLACE).shadows { it == "fourth.man" }.size)
        assertTrue(dot(man, 245, 565) != dot(hour(clock = 12.0), 245, 565))
    }

    /* ------------------------------------------------------------ refusals */

    private fun refused(what: String, file: ByteArray, vararg why: Refusal, land: ByteArray = SheetKit.sample()) {
        val pack = SheetKit.open(land).also { it.wear(SheetDress("") { file }) }
        try {
            pack.dressed()
            fail("$what was worn")
        } catch (e: PackRefused) {
            assertTrue("$what: ${e.message}", e.why in why)
        }
        // And the land goes on, and nobody asks a second time.
        assertFalse(pack.dressed())
        assertEquals(listOf("0.0: snowbank", "9.0: snowbank woman", "17.5: snowbank"), who(pack, SheetKit.PLACE, true))
    }

    private fun JSONObject.guest(i: Int) = getJSONArray("company").getJSONObject(i)
    private fun JSONObject.turn(i: Int) = guest(0).getJSONArray("turns").getJSONObject(i)

    @Test
    fun aForeignABrokenAndANewerDressAreRefused() {
        refused("one for another file", dress { getJSONObject("over").put("sha256", "other") }, Refusal.Checksum)
        refused("one for another land", dress { getJSONObject("over").put("id", "maine") }, Refusal.Checksum)
        refused("one for nobody", dress { remove("over") }, Refusal.Table)
        refused("a land", SheetKit.sample(), Refusal.Table)
        refused("nothing", ByteArray(0), Refusal.Short)
        refused("half of it", dress().let { it.copyOf(it.size / 2) }, Refusal.Length, Refusal.Table)
        refused("other letters", dress().also { it[0] = 0 }, Refusal.Magic)
        refused("a later one", dress(version = 3), Refusal.Newer)
        refused("one that needs more", dress { put("need", JSONArray(listOf("kites"))) }, Refusal.Newer)
        refused("a heavy one", dress() + ByteArray(120_000), Refusal.Big)
        try {
            SheetKit.open(dress())
            fail("a dress is no land")
        } catch (e: PackRefused) {
            assertEquals(Refusal.Table, e.why)
        }
    }

    @Test
    fun everyNumberOfADressHasItsBounds() {
        val wrong: Map<String, JSONObject.() -> Unit> = mapOf(
            "no months" to { remove("months") }, "month 13" to { put("months", JSONArray(listOf(13))) }, "a quiet of one hour" to { put("quiet", JSONArray(listOf(3))) }, "an hour 25" to { put("quiet", JSONArray(listOf(20, 25))) },
            "a stay that is a number" to { put("stay", JSONArray(listOf(3))) }, "a day with a stop" to { put("day", "the.fourth") }, "a name of the land" to { guest(2).put("id", "woman") }, "a name twice" to { guest(2).put("id", "fourth.kid") },
            "cuts" to { guest(2).put("cut", 1) }, "step 4" to { guest(1).put("step", 4) }, "a part that is not there" to { guest(1).put("part", 16) }, "a part that is no picture" to { guest(1).put("part", 11) },
            "somebody of the land" to { guest(3).put("when", JSONArray(listOf(JSONObject().put("unless", "snowbank")))) }, "no drawing" to { guest(0).put("turns", JSONArray()) }, "no beat" to { turn(0).put("beats", 0) },
            "half a beat" to { turn(0).put("beats", 1.5) }, "a drawing without a place" to { turn(0).remove("at") }, "a pause that ends before it begins" to { guest(0).put("rest", JSONArray(listOf(9, 3))) }, "half a pause" to { guest(0).put("rest", JSONArray(listOf(1.5, 3))) },
            "a still that is not there" to { guest(0).put("still", 4) }, "a seed below nothing" to { guest(0).put("seed", -1) }, "a shadow of the land's" to { getJSONArray("shadows").getJSONObject(0).put("of", "woman") },
            // Three of the land and five of the dress are there already.
            "too many" to { repeat(57) { getJSONArray("company").put(JSONObject().put("id", "fourth.x$it").put("who", "x$it")) } },
        )
        for ((what, change) in wrong) refused(what, dress(change = change), Refusal.Table)
    }

    /** Whoever cannot be there on that day, and the twin for the other framing, take nobody's place among the 64. */
    @Test
    fun onlyThoseWhoCanMeetAreCounted() {
        fun more(many: Int, frame: String?): JSONObject.() -> Unit = { repeat(many) { getJSONArray("company").put(JSONObject().put("id", "fourth.x$it$frame").put("who", "x$it").put("frame", frame)) } }
        worn(dress(change = more(56, null)))
        worn(dress { more(28, "tall")(); more(31, "short")() })
        val winter: JSONObject.() -> Unit = { getJSONArray("company").getJSONObject(1).put("when", JSONArray(listOf(JSONObject().put("months", JSONArray(listOf(1, 2)))))) }
        worn(dress(change = more(57, null)), SheetKit.sample(change = winter))
        refused("one more", dress(change = more(58, null)), Refusal.Table, land = SheetKit.sample(change = winter))
        worn(dress { more(57, null)(); put("gone", JSONArray(listOf("snowbank"))) })
    }

    /* ------------------------------------------------------------ the living press */

    private class Reader : Executor {
        val jobs = ArrayDeque<Runnable>()
        override fun execute(job: Runnable) = jobs.addLast(job)
        fun all() { while (jobs.isNotEmpty()) jobs.removeFirst().run() }
    }

    private class Stage(file: ByteArray, pictures: SheetPictures = SheetKit.pictures, val hours: (Float) -> SheetHour) {
        var asked = 0
        val refused = ArrayList<Refusal>()
        val reader = Reader()
        val file = SheetReader.open(SheetKit.sample(), "sha", pictures).also { it.wear(SheetDress("", { no -> refused += no.why }) { asked++; file }) }
        val press = SheetPress(this.file, { hours(it) }, { _, _ -> SheetKit.PLACE }, reader, {}).also { it.open() }

        fun work(times: Int = 60): Boolean = (0 until times).map { reader.all(); press.work() }.any { it }
        fun at(hour: Float, t: Double = SheetWind.TM) = press.printAt(hour, t, 206, 376)
    }

    private fun SheetPaper.laid(): List<List<Float>> = draws.filter { it.isOnGlass && it.fragment == SheetShaders.LAY_F }.map { (it.said.getValue("at") as FloatArray).toList() }

    private val shell = listOf(290f, 190f, 60f, 60f)
    private val glow = listOf(100f, 600f, 60f, 60f)
    private val kid = listOf(240f, 520f, 30f, 40f)
    private val woman = listOf(200f, 500f, 40f, 60f)

    @Test
    fun theDressIsReadAfterTheFirstPictureAndWornWhenAllOfItIsThere() = SheetPaper().use { paper ->
        val s = Stage(dress()) { hour(clock = it.toDouble(), sun = if (it > 20) -12.0 else 60.0).copy(dress = it > 20) }
        // By day nobody asks for it.
        while (!s.at(12f)) s.work(1)
        s.work()
        s.at(12f)
        assertEquals(0, s.asked)
        assertEquals(listOf(woman), paper.laid().takeLast(1))
        assertEquals(Moves.Nothing, s.press.moves)
        // In the evening the picture stands first as on any day, and there is never a part of it alone.
        val seen = ArrayList<Int>()
        for (i in 0 until 200) {
            paper.forget()
            if (s.at(21.5f)) seen += paper.laid().size
            s.reader.jobs.removeFirstOrNull()?.run()
            s.press.work()
        }
        assertEquals(1, s.asked)
        assertEquals(listOf(0, 3), seen.distinct())
        assertEquals(listOf(shell, glow, kid), paper.laid())
        assertEquals("it moves, though nothing falls", Moves.Steps, s.press.moves)
        // Two beats on the shell is out, its glow stands; back by day all is as it was.
        paper.forget()
        assertTrue(s.at(21.5f, 10 + 2 / 15.0))
        assertEquals(listOf(glow, kid), paper.laid())
        paper.forget()
        assertTrue(s.at(12f))
        assertEquals(listOf(woman), paper.laid())
        assertEquals(Moves.Nothing, s.press.moves)
    }

    /** A page that opens in the evening of the day waits no longer for its first picture. */
    @Test
    fun theFirstPictureNeverWaitsForADress() = SheetPaper().use { paper ->
        val s = Stage(dress()) { hour(clock = 21.5, sun = -12.0).copy(dress = true) }
        while (!s.at(21.5f)) {
            assertEquals(0, s.asked)
            s.work(1)
        }
        assertEquals(emptyList<Any>(), paper.laid())
        repeat(30) { s.work(1); s.at(21.5f) }
        paper.forget()
        s.at(21.5f)
        assertEquals(listOf(shell, glow, kid), paper.laid())
    }

    @Test
    fun aDressThatCannotBeWornSpoilsNoLand() {
        for (file in listOf(dress { getJSONObject("over").put("sha256", "other") }, dress { getJSONArray("parts").getJSONObject(1).put("w", 31) })) SheetPaper().use { paper ->
            val s = Stage(file) { hour(clock = it.toDouble(), sun = 50.0).copy(dress = it > 20) }
            while (!s.at(21.5f)) s.work(1)
            repeat(40) { s.work(1); s.at(21.5f) }
            assertEquals(1, s.asked)
            assertEquals(1, s.refused.size)
            paper.forget()
            assertTrue(s.at(12f))
            s.work()
            assertTrue(s.at(12f))
            assertEquals(listOf(woman), paper.laid().takeLast(1))
        }
    }

    /** What reads the pictures says what was wrong, or what it was short of. [spoil] gives no picture, or throws. */
    private fun spoilt(reads: ArrayList<Int>, spoil: () -> Dots?) = object : SheetPictures {
        override fun read(file: ByteArray, part: Int, shrink: Int): Dots? {
            reads += part
            return if (part >= LAND) spoil() else SheetKit.pictures.read(file, part, shrink)
        }
    }

    /** It lasts until the next hour is asked for, if nobody thinks of it: read, refused, asked for again, and the glass prints without end. */
    @Test
    fun aPictureThatCannotBeReadIsAskedForOnce() {
        for ((why, spoil) in listOf<Pair<Refusal, () -> Dots?>>(Refusal.Damaged to { null }, Refusal.Big to { throw OutOfMemoryError("no room") })) SheetPaper().use { paper ->
            val reads = ArrayList<Int>()
            val s = Stage(dress(), spoilt(reads, spoil)) { hour(clock = 21.5, sun = -12.0).copy(dress = true) }
            while (!s.at(21.5f)) s.work(1)
            repeat(40) { s.work(1); s.at(21.5f) }
            assertEquals("it is refused once, for what it was", listOf(why), s.refused)
            val asked = reads.size
            assertTrue("each was read no more than once: ${reads.filter { it >= LAND }}", reads.filter { it >= LAND }.let { it.isNotEmpty() && it.distinct().size == it.size })
            paper.forget()
            s.at(21.5f)
            assertFalse("there is nothing left to do", s.work())
            assertEquals(asked, reads.size)
            assertEquals("the land stands as on any day", emptyList<Any>(), paper.laid())
        }
    }

    @Test
    fun aDayMayHaveANumber() {
        assertEquals("hanukkah1", checkNotNull(worn(dress { put("day", "hanukkah1") }).robe).day)
        refused("a day with a sign", dress { put("day", "new-year") }, Refusal.Table)
        refused("a day in capitals", dress { put("day", "Fourth") }, Refusal.Table)
    }

    private companion object {
        /** So many parts has the land; those of the dress are numbered on behind them. */
        const val LAND = 13
    }
}
