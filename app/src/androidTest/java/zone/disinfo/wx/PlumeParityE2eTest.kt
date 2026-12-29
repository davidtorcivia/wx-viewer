package zone.disinfo.wx

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.sin
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import org.junit.runner.RunWith
import zone.disinfo.wx.data.*

/** Production Activity/navigation/renderers with explicitly synthetic cached ensemble data. */
@RunWith(AndroidJUnit4::class)
class PlumeParityE2eTest {
    @get:Rule val compose = createEmptyComposeRule()
    @get:Rule val name = TestName()
    private val instrumentation
        get() = InstrumentationRegistry.getInstrumentation()

    private val context
        get() = instrumentation.targetContext

    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var original: AppSettings
    private var prefBackup: Map<String, *> = emptyMap<String, Any>()
    private lateinit var cacheKey: String
    private var forecastBackup: String? = null
    private val server = "https://wx-plume-ui-synthetic.invalid"
    private val painted get() = name.methodName.contains("River", ignoreCase = true)

    @Suppress("UNCHECKED_CAST")
    private fun ensembleCache(): MutableMap<String, EnsembleData> {
        val field = EnsembleRepository::class.java.getDeclaredField("cache")
        field.isAccessible = true
        return field.get(null) as MutableMap<String, EnsembleData>
    }

