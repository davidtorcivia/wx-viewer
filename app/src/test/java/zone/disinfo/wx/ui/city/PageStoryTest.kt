package zone.disinfo.wx.ui.city

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.press.StripAxis
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.data.Observation
import zone.disinfo.wx.data.OfficialAlert
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.PrecipKind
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
        assertEquals(listOf(10 to "Thu\u00a019", 34 to "Fri\u00a020"), story.hours.filter { it.begins != null }.map { it.at to it.begins })
        assertEquals("Wednesday, Oct\u00a018", story.hours[0].date)
        assertEquals("Wednesday, Oct\u00a018, 3 PM", story.hours[1].date)
        assertEquals(BostonDays.TEMPERATURES, story.hours.map { it.number })
        assertEquals("Saturday" to 65, (story.stops[48] as PageDay).let { it.name to it.number })
        assertEquals("Boston", story.place)
    }

    /** Until a forecast tells the zone of a place the page goes by the clock of the phone. That is good enough for a clock, but by it New Year would be kept in Boston when it is New Year in Tokyo. */
    @Test
    fun nobodyReckonsADayByTheClockOfThePhone() {
        val now = BostonDays.NOW
        fun axis(forecast: zone.disinfo.wx.data.Forecast?) = pageStory(BostonDays.PLACE, forecast, null, emptyList(), Units.IMPERIAL, now).axis
        val before = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Tokyo"))
            assertEquals(null, axis(null))
            assertEquals("a zone that nobody knows", null, axis(BostonDays.FORECAST.copy(timeZone = "Boston")))
            // The app shows UTC where the server told no zone that it knows. That is no word about the day of the place.
            fun answer(tz: String) = zone.disinfo.wx.data.WeatherParser.forecast("""{$tz"hourly":{"start":${now / 1000},"step":3600,"tmp":[40,41]}}""")
            for (silent in listOf("", "\"tz\":null,", "\"tz\":\"Boston\",")) {
                assertEquals("UTC", answer(silent).timeZone)
                assertEquals(silent, null, axis(answer(silent)))
            }
            assertEquals("told it counts, also if it is UTC", listOf("UTC", "America/New_York"), listOf("UTC", "America/New_York").map { axis(answer("\"tz\":\"$it\","))!!.zone.id })
            val told = axis(BostonDays.FORECAST)!!
            assertEquals(BostonDays.ZONE to now - Math.floorMod(now, 3_600_000L), told.zone to told.start)
        } finally {
            java.util.TimeZone.setDefault(before)
        }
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
        assertEquals(listOf("12 AM", "1 AM", "1 AM again", "2 AM"), story.hours.subList(10, 14).map { it.date!!.removePrefix("Sunday, Nov\u00a05, ") })
        assertEquals(listOf(0, 1, 1, 2), story.hours.subList(10, 14).map { it.clock })
        assertEquals("each midnight begins its day, and nothing else does", listOf(10 to "Sun\u00a05", 35 to "Mon\u00a06"), story.hours.filter { it.begins != null }.map { it.at to it.begins })
        assertEquals("noon comes an hour later", 23, story.days[1].at)
        assertEquals("and so does the sun", 6.46 + 1, story.sky.light(23.0).sunrise, .1)
    }

    private fun north(place: Place, zone: String, day: java.time.LocalDate, hour: Int, minute: Int = 0): PageStory {
        val now = day.atTime(hour, minute).atZone(java.time.ZoneId.of(zone)).toInstant().toEpochMilli()
        val origin = now - Math.floorMod(now, 3_600_000L)
        val clear = BostonDays.FORECAST.hours[3].copy(cloud = 2.0)
        val forecast = BostonDays.FORECAST.copy(
            observation = null, hours = List(48) { clear.copy(timeMillis = origin + it * 3_600_000L) }, days = BostonDays.FORECAST.days.mapIndexed { i, d -> d.copy(date = day.plusDays(i.toLong()).toString()) }, timeZone = zone,
        )
        return pageStory(place, forecast, null, emptyList(), Units.IMPERIAL, now)
    }

    private fun PageStop.turn() = facts.last().let { it.name to it.says.replace('\u00a0', ' ') }

    /** The sun of Fairbanks goes down 48 minutes after midnight, and until then the page speaks of that. */
    @Test
    fun inFairbanksTheSunOfJuneSetsAfterMidnight() {
        val place = Place("fai", "Fairbanks, AK", 64.84, -147.72)
        val june = java.time.LocalDate.of(2026, 6, 21)
        val evening = north(place, "America/Anchorage", june, 22)
        fun clock(says: String) = Regex("12:(4[6-9]) AM").matches(says)
        evening.hours[0].turn().let { (name, says) -> assertTrue("$name $says", name == "Sunset" && clock(says)) }
        val almanac = evening.hours[0].almanac!!
        assertFalse(almanac, "24h" in almanac)
        val (h, m) = Regex("(\\d+)h (\\d+)m daylight").find(almanac)!!.destructured
        assertTrue(almanac, h.toInt() * 60 + m.toInt() in 1308..1313)
        // The hours after midnight: at twelve the sun is up, at two it is not.
        assertEquals(listOf("12 AM", "2 AM"), listOf(2, 4).map { evening.hours[it].label })
        assertTrue(evening.hours[2].headline.toString(), evening.hours[2].headline[0].startsWith("Sunny"))
        assertTrue(evening.hours[4].headline.toString(), evening.hours[4].headline[0].startsWith("Clear"))
        // And once it is past midnight, the sunset is still that of the day before.
        val night = north(place, "America/Anchorage", june.plusDays(1), 0, 20)
        night.hours[0].turn().let { (name, says) -> assertTrue("$name $says", name == "Sunset" && clock(says)) }
        assertTrue(night.hours[0].headline.toString(), night.hours[0].headline[0].startsWith("Sunny"))
        assertEquals("Sunrise", night.hours[1].turn().first)
        assertEquals("tomorrow begins with a light midnight and is whole", "Sun all day", night.days[1].says)
    }

    @Test
    fun inUtqiagvikItDoesNotSetAtAll() {
        val story = north(Place("brw", "Utqiagvik, AK", 71.29, -156.79), "America/Anchorage", java.time.LocalDate.of(2026, 6, 21), 22)
        assertTrue(story.hours.all { it.almanac!!.startsWith("24h daylight") })
        assertTrue(story.hours.flatMap { it.facts }.none { it.name == "Sunset" || it.name == "Sunrise" })
        assertTrue(story.hours.all { it.headline.isEmpty() || it.headline[0].startsWith("Sunny") })
        assertFalse(story.sky.light(0.0).ends)
        assertEquals(14.5, story.sky.light(0.0).noon, .05)
    }

    /** At the end of May a night of Fairbanks turned at one stroke into the light of a day without an end: the sun set after midnight for the first time. */
    @Test
    fun theLightOfFairbanksGoesOnFromMayToJune() {
        val light = north(Place("fai", "Fairbanks, AK", 64.84, -147.72), "America/Anchorage", java.time.LocalDate.of(2026, 5, 27), 12).sky
        for (day in 0..6) light.light(day * 24.0).let { d -> assertTrue("${d.sunrise} to ${d.sunset}", d.seen && d.ends) }
        val sets = (0..6).map { light.light(it * 24.0).sunset }
        assertTrue("$sets", sets.first() < 24 && sets.last() > 24 && sets.zipWithNext().all { (a, b) -> b - a in 0.0..0.1 })
    }

    /** The radar says what falls; a thermometer two degrees above freezing does not make rain of it. */
    @Test
    fun whatTheRadarCallsIceIsIce() {
        for (kind in listOf(PrecipKind.SLEET, PrecipKind.FREEZING_RAIN)) for (t in listOf(31.0, 33.0, 35.0)) {
            val forecast = BostonDays.FORECAST.copy(observation = null, hours = BostonDays.FORECAST.hours.map { it.copy(tempF = t, dewpointF = t - 4) })
            val story = pageStory(BostonDays.PLACE, forecast, WordDays.radar(BostonDays.NOW, -2..100, kind = kind), emptyList(), Units.IMPERIAL, BostonDays.NOW)
            assertEquals("$kind at $t", Weather.Ice, story.sky.air(0.0).weather)
            assertTrue("$kind at $t: ${story.hours[0].headline}", story.hours[0].headline[0].startsWith(if (kind == PrecipKind.SLEET) "Sleet" else "Freezing rain"))
        }
    }

    /** No station tells the chance of thunder: it is that of the forecast for this hour. */
    @Test
    fun aStormStaysAStormWhenAStationHasMeasuredIt() {
        val hours = BostonDays.FORECAST.hours.map { it.copy(tempF = 80.0, precipIn = .4, reflectivityDbz = 45.0, thunder = 70.0) }
        val forecast = BostonDays.FORECAST.copy(observation = Observation(BostonDays.NOW, 78.0, 70.0, 12.0, 25.0, cloud = 100.0, precipIn = .3), hours = hours)
        val story = pageStory(BostonDays.PLACE, forecast, null, emptyList(), Units.IMPERIAL, BostonDays.NOW)
        assertEquals(Weather.Thunder, story.sky.air(0.0).weather)
        assertEquals("Thunderstorms", story.hours[0].headline[0])
        assertEquals(78, story.hours[0].number)
    }

    /** A forecast that was saved hours ago holds a measurement of then: the page gives what was expected of this hour. */
    @Test
    fun anOldMeasurementIsNotNow() {
        fun now(minutes: Long): PageHour {
            val hours = BostonDays.FORECAST.hours.map { it.copy(tempF = 61.0) }
            val forecast = BostonDays.FORECAST.copy(observation = Observation(BostonDays.NOW - minutes * 60_000, 68.0), hours = hours)
            return pageStory(BostonDays.PLACE, forecast, null, emptyList(), Units.IMPERIAL, BostonDays.NOW).hours[0]
        }
        assertEquals(listOf(68, 68, 61, 61), listOf(3L, 89L, 90L, 183L).map { now(it).number })
        assertTrue(now(183).spoken, now(183).spoken.startsWith("Now, 61 degrees."))
    }

    @Test
    fun aTraceOfSnowMakesNoSnowDay() {
        fun day(high: Double, rain: Double, snow: Double, type: String? = "rain") = WeatherDay("", high, high - 10, 80.0, rain, snow, 8.0, 12.0, 100.0, type)
        assertEquals(Weather.Rain, SkyRule.day(day(44.0, .8, .2)).weather)
        assertEquals("six tenths of the water are snow", Weather.Snow, SkyRule.day(day(33.0, .5, 3.0, null)).weather)
        assertEquals(Weather.Rain, SkyRule.day(day(52.0, .3, 2.0, null)).weather)
        assertEquals(Weather.Snow, SkyRule.day(day(36.0, .1, .5, "snow")).weather)
    }

    @Test
    fun fogGrowsThinBeforeItGoes() {
        val sky = story().sky
        assertEquals(listOf(.85, .85, .7, .45), (16..19).map { h -> sky.spells.last { it.from <= h }.amount })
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
