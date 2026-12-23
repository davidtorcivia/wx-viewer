package zone.disinfo.wx.ui

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.*

class AlertChoicesTest {
    private val us = UnitPreferences()
    private val metric =
        UnitPreferences(
            TemperatureUnit.C,
            WindUnit.KMH,
            PrecipitationUnit.MM,
            ClockFormat.H24,
        )
    private val noon = 1_766_491_200_000L
    private val nyc = Place("nyc", "New York, NY", 40.7, -74.0)
    private val boston = Place("boston", "Boston, MA", 42.4, -71.1)
    private val miami = Place("miami", "Miami, FL", 25.8, -80.2)
    private val here = Place("here", "Brooklyn, NY", 40.6, -73.9, true, noon - 60_000)
    private val allowed = LocationPermission(foreground = true, background = true, deviceOn = true)

    private fun settings(change: AlertSettings.() -> AlertSettings) =
        AppSettings(
            places = listOf(nyc, boston, miami),
            alerts = AlertSettings(enabled = true, enabledPlaceIds = setOf("nyc")).change(),
        )

    @Test
    fun stopsAreRoundNumbersInTheUnitsShown() {
        assertTrue(ThresholdStops.heat(metric).map { degrees(it, metric) }.contains("35°"))
        assertEquals(ThresholdStops.heat(metric).size, ThresholdStops.heat(metric).map { degrees(it, metric) }.toSet().size)
        assertTrue(ThresholdStops.wind(metric).all { wind(it, metric).substringBefore(' ').toInt() % 5 == 0 })
        for (knots in listOf(us.copy(windUnit = WindUnit.KNOTS)))
            assertTrue(ThresholdStops.wind(knots).all { wind(it, knots).substringBefore(' ').toInt() % 5 == 0 })
        for (units in listOf(us, metric)) {
            val rain = ThresholdStops.rain(units).map { rainThreshold(it, units) }
            val snow = ThresholdStops.snow(units).map { snowThreshold(it, units) }
            assertEquals("Every stop reads differently", rain.size, rain.toSet().size)
            assertEquals("Every stop reads differently", snow.size, snow.toSet().size)
        }
    }

    @Test
    fun stopsAscendAndStayWithinWhatSettingsAccept() {
        for (units in listOf(us, metric, us.copy(windUnit = WindUnit.KNOTS))) {
            val ranges =
                listOf(
                    ThresholdStops.rain(units) to 0.001..20.0,
                    ThresholdStops.snow(units) to 0.01..100.0,
                    ThresholdStops.wind(units) to 1.0..300.0,
                    ThresholdStops.heat(units) to -100.0..160.0,
                    ThresholdStops.cold(units) to -100.0..160.0,
                )
            for ((stops, range) in ranges) {
                assertEquals(stops.sorted().distinct(), stops)
                assertTrue(stops.all { it in range })
            }
        }
    }

    @Test
    fun defaultsAreStopsSoTheSliderStartsWhereTheLabelSays() {
        val defaults = AlertSettings()
        fun onStop(stops: List<Double>, value: Double) =
            assertTrue(abs(stops[ThresholdStops.nearest(stops, value)] - value) < 1e-9)
        onStop(ThresholdStops.rain(us), defaults.rainThresholdIn)
        onStop(ThresholdStops.snow(us), defaults.snowThresholdIn)
        onStop(ThresholdStops.wind(us), defaults.windThresholdMph)
        onStop(ThresholdStops.heat(us), defaults.heatThresholdF)
        onStop(ThresholdStops.cold(us), defaults.coldThresholdF)
    }

    @Test
    fun amountsReadInTheChosenUnits() {
        assertEquals("Any amount", rainThreshold(0.01, metric))
        assertEquals("0.25\" in an hour", rainThreshold(0.25, us))
        assertEquals("6 mm in an hour", rainThreshold(6 / 25.4, metric))
        assertEquals("1.25\" in an hour", snowThreshold(1.25, us))
        assertEquals("2.5 cm in an hour", snowThreshold(2.5 / 2.54, metric))
        assertEquals("12 AM", quietHour(0, us))
        assertEquals("12 PM", quietHour(12, us))
        assertEquals("22:00", quietHour(22, metric))
    }

    @Test
    fun overviewSaysWhyNothingWouldBeSent() {
        fun overview(s: AppSettings, blocked: Boolean = false, location: Boolean = false) =
            alertOverview(s, blocked, location, noon)
        assertTrue(overview(settings { copy(enabled = false) }).startsWith("Off."))
        assertTrue(overview(settings { this }, blocked = true).contains("nothing can be sent"))
        assertTrue(overview(settings { copy(enabledPlaceIds = emptySet()) }).contains("no place"))
        assertTrue(overview(settings { copy(types = emptySet()) }).contains("nothing is chosen"))
        assertEquals("On for New York.", overview(settings { this }))
        assertEquals(
            "On for New York, Boston and 1 more.",
            overview(settings { copy(enabledPlaceIds = setOf("nyc", "boston", "miami")) }),
        )
        val withLocation =
            settings { copy(currentLocationEnabled = true) }
                .copy(locationEnabled = true, currentPlace = here)
        assertEquals("On for New York and your location.", overview(withLocation, location = true))
        // The choice is kept while location is paused, but it reaches nobody.
        assertEquals("On for New York.", overview(withLocation))
        val locationOnly =
            withLocation.copy(alerts = withLocation.alerts.copy(enabledPlaceIds = emptySet()))
        assertTrue(overview(locationOnly).contains("your location is paused"))
        val allDay = settings { copy(quietHoursEnabled = true, quietStartHour = 7) }
        assertTrue(overview(allDay).endsWith("Quiet all day."))
        assertTrue(quietRange(allDay.alerts, us).startsWith("All day"))
    }

    @Test
    fun locationNotesNameTheCauseAndItsFix() {
        val off = AppSettings()
        val on = off.copy(locationEnabled = true, currentPlace = here)
        val moving = on.copy(backgroundLocationEnabled = true)
        assertEquals(LocationFix.USE, currentLocationNote(off, allowed, noon).fix)
        assertEquals(
            LocationFix.USE,
            currentLocationNote(on, allowed.copy(foreground = false, background = false), noon).fix,
        )
        assertTrue(currentLocationNote(on, allowed, noon).works)
        assertFalse(currentLocationNote(on, allowed, noon + 7 * WX_HOUR).works)
        assertTrue(currentLocationNote(on, allowed, noon + 7 * WX_HOUR).text.contains("6 hours old"))
        assertEquals(LocationFix.ALWAYS, movingLocationNote(moving, allowed.copy(background = false)).fix)
        assertEquals(
            LocationFix.DEVICE_SETTINGS,
            movingLocationNote(moving, allowed.copy(deviceOn = false)).fix,
        )
        assertEquals(null, movingLocationNote(moving, allowed).fix)
        // Both rows depend on the same grant, so neither may claim to work without it.
        assertFalse(currentLocationNote(moving, allowed.copy(background = false), noon).works)
    }

    @Test
    fun lastCheckGivesItsTime() {
        assertEquals("No check yet", lastCheck("anything", 0, noon, us))
        assertTrue(lastCheck("Alerts are off", noon, noon, us).startsWith("Waiting"))
        val text = lastCheck("Checked 1 place; 0 alerts sent", noon, noon, us)
        assertTrue(text, text.startsWith("Last check ") && text.endsWith("0 alerts sent"))
    }
}