    @Before
    fun startActivity() {
        resetDisplayFixtureCaches()
        original = SettingsStore(context).load()
        SettingsStore(context).save(AppSettings(serverUrl = server, places = listOf(PUEBLO), paintedMap = painted))
        val pref = context.getSharedPreferences("ensemble_view", Context.MODE_PRIVATE)
        prefBackup = pref.all.toMap()
        pref
            .edit()
            .clear()
            .putString("model", "refs")
            .putString("station", "JFK")
            .putString("mode", "bands")
            .putBoolean("knots", true)
            .commit()
        val fixture = forecastFixture(instrumentation.context)
        fixture.put("station", JSONObject().put("id", "JFK").put("km", 18.7))
        val place = PUEBLO
        val canonical =
            server + "|" + String.format(Locale.US, "lat=%.4f&lon=%.4f", place.lat, place.lon)
        cacheKey =
            MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray()).joinToString("") {
                "%02x".format(it)
            }
        val forecast = context.getSharedPreferences("wx_forecasts_v1", Context.MODE_PRIVATE)
        forecastBackup = forecast.getString(cacheKey, null)
        forecast
            .edit()
            .putString(
                cacheKey,
                JSONObject()
                    .put("fetchedAt", System.currentTimeMillis())
                    .put("body", fixture.toString())
                    .toString(),
            )
            .commit()
        val snow = name.methodName.contains("Snow")
        val cache = ensembleCache()
        for (age in 0..3) {
            val cycle = EnsembleCycle.latest().previous(age)
            for (param in
                listOf(
                    "3hrly-TMP",
                    "Total-QPF",
                    "3hrly-QPF",
                    "3h-10mWND",
                    "Total-SNO",
                    "3hrly-SNO",
                )) {
                fun value(hour: Int): Double =
                    when (param) {
                        "3hrly-TMP" -> 64 + sin(hour / 9.0) * 8 - age * 1.5
                        "3h-10mWND" -> 12 + sin(hour / 7.0) * 4 + age
                        "Total-QPF" -> hour * .006 + age * .04
                        "3hrly-QPF" -> if (hour in 15..30) .07 else .0
                        "Total-SNO" -> if (snow) hour * .055 else 0.0
                        else -> if (snow && hour in 12..36) .3 else 0.0
                    }
                val spread =
                    when (param) {
                        "3hrly-TMP" -> 4.0
                        "3h-10mWND" -> 3.0
                        "Total-SNO" -> if (snow) .4 else .0
                        else -> .02
                    }
                val mean =
                    (0..60 step 3).map { hour ->
                        val v = value(hour)
                        EnsemblePoint(
                            cycle.epoch + hour * ENSEMBLE_HOUR,
                            v,
                            if (param == "3hrly-TMP") v - spread
                            else (v - spread).coerceAtLeast(0.0),
                            if (param == "3hrly-TMP") v - spread * .5
                            else (v - spread * .5).coerceAtLeast(0.0),
                            v + spread * .5,
                            v + spread,
                        )
                    }
                val series =
                    mapOf(
                        "Mean" to mean,
                        "RRFS" to
                            (0..84).map { hour ->
                                EnsemblePoint(
                                    cycle.epoch + hour * ENSEMBLE_HOUR,
                                    value(hour) + (if (param == "3hrly-TMP") 1.0 else 0.0),
                                )
                            },
                    )
                cache["$server/JFK/refs/${cycle.epoch}/$param"] =
                    EnsembleData(series, cycle, "refs")
            }
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        if (painted) return
        compose.waitUntil(20_000) {
            compose.onAllNodesWithTag("hero_temperature").fetchSemanticsNodes().any { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.contains("68") } ==
                    true
            }
        }
        compose.onNodeWithTag("hero_temperature").assertTextContains("68", substring = true)
    }

    @After
    fun restore() {
        if (::scenario.isInitialized) {
            // Capture the actual final tree/screen before Activity teardown, even on assertion
            // failure.
            runCatching {
                val dir = deviceArtifactDirectory(context)
                File(dir, "plumes-final-${name.methodName}.txt")
                    .writeText(compose.onRoot(useUnmergedTree = true).printToString())
                screenshot("plumes-final-${name.methodName}-synthetic")
            }
            scenario.close()
        }
        SettingsStore(context).save(original)
        context
            .getSharedPreferences("ensemble_view", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply {
                prefBackup.forEach { (key, value) ->
                    when (value) {
                        is String -> putString(key, value)
                        is Boolean -> putBoolean(key, value)
                        is Int -> putInt(key, value)
                        is Long -> putLong(key, value)
                        is Float -> putFloat(key, value)
                    }
                }
            }
            .commit()
        context
            .getSharedPreferences("wx_forecasts_v1", Context.MODE_PRIVATE)
            .edit()
            .apply {
                if (forecastBackup == null) remove(cacheKey)
                else putString(cacheKey, forecastBackup)
            }
            .commit()
        ensembleCache().keys.removeAll { it.startsWith(server) }
    }

    @Test
    fun fullPlumesControlsAndScrubbingSynthetic() {
        compose.onNodeWithTag("tab_plumes").performClick()
        compose.waitUntil(20_000) {
            compose.onAllNodesWithTag("plume_chart_3hrly-TMP").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("plume_chart_3hrly-TMP").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,
                "Bands · 60-hour forecast horizon"))
        screenshot("plumes-full-default-synthetic")
        compose.onNodeWithTag("plume_tools").performClick()
        compose.onNodeWithTag("plumes_scroll")
            .performScrollToNode(hasTestTag("chart_style_bands"))
        compose.onNodeWithTag("chart_style_bands").assertIsSelected()
        compose.onNodeWithTag("chart_style_both").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithTag("compare_run_1").performScrollTo().performClick()
        screenshot("plumes-full-controls-synthetic")
        compose.onNodeWithTag("plume_tools").performClick()
        compose.onNodeWithTag("plumes_scroll")
            .performScrollToNode(hasTestTag("plume_chart_3hrly-TMP"))
        compose.onNodeWithTag("plume_chart_3hrly-TMP").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,
                "Both · 84-hour forecast horizon"))
        compose.onNodeWithTag("plume_chart_3hrly-TMP").performTouchInput { swipeLeft() }
        screenshot("plumes-full-temperature-scrub-synthetic")
        compose.onNodeWithTag("core_3hrly-TMP_Mean").performScrollTo().performClick()
        compose.onNodeWithTag("core_3hrly-TMP_Mean").performClick()
        compose
            .onNodeWithTag("plumes_scroll")
            .performScrollToNode(hasTestTag("three_hour_PRECIPITATION"))
        compose.onNodeWithTag("three_hour_PRECIPITATION").performClick().assertIsSelected()
        screenshot("plumes-three-hour-toggle-synthetic")
        compose
            .onNodeWithTag("plumes_scroll")
            .performScrollToNode(hasTestTag("plume_chart_3hrly-QPF"))
        compose.onNodeWithTag("plume_chart_3hrly-QPF").assertIsDisplayed()
        compose.onNodeWithText("3-Hour Precipitation").assertExists()
        screenshot("plumes-full-three-hour-synthetic")
        compose.onNodeWithTag("tab_weather").performClick()
        compose.onNodeWithTag("weather_overview").assertIsDisplayed()
    }

    @Test
    fun compactPlumesAndFullNavigationSynthetic() {
        swipeWeatherUntilVisible("compact_tab_TEMPERATURE")
        compose.onNodeWithTag("compact_plumes").assertIsDisplayed()
        compose.waitUntil(20_000) {
            compose.onAllNodesWithTag("plume_chart_3hrly-TMP").fetchSemanticsNodes().isNotEmpty()
        }
        screenshot("plumes-compact-temperature-synthetic")
        swipeWeatherUntilVisible("compact_tab_PRECIPITATION")
        compose.onNodeWithTag("compact_tab_PRECIPITATION").performClick().assertIsSelected()
        compose.waitUntil(20_000) {
            compose.onAllNodesWithTag("plume_chart_Total-QPF").fetchSemanticsNodes().isNotEmpty()
        }
        swipeWeatherUntilVisible("plume_chart_Total-QPF")
        compose.onNodeWithTag("plume_chart_Total-QPF").assertIsDisplayed().performTouchInput {
            click(center)
        }
        screenshot("plumes-compact-rain-synthetic")
        swipeWeatherUntilVisible("open_full_plumes")
        compose.onNodeWithTag("open_full_plumes").performClick()
        compose.onNodeWithTag("full_plumes").assertIsDisplayed()
        compose.onNodeWithTag("tab_weather").performClick()
        compose.onNodeWithTag("weather_overview").assertIsDisplayed()
    }

    private fun swipeWeatherUntilVisible(tag: String) {
        val maximumSwipes = 16
        val trace = org.json.JSONArray()
        for (attempt in 0..maximumSwipes) {
            compose.waitForIdle()
            // Reacquire both nodes after each real gesture: lazy items and the saved-status row
            // can change while cached data settles. Never traverse a stale descendant tree.
            val viewport = compose.onNodeWithTag("weather_overview").fetchSemanticsNode().boundsInRoot
            val targets = compose.onAllNodesWithTag(tag).fetchSemanticsNodes()
            org.junit.Assert.assertTrue("Expected at most one $tag, found ${targets.size}", targets.size <= 1)
            val target = targets.singleOrNull()?.boundsInRoot
            val placed = target != null && target.width > 0f && target.height > 0f
            trace.put(JSONObject().put("attempt", attempt).put("viewport", viewport.toString())
                .put("target", target?.toString() ?: JSONObject.NULL).put("placed", placed))
            File(deviceArtifactDirectory(context), "plumes-scroll-$tag.json").writeText(trace.toString(2))
            if (placed && target != null &&
                target.left >= viewport.left - 1f && target.right <= viewport.right + 1f &&
                target.top >= viewport.top - 1f && target.bottom <= viewport.bottom + 1f) {
                compose.onNodeWithTag(tag).assertIsDisplayed()
                return
            }
            if (attempt == maximumSwipes) break
            // A prefetched, unplaced lazy item has zero bounds near the root's origin.
            // It must not reverse the user's scrolling before entering the viewport.
            val moveDown = placed && target != null && target.top < viewport.top
            compose.onNodeWithTag("weather_overview").performTouchInput {
                // A vertical stroke may start over the embedded native radar, like a user's
                // scroll. Successful reachability is required, including through that surface.
                val upper = androidx.compose.ui.geometry.Offset(center.x, height * .2f)
                val lower = androidx.compose.ui.geometry.Offset(center.x, height * .8f)
                swipe(if (moveDown) upper else lower, if (moveDown) lower else upper, 350)
            }
        }
        screenshot("plumes-unreachable-$tag")
        org.junit.Assert.fail("$tag was not fully visible after $maximumSwipes real vertical swipes")
    }

    @Test
    fun compactSnowAutomaticallySelectedSynthetic() {
        compose.onNodeWithTag("weather_overview").performScrollToNode(hasTestTag("compact_plumes"))
        compose.onNodeWithTag("compact_plumes").assertIsDisplayed()
        compose.waitUntil(20_000) {
            compose.onAllNodesWithTag("plume_chart_Total-SNO").fetchSemanticsNodes().isNotEmpty()
        }
        compose
            .onNodeWithTag("weather_overview")
            .performScrollToNode(hasTestTag("plume_chart_Total-SNO"))
        compose.onNodeWithTag("plume_chart_Total-SNO").assertIsDisplayed()
        compose.onNodeWithTag("compact_tab_SNOW").assertIsSelected().assertIsDisplayed()
        screenshot("plumes-compact-snow-synthetic")
    }

    /** Opens Plumes as a river; the names of these tests hold "River", which is what turns the painted pages on. */
    private fun openRiver() {
        compose.waitUntil(20_000) { compose.onAllNodesWithTag("tab_plumes").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("tab_plumes").performClick()
        compose.waitUntil(20_000) { compose.onAllNodesWithTag("plume_river").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun dryRiverHasNoWordOfFrozenWaterAndOpensTheChartsSynthetic() {
        openRiver()
        screenshot("plumes-river-synthetic")
        compose.onAllNodesWithTag("plume_subject_Total-SNO").assertCountEquals(0)
        // A swipe turns to the next plume and back, and reads no hour; a touch reads one.
        compose.onNodeWithTag("plume_river").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("plume_subject_Total-QPF").assertIsSelected()
        compose.onNodeWithTag("plume_now").assertDoesNotExist()
        compose.onNodeWithTag("plume_river").performTouchInput { swipeRight() }
        compose.onNodeWithTag("plume_subject_3hrly-TMP").assertIsSelected()
        compose.onNodeWithTag("plume_river").performTouchInput { click(center) }
        compose.onNodeWithTag("plume_now").assertIsDisplayed()
        // With the line there both still work, and the stroke itself tells which: a quick one turns the page and leaves the hour as it was read,
        fun hour() = compose.onNodeWithTag("plume_river").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        val before = hour()
        fun stroke(from: Float, to: Float, ms: Long) = compose.onNodeWithTag("plume_river").performTouchInput {
            swipe(androidx.compose.ui.geometry.Offset(width * from, centerY), androidx.compose.ui.geometry.Offset(width * to, centerY), ms)
        }
        stroke(.95f, .2f, 200)
        compose.onNodeWithTag("plume_subject_Total-QPF").assertIsSelected()
        assertEquals(before, hour(), 0f)
        stroke(.05f, .8f, 200)
        compose.onNodeWithTag("plume_subject_3hrly-TMP").assertIsSelected()
        assertEquals(before, hour(), 0f)
        // and a slower one, however far from the line, takes the line along and leaves the page.
        stroke(.95f, .2f, 1500)
        compose.onNodeWithTag("plume_subject_3hrly-TMP").assertIsSelected()
        assertTrue("$before to ${hour()}", hour() < before)
        compose.onNodeWithTag("plume_now").performClick()
        compose.onNodeWithTag("plume_river").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveBy(androidx.compose.ui.geometry.Offset(width * .2f, 0f))
            up()
        }
        compose.onNodeWithTag("plume_subject_3hrly-TMP").assertIsSelected()
        compose.onNodeWithTag("plume_now").assertIsDisplayed().performClick()
        compose.onNodeWithTag("plume_subject_Total-QPF").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithTag("plume_charts").performClick()
        compose.waitUntil(20_000) { compose.onAllNodesWithTag("plume_chart_3hrly-TMP").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("full_plumes").assertIsDisplayed()
        compose.onNodeWithTag("close_charts").performClick()
        compose.onNodeWithTag("room_plumes").assertIsDisplayed()
    }

    @Test
    fun riverOfSnowIsToldWhereTheRunsHoldSomeSynthetic() {
        openRiver()
        compose.onNodeWithTag("plume_subject_Total-SNO").performScrollTo().performClick().assertIsSelected()
        screenshot("plumes-river-snow-synthetic")
    }

    private fun screenshot(label: String) {
        compose.waitForIdle()
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: error("No screenshot")
        val dir = deviceArtifactDirectory(context)
        File(dir, "$label.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }
}
