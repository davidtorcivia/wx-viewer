package zone.disinfo.wx.sheet

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.DayLight
import zone.disinfo.wx.city.press.HourSky
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.city.press.Pixels
import zone.disinfo.wx.city.press.PressWindow
import zone.disinfo.wx.city.press.StripAxis
import zone.disinfo.wx.city.press.StripPainter
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.sheet.press.SheetKit

/** What the page hears of a sheet: the inks of its letters, the edge of a storm, and the strip of hours in the sheet's own colours. */
class SheetSceneTest {
    private val pack = SheetKit.open(SheetKit.sample()).also { it.warm() }
    private val clear = HourSky(Weather.Clear, 0.0, 5.0, 70.0)

    private fun scene(vararg of: Pair<Int, HourSky>, start: Double = 8.0, wide: PressWindow = PressWindow(412.0, 892.0, 2.0, 172.0, 46.0, 752.0, 1.612, 78.88)): SheetScene {
        val hours = Hours.of(start, of.flatMap { (n, sky) -> List(n) { sky } }, listOf(DayLight(6.0, 20.0)), day = 200)
        return SheetScene(pack, CityForecast(hours), SheetHours(hours, 40.0), SheetCamera.place(wide, pack), emptyList()) { SheetSkyline.of("rockies") }
    }

    @Test
    fun lettersAreDarkOnALightLandAndPaleInAStorm() {
        val s = scene(4 to clear, 4 to HourSky(Weather.Thunder, .9, 25.0, 70.0), 16 to clear)
        fun isPale(ink: Int) = ink and 255 > 128
        val noon = s.inks(3f, null)
        assertEquals(listOf(false, false, false), listOf(noon.words, noon.number, noon.top).map(::isPale))
        val storm = s.inks(5f, null)
        assertEquals(listOf(true, true, true), listOf(storm.words, storm.number, storm.top).map(::isPale))
        assertEquals("as the bars of the system ask", isPale(storm.top), s.isTopPale(5f, null))
        assertEquals("the page's ground is its sky", 255, noon.sky ushr 24)
    }

    @Test
    fun theEdgeOfAStormGoesOverTheWholePage() {
        val s = scene(4 to clear, 4 to HourSky(Weather.Thunder, .9, 25.0, 70.0), 16 to clear)
        assertNull(s.front(2f, null))
        assertNull(s.front(5f, null))
        fun edges(hour: Float) = checkNotNull(s.front(hour, null)).let { f -> listOf(30f, 130f, 260f, 500f).map(f.edge) }
        val early = edges(3.3f)
        val late = edges(3.7f)
        for (i in early.indices) assertTrue("it comes: ${early[i]} to ${late[i]}", early[i] != late[i])
        assertTrue("it stands on the page", edges(3.5f).any { it in 0f..412f })
        val front = checkNotNull(s.front(3.5f, null))
        assertTrue("behind it is the storm", front.behind.words and 255 > 128)
        // The same page twice as wide: the same edge, twice as far.
        val large = scene(4 to clear, 4 to HourSky(Weather.Thunder, .9, 25.0, 70.0), 16 to clear, wide = PressWindow(824.0, 1784.0, 2.0, 344.0, 92.0, 1504.0, 1.612, 157.8))
        assertEquals(2 * front.edge(300f), checkNotNull(large.front(3.5f, null)).edge(600f), 4f)
    }

    private fun Pixels.at(dp: Double, y: Double): Int = dots[(y * height / StripPainter.HIGH).toInt().coerceIn(0, height - 1) * width + (dp * width / 768).toInt().coerceIn(0, width - 1)]
    private fun light(dot: Int) = (0..2).sumOf { dot shr it * 8 and 255 } / 3

    /** Its sky is that of the light which the picture has, from top to horizon, and its ground is the light's ground. */
    @Test
    fun theStripHasTheInksOfTheSheet() {
        val s = scene(6 to clear, 6 to HourSky(Weather.Overcast, 1.0, 5.0, 60.0), 20 to clear)
        val strip = s.strip.paint(0, 768, 2f)
        fun near(what: String, want: Int, dot: Int, by: Int) = assertTrue("$what is ${SheetKit.colour(dot)}, not ${SheetKit.colour(want)}", SheetKit.near(want, dot, by))
        for (h in listOf(2f, 3f)) {
            val x = StripAxis.x(h).toDouble()
            near("ground at $h", checkNotNull(pack.strip(s.state(h))).ground, strip.at(x, 53.5), 40)
        }
        val noon = checkNotNull(pack.strip(s.state(3f)))
        near("sky", noon.sky[0], strip.at(StripAxis.x(3f).toDouble(), 1.0), 24)
        assertNotEquals(strip.at(StripAxis.x(3f).toDouble(), 53.5), strip.at(StripAxis.x(8f).toDouble(), 53.5))
        // Night is dark also where a land has no colours for it.
        assertTrue(light(strip.at(StripAxis.x(16f).toDouble(), 3.0)) < 75)
        assertArrayEquals("the same every time", strip.dots, s.strip.paint(0, 768, 2f).dots)
        val piece = s.strip.paint(256, 256, 2f)
        var worst = 0
        for (y in 0 until piece.height) for (x in 0 until piece.width) for (k in listOf(0, 8, 16)) {
            worst = maxOf(worst, kotlin.math.abs((piece.dots[y * piece.width + x] shr k and 255) - (strip.dots[y * strip.width + x + 512] shr k and 255)))
        }
        assertTrue("a piece is off by $worst", worst <= 24)
    }

    private fun assertNotEquals(a: Int, b: Int) = assertTrue("both ${SheetKit.colour(a)}", a != b)

    private fun SheetScene.state(hour: Float) = SheetHours(forecast.hours, 40.0).state(hour)

    @Test
    fun rainOnTheStripIsStrokesAndNoSmear() {
        val dry = scene(24 to HourSky(Weather.Overcast, 1.0, 5.0, 60.0)).strip.paint(100, 300, 2f)
        val wet = scene(24 to HourSky(Weather.Rain, .7, 12.0, 60.0)).strip.paint(100, 300, 2f)
        // Between the strokes the sky is what it is without them.
        val differ = (0 until dry.dots.size * 2 / 3).count { kotlin.math.abs(light(dry.dots[it]) - light(wet.dots[it])) > 20 } / (dry.dots.size * 2 / 3.0)
        assertTrue("$differ of it are strokes", differ in .02..(.45))
    }

    @Test
    fun everyLandHasASkylineThatEndsWhereItBegins() {
        val flat = SheetSkyline.of("nowhere")
        for (land in listOf("alaska", "appalachia", "california", "florida", "greatbasin", "hawaii", "hillcountry", "lakes", "maine", "marsh", "midwest", "northwest", "plains", "rockies", "south", "southwest")) {
            val s = SheetSkyline.of(land)
            assertEquals(2, s.layers.size)
            for (layer in s.layers) {
                val w = layer.wood
                val tops = IntArray(w.width) { x -> (0 until w.height).first { y -> w.load[y * w.width + x].toInt() and 255 > 127 } }
                assertTrue("$land goes over the strip", tops.min() >= 3)
                val steps = tops.indices.maxOf { kotlin.math.abs(tops[it] - tops[(it + 1) % w.width]) }
                assertTrue("$land has a cliff of $steps", steps <= 16)
            }
            if (land != "plains") assertTrue(land, !s.layers[0].wood.load.contentEquals(flat.layers[0].wood.load))
        }
        assertNotNull(flat)
    }
}
