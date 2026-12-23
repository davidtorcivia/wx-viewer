package zone.disinfo.wx.ui

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import zone.disinfo.wx.WxState
import zone.disinfo.wx.data.AppSettings
import zone.disinfo.wx.data.Forecast
import zone.disinfo.wx.data.NetworkAvailability
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.ThemeMode
import zone.disinfo.wx.data.WeatherHistory
import zone.disinfo.wx.data.WeatherParser
import zone.disinfo.wx.forecastFixture

/** The moment a person chose on the real Weather page, through all that may interrupt them. */
@RunWith(AndroidJUnit4::class)
class WeatherMomentE2eTest {
    @get:Rule val compose = createComposeRule()
    private val restoration = StateRestorationTester(compose)
    private val place = Place("moment", "Moment fixture", 40.7128, -74.006)
    private lateinit var weather: MutableState<WxState>
    private lateinit var forecast: Forecast
    private var back: OnBackPressedDispatcher? = null

    @Test
    fun theChosenHourSurvivesTheActivityBeingRecreated() {
        showWeather()
        val atNow = temperature()
        node("hour_strip_3").performClick()
        val chosen = temperature()
        assertNotEquals("The fixture must change over six hours", atNow, chosen)

        restoration.emulateSavedInstanceStateRestore()
        node("hour_strip_3").assertIsSelected()
        assertEquals(chosen, temperature())
    }

    @Test
    fun theChosenHourSurvivesARefreshThatArrivesInParts() {
        showWeather()
        node("hour_strip_3").performClick()
        val chosen = temperature()

        publish(forecast.copy(hours = emptyList(), days = emptyList(), building = true, dailyBuilding = true))
        publish(forecast.copy(hours = emptyList(), building = true))
        publish(forecast.copy(fetchedAt = System.currentTimeMillis()))
        node("hour_strip_3").assertIsSelected()
        assertEquals(chosen, temperature())
    }

    @Test
    fun backLeavesTheChosenHourAndThenThePage() {
        showWeather()
        val atNow = temperature()
        assertFalse(canGoBack())
        node("hour_strip_3").performClick()
        compose.waitForIdle()
        assertTrue(canGoBack())
        compose.runOnIdle { checkNotNull(back).onBackPressed() }
        node("hour_strip_3").assertIsNotSelected()
        assertEquals(atNow, temperature())
        assertFalse(canGoBack())
    }

    @Test
    fun aChosenHourThatIsOverReturnsToNowEvenWhereAStationReportedIt() {
        prepareWeather()
        // The forecast still holds the hours that are over, and the station has read them all.
        val now = System.currentTimeMillis()
        val over = forecast.hours.filter { it.timeMillis + WX_HOUR <= now }
        weather.value =
            weather.value.copy(
                history = WeatherHistory("KTEST", "Test station", 3.0, over.map { it.copy(tempF = -40.0) })
            )
        var registry by mutableStateOf(SaveableStateRegistry(null) { true })
        var open by mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                if (open) Weather()
            }
        }
        compose.waitForIdle()
        val atNow = temperature()
        val passed = over.last { degrees(it.tempF, weather.value.settings.displayUnits) != atNow }.timeMillis
        node("hour_strip_3").performClick()
        compose.waitForIdle()
        assertTrue(canGoBack())

        // Hours go by while the page is away: what it kept is now a moment in the past.
        compose.runOnIdle {
            val chosen =
                forecast.hours.filter { it.timeMillis + WX_HOUR > now }[6].timeMillis
            var kept = 0
            val later =
                registry.performSave().mapValues { (_, values) ->
                    values.map { if (it == chosen) passed.also { kept++ } else it }
                }
            assertEquals("The page must have kept the chosen hour", 1, kept)
            open = false
            registry = SaveableStateRegistry(later) { true }
        }
        compose.waitForIdle()
        compose.runOnIdle { open = true }
        compose.waitForIdle()
        assertEquals(atNow, temperature())
        assertFalse("Back must not be spent on a choice nobody can see", canGoBack())
        // A registry hands out what nobody took back, so this also shows that the page read it.
        assertTrue(
            "The page must have taken the past hour back and dropped it",
            compose.runOnIdle { registry.performSave() }.values.none { passed in it },
        )
    }

    private fun showWeather() {
        prepareWeather()
        restoration.setContent { Weather() }
        compose.waitForIdle()
    }

    @Composable
    private fun Weather() {
        back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
        WxTheme(ThemeMode.LIGHT) { WebWeatherScreen(weather.value, {}, {}, {}) }
    }

    private fun prepareWeather() {
        val context = InstrumentationRegistry.getInstrumentation().context
        val now = System.currentTimeMillis()
        forecast = WeatherParser.forecast(forecastFixture(context, now).toString(), now).copy(station = null)
        weather =
            mutableStateOf(
                WxState(
                    settings =
                        AppSettings(
                            serverUrl = "https://wx-moment-e2e.invalid",
                            places = listOf(place),
                            locationEnabled = false,
                        ),
                    selectedPlaceId = place.id,
                    forecast = forecast,
                    networkAvailability = NetworkAvailability.OFFLINE,
                )
            )
    }

    private fun publish(next: Forecast) {
        compose.runOnIdle { weather.value = weather.value.copy(forecast = next) }
        compose.waitForIdle()
    }

    private fun canGoBack() = compose.runOnIdle { checkNotNull(back).hasEnabledCallbacks() }

    private fun node(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)

    private fun temperature() =
        node("hero_temperature").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }
}
