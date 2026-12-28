package zone.disinfo.wx

import android.Manifest
import android.os.Build
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsDisplayed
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
import org.junit.rules.TestName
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
    @OptIn(ExperimentalTestApi::class)
    @get:Rule val compose = createEmptyComposeRule(onMainThread())
    @get:Rule val name = TestName()
    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val store
        get() = SettingsStore(context)

    private lateinit var original: AppSettings
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun launchSettings() {
        // The sentence of an alert has words to change only while alerts are on and Android lets them through.
        val alertsOn = name.methodName.startsWith("threshold")
        if (alertsOn && Build.VERSION.SDK_INT >= 33)
            InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        original = store.load()
        store.save(
            AppSettings(
                serverUrl = "https://wx-settings-e2e.invalid",
                places =
                    listOf(
                        Place("denver", "Denver, CO", DENVER_LAT, DENVER_LON),
                        Place("pueblo", "Pueblo, CO", PUEBLO_LAT, PUEBLO_LON),
                    ),
                alerts = AlertSettings(enabled = alertsOn, enabledPlaceIds = setOf("denver", "pueblo")),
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
        manage("pueblo")
        compose.onNodeWithTag("rename_pueblo").performScrollTo().performClick()
        compose.onNodeWithTag("rename_place_name").performTextReplacement("Home")
        compose.onNodeWithTag("confirm_rename_place").performClick()
        assertEquals("Home", store.load().places.last().name)
        compose.onNodeWithTag("move_up_pueblo").performScrollTo().performClick()
        assertEquals(listOf("pueblo", "denver"), store.load().places.map { it.id })
        assertEquals(setOf("denver", "pueblo"), store.load().alerts.enabledPlaceIds)
        compose.onNodeWithTag("sheet_done").performClick()
        manage("denver")
        compose.onNodeWithTag("remove_denver").performScrollTo().performClick()
        assertEquals(listOf("pueblo"), store.load().places.map { it.id })
        assertEquals(setOf("pueblo"), store.load().alerts.enabledPlaceIds)
        assertFalse(store.load().alerts.enabled)
    }

    @Test
    fun undoRestoresPlaceOrderAndAlertChoiceUntilSomethingElseChanges() {
        val before = store.load()
        openWall()
        manage("denver")
        compose.onNodeWithTag("remove_denver").performScrollTo().performClick()
        compose.onNodeWithText("Removed Denver").assertExists()
        assertEquals(listOf("pueblo"), store.load().places.map { it.id })
        compose.onNodeWithTag("undo_remove_place").performScrollTo().performClick()
        assertEquals(before.places, store.load().places)
        assertEquals(before.alerts, store.load().alerts)
        compose.onNodeWithTag("removed_place").assertDoesNotExist()

        manage("pueblo")
        compose.onNodeWithTag("remove_pueblo").performScrollTo().performClick()
        compose.onNodeWithTag("removed_place").assertExists()
        manage("denver")
        compose.onNodeWithTag("rename_denver").performClick()
        compose.onNodeWithTag("rename_place_name").performTextReplacement("Home")
        compose.onNodeWithTag("confirm_rename_place").performClick()
        compose.onNodeWithTag("removed_place").assertDoesNotExist()
    }

    @Test
    fun thresholdIsNamedAndShowsItsValueWhileDragging() {
        // The head of the page stays: no pulling to reach the way out.
        compose.onNodeWithContentDescription("Back").assertIsDisplayed().performClick()
        compose.onNodeWithTag("tab_alerts").performClick()
        compose.onNodeWithTag("alert_page_hot").broughtIntoView().performClick()
        // The degrees in the sentence are the word that opens the slider.
        compose.onNodeWithTag("alert_sentence").tapWord("95°")
        val slider = compose.onNodeWithContentDescription("Heat: temperature reaches")
        slider.performScrollTo()
        fun value() = slider.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertEquals("95°F", value())
        slider.performTouchInput {
            down(center)
            // To the end, and on by the way a finger goes before it counts as dragging.
            moveTo(centerRight + Offset(viewConfiguration.touchSlop, 0f))
        }
        compose.waitForIdle()
        assertEquals("115°F", value())
        assertEquals(95.0, store.load().alerts.heatThresholdF, 0.0)
        slider.performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(115.0, store.load().alerts.heatThresholdF, 0.0)
    }
}
