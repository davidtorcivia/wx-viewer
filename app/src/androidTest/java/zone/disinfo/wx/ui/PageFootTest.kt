package zone.disinfo.wx.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import zone.disinfo.wx.ui.city.PageLie
import zone.disinfo.wx.ui.city.PagesRow

/** The signs at the foot of a page, under a finger. */
@RunWith(AndroidJUnit4::class)
class PageFootTest {
    @get:Rule val compose = createComposeRule()

    /** On the first start the forecast, and Ten days with it, comes at any moment, also between the finger's coming down and its going up. */
    @Test
    fun aFingerOnASignStaysOnItWhenTheForecastComes() {
        var told by mutableStateOf(false)
        var away by mutableStateOf(false)
        val gone = mutableListOf<String>()
        compose.setContent {
            Box(Modifier.fillMaxSize()) { PagesRow(PageLie(360f, 560f, 0f, 0f, 1f), PageLie.WEATHER, told, away, Color.Black) { gone += it } }
        }
        compose.onNodeWithTag("tab_radar").performTouchInput { down(center) }
        compose.runOnIdle { told = true }
        compose.onNodeWithTag("tab_ten days").assertIsDisplayed()
        compose.onNodeWithTag("tab_radar").performTouchInput { up() }
        compose.runOnIdle { assertEquals(listOf("Radar"), gone) }

        // The first sign only changes its word.
        compose.onNodeWithTag("tab_weather").performTouchInput { down(center) }
        compose.runOnIdle { away = true }
        compose.onNodeWithTag("tab_now").performTouchInput { up() }
        compose.runOnIdle { assertEquals(listOf("Radar", PageLie.NOW), gone) }
    }
}
