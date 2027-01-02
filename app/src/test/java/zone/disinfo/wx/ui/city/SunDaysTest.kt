package zone.disinfo.wx.ui.city

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.press.DayLight
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.ui.webSunAltitude
import zone.disinfo.wx.ui.webSunHourAngle

/** Sunrise and sunset by the clock, as far as Alaska, where the sun stands highest at two and in June goes down after midnight. Hours of 2026, from the app's own formula of the sun. */
class SunDaysTest {
    private class Town(val lat: Double, val lon: Double, zone: String) {
        val zone: ZoneId = ZoneId.of(zone)
    }

    private val fairbanks = Town(64.84, -147.72, "America/Anchorage")
    private val anchorage = Town(61.2, -149.9, "America/Anchorage")
    private val nome = Town(64.50, -165.41, "America/Nome")
    private val utqiagvik = Town(71.29, -156.79, "America/Anchorage")
    private val honolulu = Town(21.31, -157.86, "Pacific/Honolulu")

    private val june = LocalDate.of(2026, 6, 21)
    private val december = LocalDate.of(2026, 12, 21)
    private val march = LocalDate.of(2026, 3, 20)

    private fun at(day: LocalDate, hour: Int, zone: ZoneId) = day.atTime(LocalTime.of(hour, 0)).atZone(zone).toInstant().toEpochMilli()

    private fun Town.days(day: LocalDate, many: Int = 1, hour: Int = 0, by: ZoneId = zone) = SunDays.of(lat, lon, at(day, hour, by), hour.toDouble(), many)

    private fun Town.day(day: LocalDate, by: ZoneId = zone) = days(day, by = by).single()

    private fun told(rise: Double, set: Double, noon: Double, day: DayLight) {
        assertEquals("rise", rise, day.sunrise, .05)
        assertEquals("set", set, day.sunset, .05)
        assertEquals("the middle", noon, day.noon, .06)
        assertTrue(day.seen && day.ends)
    }

    @Test
    fun aDayHasTheHoursOfItsPlace() {
        told(2.96, 24.80, 13.88, fairbanks.day(june))
        told(10.97, 14.67, 12.82, fairbanks.day(december))
        told(7.83, 20.13, 13.98, fairbanks.day(march))
        told(4.33, 23.72, 14.03, anchorage.day(june))
        told(10.23, 15.68, 12.97, anchorage.day(december))
        told(8.0, 20.25, 14.12, anchorage.day(march))
        told(8.4, 20.8, 14.6, utqiagvik.day(march))
        told(4.32, 25.80, 15.06, nome.day(june))
        told(5.83, 19.27, 12.55, honolulu.day(june))
        told(7.08, 17.92, 12.5, honolulu.day(december))
        told(6.58, 18.72, 12.65, honolulu.day(march))
    }

    @Test
    fun aDayWithoutANightAndANightWithoutADayHaveTheirMiddleWhereTheSunStandsHighest() {
        val light = utqiagvik.day(june)
        assertTrue(light.seen && !light.ends)
        assertEquals(14.48, light.noon, .05)
        val dark = utqiagvik.day(december)
        assertFalse(dark.seen)
        assertEquals(13.42, dark.noon, .05)
    }

    /** Just outside the Arctic Circle the night of June shrinks to less than a step of the search. That is a day without an end, and no polar night. */
    @Test
    fun noDayOfSummerIsDarkNearTheArcticCircle() {
        for (lat in listOf(65.66, 65.73, 65.8, 66.006, 66.2567, 66.36, 66.9, 67.1)) for (lon in listOf(-166.0719, -149.091, -141.0)) for (year in 2026..2029) {
            val town = Town(lat, lon, "America/Anchorage")
            for ((i, d) in town.days(LocalDate.of(year, 5, 1), 120).withIndex()) assertTrue("$lat, $lon, $year, day $i: ${d.sunrise} to ${d.sunset}", d.seen)
            // And in December the sun that hardly looks over the edge makes no endless day.
            for ((i, d) in town.days(LocalDate.of(year, 11, 20), 60).withIndex()) assertTrue("$lat, $lon, $year, winter day $i", !d.seen || d.ends)
        }
    }

