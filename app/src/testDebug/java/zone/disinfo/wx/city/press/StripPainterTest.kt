package zone.disinfo.wx.city.press

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal

/** The strip of hours with the land of Boston: whatever the hours bring, in every season, and with a pack that has none. */
class StripPainterTest {
    private val pack = File("src/main/assets/cities/door.pack").readBytes().let { CityPack.open(it, CityStore.sha256(it)) }
    private val numbers = CityNumbers.of(pack)
    private val boston = checkNotNull(StripLand.of(pack))

    private val june = 172
    private val december = 350

    private fun hours(day: Int?, clock: Double, vararg sky: Pair<Int, HourSky>, nights: List<MoonNight> = emptyList(), summer: Boolean = day == june): Hours =
        Hours.of(clock, sky.flatMap { (n, s) -> List(n) { s } }, List(4) { if (summer) DayLight(5.1, 20.4) else DayLight(7.1, 16.3) }, nights, day = day)

    private fun paint(h: Hours, land: StripLand? = boston, left: Int = 0, width: Int = 512, dots: Float = 3f) = StripPainter(numbers, h, land).paint(left, width, dots)

    private fun Pixels.light(x: Int, y: Int) = dots[y * width + x].let { (it shr 16 and 255) * .3 + (it shr 8 and 255) * .59 + (it and 255) * .11 }

    /** Lightness of an hour, over the roofs. */
    private fun Pixels.sky(hour: Int) = (0 until 12).sumOf { light((StripAxis.x(hour + .5f) * 3).toInt() + it, 60) } / 12

    /** How many dots under the sky are the light of a window; the sun over it has nearly the same colour. */
    private fun Pixels.lamps() = dots.drop(width * height / 2).count { (it shr 16 and 255) > 240 && (it shr 8 and 255) in 190..215 && (it and 255) in 95..130 }

    private fun differ(a: Pixels, b: Pixels) = a.dots.indices.count { a.dots[it] != b.dots[it] } / a.dots.size.toDouble()

    @Test
    fun bostonHasALandOfItsOwn() {
        assertEquals(1365, boston.long)
        assertEquals(listOf(false, true, true), boston.layers.map { it.mirror })
        assertEquals(7, boston.afloat!!.list.size)
        assertTrue(boston.inks.any { it.dry } && boston.inks.any { it.beam })
    }

    @Test
    fun everyWeatherInEverySeasonIsPaintedAndEachLooksDifferent() {
        for (day in listOf(june, december, null)) {
            val prints = Weather.entries.map { w -> w to paint(hours(day, 12.0, 24 to HourSky(w, .8, 12.0)), width = 256, dots = 2.5f) }
            for ((i, a) in prints.withIndex()) {
                assertEquals(640, a.second.width)
                assertEquals(150, a.second.height)
                assertTrue("${a.first} is not solid", a.second.dots.all { it ushr 24 == 255 })
                for (b in prints.drop(i + 1)) assertTrue("${a.first} and ${b.first} on day $day", differ(a.second, b.second) > .01)
            }
        }
    }

    @Test
    fun nightFallsWhenTheSunOfTheseDaysGoes() {
        val clear = HourSky(Weather.Clear, 0.0, 5.0)
        val summer = paint(hours(june, 14.0, 30 to clear))
        val winter = paint(hours(december, 14.0, 30 to clear))
        // 18 h: day in June and night in December; 23 h: night in both.
        assertTrue(summer.sky(4) > 130)
        assertTrue(winter.sky(4) < 90)
        assertTrue(summer.sky(9) < 90)
    }

    /** Where the sun does not set it hangs high once a day and never low; where it sets after midnight, its evening hangs there. */
    @Test
    fun theSunOfTheFarNorthHangsWhereItStands() {
        fun suns(light: DayLight) = StripPainter(numbers, Hours.of(0.0, List(48) { HourSky(Weather.Clear, 0.0, 5.0) }, List(3) { light }, day = june), boston).discs.filter { it.age == null }.map { StripAxis.hour(it.x) }.sorted()
        val endless = suns(DayLight.always(14.5))
        assertEquals("$endless", 2, endless.size)
        endless.forEachIndexed { i, hour -> assertEquals(14.5f + 24 * i, hour, 3.1f) }
        val late = suns(DayLight(2.95, 24.8))
        assertTrue("$late", late.any { kotlin.math.abs(it - 24.1f) < .1f })
        assertTrue("$late", late.size > 3)
        // By day in the light of the day: no dark sky under the sun of eleven in the evening.
        assertTrue(paint(Hours.of(0.0, List(48) { HourSky(Weather.Clear, 0.0, 5.0) }, List(3) { DayLight.always(14.5) }, day = june), width = 600).let { p -> (1..22).all { p.sky(it) > 110 } })
    }

    @Test
    fun windowsAreLitInTheDarkOnly() {
        val h = hours(december, 12.0, 24 to HourSky(Weather.Clear, 0.0, 5.0))
        assertTrue(paint(h, left = 0, width = 40).lamps() < 5)
        assertTrue(paint(h, left = StripAxis.x(6f).toInt(), width = 80).lamps() > 40)
    }

