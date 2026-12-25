package zone.disinfo.wx

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import zone.disinfo.wx.data.AlertSettings
import zone.disinfo.wx.data.AppSettings
import zone.disinfo.wx.data.ClockFormat
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.PrecipitationUnit
import zone.disinfo.wx.data.SettingsStore
import zone.disinfo.wx.data.TemperatureUnit
import zone.disinfo.wx.data.ThemeMode
import zone.disinfo.wx.data.WindUnit

/** Settings parity exercised through the real activity and persisted Android preferences. */
@RunWith(AndroidJUnit4::class)
class SettingsParityIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val store
        get() = SettingsStore(context)

    private lateinit var original: AppSettings
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun launchSettings() {
        original = store.load()
        store.save(
            AppSettings(
                serverUrl = "https://wx-settings-e2e.invalid",
                places =
                    listOf(
                        Place("nyc", "New York, NY", 40.7128, -74.006),
                        Place("brooklyn", "Brooklyn, NY", 40.6782, -73.9442),
                    ),
                alerts = AlertSettings(enabledPlaceIds = setOf("nyc", "brooklyn")),
            )
        )
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.onNodeWithTag("settings").performClick()
    }

    @After
    fun restore() {
        if (::scenario.isInitialized) scenario.close()
        if (::original.isInitialized) store.save(original)
    }

    @Test
    fun independentUnitsAndThemeSurviveColdLaunch() {
        choose("settings_sentence", "°F", "units_metric")
        // Choosing Celsius must not implicitly choose metric wind or precipitation.
        assertEquals(WindUnit.MPH, store.load().displayUnits.windUnit)
        assertEquals(PrecipitationUnit.IN, store.load().displayUnits.precipitationUnit)
        choose("settings_sentence", "mph", "units_wind_kts")
        choose("settings_sentence", " in", "units_precip_mm", instead = "inches")
        choose("settings_sentence", ":", "units_clock_24")
        choose("settings_dark", "", "theme_dark")
        val persisted = store.load()
        assertEquals(TemperatureUnit.C, persisted.displayUnits.temperatureUnit)
        assertEquals(WindUnit.KNOTS, persisted.displayUnits.windUnit)
        assertEquals(PrecipitationUnit.MM, persisted.displayUnits.precipitationUnit)
        assertEquals(ClockFormat.H24, persisted.displayUnits.clockFormat)
        assertEquals(ThemeMode.DARK, persisted.themeMode)
        assertFalse(persisted.alerts.enabled)
        assertFalse(persisted.backgroundLocationEnabled)
        scenario.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.onNodeWithTag("settings").performClick()
        open("settings_sentence", "°C")
        compose.onNodeWithTag("units_metric").assertIsSelected()
        compose.onNodeWithTag("sheet_done").performClick()
        open("settings_sentence", "kt")
        compose.onNodeWithTag("units_wind_kts").assertIsSelected()
        compose.onNodeWithTag("sheet_done").performClick()
        open("settings_sentence", "mm", instead = "millimeters")
        compose.onNodeWithTag("units_precip_mm").assertIsSelected()
        compose.onNodeWithTag("sheet_done").performClick()
        open("settings_sentence", ":")
        compose.onNodeWithTag("units_clock_24").assertIsSelected()
        compose.onNodeWithTag("sheet_done").performClick()
        open("settings_dark", "always")
        compose.onNodeWithTag("theme_dark").assertIsSelected()
    }

    /** Opens the choices of the word that holds [part]; [instead]: what stands there as long as there is no forecast. */
    private fun open(sentence: String, part: String, instead: String = part) {
        val node = compose.onNodeWithTag(sentence)
        try {
            node.tapWord(part)
        } catch (error: AssertionError) {
            if (instead == part) throw error
            node.tapWord(instead)
        }
    }

    private fun choose(sentence: String, part: String, tag: String, instead: String = part) {
        open(sentence, part, instead)
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        // One of several shuts its sheet, and is chosen when it is opened again.
        compose.onNodeWithTag(tag).assertDoesNotExist()
    }

    /** The places are arranged on their wall: Settings gives way to it. */
    private fun openWall() {
        compose.onNodeWithTag("settings_close").performClick()
        compose.onNodeWithTag("find_place").performClick()
    }

    private fun manage(id: String) = compose.onNodeWithTag("place_print_$id").performScrollTo().performTouchInput { longClick() }

    @Test
    fun renameReorderAndRemovePreserveOtherAlertSelections() {
        openWall()
        manage("brooklyn")
        compose.onNodeWithTag("rename_brooklyn").performScrollTo().performClick()
        compose.onNodeWithTag("rename_place_name").performTextReplacement("Home")
        compose.onNodeWithTag("confirm_rename_place").performClick()
        assertEquals("Home", store.load().places.last().name)
        compose.onNodeWithTag("move_up_brooklyn").performScrollTo().performClick()
        assertEquals(listOf("brooklyn", "nyc"), store.load().places.map { it.id })
        assertEquals(setOf("nyc", "brooklyn"), store.load().alerts.enabledPlaceIds)
        compose.onNodeWithTag("sheet_done").performClick()
        manage("nyc")
        compose.onNodeWithTag("remove_nyc").performScrollTo().performClick()
        assertEquals(listOf("brooklyn"), store.load().places.map { it.id })
        assertEquals(setOf("brooklyn"), store.load().alerts.enabledPlaceIds)
        assertFalse(store.load().alerts.enabled)
    }

    @Test
    fun undoRestoresPlaceOrderAndAlertChoiceUntilSomethingElseChanges() {
        val before = store.load()
        openWall()
        manage("nyc")
        compose.onNodeWithTag("remove_nyc").performScrollTo().performClick()
        compose.onNodeWithText("Removed New York").assertExists()
        assertEquals(listOf("brooklyn"), store.load().places.map { it.id })
        compose.onNodeWithTag("undo_remove_place").performScrollTo().performClick()
        assertEquals(before.places, store.load().places)
        assertEquals(before.alerts, store.load().alerts)
        compose.onNodeWithTag("removed_place").assertDoesNotExist()

        manage("brooklyn")
        compose.onNodeWithTag("remove_brooklyn").performScrollTo().performClick()
        compose.onNodeWithTag("removed_place").assertExists()
        manage("nyc")
        compose.onNodeWithTag("rename_nyc").performClick()
        compose.onNodeWithTag("rename_place_name").performTextReplacement("Home")
        compose.onNodeWithTag("confirm_rename_place").performClick()
        compose.onNodeWithTag("removed_place").assertDoesNotExist()
    }

    @Test
    fun thresholdIsNamedAndShowsItsValueWhileDragging() {
        compose.onNodeWithContentDescription("Back").performScrollTo().performClick()
        compose.onNodeWithTag("tab_alerts").performClick()
        compose.onNodeWithTag("alert_page_hot").performScrollTo().performClick()
        // The degrees in the sentence are the word that opens the slider.
        compose.onNodeWithTag("alert_sentence").tapWord("95°")
        val slider = compose.onNodeWithContentDescription("Heat: temperature reaches")
        slider.performScrollTo()
        fun value() = slider.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertEquals("95°F", value())
        slider.performTouchInput {
            down(center)
            moveTo(centerRight)
        }
        compose.waitForIdle()
        assertEquals("115°F", value())
        assertEquals(95.0, store.load().alerts.heatThresholdF, 0.0)
        slider.performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(115.0, store.load().alerts.heatThresholdF, 0.0)
    }
}
