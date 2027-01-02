package zone.disinfo.wx.ui.city

import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.PackKit
import zone.disinfo.wx.city.press.CameraScene
import zone.disinfo.wx.city.press.CityAim
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.city.press.Company
import zone.disinfo.wx.city.press.DayLight
import zone.disinfo.wx.city.press.HourSky
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.city.press.PageLayout
import zone.disinfo.wx.city.press.Placed
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.sheet.NumberSeat
import zone.disinfo.wx.sheet.SceneInks

/** A page that lies open moves nothing, whatever is said on it. */
class PageRoomTest {
    private val numeral = Numeral(File("src/main/assets/page/digits.json").readText())
    private val composed = WordDays.all.map { it.story.stops }
    private val thrown = List(600) { WordDays.chance(it).story.stops }
    private val glasses = listOf(360 to 640, 360 to 780, 384 to 832, 393 to 851, 412 to 725, 412 to 892, 430 to 932, 600 to 960, 820 to 1180, 892 to 412, 1180 to 820)
    private val types = listOf(1f, 1.15f, 1.3f, 1.5f, 1.8f, 2f)

    private fun PageRoom.lies(glass: Pair<Int, Int>, type: Float, stops: List<PageStop>, top: Float = 32f) =
        measure(glass.first.toFloat(), glass.second.toFloat(), top, 24f, type, 2.625f, stops, numeral)

    private fun room() = PageRoom(Texturina.ruler)

    private fun hour(headline: List<String>, line: String?, number: Int? = 59) = PageHour(0, 0, "Now", 14, null, null, headline, line, number, "", emptyList(), "")

    /** An answer every few minutes for two hours and more: other rows, other numbers, rain and no rain. */
    @Test
    fun nothingMovesWhileForecastsComeAndGo() {
        for (glass in glasses) for (type in types) {
            val room = room()
            val first = room.lies(glass, type, composed[0])
            var last = first
            for (stops in composed + thrown.take(60)) {
                val now = room.lies(glass, type, stops)
                for (beam in listOf(false, true)) {
                    val a = first.lie(beam)
                    val b = now.lie(beam)
                    assertEquals("$glass $type: the foot", a.foot, b.foot, 0f)
                    assertEquals("$glass $type: the strip", listOf(a.strip, a.reel, a.short, a.rows, a.letters), listOf(b.strip, b.reel, b.short, b.rows, b.letters))
                    assertEquals("$glass $type: where the number hangs under the words", a.words, b.words, 0f)
                }
                // Only a number that is wider than all before it gets more, and exactly as much as it needs.
                val widest = maxOf(last.widest, stops.mapNotNull { it.number }.maxOfOrNull(numeral::width) ?: 0f)
                assertEquals("$glass $type: the room for the number", widest, now.widest, 0f)
                if (widest == last.widest) assertSame("the press hears of nothing", last, now)
                last = now
            }
        }
    }

    /** At the plain size of type a page lies as it always did. */
    @Test
    fun theUsualRoomIsThatOfTheWordsThatCome() {
        for (glass in glasses) for (beam in listOf(false, true)) {
            val (w, h) = glass
            val before = PageLie.fit(w.toFloat(), h.toFloat(), 32f, 24f, 1f, beam, composed[0], Texturina.ruler)
            assertEquals("$glass", before, room().lies(glass, 1f, composed[0]).lie(beam))
        }
    }

    /** Every word has its place over the number, and in letters that are not much smaller. */
    @Test
    fun everyStopIsSaidInTheRoomThereIs() {
        var smaller = 0
        var all = 0
        for (glass in glasses) for (type in types) {
            val room = room()
            val lie = composed.map { room.lies(glass, type, it) }.last().lie(true)
            for (stop in composed.flatten()) for (isBoth in listOf(false, true)) {
                val said = room.said(lie, stop, isBoth)
                val rows = stop.headline.sumOf { PageLie.rowsOf(PageLie.glued(it), lie.room - 2 * lie.left) { t -> Texturina.ruler.width(t, said.lie.leadSize, Face.LEAD) } }
                val under = lie.headline + maxOf(2, rows) * said.lie.leadLine
                val has = if (isBoth && !lie.hasLine) lie.foot else lie.words + .6f
                val end = when {
                    isBoth -> said.second + 17 * lie.letters
                    lie.hasLine && stop.line != null -> under + lie.lineAir + 20 * lie.letters
                    else -> under
                }
                assertTrue("$glass $type $isBoth ${stop.headline}: to $end of $has", end <= has)
                assertEquals("only its headline is smaller", lie.copy(lead = said.lie.lead), said.lie)
                all++
                if (said.lie.lead < lie.lead - .001f) smaller++
                if (type == 1f && !isBoth) assertEquals("$glass ${stop.headline}", lie.lead, said.lie.lead, 0f)
            }
        }
        assertTrue("$smaller of $all", smaller < all / 4)
    }

    /** Sentences that nobody writes: first their letters, and only then the page. */
    @Test
    fun wordsThatDoNotFitGiveWayBeforeThePictureDoes() {
        val room = room()
        val first = room.lies(412 to 892, 1f, composed[0])
        val longer = hour(listOf("Thunderstorms on and off,", "storms from midnight on"), "Down to 45° by 3 AM.")
        val same = room.lies(412 to 892, 1f, listOf(longer))
        assertSame(first, same)
        assertTrue(room.said(same.lie(true), longer).lie.lead < 1f)
        val long = hour(List(4) { "Thunderstorms and very strong wind" }, "Down to 45° by 3 AM.")
        val more = room.lies(412 to 892, 1f, listOf(long))
        assertTrue(more.lie(true).words > first.lie(true).words)
        assertEquals("the strip stays all the same", first.lie(true).foot, more.lie(true).foot, 0f)
        assertEquals("and the letters of the others", first.lie(true).lead, more.lie(true).lead, 0f)
        assertSame("what was given is not taken back", more, room.lies(412 to 892, 1f, composed[0]))
    }

