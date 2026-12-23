package zone.disinfo.wx.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import zone.disinfo.wx.WxState
import zone.disinfo.wx.data.*

/** Each cell of the strip must hold its words, however short or long its temperatures are. */
@RunWith(AndroidJUnit4::class)
class HourStripTextTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun everyCellHoldsItsWordsAtAnyTextSize() {
        val now = System.currentTimeMillis()
        val place = Place("strip", "Strip fixture", 40.7128, -74.006)
        fun state(units: UnitPreferences, firstF: Double) =
            WxState(
                settings =
                    AppSettings(
                        unitPreferences = units,
                        places = listOf(place),
                        locationEnabled = false,
                    ),
                selectedPlaceId = place.id,
                forecast =
                    Forecast(
                        hours = (0..30).map { WeatherHour(now + it * WX_HOUR, tempF = firstF + it % 8) },
                        fetchedAt = now,
                    ),
            )
        val celsius = UnitPreferences(TemperatureUnit.C, clockFormat = ClockFormat.H24)
        // One figure and a bare hour are narrower than the word "Now" in the first cell.
        val cases =
            listOf(state(celsius, 35.0), state(celsius, 101.0), state(UnitPreferences(), -115.0))
        var shown by mutableStateOf(cases.first())
        var fontScale by mutableStateOf(1f)
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, fontScale)
            ) {
                WxTheme(ThemeMode.LIGHT) { WebWeatherScreen(shown, {}, {}, {}) }
            }
        }
        for (case in cases) for (scale in listOf(1f, 1.3f, 1.5f, 2f)) {
            compose.runOnIdle {
                shown = case
                fontScale = scale
            }
            compose.waitForIdle()
            compose
                .onNode(hasText("Now") and hasAnyAncestor(hasTestTag("hour_strip_0")), useUnmergedTree = true)
                .assertExists()
            for (cell in 0..11) {
                val texts =
                    compose.onAllNodes(
                        SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult) and
                            hasAnyAncestor(hasTestTag("hour_strip_$cell")),
                        useUnmergedTree = true,
                    )
                texts.assertCountEquals(2)
                for (node in texts.fetchSemanticsNodes()) {
                    val layouts = mutableListOf<TextLayoutResult>()
                    node.config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
                    val layout = layouts.single()
                    assertFalse(
                        "Cut in cell $cell at $scale: ${layout.inkEvidence()}",
                        layout.hasClippedTextLines(),
                    )
                }
            }
        }
    }
}
