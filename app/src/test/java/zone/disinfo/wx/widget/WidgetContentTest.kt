package zone.disinfo.wx.widget

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test
import zone.disinfo.wx.data.*
import zone.disinfo.wx.ui.WX_HOUR

class WidgetContentTest {
    private val zone = ZoneId.of("America/New_York")
    private val nyc = Place("nyc", "New York, NY", 40.7128, -74.006)
    private val now = ZonedDateTime.of(2026, 6, 12, 15, 20, 0, 0, zone).toInstant().toEpochMilli()
    private val thisHour = now - 20 * 60_000L

    private fun forecast(observedAgo: Long = 12 * 60_000L, wet: IntRange = IntRange.EMPTY) =
        Forecast(
            observation = Observation(now - observedAgo, tempF = 74.0, cloud = 10.0),
            // The day falls one degree an hour from 80 at 3 PM.
            hours =
                (0..30).map {
                    WeatherHour(
                        thisHour + it * WX_HOUR,
                        tempF = 80.0 - it,
                        cloud = 10.0,
                        precipIn = if (it in wet) .2 else 0.0,
                    )
                },
            days = listOf(WeatherDay("2026-06-12", highF = 85.0, lowF = 60.0)),
            timeZone = zone.id,
            fetchedAt = now,
        )

    private fun content(
        forecast: Forecast? = forecast(),
        age: Long = 5 * 60_000L,
        place: Place? = nyc,
        units: DisplayUnits = Units.IMPERIAL,
        device: ZoneId = zone,
    ) = widgetContent(place, forecast?.let { CachedForecast(it, age) }, units, now, device)

    @Test
    fun recentObservationIsShownWithItsTime() {
        val shown = content()
        assertEquals("74°", shown.temperature)
        assertEquals("Observed 3:08 PM", shown.status.first())
        assertEquals("Rest of day 72° to 80°", shown.range.first())
        assertEquals("4PM", shown.hours.first().label)
        assertEquals(
            "New York, NY. 74°. Sunny. Rest of day 72° to 80°. Observed 3:08 PM. " +
                "Next hours: 4 PM 79°, 5 PM 78°, 6 PM 77°, 7 PM 76°.",
            shown.description,
        )
    }

    @Test
    fun anOldObservationGivesWayToTheForecastForThisHour() {
        val shown = content(forecast(observedAgo = 3 * WX_HOUR), age = 3 * WX_HOUR)
        assertEquals("80°", shown.temperature)
        assertEquals(listOf("Forecast for 3 PM · saved 3 h ago", "Saved 3 h ago"), shown.status)
    }

    @Test
    fun anExpiredForecastShowsNoNumbers() {
        val shown = content(age = 6 * WX_HOUR + 1)
        assertNull(shown.temperature)
        assertTrue(shown.hours.isEmpty() && shown.range.isEmpty())
        assertEquals("New York, NY. Forecast out of date. Saved 6 h ago. Tap to update.", shown.description)
        assertEquals("Saved 3 days ago", content(age = 3 * 24 * WX_HOUR).status.last())
    }

    @Test
    fun missingForecastAndMissingPlaceSaySo() {
        assertEquals("No forecast saved yet", content(null).headline.first())
        assertNull(content(null).sky!!.cloud)
        val nowhere = content(place = null)
        assertNull(nowhere.sky)
        assertEquals("No place saved. Tap to choose one.", nowhere.description)
    }

    @Test
    fun unitsAndClockFollowTheSettings() {
        val shown =
            content(units = UnitPreferences(TemperatureUnit.C, clockFormat = ClockFormat.H24))
        assertEquals("23°", shown.temperature)
        assertEquals("Observed 15:08", shown.status.first())
        assertEquals("16", shown.hours.first().label)
    }

    @Test
    fun aPlaceInAnotherTimeZoneNamesItsZone() {
        assertEquals("Observed 3:08 PM EDT", content(device = ZoneId.of("UTC")).status.first())
    }

    @Test
    fun theNextChangeOutranksTheConditionWhenShort() {
        assertEquals(
            listOf(
                "Sunny. Rain starting around 6 PM",
                "Rain starting around 6 PM",
                "Rain around 6 PM",
                "Sunny",
            ),
            content(forecast(wet = 3..6)).headline,
        )
        val raining = forecast(wet = 0..4).copy(observation = null)
        assertEquals("Rain, ending around 8 PM", content(raining).headline.first())
        assertEquals(PrecipKind.RAIN, content(raining).sky!!.precipitation)
    }

    @Test
    fun rangeIsWithheldWhenTheRestOfTheDayIsIncomplete() {
        val partial = forecast().let { it.copy(hours = it.hours.take(3)) }
        assertTrue(content(partial).range.isEmpty())
    }

    @Test
    fun placeNamesShortenWithoutLosingWhichPlace() {
        val portland = Place("p", "Portland, Multnomah County, Oregon", 45.5, -122.6)
        assertEquals(
            listOf("Portland, Multnomah County, Oregon", "Portland, Oregon", "Portland"),
            content(place = portland).place,
        )
    }

    @Test
    fun theWidgetNeverClaimsToKnowTheCurrentLocation() {
        val here = Place("here", "Current location", 40.7, -74.0, isCurrent = true)
        assertEquals(listOf("Last known location"), content(place = here).place)
        assertTrue(
            content(place = nyc.copy(isCurrent = true))
                .description
                .startsWith("New York, NY, your last known location.")
        )
    }

    @Test
    fun widgetFollowsTheSelectedPlaceAndFallsBackToTheFirst() {
        val boston = Place("bos", "Boston, MA", 42.36, -71.06)
        val here = Place("here", "Queens, NY", 40.7, -73.8, isCurrent = true)
        val settings = AppSettings(places = listOf(nyc, boston), currentPlace = here)
        assertEquals("bos", widgetPlace(settings, "bos")!!.id)
        assertEquals("nyc", widgetPlace(settings, "removed")!!.id)
        assertEquals("nyc", widgetPlace(settings, "here")!!.id)
        assertEquals("here", widgetPlace(settings.copy(locationEnabled = true), null)!!.id)
        assertNull(widgetPlace(AppSettings(places = emptyList()), "nyc"))
    }
}