    /** The room for the number grows like that of the words, and is not taken back either. */
    @Test
    fun aWiderNumberGetsItsRoomAndNothingElseMoves() {
        for (n in 10..99) assertTrue("$n", numeral.width(n) <= room().lies(412 to 892, 1f, listOf(hour(listOf("Sunny"), null, 51))).widest)
        val room = room()
        val first = room.lies(412 to 892, 1f, listOf(hour(listOf("Sunny"), null, 99)))
        val hot = room.lies(412 to 892, 1f, listOf(hour(listOf("Sunny"), null, 104)))
        assertEquals(numeral.width(104), hot.widest, 0f)
        for (beam in listOf(false, true)) assertEquals(first.lie(beam), hot.lie(beam))
        assertSame("what was given is not taken back", hot, room.lies(412 to 892, 1f, listOf(hour(listOf("Sunny"), null, 51))))
        assertEquals(numeral.width(104), room().lies(412 to 892, 1f, listOf(hour(listOf("Sunny"), null, 104))).widest, 0f)
    }

    /**
     * A place that is chosen for the first time: its page is laid before there is a forecast, and a moment later that says 104 degrees, or 28 below. Over every city of the kit the picture stays where it is,
     * and the number, of an hour and of a day, stands on the glass with all its digits.
     */
    @Test
    fun aNumberThatComesAfterThePageStandsOnTheGlassAndThePictureStays() {
        for (entry in PackKit.catalogue.entries.filter { it.kind == CityNumbers.KIND }) {
            val numbers = PackKit.file(entry.city).let { b -> CityPack.open(b, CityStore.sha256(b)).use(CityNumbers::of) }
            for (glass in listOf(360 to 780, 412 to 892)) for ((degrees, weather) in listOf(104 to Weather.Heat, -28 to Weather.Snow)) {
                val at = "${entry.city} $glass $degrees"
                val told = CityForecast(Hours.of(8.0, List(48) { HourSky(weather, .7, null, 60.0) }, listOf(DayLight(numbers.city.sunrise, numbers.city.sunset))))
                val scene = CameraScene.of(numbers, told.hours, Company.Weather)
                val aim = CityAim()
                val room = room()
                fun placed(stops: List<PageStop>) = room.lies(glass, 1f, stops).let { it to aim.place(entry.city, "a".repeat(64), it.window(numbers, told)) { scene } }
                val (_, before) = placed(listOf(hour(listOf("Loading"), null, null)))
                val hour = hour(listOf("Sunny"), null, degrees)
                val day = PageDay(24, LocalDate.of(2026, 7, 4), "Saturday", "Sat 4", degrees, null, null, listOf("Sunny"), null, "", emptyList(), "")
                val (both, after) = placed(listOf(hour, day))
                fun Placed.lay() = page.lay.run { listOf(width, height, x0, y0, dots, slide) }
                assertEquals(at, before.lay(), after.lay())
                val seat = NumberSeat(after.numberLeft, after.numberRight, after.numberTop!!, after.numberHeight!!)
                val look = SeenLook(false, seat, SceneInks(0, 0, 0, 0), true)
                for (stop in listOf(hour, day)) {
                    val digits = checkNotNull(numberPlace(both.lie(numbers.city.lintel != null), stop, numeral, look))
                    val end = digits.left + digits.broad
                    assertTrue("$at: from ${digits.start} to $end", digits.start >= 0 && end <= glass.first - 26 + .01f)
                }
            }
        }
    }

    /** Where it ends counts, and where it begins only if it stands at the left. */
    @Test
    fun theNumberKeepsTheEdgeItStandsAt() {
        val lie = room().lies(412 to 892, 1f, listOf(hour(listOf("Sunny"), null))).lie(false)
        fun at(left: Double?, right: Double?, number: Int) = checkNotNull(numberPlace(lie, hour(listOf("Sunny"), null, number), numeral, SeenLook(false, NumberSeat(left, right, 200.0, 80.0), SceneInks(0, 0, 0, 0), true)))
        for (n in listOf(7, 59, 104, -28)) {
            assertEquals(386f, at(250.0, 386.0, n).run { left + broad }, .01f)
            assertEquals(26f, at(26.0, null, n).start, 0f)
        }
    }

    @Test
    fun anotherGlassIsLaidAnew() {
        val room = room()
        val first = room.lies(412 to 892, 1f, composed[0])
        for (other in listOf(room.lies(412 to 700, 1f, composed[0]), room.lies(412 to 892, 1.5f, composed[0]), room.lies(412 to 892, 1f, composed[0], top = 48f))) assertNotEquals(first, other)
        assertEquals(first, room.lies(412 to 892, 1f, composed[0]))
    }

    /** What the press is told of a page is the same for every story, but for a number that is wider than all before it. */
    @Test
    fun thePressIsToldTheSameWindow() {
        val room = room()
        fun told(stops: List<PageStop>) = room.lies(412 to 892, 1.5f, stops).window(103.8).run { listOf(width, height, dots, words, names, foot, numberHeight) to numberWidth }
        val all = (composed + thrown).map(::told)
        assertEquals(1, all.map { it.first }.distinct().size)
        val widths = all.map { it.second }
        assertEquals("it never shrinks", widths.sorted(), widths)
        assertEquals((composed + thrown).flatten().mapNotNull { it.number }.maxOf(numeral::width).toDouble(), widths.last(), 0.0)
        assertTrue(PageLayout.numberHeight(103.8, 412.0, 892.0) > told(composed[0]).first.last())
    }
}
