package zone.disinfo.wx.ui

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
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

    private fun showWeather() {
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
        restoration.setContent {
            back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            WxTheme(ThemeMode.LIGHT) { WebWeatherScreen(weather.value, {}, {}, {}) }
        }
        compose.waitForIdle()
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