    @Test
    fun leavesComeTurnAndFallWithTheYear() {
        val pictures = listOf(172, 300, 20).map { day -> paint(Hours(12.0, listOf(Spell(0.0, Weather.Clear, 0.0)), listOf(DayLight(6.0, 18.0)), day = day), left = 0, width = 512) }
        for (i in 0..2) for (k in i + 1..2) assertTrue(differ(pictures[i], pictures[k]) > .02)
        // No date, no autumn: it is green.
        assertNotNull(paint(hours(null, 12.0, 24 to HourSky(Weather.Clear, 0.0)), width = 64))
    }

    @Test
    fun piecesFitAndAreTheSameEveryTime() {
        val h = hours(june, 10.0, 8 to HourSky(Weather.Few, .6, 9.0), 8 to HourSky(Weather.Rain, .8, 14.0), 8 to HourSky(Weather.Fog, .8, 2.0), 8 to HourSky(Weather.Thunder, .9, 18.0), 16 to HourSky(Weather.Snow, .7, 8.0), nights = List(3) { MoonNight(.4, 15.0, 27.0) })
        val whole = paint(h, width = 768)
        for (cut in listOf(0, 256, 512)) {
            val piece = paint(h, left = cut, width = 256)
            var worst = 0
            for (y in 0 until piece.height) for (x in 0 until piece.width) for (shift in listOf(0, 8, 16)) {
                worst = maxOf(worst, kotlin.math.abs((piece.dots[y * piece.width + x] shr shift and 255) - (whole.dots[y * whole.width + x + cut * 3] shr shift and 255)))
            }
            // What hangs over an edge knows the light of the next piece only from its hour, not from its neighbours.
            assertTrue("piece at $cut is off by $worst", worst <= 24)
        }
        assertArrayEquals(whole.dots, paint(h, width = 768).dots)
    }

    @Test
    fun aHouseStaysWithItsHour() {
        val clear = HourSky(Weather.Overcast, .9, 5.0)
        val now = paint(hours(june, 10.0, 24 to clear), left = 58, width = 100)
        val later = paint(hours(june, 11.0, 24 to clear), left = 58 - StripAxis.HOUR, width = 100)
        val roofs = (now.height * .6).toInt() until (now.height * .74).toInt()
        val off = roofs.sumOf { y -> (60 until 240).sumOf { x -> kotlin.math.abs(now.light(x, y) - later.light(x, y)) } } / (roofs.count() * 180)
        assertTrue("off by $off", off < 6)
    }

    @Test
    fun afterTheLastHourThereIsPaper() {
        val h = hours(june, 10.0, 12 to HourSky(Weather.Clear, 0.0))
        val p = StripPainter(numbers, h, boston)
        val end = StripAxis.x(12f)
        assertEquals(end + StripAxis.TAIL, p.wide.toFloat(), 1f)
        // First the land is still there as a drawing without colours, then nothing.
        val drawn = p.paint(end.toInt() + 90, 40, 3f)
        assertTrue(drawn.dots.count { (it shr 16 and 255) < 190 } in 50..drawn.dots.size / 10)
        val tail = p.paint(end.toInt() + 240, 40, 3f)
        assertTrue(tail.dots.all { (it shr 16 and 255) in 218..234 && (it and 255) in 178..198 })
    }

    @Test
    fun aPackWithoutAStripHasASky() {
        assertNull(CityPack.open(File("src/main/assets/cities/river.pack").readBytes()).use { StripLand.of(it) })
        val h = hours(december, 12.0, 12 to HourSky(Weather.Clear, 0.0), 12 to HourSky(Weather.Rain, .8))
        val bare = paint(h, land = null)
        assertTrue(differ(bare, paint(h)) > .3)
        assertEquals(0, bare.lamps())
        // A strip that is broken is one that is not there; the page is not lost for it.
        val broken = StripPainter(numbers, h) { throw PackRefused(Refusal.Damaged, "the strip") }
        assertArrayEquals(bare.dots, broken.paint(0, 512, 3f).dots)
    }

    @Test
    fun aCoarseGlassGetsAWholeStrip() {
        val h = hours(june, 10.0, 24 to HourSky(Weather.Few, .4))
        val p = paint(h, width = 256, dots = 1.5f)
        assertEquals(384, p.width)
        assertEquals(90, p.height)
        assertNotEquals(p.dots[0], p.dots[p.dots.size - 1])
    }

    @Test
    fun whatIsWrongInAStripIsRefusedByName() {
        val text = pack.text("strip")
        val shelf = PlaneShelf(pack, numbers, null)
        fun refused(why: Refusal, change: (JSONObject) -> Unit) {
            val e = assertThrows(PackRefused::class.java) { StripLand.read(JSONObject(text).also(change).toString(), shelf::strip) }
            assertEquals(e.message, why, e.why)
        }
        assertEquals(1365, StripLand.read(text, shelf::strip).long)
        refused(Refusal.Newer) { it.put("v", 2) }
        refused(Refusal.Missing) { it.remove("inks") }
        refused(Refusal.Table) { it.put("long", 700) }
        refused(Refusal.Table) { it.put("leaves", org.json.JSONArray(listOf(300, 200, 319))) }
        refused(Refusal.Table) { it.getJSONArray("inks").getJSONObject(0).put("as", "gold") }
        refused(Refusal.Table) { it.getJSONArray("inks").remove(it.getJSONArray("inks").length() - 1) }
        refused(Refusal.Missing) { it.getJSONArray("layers").getJSONObject(0).put("name", "moon") }
        refused(Refusal.Table) { it.getJSONObject("afloat").getJSONArray("list").getJSONObject(0).put("x", 4000) }
    }
}
