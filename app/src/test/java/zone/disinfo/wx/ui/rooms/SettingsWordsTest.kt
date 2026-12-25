package zone.disinfo.wx.ui.rooms

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.*

class SettingsWordsTest {
    private val now = Instant.parse("2026-12-22T19:00:00Z").toEpochMilli()
    private val place = Place("nyc", "New York, NY", 40.7, -74.0)
    private val forecast = Forecast(Observation(now, tempF = 68.0, gustMph = 50.0), (0..5).map { WeatherHour(now + it * 3_600_000L, precipIn = .1, snowIn = 2.0) }, timeZone = "America/New_York")
    private fun say(units: DisplayUnits, forecast: Forecast? = this.forecast, place: Place? = this.place) = unitSentence(place, forecast, units, now).joinToString("") { it.text }

    @Test
    fun theWeatherIsToldInTheUnits() {
        assertEquals("It is 68°F in New York at 2:00 PM. Gusts are at 50 mph, with 0.6 in of rain to come.", say(UnitPreferences()))
        assertEquals("It is 20°C in New York at 14:00. Gusts are at 80 km/h, with 15 mm of rain to come.", say(UnitPreferences(TemperatureUnit.C, WindUnit.KMH, PrecipitationUnit.MM, ClockFormat.H24)))
    }

    /** With no forecast, offline or before a place is chosen, the units can be changed all the same; and no word is of snow. */
    @Test
    fun everyUnitCanAlwaysBeChanged() {
        for (told in listOf(forecast, Forecast(), null)) for (at in listOf(place, null)) {
            val words = unitSentence(at, told, UnitPreferences(), now)
            assertEquals(setOf(Setting.Temperature, Setting.Clock, Setting.Wind, Setting.Rain), words.mapNotNull { it.setting }.toSet())
            assertTrue(words.none { it.text.contains("snow", ignoreCase = true) })
        }
        assertTrue(say(UnitPreferences(), null).startsWith("Temperatures are in °F, wind in mph and rain in inches. The clock says "))
    }

    @Test
    fun everyThemeHasItsWord() = assertEquals(4, ThemeMode.entries.map(::darkWord).toSet().size)
}