    /** One call for the whole year, for its clock runs on through summer time. */
    @Test
    fun theYearGoesOnWithoutAStep() {
        for ((name, town) in listOf("Fairbanks" to fairbanks, "Nome" to nome, "Anchorage" to anchorage)) {
            val year = town.days(LocalDate.of(2026, 1, 1), 365)
            for ((i, d) in year.withIndex()) assertTrue("$name, day $i: ${d.sunrise} to ${d.sunset}", d.seen && d.ends && d.sunset - d.sunrise < 24)
            for ((a, b) in year.zipWithNext()) assertTrue("$name: ${a.sunrise} to ${a.sunset}, ${b.sunrise} to ${b.sunset}", abs(a.sunrise - b.sunrise) < .15 && abs(a.sunset - b.sunset) < .15)
        }
        // The clock of this year is an hour behind that of the summer.
        val late = { town: Town -> town.days(LocalDate.of(2026, 1, 1), 365).count { it.sunset + 1 > 24 } }
        assertTrue("Fairbanks ${late(fairbanks)}", late(fairbanks) in 40..52)
        assertTrue("Nome ${late(nome)}", late(nome) in 80..92)
        assertEquals(0, late(anchorage))
    }

    /** The days of most places are those that a search from midnight to midnight finds, to the last bit: whoever reads a sunset to the minute reads the same one. */
    @Test
    fun anOrdinaryDayIsWhatItWas() {
        for (town in listOf(Town(42.355, -71.07, "America/New_York"), Town(34.05, -118.24, "America/Los_Angeles"), honolulu, anchorage)) {
            val start = at(LocalDate.of(2026, 1, 1), 5, town.zone)
            SunDays.of(town.lat, town.lon, start, 5.0, 365).forEachIndexed { day, d ->
                val heights = (0..144).map { webSunAltitude(start + ((it * (1 / 6.0) + 24 * day - 5.0) * 3_600_000).toLong(), town.lat, town.lon) - -.833 }
                fun hour(i: Int) = (i - 1 + heights[i - 1] / (heights[i - 1] - heights[i])) * (1 / 6.0)
                assertEquals(hour((1..144).first { heights[it - 1] <= 0 && heights[it] > 0 }), d.sunrise, 0.0)
                assertEquals(hour((1..144).last { heights[it - 1] > 0 && heights[it] <= 0 }), d.sunset, 0.0)
            }
        }
    }

    /** In Utqiagvik each kind of day comes once a year and in one piece. */
    @Test
    fun theMidnightSunAndThePolarNightAreInOnePiece() {
        val year = utqiagvik.days(LocalDate.of(2026, 1, 1), 365)
        val kinds = year.map { if (!it.seen) "dark" else if (!it.ends) "light" else "day" }.fold(emptyList<String>()) { all, k -> if (all.lastOrNull() == k) all else all + k }
        assertEquals(listOf("dark", "day", "light", "day", "dark"), kinds)
        // From 10 May, when it rises and does not set, to 1 August, when it sets and has not risen.
        assertEquals(LocalDate.of(2026, 5, 10) to LocalDate.of(2026, 8, 1), year.indexOfFirst { !it.ends }.let { LocalDate.of(2026, 1, 1).plusDays(it.toLong()) } to year.indexOfLast { !it.ends }.let { LocalDate.of(2026, 1, 1).plusDays(it.toLong()) })
    }

