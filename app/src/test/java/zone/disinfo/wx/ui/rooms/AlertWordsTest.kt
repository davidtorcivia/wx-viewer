package zone.disinfo.wx.ui.rooms

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.*

class AlertWordsTest {
    private val now = Instant.parse("2026-12-22T16:00:00Z").toEpochMilli()
    private val places = listOf(Place("nyc", "New York, NY", 40.7, -74.0), Place("bos", "Boston, MA", 42.4, -71.1), Place("mia", "Miami, FL", 25.8, -80.2), Place("la", "Los Angeles, CA", 34.0, -118.2))
    private fun settings(change: AlertSettings.() -> AlertSettings = { this }) = AppSettings(places = places, alerts = AlertSettings(enabled = true, enabledPlaceIds = setOf("nyc", "bos")).change())
    private fun say(page: AlertPage, settings: AppSettings = settings()) = alertSentence(page, settings).joinToString("") { it.text }

    @Test
    fun everyAlertIsOneSentence() {
        assertEquals("Tell me 30 minutes before any rain, snow or ice in New York or Boston.", say(AlertPage.Rain))
        assertEquals("Pass on every official warning for New York or Boston.", say(AlertPage.Warnings))
        assertEquals("Let me sleep from 10 PM to 7 AM.", say(AlertPage.Quiet))
        assertEquals("Tell me up to 12 hours before gusts reach 35 mph.", say(AlertPage.Wind))
        assertEquals("Tell me up to 1 hour before it reaches 95°.", say(AlertPage.Hot, settings { copy(lookaheadHours = 1) }))
        assertEquals("Tell me up to 12 hours before it falls to 20°.", say(AlertPage.Cold))
        assertEquals("Tell me up to 12 hours before any rain or any snow in an hour.", say(AlertPage.Downpour))
        assertEquals("Tell me up to 12 hours before 0.5 in of rain in an hour.", say(AlertPage.Downpour, settings { copy(rainThresholdIn = .5, types = types - AlertType.SNOW) }))
        assertEquals("Keep watch where I last was, too.", say(AlertPage.WithMe))
        assertEquals("Keep watch wherever I go, too.", say(AlertPage.WithMe, settings().copy(backgroundLocationEnabled = true)))
    }

    /** Whatever the old page could set, some word of the new one opens. */
    @Test
    fun everyChoiceHasItsWord() {
        val open = AlertPage.entries.flatMap { alertSentence(it, settings()) }.mapNotNull { it.choice }.toSet()
        assertEquals(AlertChoice.entries.toSet(), open)
        assertEquals(AlertType.entries.toSet(), AlertPage.entries.flatMap { it.types }.toSet())
    }

    @Test
    fun placesAndKindsStayShort() {
        assertEquals("no place yet", whereWord(settings { copy(enabledPlaceIds = emptySet()) }))
        assertEquals("New York and 3 more places", whereWord(settings { copy(enabledPlaceIds = places.map { it.id }.toSet()) }))
        assertEquals("Tell me 30 minutes before heavy rain where I am.", say(AlertPage.Rain, settings { copy(enabledPlaceIds = emptySet(), currentLocationEnabled = true, types = setOf(AlertType.RADAR_RAIN), liveRainIntensity = RainIntensity.HEAVY) }))
        assertEquals("rain, snow or more", kindsWord(AlertPage.Rain.types - AlertType.RADAR_SLEET))
        assertEquals("sleet or freezing rain", kindsWord(setOf(AlertType.RADAR_SLEET, AlertType.RADAR_FREEZING_RAIN)))
    }

    @Test
    fun oneIsTurnedOffAndTheOthersStay() {
        for (page in AlertPage.entries) {
            val on = page.turned(settings(), true)
            val off = page.turned(on, false)
            assertTrue(page.name, page.isOn(on))
            assertFalse(page.name, page.isOn(off))
            for (other in AlertPage.entries) if (other != page) assertEquals("${page.name} moves ${other.name}", other.isOn(on), other.isOn(off))
            assertEquals("Off", alertValue(page, off, 0))
        }
    }

    @Test
    fun theLineOverTheSentenceIsHonest() {
        fun line(settings: AppSettings, page: AlertPage = AlertPage.Rain, blocked: Boolean = false, at: Long = 0) = alertState(page, settings, blocked, false, at, now)
        assertEquals("Alerts are on", line(settings()))
        assertTrue(line(settings(), at = now).startsWith("Alerts are on. Last look "))
        assertEquals("Nothing will be sent", line(settings(), blocked = true))
        assertEquals("Nothing will be sent", line(settings { copy(enabled = false) }))
        assertEquals("Nothing will be sent, no place is chosen", line(settings { copy(enabledPlaceIds = emptySet()) }))
        assertEquals("Nothing will be sent until your position is known", line(settings { copy(enabledPlaceIds = emptySet(), currentLocationEnabled = true) }))
        assertEquals("This one is off. The others are on.", line(settings { copy(types = types - AlertType.WIND) }, AlertPage.Wind))
        assertEquals("Quiet all day", line(settings { copy(quietHoursEnabled = true, quietStartHour = 5, quietEndHour = 5) }))
    }

    @Test
    fun theForecastIsOnlyToldWhereThereIsOne() {
        val units = UnitPreferences()
        for (page in AlertPage.entries) assertNull(alertAhead(page, null, units, now))
        assertNull(alertAhead(AlertPage.Hot, Forecast(), units, now))
        val hours = (0..30).map { WeatherHour(now + it * 3_600_000L, tempF = 40.0 + it, gustMph = if (it == 6) 50.0 else 20.0) }
        val forecast = Forecast(hours = hours, timeZone = "America/New_York")
        assertEquals("Gusts of 20 mph now, 50 mph at 5 PM.", alertAhead(AlertPage.Wind, forecast, units, now))
        assertEquals("The warmest ahead is 70°, on Wednesday.", alertAhead(AlertPage.Hot, forecast, units, now))
        assertEquals("The coldest ahead is 40°, today.", alertAhead(AlertPage.Cold, forecast, units, now))
    }
}
