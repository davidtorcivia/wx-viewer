package zone.disinfo.wx.ui

import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import zone.disinfo.wx.data.*

class WebWeatherLogicTest {
    private val ny = "America/New_York"
    private val place = Place("nyc", "New York", 40.7128, -74.006)
    private val locale = Locale.getDefault()

    @Before fun us() = Locale.setDefault(Locale.US)

    @After fun restore() = Locale.setDefault(locale)

    private fun at(value: String) = Instant.parse(value).toEpochMilli()

    /** Tuesday Dec 22 on. A night's chance arrives in the row of the morning it ends. */
    private fun forecast(vararg days: WeatherDay, hours: List<WeatherHour> = emptyList()) =
        Forecast(days = days.toList(), hours = hours, timeZone = ny)

    private fun headline(forecast: Forecast, now: String) =
        heroStory(forecast, null, place, Units.IMPERIAL, at(now)).text

    private val monday =
        forecast(
            WeatherDay("2026-12-21", pop = 0.0),
            WeatherDay("2026-12-22", pop = 80.0, nightPop = 0.0),
            WeatherDay("2026-12-23", pop = 10.0, nightPop = 0.0),
            WeatherDay("2026-12-24", pop = 35.0, nightPop = 0.0),
        )

    @Test
    fun anOldForecastNeverHeadlinesADayThatHasPassed() {
        assertEquals("Rain likely Tuesday (80%).", headline(monday, "2026-12-21T18:00:00Z"))
        assertEquals("Chance of rain Thursday, 35%.", headline(monday, "2026-12-23T18:00:00Z"))
        assertEquals("", headline(monday, "2026-12-27T18:00:00Z"))
    }

    @Test
    fun theHeadlineNamesTheNightWhenThatIsTheWetterPart() {
        val f =
            forecast(
                WeatherDay("2026-12-22", pop = 0.0),
                WeatherDay("2026-12-23", pop = 5.0, nightPop = 45.0),
                WeatherDay("2026-12-24", pop = 10.0, nightPop = 40.0),
            )
        assertEquals("Chance of rain tonight, 45%.", headline(f, "2026-12-22T18:00:00Z"))
        // 9 PM: tonight has begun, and the hourly forecast speaks for it.
        assertEquals("Chance of rain Wednesday night, 40%.", headline(f, "2026-12-23T02:00:00Z"))
    }

    @Test
    fun rainAlreadyTimedByTheHourIsNotRepeatedAsAChanceTonight() {
        val now = at("2026-12-22T20:00:00Z")
        val f =
            forecast(
                WeatherDay("2026-12-22", pop = 0.0),
                WeatherDay("2026-12-23", pop = 30.0, nightPop = 90.0),
                hours =
                    (0..12).map {
                        WeatherHour(now + it * WX_HOUR, 50.0, precipIn = if (it > 5) .1 else 0.0)
                    },
            )
        assertEquals(
            "Rain starting around 9 PM. Chance of rain Wednesday, 30%.",
            heroStory(f, null, place, Units.IMPERIAL, now).text,
        )
    }

    @Test
    fun aDayBeyondTheWeekIsNamedByDateAndIceByItsName() {
        val f = forecast(WeatherDay("2026-12-31", pop = 70.0, precipIn = .2, precipType = "ice"))
        assertEquals("Freezing rain likely Dec 31 (70%).", headline(f, "2026-12-22T18:00:00Z"))
    }