    @Test
    fun itDoesNotMatterWhenItIsAskedOrForHowManyDays() {
        val whole = fairbanks.days(june, 4)
        for (hour in listOf(9, 23)) fairbanks.days(june, 4, hour).zip(whole).forEach { (a, b) ->
            assertEquals(b.sunrise, a.sunrise, .001)
            assertEquals(b.sunset, a.sunset, .001)
        }
        val before = SunDays.of(fairbanks.lat, fairbanks.lon, at(june, 0, fairbanks.zone), 0.0, 3, first = -1)
        assertEquals(whole[0].sunset, before[1].sunset, 0.0)
        assertEquals(fairbanks.day(june.minusDays(1)).sunset, before[0].sunset, .001)
    }

    /** The clock of the press runs on through the night of 8 March, in which the clocks on the wall leave out an hour. */
    @Test
    fun theChangeToSummerTimeMovesNothing() {
        val days = anchorage.days(LocalDate.of(2026, 3, 7), 3, 12)
        for ((a, b) in days.zipWithNext()) assertTrue(abs(a.sunrise - b.sunrise) < .1 && abs(a.sunset - b.sunset) < .1)
        assertEquals("by the new clock", anchorage.day(LocalDate.of(2026, 3, 9)).sunset - 1, days[2].sunset, .01)
    }

    /** Without a forecast the phone's own clock is asked, wherever the place is. */
    @Test
    fun aPlaceReadByAFarClockHasAnOrdinaryDay() {
        for (zone in listOf("America/New_York", "Europe/Berlin", "Asia/Tokyo", "Pacific/Auckland", "UTC").map(ZoneId::of)) for (month in 1..12) {
            val start = LocalDate.of(2026, month, 15)
            val days = honolulu.days(start, 11, by = zone)
            for (d in days) assertTrue("$zone, $start: ${d.sunrise} to ${d.sunset}", d.seen && d.ends && d.sunset - d.sunrise in 10.5..13.6 && d.noon in -.5..24.5)
            for ((a, b) in days.zipWithNext()) assertEquals("$zone, $start", a.noon, b.noon, .05)
        }
        told(-6.18, 7.24, .53, honolulu.day(june, ZoneId.of("Europe/Berlin")))
    }

    /** Every rise and set is one: the sun stands at the edge, and it goes up or down. */
    @Test
    fun theSunStandsAtTheEdgeThen() {
        for (town in listOf(fairbanks, nome, anchorage, utqiagvik, honolulu)) {
            val start = at(LocalDate.of(2026, 1, 1), 0, town.zone)
            fun height(day: Int, c: Double) = webSunAltitude(start + ((c + 24 * day) * 3_600_000).toLong(), town.lat, town.lon) + .833
            town.days(LocalDate.of(2026, 1, 1), 365).forEachIndexed { i, d ->
                assertEquals("the highest stand of day $i", 0.0, webSunHourAngle(start + ((d.noon + 24 * i) * 3_600_000).toLong(), town.lon), if (d.seen && d.ends) 5.0 else .01)
                if (d.seen && d.ends) {
                    assertTrue(height(i, d.sunrise - .1) < 0 && height(i, d.sunrise + .1) > 0)
                    assertTrue(height(i, d.sunset - .1) > 0 && height(i, d.sunset + .1) < 0)
                }
            }
        }
    }

    @Test
    fun theMoonShinesInTheShortNightAndNotWhereThereIsNone() {
        fun moons(town: Town, day: LocalDate) = town.days(day, 30).let { days -> days to SunDays.moons(Place("x", "x", town.lat, town.lon), at(day, 0, town.zone), 0.0, days) }
        val (days, nights) = moons(fairbanks, june)
        assertEquals(30, nights.size)
        // A moon that is told for the night of June is up after the sun has gone at 24.8 and before it is back at 27.
        val shown = nights.indices.filter { nights[it].from < 36 }
        assertTrue("no moon in a month", shown.isNotEmpty())
        for (i in shown) assertTrue(nights[i].to > days[i].sunset && nights[i].from < days.getOrElse(i + 1) { days[i] }.sunrise + 24)
        assertTrue(moons(utqiagvik, june).second.all { it.from == 36.0 })
    }
}
