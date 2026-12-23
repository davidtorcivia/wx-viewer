package zone.disinfo.wx.ui.land

import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.*
import zone.disinfo.wx.ui.land.LandSource.Daily
import zone.disinfo.wx.ui.land.LandSource.Hourly
import zone.disinfo.wx.ui.land.LandSource.Station
import zone.disinfo.wx.ui.land.LandSource.Unknown

/** The cases of design/scroll/PLAN.md, section 5: what is drawn when part of the data is missing. */
class LandForecastTest {
    private val hour = 3_600_000L
    private val ny = "America/New_York"

    private fun at(value: String) = Instant.parse(value).toEpochMilli()

    /** Wednesday 2:20 PM in New York; the hour that is running began at 2. */
    private val now = at("2026-06-10T18:20:00Z")
    private val origin = at("2026-06-10T18:00:00Z")

    /** Each value tells its hour, so a value in the wrong place is found out. */
    private fun modelHour(k: Int) =
        WeatherHour(
            origin + k * hour,
            tempF = 60.0 + k,
            dewpointF = 40.0 + k,
            windMph = 5.0 + k,
            gustMph = 9.0 + k,
            windFrom = 180.0,
            cloud = 30.0,
            precipIn = .01 * k,
            snowIn = 0.0,
            snowy = false,
            reflectivityDbz = 12.0,
        )

    private fun day(date: String, high: Double? = 80.0, low: Double? = 60.0) =
        WeatherDay(date, high, low, pop = 40.0, precipIn = .2, windMph = 8.0, cloud = 55.0, nightPop = 10.0)

    private val days = (0L..9L).map { day(LocalDate.of(2026, 6, 10).plusDays(it).toString()) }

    /** A run that began four hours ago, 85 values long. */
    private val full =
        Forecast(
            observation = Observation(now - 5 * 60_000, tempF = 61.4),
            hours = (-4..80).map(::modelHour),
            days = days,
            timeZone = ny,
            fetchedAt = now,
        )

    private fun reading(k: Int) =
        WeatherHour(origin + k * hour, tempF = 100.0 + k, cloud = 50.0, precipIn = 0.0, text = "Cloudy")

    private fun history(hours: List<WeatherHour>) = WeatherHistory("KNYC", "Central Park", 3.2, hours)

    private val yesterday = history((-24..0).map(::reading))

    /** Hours are counted from this test's now, wherever the land's own origin is. */
    private fun LandForecast.at(k: Int) = hourAt(this@LandForecastTest.origin + k * hour)

    @Test
    fun aWholeForecastIsReadingsThenHoursThenDays() {
        val land = landForecast(full, yesterday, now)
        assertEquals(origin, land.origin)
        assertEquals((-24..80).toList(), land.hours.map { ((it.start - origin) / hour).toInt() })
        land.hours.forEach {
            assertEquals(if (it.start < origin) Station else Hourly, it.source)
        }
        // The station's own number yesterday, the forecast's from this hour on.
        assertEquals(LandValue(77.0, Station), land.at(-23)?.tempF)
        assertEquals(LandValue(60.0, Hourly), land.at(0)?.tempF)
        assertEquals(LandValue(110.0, Hourly), land.at(50)?.tempF)
        assertEquals(10, land.days.size)
        land.days.forEach { assertEquals(LandValue(80.0, Daily), it.highF) }
        assertEquals(LandStation("Central Park", 3.2), land.station)
        // The present is an analysis, so it carries none of the marks.
        assertEquals(61.4, land.observation?.tempF)
        val axis = checkNotNull(land.axis)
        assertEquals(origin - 24 * hour, axis.start)
        assertEquals(at("2026-06-20T04:00:00Z"), axis.end)
    }

    @Test
    fun whatAStationDoesNotMeasureIsUnknownYesterday() {
        val before = checkNotNull(landForecast(full, yesterday, now).at(-5))
        for (value in listOf(before.windMph, before.gustMph, before.dewpointF, before.snowIn, before.reflectivityDbz))
            assertEquals(LandValue.Unknown, value)
        // Snow is known only in the station's words.
        assertNull(before.snowy)
        assertEquals("Cloudy", before.text)
    }

    @Test
    fun missingCloudLeavesOnlyTheCloudUnknown() {
        val bare = full.copy(hours = full.hours.map { it.copy(cloud = null) })
        val land = landForecast(bare, null, now)
        land.hours.forEach {
            assertEquals(LandValue.Unknown, it.cloud)
            assertEquals(Hourly, it.tempF.source)
        }
    }

