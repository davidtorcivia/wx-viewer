package zone.disinfo.wx.ui.city

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.press.StripAxis
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.data.OfficialAlert
import zone.disinfo.wx.data.Units
import zone.disinfo.wx.data.WeatherDay

/** What the page is drawn from: the axis of hours and days, and what stands on it. */
class PageStoryTest {
    private fun story(now: Long = BostonDays.NOW, warnings: List<OfficialAlert> = emptyList()) = pageStory(BostonDays.PLACE, BostonDays.FORECAST, null, warnings, Units.IMPERIAL, now)

    @Test
    fun hoursThenDaysOnOneAxis() {
        val story = story()
        assertEquals(48, story.hours.size)
        assertEquals("Friday's noon is among the hours, Saturday's is not", (0..47).toList() + (3..9).map { it * 24 - 2 }, story.stops.map { it.at })
        assertEquals(10, story.days.size)
        assertEquals(listOf("Now", "3 PM", "4 PM"), story.hours.take(3).map { it.label })
        assertEquals(listOf(10 to "Thursday", 34 to "Friday"), story.hours.filter { it.begins != null }.map { it.at to it.begins })
        assertNull(story.hours[0].date)
        assertEquals("Wednesday, 3 PM", story.hours[1].date)
        assertEquals(BostonDays.TEMPERATURES, story.hours.map { it.number })
        assertEquals("Saturday" to 65, (story.stops[48] as PageDay).let { it.name to it.number })
        assertEquals("Boston", story.place)
    }

    @Test
    fun theSkyIsThatOfTheWebPage() {
        val sky = story().sky
        assertEquals(14.0, sky.start, 0.0)
        assertEquals(listOf(0 to Weather.Few, 3 to Weather.Clear, 6 to Weather.Rain, 12 to Weather.Clear, 15 to Weather.Fog, 20 to Weather.Clear, 24 to Weather.Few, 28 to Weather.Clear, 41 to Weather.Few), sky.spells.filter { it.from < 48 }.fold(emptyList<Pair<Int, Weather>>()) { all, s -> if (all.lastOrNull()?.second == s.weather) all else all + (s.from.toInt() to s.weather) })
        assertEquals("sunrise, 7:01", 7.02, sky.light(20.0).sunrise, .05)
        assertEquals("sunset, 5:58", 17.97, sky.light(0.0).sunset, .05)
        assertEquals(Weather.Wind, sky.air(7 * 24 - 2.0).weather)
    }

    @Test
    fun nowIsAWholeHourWithTheSkyOfItsMinute() {
        val story = story(BostonDays.NOW + 45 * 60_000)
        assertEquals(14.0, story.sky.start, 0.0)
        assertEquals(14.75, story.sky.skyClock(0.0), 1e-9)
        assertEquals(15.0, story.sky.skyClock(1.0), 1e-9)
        assertEquals("3 PM", story.hours[1].label)
    }

    @Test
    fun snowLiesOnTheDaysUntilItsWarmth() {
        fun day(low: Double, high: Double, snow: Double? = null, cloud: Double = 20.0) =
            WeatherDay("", high, low, if (snow == null) 0.0 else 90.0, snowIn = snow, cloud = cloud, precipType = if (snow == null) null else "snow")
        fun print(deep: Double, vararg days: WeatherDay) = SkyRule.days(days.toList(), deep).map { it.weather }
        assertEquals(listOf(Weather.Snowy, Weather.Snowy, Weather.Few, Weather.Few), print(2.0, day(14.0, 27.0), day(20.0, 33.0), day(34.0, 48.0), day(20.0, 30.0)))
        assertEquals(listOf(Weather.Snow, Weather.Snowy), print(0.0, day(20.0, 30.0, 4.0), day(12.0, 25.0)))
        // A dusting does not show, and a closed sky stays one.
        assertEquals(listOf(Weather.Few, Weather.Overcast), print(.3, day(14.0, 27.0), day(14.0, 27.0, cloud = 95.0)))
        assertEquals(listOf(Weather.Few), print(0.0, day(14.0, 27.0)))
    }

    @Test
    fun summerTimeEndsAndNoHourIsLostOrDoubled() {
        // The night of 5 November 2023 has two hours from 1 to 2.
        val shift = java.time.ZonedDateTime.of(2023, 11, 4, 14, 0, 0, 0, BostonDays.ZONE).toInstant().toEpochMilli() - BostonDays.NOW
        val forecast = BostonDays.FORECAST.copy(
            hours = BostonDays.FORECAST.hours.map { it.copy(timeMillis = it.timeMillis + shift) },
            days = BostonDays.FORECAST.days.mapIndexed { i, d -> d.copy(date = java.time.LocalDate.of(2023, 11, 4).plusDays(i.toLong()).toString()) },
        )
        val story = pageStory(BostonDays.PLACE, forecast, null, emptyList(), Units.IMPERIAL, BostonDays.NOW + shift)
        assertEquals(listOf("12 AM", "1 AM", "1 AM", "2 AM"), story.hours.subList(10, 14).map { it.label })
        assertEquals("noon comes an hour later", 23, story.days[1].at)
        assertEquals("and so does the sun", 6.46 + 1, story.sky.light(23.0).sunrise, .1)
    }

    @Test
    fun withoutAForecastThereIsANameAndNoWord() {
        val story = pageStory(BostonDays.PLACE, null, null, emptyList(), Units.IMPERIAL, BostonDays.NOW)
        assertEquals(1, story.stops.size)
        assertTrue(story.stops[0].run { headline.isEmpty() && line == null && number == null && facts.isEmpty() })
        assertEquals("Boston", story.place)
    }

    @Test
    fun theWorstWarningInForceIsTold() {
        fun alert(title: String, severity: String, end: Long) = OfficialAlert(title, "$title issued October 18", "", severity, end)
        assertNull(story(warnings = listOf(alert("Flood Watch", "Severe", BostonDays.NOW - 1))).warning)
        val two = story(warnings = listOf(alert("Wind Advisory", "Minor", BostonDays.NOW + 8 * 3_600_000), alert("Flood Watch", "Severe", BostonDays.NOW + 20 * 3_600_000))).warning!!
        assertEquals("Flood Watch until Thu 10 AM" to 2, two.says to two.many)
    }

    @Test
    fun theDrawnFiguresOfEveryTemperature() {
        val numeral = Numeral(File("src/main/assets/page/digits.json").readText())
        assertEquals("as the web page measures it", 1.612, numeral.width(59).toDouble(), .01)
        for (t in -60..130) assertTrue("$t", numeral.width(t) in .3f..3f)
    }

    @Test
    fun theStripBeginsWideAndGrowsNarrow() {
        assertEquals(listOf(26f, 42f, 58f), listOf(0f, 1f, 2f).map(StripAxis::x).map { Math.round(it).toFloat() })
        assertEquals("the end of the web page's strip", 1804.5f, StripAxis.x(226f), .5f)
        for (h in listOf(0f, 7.5f, 51f, 200f)) assertEquals(h, StripAxis.hour(StripAxis.x(h)), .01f)
        assertFalse(StripAxis.x(100f) - StripAxis.x(99f) > 5.6f)
    }
}
