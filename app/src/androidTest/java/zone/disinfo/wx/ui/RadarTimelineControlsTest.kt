package zone.disinfo.wx.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.Instant
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import zone.disinfo.wx.data.ClockFormat
import zone.disinfo.wx.data.DisplayCache
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.PrecipitationUnit
import zone.disinfo.wx.data.ThemeMode
import zone.disinfo.wx.data.UnitPreferences
import zone.disinfo.wx.data.WindUnit
import zone.disinfo.wx.deviceArtifactDirectory

/** The rail says what was measured and what was predicted, and the map offers a way back. */
@RunWith(AndroidJUnit4::class)
class RadarTimelineControlsTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val metric = UnitPreferences(windUnit = WindUnit.KMH, precipitationUnit = PrecipitationUnit.MM,
        clockFormat = ClockFormat.H24)

    @Test
    fun railNamesItsFrameSeeksToNowAndKeepsRoomForLabels() {
        var dark by mutableStateOf(false)
        var scale by mutableStateOf(1f)
        var fraction by mutableStateOf(.9f)
        val live = RadarTimeline(.667f, .68f, "8:40 PM", "11:40 PM")
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                WxTheme(if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                    Column(Modifier.width(320.dp).background(if (dark) Color(0xff303d42) else Color(0xffc9d2ca))
                        .padding(12.dp).testTag("rail_fixture"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        RadarTransport(false, true, false, "11:28 PM EST", "FORECAST +48m", false, "½×", "Recent",
                            { fraction }, {}, {}, {}, { fraction = it }, Modifier.fillMaxWidth(), timeline = live)
                        RadarTransport(true, true, true, "Tue 11:00 PM EST", "FORECAST +2h", false, "1×", "36h",
                            { .06f }, {}, {}, {}, {}, Modifier.fillMaxWidth(),
                            timeline = RadarTimeline(0f, .02f, "Tue 9 PM", "Thu 9 AM"))
                        RadarTransport(false, false, false, "Tue 9:12 PM EST", "OBSERVED", false, "1×", "Recent",
                            { 1f }, {}, {}, {}, {}, Modifier.fillMaxWidth(),
                            timeline = RadarTimeline(1f, null, "7:12 PM", "Latest 9:12 PM"), detail = "OFFLINE")
                    }
                }
            }
        }
        for (night in listOf(false, true)) for (size in listOf(1f, 2f)) {
            compose.runOnIdle { dark = night; scale = size }
            val name = "radar-rail-${if (night) "dark" else "light"}-${size.toInt()}x"
            save(name, compose.onNodeWithTag("rail_fixture").captureToImage().asAndroidBitmap())
            val density = context.resources.displayMetrics.density
            val play = compose.onAllNodesWithTag("radar_playback", useUnmergedTree = true)[0].fetchSemanticsNode().boundsInRoot
            val range = compose.onAllNodesWithContentDescription("Time range")[0].fetchSemanticsNode().boundsInRoot
            assertTrue("The longest range word must clear the play button in $name", play.right <= range.left)
            for (text in listOf("Recent", "FORECAST +48m", "11:28 PM EST", "FORECAST +2h")) {
                val lines = mutableListOf<TextLayoutResult>()
                compose.onAllNodesWithText(text, useUnmergedTree = true)[0]
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(lines) }
                assertFalse("$text is clipped in $name", lines.single().hasClippedTextLines())
            }
            val rail = compose.onAllNodesWithTag("radar_slider_track", useUnmergedTree = true)[0].fetchSemanticsNode().boundsInRoot
            val speed = compose.onAllNodesWithContentDescription("Animation speed")[0].fetchSemanticsNode().boundsInRoot
            // Large type scales by the platform's own curve, not by a flat factor.
            val label = with(Density(density, size)) { (9.dp + 14.sp.toDp()).toPx() }
            assertTrue("Time labels need clear space under the rail in $name", speed.top - rail.center.y >= label - 1)
        }
        compose.onAllNodesWithTag("radar_scrubber")[0]
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "11:28 PM EST, forecast +48m"))
        compose.onAllNodesWithTag("radar_slider_track", useUnmergedTree = true)[0]
            .performTouchInput { click(Offset(width * .69f, center.y)) }
        compose.runOnIdle { assertEquals("Touching the Now mark must land on it", .68f, fraction, 0f) }
        compose.onAllNodesWithTag("radar_slider_track", useUnmergedTree = true)[0]
            .performTouchInput { click(Offset(width * .5f, center.y)) }
        compose.runOnIdle { assertEquals("Elsewhere the rail stays exact", .5f, fraction, .01f) }
    }

    @Test
    fun recenterAppearsOnlyAwayFromThePlaceAndUnitsReachTheChrome() {
        DisplayCache.initialize(context)
        val server = "https://radar-timeline-${System.nanoTime()}.invalid"
        val place = Place("timeline", "New York, NY", 40.7128, -74.006)
        val scan = Instant.now().epochSecond - 120
        val session = RadarSessions.get(context, server, place).apply {
            playing = false
            frames = RadarFrames((20 downTo 0).map { RadarFrame(scan - it * 360L, "mrms") } +
                (6..60 step 6).map { RadarFrame(scan + it * 60L, "mrms", leadMinutes = it) })
            time = scan + 30 * 60.0
        }
        var compact by mutableStateOf(false)
        compose.setContent {
            WxTheme(ThemeMode.LIGHT) {
                Box(Modifier.fillMaxSize()) {
                    if (compact) CompactRadarPanel(server, place, {}, timeZone = "UTC", displayUnits = metric)
                    else RadarScreen(server, place, timeZone = "UTC", displayUnits = metric)
                }
            }
        }
        compose.onNodeWithText("Back to New York").assertDoesNotExist()
        compose.onNodeWithText("mm/hr · approximate").assertIsDisplayed()
        compose.onNodeWithText("FORECAST +28m").assertIsDisplayed()
        compose.onNodeWithTag("radar_frame_stamp").assertTextContains(
            radarClock(scan + 1_800, "UTC", metric))
        compose.runOnIdle { session.latitude = 31.0; session.longitude = -99.0; session.scale = "20 km" }
        compose.onNodeWithText("Back to New York").assertIsDisplayed()
        val field = compose.onNodeWithTag("radar_field").fetchSemanticsNode().boundsInRoot
        val back = compose.onNodeWithTag("radar_recenter").assertHasClickAction().fetchSemanticsNode().boundsInRoot
        val transport = compose.onNodeWithTag("radar_transport").fetchSemanticsNode().boundsInRoot
        val ruler = compose.onNodeWithTag("radar_distance_scale").fetchSemanticsNode().boundsInRoot
        val density = context.resources.displayMetrics.density
        assertTrue("The way back must clear the attribution button, the ruler and the transport",
            back.left - field.left >= 40 * density && back.right <= ruler.left && back.bottom <= transport.top)
        assertTrue(back.height >= 48 * density - 1)
        save("radar-recenter-full", compose.onNodeWithTag("radar_field").captureToImage().asAndroidBitmap())
        compose.runOnIdle { compact = true }
        compose.onNodeWithText("Back to New York").assertIsDisplayed()
        save("radar-recenter-compact", compose.onRoot().captureToImage().asAndroidBitmap())
        compose.runOnIdle { session.latitude = place.lat; session.longitude = place.lon }
        compose.onNodeWithText("Back to New York").assertDoesNotExist()
    }

    private fun save(name: String, bitmap: Bitmap) {
        File(deviceArtifactDirectory(context), "$name.png").outputStream().use {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }
}