    @Test
    fun aMissingHourStaysUnknownBetweenItsNeighbours() {
        val gap = full.copy(hours = full.hours.filterNot { it.timeMillis in (origin + 7 * hour)..(origin + 9 * hour) })
        val land = landForecast(gap, null, now)
        for (k in 7..9) {
            val hole = checkNotNull(land.at(k))
            assertEquals(LandHour(origin + k * hour, origin + (k + 1) * hour), hole)
            assertEquals(Unknown, hole.source)
        }
        assertEquals(LandValue(66.0, Hourly), land.at(6)?.tempF)
        assertEquals(LandValue(70.0, Hourly), land.at(10)?.tempF)
        assertEquals(landForecast(full, null, now).axis?.stops, land.axis?.stops)
    }

    @Test
    fun aMissingCurrentHourIsNotFilledFromTheHourBefore() {
        val land = landForecast(full.copy(hours = full.hours.filterNot { it.timeMillis == origin }), null, now)
        assertEquals(origin, land.hours.first().start)
        assertEquals(Unknown, land.at(0)?.source)
        assertEquals(LandValue(61.0, Hourly), land.at(1)?.tempF)
    }

    @Test
    fun anEnsembleOnlyForecastKeepsItsThreeHourSteps() {
        val sparse =
            full.copy(
                hours =
                    (-1..18).map {
                        WeatherHour(origin + (3 * it - 1) * hour, tempF = 50.0 + it, precipIn = .3)
                    },
                hourlyStepMillis = 3 * hour,
            )
        val land = landForecast(sparse, yesterday, now)
        // The running step began an hour before this hour did.
        assertEquals(origin - hour, land.origin)
        val ahead = land.hours.filter { it.start >= land.origin }
        assertEquals(19, ahead.size)
        ahead.forEach { assertEquals(3 * hour, it.end - it.start) }
        // The amount belongs to all three hours, and the hours between have no value of their own.
        assertEquals(LandValue(.3, Hourly), ahead[1].precipIn)
        assertEquals(LandValue.Unknown, ahead[1].cloud)
        assertEquals(LandValue.Unknown, ahead[1].windMph)
        assertEquals(LandValue(51.0, Hourly), land.hourAt(origin + 4 * hour)?.tempF)
        val stops = checkNotNull(land.axis).stops.filter { it >= land.origin && it <= land.origin + 48 * hour }
        stops.zipWithNext { a, b -> assertEquals(3 * hour, b - a) }
        // Readings stay hourly.
        assertEquals(hour, land.hours.first().let { it.end - it.start })
    }

    @Test
    fun whileHoursAreBuiltOnlyDaysAreKnown() {
        val land = landForecast(full.copy(hours = emptyList(), building = true), null, now)
        assertTrue(land.hoursBuilding)
        assertTrue(land.hours.isEmpty())
        assertEquals(10, land.days.size)
        val axis = checkNotNull(land.axis)
        assertEquals(origin, axis.start)
        assertEquals(at("2026-06-20T04:00:00Z"), axis.end)
        // No hour is offered to stop on but now; after it come days.
        assertEquals(listOf(origin, at("2026-06-11T16:00:00Z")), axis.stops.take(2))
        assertNull(land.at(3))
        // A finished answer without hours is not an expired one either.
        assertEquals(land.days, landForecast(full.copy(hours = emptyList()), null, now).days)
    }

    @Test
    fun whileDaysAreBuiltTheLandEndsWithTheLastHour() {
        val land = landForecast(full.copy(days = emptyList(), dailyBuilding = true), null, now)
        assertTrue(land.daysBuilding)
        assertTrue(land.days.isEmpty())
        val axis = checkNotNull(land.axis)
        assertEquals(origin + 81 * hour, axis.end)
        assertEquals(1.0, axis.rulerX(origin + 81 * hour), 0.0)
        assertTrue(axis.stops.last() < axis.end)
    }

    @Test
    fun aSavedForecastDrawsTheSameLand() {
        val saved = full.copy(fetchedAt = now - 3 * hour)
        assertEquals(landForecast(full, yesterday, now), landForecast(saved, yesterday, now))
    }

    @Test
    fun anOldForecastOpensAtTheRealNowAndItsPastHoursAreNotReadings() {
        // The same run, nine hours on, and no station to ask.
        val later = now + 9 * hour
        val land = landForecast(full, null, later)
        assertEquals(origin + 9 * hour, land.origin)
        assertEquals(origin + 9 * hour, land.hours.first().start)
        assertEquals(LandValue(69.0, Hourly), land.hours.first().tempF)
        assertFalse(land.hasReading(origin + 3 * hour))
        assertTrue(land.hours.none { it.source == Station })
        assertEquals(land.origin, land.axis?.start)
        // With a station whose last report is four hours old, the hours between are unknown.
        val patchy = landForecast(full, history((0..5).map(::reading)), later)
        assertTrue(patchy.hasReading(origin + 5 * hour))
        for (k in 6..8) assertEquals(Unknown, patchy.at(k)?.source)
        assertEquals(LandValue(69.0, Hourly), patchy.at(9)?.tempF)
    }

