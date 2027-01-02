package zone.disinfo.wx

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.takeScreenshot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import org.junit.runner.RunWith
import zone.disinfo.wx.data.AppSettings
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.RainNowcastParser
import zone.disinfo.wx.data.RainRequestCache
import zone.disinfo.wx.data.SettingsStore
import zone.disinfo.wx.data.Units
import zone.disinfo.wx.ui.assertRadarControlsAtFieldTop

/**
 * Real activity, Compose navigation, production SettingsStore and offline cache. The fixture is
 * confined to the test APK/cache; no fake values ship in the app. Run on a disposable emulator with
 * connectedDebugAndroidTest.
 */
@RunWith(AndroidJUnit4::class)
class WeatherAppE2eTest {
    @get:Rule val compose = createEmptyComposeRule()
    @get:Rule val testName = TestName()
    private val instrumentation
        get() = InstrumentationRegistry.getInstrumentation()

    private val context
        get() = instrumentation.targetContext

    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var originalSettings: AppSettings
    private lateinit var fixtureSettings: AppSettings
    private lateinit var cacheKey: String
    private lateinit var fixtureDetailDay: String
    private var previousCached: String? = null

    @Before
    fun launchWithOfflineForecast() {
        resetDisplayFixtureCaches()
        instrumentation.setInTouchMode(true)
        // A fixture position is used; permission prevents the real onResume reconciliation
        // from removing it. As with GrantPermissionRule, keep this grant until the emulator
        // run ends: revoking permission here would kill the active instrumentation process.
        if (
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) !=
                PackageManager.PERMISSION_GRANTED
        ) {
            if (Build.VERSION.SDK_INT >= 28) {
                instrumentation.uiAutomation.grantRuntimePermission(
                    context.packageName,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                )
            } else {
                val descriptor =
                    instrumentation.uiAutomation.executeShellCommand(
                        "pm grant ${context.packageName} ${Manifest.permission.ACCESS_COARSE_LOCATION}"
                    )
                ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() }
            }
        }
        val store = SettingsStore(context)
        originalSettings = store.load()
        val now = System.currentTimeMillis()
        // A reserved .invalid host cannot accidentally send fixture location data to a server.
        fixtureSettings =
            AppSettings(
                serverUrl =
                    if (testName.methodName.startsWith("typedPrecipitation"))
                        "https://wx-typed-e2e.invalid"
                    else if (testName.methodName.startsWith("unknownLive"))
                        "https://wx-unknown-e2e.invalid"
                    else if (testName.methodName.startsWith("dryLive")) "https://wx-dry-e2e.invalid"
                    else "https://wx-e2e.invalid",
                currentPlace = Place("here", "Current location", PUEBLO_LAT, PUEBLO_LON, true, now),
                locationEnabled = true,
            )
        store.save(fixtureSettings)
        val fixture = forecastFixture(instrumentation.context, now)
        // Behind the 48 hours, so that it has a page of its own; a nearer one opens at its noon.
        fixtureDetailDay = fixture.getJSONArray("daily").getJSONObject(4).getString("date")
        val body = fixture.toString()
        val place = requireNotNull(fixtureSettings.currentPlace)
        val canonical =
            fixtureSettings.serverUrl +
                "|" +
                String.format(Locale.US, "lat=%.4f&lon=%.4f", place.lat, place.lon)
        cacheKey =
            MessageDigest.getInstance("SHA-256")
                .digest(canonical.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        val cache = context.getSharedPreferences("wx_forecasts_v1", Context.MODE_PRIVATE)
        previousCached = cache.getString(cacheKey, null)
        check(
            cache
                .edit()
                .putString(
                    cacheKey,
                    JSONObject().put("fetchedAt", now).put("body", body).toString(),
                )
                .commit()
        )
        if (
            testName.methodName.startsWith("typedPrecipitation") ||
                testName.methodName.startsWith("unknownLive") ||
                testName.methodName.startsWith("dryLive")
        ) {
            seedSyntheticPrecipitation(
                now,
                testName.methodName.startsWith("unknownLive"),
                testName.methodName.startsWith("dryLive"),
            )
        }
        // The page shows once by itself how its hours are turned. Here only a finger turns them.
        cityPageHasNodded(context)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        // Disk cache decoding is asynchronous; an idle loading shell is not the loaded screen.
        compose.assertShows(here, 68, 30_000)
        // A fresh launch in touch mode stands at Now, with the ways to everything else in sight.
        assertEquals(0, hour())
        compose.onNodeWithTag("toggle_theme").assertDoesNotExist()
        for (tag in listOf("find_place", "settings", "tab_details", "tab_weather")) compose.onNodeWithTag(tag).assertIsDisplayed()
        compose.onNodeWithTag("tab_weather").assertIsSelected()
        screenshot("weather-launch-before-interaction")
        compose.assertShows(here, 68)
    }

    private val here get() = requireNotNull(fixtureSettings.currentPlace)

    /** The stop at which the page stands: 0 is now. */
    private fun hour() = compose.hoursOf(here).fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current.toInt()

    /** What stands on the screen as text, where it holds [what]. */
    private fun texts(what: Regex) = compose.onAllNodes(
        SemanticsMatcher("has a text with $what") { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { what.containsMatchIn(it.text.replace('\u00a0', ' ')) } == true },
        useUnmergedTree = true,
    )

    private fun openDetails() {
        compose.onNodeWithTag("tab_details").performClick()
        compose.onNodeWithText("Close").assertIsDisplayed()
    }

    private fun closeDetails() {
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithText("Close").assertDoesNotExist()
        compose.onNodeWithTag("tab_details").assertIsDisplayed()
    }

    @After
    fun restoreDeviceState() {
        if (::scenario.isInitialized) {
            runCatching {
                File(deviceArtifactDirectory(context), "weather-final-${testName.methodName}.txt")
                    .writeText(compose.onRoot(useUnmergedTree = true).printToString())
                screenshot("weather-final-${testName.methodName}")
            }
            scenario.close()
        }
        if (::originalSettings.isInitialized) SettingsStore(context).save(originalSettings)
        if (::cacheKey.isInitialized) {
            context
                .getSharedPreferences("wx_forecasts_v1", Context.MODE_PRIVATE)
                .edit()
                .apply {
                    if (previousCached == null) remove(cacheKey)
                    else putString(cacheKey, previousCached)
                }
                .commit()
        }
    }

    @Test
    fun cachedForecastRendersAndSearchCanCloseAndReopen() {
        screenshot("weather-offline-fixture")
        fun openSearch() {
            compose.onNodeWithTag("find_place").performClick()
            compose.onNodeWithTag("places_find").performScrollTo().performClick()
        }
        openSearch()
        compose.onNodeWithTag("place_search").assertIsDisplayed().performTextInput("Brooklyn")
        // Close while a real request is pending, then reopen: no stale query or dialog state.
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("page_close").performClick()
        compose.onNodeWithTag("place_search").assertDoesNotExist()
        openSearch()
        compose
            .onNodeWithTag("place_search")
            .assert(
                SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(""))
            )
        compose.onNodeWithTag("page_close").performClick()
        compose.assertShows(here, 68)
    }

    @Test
    fun insecureServerIsRejectedAndMetricChoiceSurvivesColdLaunch() {
        compose.onNodeWithTag("settings").performClick()
        compose.onNodeWithTag("settings_source").tapWord("")
        compose
            .onNodeWithTag("server_url")
            .performScrollTo()
            .performTextReplacement("http://unsafe.example")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("save_server").performScrollTo().performClick()
        compose.onNodeWithText("Server must use HTTPS").assertIsDisplayed()
        assertEquals(fixtureSettings.serverUrl, SettingsStore(context).load().serverUrl)
        compose.onNodeWithTag("sheet_done").performClick()
        compose.onNodeWithTag("settings_sentence").tapWord("°F")
        compose.onNodeWithTag("units_metric").performScrollTo().performClick()
        assertEquals(Units.METRIC, SettingsStore(context).load().units)
        // What is chosen shuts its sheet, and is found chosen when that is opened again.
        compose.onNodeWithTag("units_metric").assertDoesNotExist()
        compose.onNodeWithTag("settings_sentence").tapWord("°C")
        compose.onNodeWithTag("units_metric").performScrollTo().assertIsSelected()
        screenshot("settings-metric")
        compose.onNodeWithTag("sheet_done").performClick()
        compose.onNodeWithContentDescription("Back").assertIsDisplayed().performClick()
        scenario.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.assertShows(here, 20, 30_000)
        compose.onNodeWithTag("settings").performClick()
        compose.onNodeWithTag("settings_sentence").tapWord("°C")
        compose.onNodeWithTag("units_metric").performScrollTo().assertIsSelected()
    }

    @Test
    fun currentAndSavedAlertOptInsStayIndependentAndDefaultOff() {
        compose.onNodeWithTag("tab_alerts").performClick().assertIsSelected()
        compose.onNodeWithText("Alerts are off.").assertIsDisplayed()
        compose.onNodeWithTag("alerts_all").performScrollTo().performClick()
        compose.onNodeWithTag("enable_alerts").assertIsOff()
        compose.onNodeWithTag("alerts_where").performScrollTo().performClick()
        compose.onNodeWithTag("alerts_current_location").performScrollTo().assertIsOff()
        compose
            .onNodeWithTag("alerts_place_nyc")
            .performScrollTo()
            .assertIsOff()
            .performClick()
            .assertIsOn()
        var settings = SettingsStore(context).load()
        assertFalse(settings.alerts.enabled)
        assertFalse(settings.alerts.currentLocationEnabled)
        assertEquals(setOf("nyc"), settings.alerts.enabledPlaceIds)
        compose
            .onNodeWithTag("alerts_current_location")
            .performScrollTo()
            .performClick()
            .assertIsOn()
        compose.onNodeWithTag("alerts_place_nyc").performScrollTo().performClick().assertIsOff()
        settings = SettingsStore(context).load()
        assertTrue(settings.alerts.currentLocationEnabled)
        assertTrue(settings.alerts.enabledPlaceIds.isEmpty())
        assertFalse(settings.alerts.enabled)
        screenshot("alerts-independent-targets")
        compose.onNodeWithTag("sheet_done").performClick()
        compose.onNodeWithTag("tab_weather").performClick()
        compose.assertShows(here, 68)
    }

    @Test
    fun repeatedRadarAndPlumeNavigationReturnsToUsableForecast() {
        repeat(2) {
            compose.openPlainRadar()
            compose.onNodeWithTag("tab_radar").assertIsSelected()
            if (it == 0) {
                compose.onNodeWithTag("radar_scrubber").assertIsDisplayed()
                compose.onNodeWithTag("radar_overlay").assertIsDisplayed()
                assertRadarControlsAtFieldTop(compose)
                screenshot("radar-controls-offline-endpoint")
                compose.onNodeWithTag("radar_legend_collapse").performClick()
                compose.onNodeWithTag("radar_legend_expand").assertIsDisplayed()
                assertRadarControlsAtFieldTop(compose)
                screenshot("radar-controls-collapsed-offline-endpoint")
                compose.onNodeWithTag("radar_legend_expand").performClick()
                compose.onNodeWithTag("radar_overlay").assertIsDisplayed()
                assertRadarControlsAtFieldTop(compose)
                compose.onNodeWithTag("radar_overlay").performClick()
                compose.onNodeWithText("Satellite", useUnmergedTree = true).assertIsDisplayed()
                screenshot("radar-overlay-selector-offline-endpoint")
                androidx.test.espresso.Espresso.pressBack()
                compose.onNodeWithTag("tab_radar").assertIsSelected()
                compose.onNodeWithTag("radar_field").assertIsDisplayed()
            } else {
                // Back leads the way that one came: to the painted map.
                androidx.test.espresso.Espresso.pressBack()
                compose.awaitTag("map_mark")
                compose.onNodeWithTag("radar_field").assertDoesNotExist()
                compose.onNodeWithTag("tab_radar").assertIsSelected()
            }
            compose.onNodeWithTag("tab_plumes").performClick().assertIsSelected()
            compose.onNodeWithTag("room_plumes").assertIsDisplayed()
            compose.onNodeWithTag("tab_weather").performClick().assertIsSelected()
            compose.assertShows(here, 68)
        }
        screenshot("weather-after-native-map-navigation")
    }

    /** What of the next hour stands under Details: the worst that falls, when it comes and when it clears. */
    @Test
    fun typedPrecipitationIsNamedWithItsMinutesUnderDetails() {
        openDetails()
        val line = Regex("^Heavy freezing rain in (1\\d|20) min · clears in (6\\d|70) min$")
        compose.waitUntil(30_000) { texts(line).fetchSemanticsNodes().isNotEmpty() }
        texts(line).assertCountEquals(1)[0].broughtIntoView()
        compose.onNodeWithText("Coverage through", substring = true).assertDoesNotExist()
        screenshot("live-precipitation-five-types-synthetic")
        closeDetails()
        assertPageSaysThatItWillFall()
    }

    @Test
    fun unknownLivePrecipitationNeverShowsDryModelHeadline() {
        openDetails()
        val line = Regex("^Precipitation nearby in the next hour$")
        compose.waitUntil(30_000) { texts(line).fetchSemanticsNodes().isNotEmpty() }
        texts(line).assertCountEquals(1)[0].broughtIntoView()
        // Nobody knows that it is rain.
        texts(Regex("^(Rain|Snow) (nearby|in|for)")).assertCountEquals(0)
        compose.onNodeWithText("Model shows a dry", substring = true).assertDoesNotExist()
        screenshot("live-precipitation-unknown-synthetic")
        closeDetails()
        assertPageSaysThatItWillFall()
    }

    /** The words of Now count with what the radar sees coming, whatever the model says. */
    private fun assertPageSaysThatItWillFall() {
        val falls = Regex("rain|shower|snow|sleet|storm|drizzle|precipitation", RegexOption.IGNORE_CASE)
        compose.waitUntil(5_000) { falls.containsMatchIn(compose.weatherOf(here).orEmpty()) }
        assertEquals(0, hour())
    }

    @Test
    fun dryLivePrecipitationOccupiesNoUiSpace() {
        lateinit var model: WxViewModel
        scenario.onActivity { model = ViewModelProvider(it)[WxViewModel::class.java] }
        compose.waitUntil(30_000) { model.state.rainNowcast != null }
        openDetails()
        // Details stands there whole, and nothing in it is of the next hour.
        compose.onNodeWithText("Wind").assertExists()
        texts(Regex("in the next hour|for the next hour|clears in \\d+ min")).assertCountEquals(0)
        compose.onNodeWithText("LIVE RADAR", substring = true).assertDoesNotExist()
        compose.onNodeWithText("No precipitation in the available samples").assertDoesNotExist()
        screenshot("weather-dry-no-imminent-panel")
    }

    @Test
    fun weatherSectionsRenderAndDetailsExpandInPlace() {
        // The hours, and behind them the days.
        val range = compose.hoursOf(here).fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].range
        assertTrue("only $range", range.endInclusive > 48)
        // Details of the hour come and go in place.
        openDetails()
        for (fact in listOf("Wind", "Sky")) compose.onNodeWithText(fact).broughtIntoView()
        screenshot("weather-details-of-now")
        closeDetails()
        compose.onNodeWithText("Wind").assertDoesNotExist()
        compose.assertShows(here, 68)
        // Ten days, and one of them opened.
        val day = fixtureDetailDay
        compose.onNodeWithTag("tab_ten days").performClick()
        compose.onNodeWithTag("ten_days").assertIsDisplayed()
        compose.onNodeWithTag("day_$day").broughtIntoView()
        val name = compose.onNodeWithTag("day_$day").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        screenshot("weather-ten-days")
        compose.onNodeWithTag("day_$day").performClick()
        compose.onNodeWithTag("ten_days").assertDoesNotExist()
        compose.waitUntil(5_000) { compose.weatherOf(here)?.substringBefore('.') == name.substringBefore('.') }
        assertTrue("${hour()} is an hour", hour() > 40)
        // Its details are those of a day.
        openDetails()
        compose.onNodeWithText("Temperature").broughtIntoView()
        screenshot("weather-details-of-a-day")
        closeDetails()
        compose.onNodeWithTag("tab_now").performClick()
        compose.assertShows(here, 68)
        assertEquals(0, hour())
    }

    /** The picture and the strip of hours under it: a stroke aside turns the hours at once, one upwards opens Details and leaves the hour. */
    @Test
    fun quickScrubsPinSelectionAndVerticalMotionOpensDetails() {
        val page = compose.hoursOf(here)
        for (onStrip in listOf(false, true)) {
            fun TouchInjectionScope.y(share: Float) = if (onStrip) height + 20.dp.toPx() - (.75f - share) * height else height * share
            val before = hour()
            page.performTouchInput {
                down(Offset(width * .82f, y(.75f)))
                moveTo(Offset(width * .28f, y(.75f)), delayMillis = 24)
                moveTo(Offset(width * .72f, y(.75f)), delayMillis = 24)
                moveTo(Offset(width * .18f, y(.75f)), delayMillis = 24)
            }
            // All of this was faster than any finger that waits to be understood.
            val pinned = hour()
            assertTrue("A fast stroke aside must turn the hours, on the strip: $onStrip, from $before to $pinned", pinned > before)
            val said = compose.weatherOf(here)
            page.performTouchInput {
                // A finger that has stood still throws nothing.
                advanceEventTime(200)
                up()
            }
            compose.waitForIdle()
            assertEquals("Finger-up must preserve the last selected time", pinned, hour())
            assertEquals(said, compose.weatherOf(here))
            page.performTouchInput {
                val x = width * .5f
                down(Offset(x, y(.75f)))
                moveTo(Offset(x, y(.65f)), delayMillis = 24)
                moveTo(Offset(x, y(.4f)), delayMillis = 64)
                moveTo(Offset(x, y(.4f)), delayMillis = 200)
                up()
            }
            compose.onNodeWithText("Close").assertIsDisplayed()
            assertEquals("A stroke upwards must not change the hour", pinned, hour())
            closeDetails()
            assertEquals(pinned, hour())
        }
        screenshot("weather-fast-scrub-and-details")
    }

    /**
     * Exercise the actual repository cache/parser and full Activity; never send fixture locations.
     */
    private fun seedSyntheticPrecipitation(now: Long, unknown: Boolean, dry: Boolean = false) =
        runBlocking {
            val scan = now / 60_000 * 60
            fun phase(index: Int) =
                if (unknown) "unrecognized future phase"
                else
                    when (index) {
                        in 30..39 -> "snow"
                        in 40..49 -> "wet snow"
                        in 50..59 -> "sleet"
                        in 60..69 -> "freezing rain"
                        else -> "rain"
                    }
            val body =
                JSONObject()
                    .put("time", scan)
                    .put("step", 60)
                    .put("dbz", JSONArray((0..120).map { if (!dry && it in 20..69) 35 else 0 }))
                    .put(
                        "rate",
                        JSONArray(
                            (0..120).map {
                                if (!dry && it in 60..69) 8.0
                                else if (!dry && it in 20..59) 1.5 else 0.0
                            }
                        ),
                    )
                    .put("kind", JSONArray((0..120).map(::phase)))
                    .put(
                        "rain",
                        if (dry) JSONObject.NULL
                        else
                            JSONObject()
                                .put("start", scan + 20 * 60)
                                .put("end", scan + 70 * 60)
                                .put("peak", "heavy")
                                .put("rate", 8.0)
                                .put(
                                    "kind",
                                    if (unknown) "unrecognized future phase" else "freezing rain",
                                ),
                    )
            val key = fixtureSettings.serverUrl + "|nowcast|lat=38.2544&lon=-104.6091"
            RainRequestCache.shared.get(key) { RainNowcastParser.parse(body.toString(), now) }
        }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        val directory = deviceArtifactDirectory(context)
        // AndroidX enables hardware drawing and redraws all roots (including menus)
        // before capturing the next frame; raw UiAutomation can return a stale test frame.
        val bitmap = takeScreenshot()
        File(directory, "$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }
}
