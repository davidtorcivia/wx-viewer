package zone.disinfo.wx.sheet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import zone.disinfo.wx.city.press.CameraScene
import zone.disinfo.wx.city.press.CityDay
import zone.disinfo.wx.city.press.CityDays
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.CityMind
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.city.press.CityView
import zone.disinfo.wx.city.press.Colour
import zone.disinfo.wx.city.press.Company
import zone.disinfo.wx.city.press.Cut
import zone.disinfo.wx.city.press.Golden
import zone.disinfo.wx.city.press.PageLayout
import zone.disinfo.wx.city.press.PressMoment
import zone.disinfo.wx.city.press.PressWindow
import zone.disinfo.wx.city.press.StripPainter
import zone.disinfo.wx.city.press.Wish
import zone.disinfo.wx.city.press.WordInk
import zone.disinfo.wx.print.Strokes

/** The page asks a city through the same door as a sheet, and hears what the city itself would say. */
class PageSceneTest {
    private val numbers = Golden.sample.numbers
    private val hours = numbers.example()
    private val placed = PageLayout.place(PressWindow(412.0, 772.0, 2.0, 172.0, 46.0, 650.0, 1.612, 78.88), CameraScene.of(numbers, hours))
    private val day = CityDay(20_000, 12, CityDays.look(numbers, hours, Company.Weather, 12, placed.page.lay))
    private val city = CityView(numbers, CityForecast(hours), placed, CityMind(numbers, hours), StripPainter(numbers, hours, null), listOf(day))

    private fun argb(ink: WordInk) = 255 shl 24 or (ink.red shl 16) or (ink.green shl 8) or ink.blue

    @Test
    fun aCitySaysTheSameThroughTheDoor() {
        val mind = CityMind(numbers, hours)
        for (h in 0..94) (h / 2f).let { hour ->
            val light = mind.light(PressMoment(hour.toDouble()))
            val sky = Colour.rgb(light.tone.sky(0)).map { it.toInt() }
            val inks = city.inks(hour, null)
            assertEquals("words at $hour", argb(mind.words(light)), inks.words)
            assertEquals("number at $hour", argb(mind.number(light)), inks.number)
            assertEquals("names at $hour", argb(mind.topWords(light)), inks.top)
            assertEquals("sky at $hour", 255 shl 24 or (sky[0] shl 16) or (sky[1] shl 8) or sky[2], inks.sky)
            assertEquals("names at $hour", mind.topWords(light) != WordInk.Dark, city.isTopPale(hour, null))
        }
        assertEquals(numbers.city.lintel != null, city.beam)
        val seat = checkNotNull(city.seat)
        assertEquals(listOf(placed.numberLeft, placed.numberRight, placed.numberTop, placed.numberHeight), listOf(seat.left, seat.right, seat.top, seat.height))
        assertEquals(12, city.hour(20_000))
        assertNull(city.hour(20_001))
        assertSame("a piece is looked for once", city.cut(0, day, 1.1f, 412f, 772f), city.cut(0, 20_000, 1.1f, 412f, 772f))
        assertNull(city.cut(0, 20_001, 1.1f, 412f, 772f))
    }

    @Test
    fun aSheetIsThereForThePageOnlyWhereThereIsNoCity() {
        val page = CityPage()
        assertNull(page.scene)
        val sheet = object : PageScene {
            override val beam = false
            override val seat = null
            override val strip get() = city.strip
            override fun inks(hour: Float, wish: Wish?) = SceneInks(1, 2, 3, 4)
            override fun isTopPale(hour: Float, wish: Wish?) = true
            override fun hour(day: Long): Int? = null
            override fun strokes(hour: Float, wish: Wish?): Strokes? = null
            override fun cut(i: Int, day: Long, aspect: Float, width: Float, height: Float): Cut? = null
        }
        page.sheet = sheet
        assertSame(sheet, page.scene)
        assertNull("the kit does not see it", page.view)
        page.view = city
        assertSame(city, page.scene)
        page.view = null
        assertSame(sheet, page.scene)
    }

    @Test
    fun noPlaceHasALandBeforeThereAreSheets() = assertNull(Sheets().land(39.0, -98.0))
}