    @Test
    fun anExpiredForecastHasNoLand() {
        val land = landForecast(full, null, now + 100 * hour)
        assertTrue(land.hours.isEmpty())
        assertTrue(land.days.isEmpty())
        assertNull(land.axis)
    }

    @Test
    fun withoutYesterdayTheLandBeginsAtNow() {
        for (none in listOf(null, history(emptyList()), history((-24..0).map { WeatherHour(origin + it * hour) }))) {
            val land = landForecast(full, none, now)
            assertEquals(origin, land.hours.first().start)
            assertEquals(origin, land.axis?.start)
            assertNull(land.station)
        }
    }

    @Test
    fun aPartOfYesterdayBeginsAtItsFirstReadingAndKeepsItsHoles() {
        val some = history(listOf(-24, -23).map { WeatherHour(origin + it * hour) } + listOf(-9, -8, -5, -2).map(::reading))
        val land = landForecast(full, some, now)
        assertEquals(origin - 9 * hour, land.hours.first().start)
        assertEquals(
            listOf(Station, Station, Unknown, Unknown, Station, Unknown, Unknown, Station, Unknown),
            land.hours.takeWhile { it.start < origin }.map { it.source },
        )
        // Readings older than the service's day belong to an earlier visit.
        val old = history(listOf(-70, -60).map(::reading))
        assertEquals(origin, landForecast(full, old, now).hours.first().start)
    }

    @Test
    fun outsideTheForecastGridThereIsOnlyThePresent() {
        val land = landForecast(Forecast(observation = full.observation, timeZone = "Atlantic/Reykjavik"), null, now)
        assertEquals(61.4, land.observation?.tempF)
        assertTrue(land.hours.isEmpty() && land.days.isEmpty())
        assertNull(land.axis)
        val nothing = landForecast(null, null, now)
        assertNull(nothing.observation)
        assertNull(nothing.axis)
    }

    @Test
    fun aMissingDayStaysUnknownAndBadDaysAreIgnored() {
        val patchy =
            full.copy(
                days =
                    listOf(day("2026-06-14"), day("not a date"), day("2026-06-09"), day("2026-06-10"), day("9999-01-01")) +
                        listOf(WeatherDay("2026-06-16"), day("2026-06-10", high = Double.NaN))
            )
        val land = landForecast(patchy, null, now)
        assertEquals((10..14).map { LocalDate.of(2026, 6, it) }, land.days.map { it.date })
        // Of two answers for one date the first counts, as in the rows of the daily list.
        assertEquals(LandValue(80.0, Daily), land.days[0].highF)
        assertFalse(land.days[3].known)
        assertEquals(LandValue.Unknown, land.days[3].highF)
        land.days.zipWithNext { a, b -> assertEquals(a.end, b.start) }
    }

    @Test
    fun aDaysHighMayComeFromItsHoursOnlyWhenAllOfThemAreThere() {
        val noHigh = full.copy(days = listOf(day("2026-06-10", high = null), day("2026-06-11", high = null)))
        val land = landForecast(noHigh, null, now)
        // Today is partly over, so its hours cannot tell its high.
        assertEquals(LandValue.Unknown, land.days[0].highF)
        // Tomorrow is hours 10 to 33 from now.
        assertEquals(LandValue(93.0, Hourly), land.days[1].highF)
        assertEquals(LandValue(60.0, Daily), land.days[1].lowF)
        val holed = noHigh.copy(hours = full.hours.filterNot { it.timeMillis == origin + 20 * hour })
        assertEquals(LandValue.Unknown, landForecast(holed, null, now).days[1].highF)
    }

    @Test
    fun daysOfTheClockChangeAreTheirRealLength() {
        for ((date, hours) in listOf("2026-03-08" to 23L, "2026-11-01" to 25L)) {
            val noon = LocalDate.parse(date).atTime(12, 0).atZone(ZoneId.of(ny)).toInstant().toEpochMilli()
            val start = noon - 30 * hour
            val f =
                Forecast(
                    hours = (0..79).map { WeatherHour(start + it * hour, tempF = it.toDouble()) },
                    days = (-1L..8L).map { day(LocalDate.parse(date).plusDays(it).toString()) },
                    timeZone = ny,
                )
            val land = landForecast(f, null, start)
            val changed = land.days.single { it.date.toString() == date }
            assertEquals(hours * hour, changed.end - changed.start)
            assertEquals(hours.toInt(), land.hours.count { it.start >= changed.start && it.start < changed.end })
            land.hours.zipWithNext { a, b -> assertEquals(a.end, b.start) }
        }
    }

