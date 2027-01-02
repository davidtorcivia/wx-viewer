package zone.disinfo.wx.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class KeptWeatherTest {
    /** 2026-01-10, ten in the morning in New York. */
    private val now = 1_768_057_200_000L
    private val hour = 3_600_000L

    private fun hours(from: Long, count: Int, temp: Double) = List(count) { WeatherHour(from + it * hour, tempF = temp) }
    private fun days(from: Int, count: Int, high: Double) = List(count) { WeatherDay("2026-01-%02d".format(from + it), highF = high) }

    private val saved =
        Forecast(Observation(now - 3 * hour, tempF = 30.0), hours(now - 3 * hour, 48, 30.0), days(10, 10, 35.0), "America/New_York",
            fetchedAt = now - 3 * hour, sourceRun = "old", dailySourceRun = "old", station = ForecastStation("KNYC", 2.0))

    private fun answer(hours: List<WeatherHour> = emptyList(), days: List<WeatherDay> = emptyList(), building: Boolean = false, dailyBuilding: Boolean = false) =
        Forecast(Observation(now, tempF = 41.0), hours, days, "America/New_York", building = building, dailyBuilding = dailyBuilding, fetchedAt = now, sourceRun = "new", dailySourceRun = "new")

    @Test
    fun anAnswerThatIsNotWholeTakesNoHoursAndNoDaysFromThePage() {
        val shown = answer(building = true, dailyBuilding = true).orFuller(saved, now)
        assertEquals(saved.hours, shown.hours)
        assertEquals(saved.days, shown.days)
        assertEquals("the observation is the new one", 41.0, shown.currentTemperature(now)!!, 0.0)
        assertEquals("and the page goes on saying how old the rest is", saved.fetchedAt, shown.fetchedAt)
        assertEquals("old", shown.sourceRun)
        assertEquals("KNYC", shown.station!!.id)
        assertTrue(shown.building)
        assertEquals("the next one of the kind changes nothing", shown, answer(building = true, dailyBuilding = true).orFuller(shown, now))
    }

    @Test
    fun theAirOfTheMorningIsNotThatOfTheEvening() {
        val report = OutlookParser.air("""{"air": null, "pollen": null}""", now)
        assertSame(report, report.whileItHolds(now + 3 * hour))
        assertNull(report.whileItHolds(now + 3 * hour + 1))
        assertNull((null as AirReport?).whileItHolds(now))
    }

    @Test
    fun newHoursComeThoughTheDaysAreStillMade() {
        val shown = answer(hours(now, 48, 41.0), dailyBuilding = true).orFuller(saved, now)
        assertEquals(41.0, shown.hours.first().tempF!!, 0.0)
        assertEquals("new", shown.sourceRun)
        assertEquals(saved.days, shown.days)
        assertEquals("old", shown.dailySourceRun)
        assertEquals(saved.fetchedAt, shown.fetchedAt)
    }

    @Test
    fun theFinishedAnswerAndOneThatLacksNothingReplaceAll() {
        val whole = answer(hours(now, 24, 41.0), days(10, 7, 45.0))
        assertSame("a shorter one that is finished is what the server has to say", whole, whole.orFuller(saved, now))
        val full = answer(hours(now, 48, 41.0), days(10, 10, 45.0), building = true)
        assertSame(full, full.orFuller(saved, now))
        val first = answer(building = true)
        assertSame("nothing is there to keep", first, first.orFuller(null, now))
    }

    @Test
    fun hoursThatHavePassedAreNoReasonToKeepAForecast() {
        val old = saved.copy(hours = hours(now - 60 * hour, 48, 30.0), days = days(1, 9, 30.0))
        val first = answer(building = true, dailyBuilding = true)
        assertSame(first, first.orFuller(old, now))
    }

    @Test
    fun ofTwoOfOneAgeTheOneOnThePageStays() {
        val twin = saved.copy(observation = Observation(now, tempF = 41.0))
        assertSame(twin, younger(twin, saved))
        assertSame(saved, younger(saved.copy(fetchedAt = saved.fetchedAt - 1), saved))
        assertSame(saved, younger(null, saved))
        assertSame(saved, younger(saved, null))
    }

    @Test
    fun aFailedRequestLeavesTheLiveRainUntilItsOwnTimeIsOver() {
        val rain = RainNowcast(now - 2 * 60_000, 60, List(121) { 35.0 }, List(121) { false }, null, now - 60_000)
        assertSame(rain, rain.whileItHolds(now))
        assertSame(rain, rain.whileItHolds(now + 8 * 60_000))
        assertNull("a scan of eleven minutes ago tells nothing of now", rain.whileItHolds(now + 9 * 60_000))
        assertNull((null as RainNowcast?).whileItHolds(now))
        assertNotEquals("what is said tells the two apart", rainTrouble(rain, false), rainTrouble(null, false))
    }

    @Test
    fun aFixAFewMetresOnIsNoOtherPlaceAndFindsWhatWasSaved() {
        val here = Place("here", "Hoboken", 40.7440, -74.0324, true, 1)
        val beside = here.copy(name = "Current location", lat = 40.7441, updatedAt = 2)
        val away = here.copy(lat = 45.6770, lon = -111.0429)
        val a = Place("a", "A", 1.0, 1.0)
        assertTrue(areSamePlaces(listOf(here, a), listOf(beside, a)))
        assertTrue(!areSamePlaces(listOf(here, a), listOf(away, a)) && !areSamePlaces(listOf(here, a), listOf(here)))
        val saved = HereSaved.read(HereSaved.write(here))!!
        assertEquals(here.lat to here.lon, saved.lat to saved.lon)
        assertSame(saved, HereSaved.standsFor(beside, saved))
        assertNull(HereSaved.standsFor(away, saved))
        assertNull("a place of one's own list has its own weather", HereSaved.standsFor(beside.copy(isCurrent = false), saved))
        assertNull(HereSaved.read("nowhere".toByteArray()))
    }
}