    @Test
    fun aRowTakesTheWetterOfItsDayAndTheNightAfterIt() {
        val f =
            forecast(
                WeatherDay("2026-12-22", pop = 60.0),
                WeatherDay("2026-12-23", pop = 5.0, nightPop = 20.0),
                WeatherDay("2026-12-24", pop = 3.0, nightPop = 29.0),
            )
        val periods = precipPeriods(f)
        val noon = at("2026-12-22T17:00:00Z")
        fun top(date: String, now: Long = noon) =
            wettestPeriod(periods, LocalDate.parse(date), now)
        assertEquals(60.0, top("2026-12-22")!!.chance!!, 0.0)
        assertEquals(29.0, top("2026-12-23")!!.chance!!, 0.0)
        assertTrue(top("2026-12-23")!!.night)
        assertEquals(3.0, top("2026-12-24")!!.chance!!, 0.0)
        // By 9 PM the day's 60% is over and only tonight is left.
        assertEquals(20.0, top("2026-12-22", at("2026-12-23T02:00:00Z"))!!.chance!!, 0.0)
        assertEquals(
            "Chance of rain: 60% by day, 20% overnight.",
            chanceSentence(periods, LocalDate.parse("2026-12-22"), noon),
        )
        assertEquals("", chanceSentence(periods, LocalDate.parse("2027-01-05"), noon))
    }

    @Test
    fun aFinishedDayWithNoWordOnTheNightIsUnknownNotDry() {
        val periods = precipPeriods(forecast(WeatherDay("2026-12-22", pop = 60.0)))
        assertNull(wettestPeriod(periods, LocalDate.parse("2026-12-22"), at("2026-12-23T02:00:00Z")))
    }

    @Test
    fun hawaiiWindowsFollowTheLocalClock() {
        val day = WeatherDay("2026-12-23", pop = 10.0, nightPop = 40.0)
        val (night, daytime) =
            precipPeriods(Forecast(days = listOf(day), timeZone = "Pacific/Honolulu"))
        assertEquals(at("2026-12-23T04:00:00Z"), night.startMillis) // 6 PM on the 22nd
        assertEquals(at("2026-12-23T16:00:00Z"), daytime.startMillis) // 6 AM
        assertEquals(LocalDate.parse("2026-12-22"), night.date)
    }

    @Test
    fun aDateAppearsOnceItsWeekdayHasBeenUsed() {
        val today = LocalDate.parse("2026-12-22")
        val full = DailyTemperaturePeriod.FULL_DAY
        assertEquals("", dayNote(today.plusDays(6), today, full))
        assertEquals("Dec 29", dayNote(today.plusDays(7), today, full))
        assertEquals("Rest of day", dayNote(today, today, DailyTemperaturePeriod.REST_OF_DAY))
    }

    @Test
    fun aDaysRangesAndHazardsAreSaidOnlyWhenTheyMeanSomething() {
        val day =
            WeatherDay(
                "2026-12-23",
                highF = 44.0,
                lowF = 31.0,
                highRange = ValueRange(41.0, 48.0),
                lowRange = ValueRange(29.0, 33.0),
                precipRange = ValueRange(0.0, .4),
                freezeChance = 62.0,
                thunder = 21.0,
            )
        assertEquals(
            "8 in 10 chance: high 41° to 48°, low 29° to 33°, rain up to ${Units.IMPERIAL.precip(.4)}.",
            rangeSentence(day, Units.IMPERIAL),
        )
        assertEquals(
            "20% chance of thunderstorms. 60% chance of a freeze in the morning.",
            dayHazards(day, wholeDay = true),
        )
        // Today's morning may be over, and a freeze is no news where it never thaws.
        assertEquals("20% chance of thunderstorms.", dayHazards(day, wholeDay = false))
        assertEquals("", dayHazards(day.copy(highF = 20.0, thunder = 10.0), wholeDay = true))
        assertEquals("", rangeSentence(WeatherDay("2026-12-23"), Units.IMPERIAL))
    }

    @Test
    fun anOldPositionCarriesItsAge() {
        val now = at("2026-12-22T18:00:00Z")
        assertEquals("Here", hereLabel(now - 50 * 60_000L, now))
        assertEquals("Here, 3 h ago", hereLabel(now - 3 * WX_HOUR, now))
        assertEquals("Here, 2 days ago", hereLabel(now - 50 * WX_HOUR, now))
        assertEquals("Here", hereLabel(0, now))
    }
}