    @Test
    fun inAZoneOfHalfHoursDaysBeginAtTheirOwnMidnight() {
        // 18:20 in London is 23:50 in Kolkata, ten minutes before Thursday.
        val there = full.copy(timeZone = "Asia/Kolkata")
        val wednesday = landForecast(there, null, now)
        assertEquals(LocalDate.of(2026, 6, 10), wednesday.days.first().date)
        assertEquals(at("2026-06-10T18:30:00Z"), wednesday.days[1].start)
        assertEquals(origin, wednesday.hours.first().start)
        val thursday = landForecast(there, null, now + 11 * 60_000)
        assertEquals(LocalDate.of(2026, 6, 11), thursday.days.first().date)
        assertEquals(origin, thursday.hours.first().start)
    }

    @Test
    fun repeatedUnsortedAndBrokenValuesDoNoHarm() {
        val messy =
            full.copy(
                timeZone = "Nowhere/Land",
                hourlyStepMillis = -5,
                hours =
                    full.hours.shuffled(Random(4)) + full.hours +
                        WeatherHour(origin + 2 * hour, tempF = null) +
                        WeatherHour(at("9998-01-01T00:00:00Z"), tempF = 1.0),
            )
        assertEquals(ZoneId.of("UTC"), landForecast(messy, yesterday, now).zone)
        val wild = full.copy(hours = full.hours.map { it.copy(tempF = Double.NaN, windMph = Double.POSITIVE_INFINITY) })
        landForecast(wild, null, now).hours.forEach {
            assertEquals(LandValue.Unknown, it.tempF)
            assertEquals(LandValue.Unknown, it.windMph)
            assertEquals(Hourly, it.dewpointF.source)
        }
    }

    /** Whatever is torn out, what remains is exactly what was given, where it was given. */
    @Test
    fun noValueIsEverInvented() {
        val random = Random(20260610)
        fun Double?.maybe() = takeIf { random.nextInt(5) > 0 }
        repeat(300) {
            val torn =
                full.copy(
                    hours =
                        full.hours.filter { random.nextInt(6) > 0 }.map {
                            it.copy(tempF = it.tempF.maybe(), cloud = it.cloud.maybe(), precipIn = it.precipIn.maybe())
                        },
                    days =
                        full.days.filter { random.nextInt(4) > 0 }.map {
                            it.copy(highF = it.highF.maybe(), lowF = it.lowF.maybe(), pop = it.pop.maybe())
                        },
                )
            val station = history(yesterday.hours.filter { random.nextInt(3) > 0 }.map { it.copy(tempF = it.tempF.maybe()) })
            val moment = now + random.nextLong(-2 * hour, 90 * hour)
            val land = landForecast(torn, station, moment)
            val given = torn.hours.associateBy { it.timeMillis }
            val read = station.hours.associateBy { it.timeMillis }
            land.hours.forEach { h ->
                val from = if (h.start < land.origin) read[h.start] else given[h.start]
                val mark = if (h.start < land.origin) Station else Hourly
                assertEquals(LandValue.of(from?.tempF, mark), h.tempF)
                assertEquals(LandValue.of(from?.cloud, mark), h.cloud)
                assertEquals(LandValue.of(from?.precipIn, mark), h.precipIn)
            }
            val dated = torn.days.associateBy { it.date }
            land.days.forEach { d ->
                val from = dated[d.date.toString()]
                assertEquals(LandValue.of(from?.pop, Daily), d.chance)
                if (d.highF.source == Daily) assertEquals(from?.highF, d.highF.value)
                if (from == null) assertFalse(d.known)
            }
            land.axis?.let { axis ->
                assertEquals(axis.stops, axis.stops.sorted().distinct())
                assertTrue(axis.stops.all { it >= axis.start && it < axis.end })
            }
        }
    }

    @Test
    fun theCapturedServerAnswerReadsAsItIs() {
        val f = WeatherParser.forecast(File("src/androidTest/assets/forecast-ui-nyc.json").readText(), 0)
        val time = f.hours[3].timeMillis + 10 * 60_000
        val land = landForecast(f, null, time)
        assertEquals(f.hours.drop(3).map { it.tempF }, land.hours.map { it.tempF.value })
        assertEquals(f.days.map { it.highF }, land.days.map { it.highF.value })
        assertNotNull(land.axis)
    }
}
