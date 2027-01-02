package zone.disinfo.wx

import android.content.Context
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import zone.disinfo.wx.alerts.AlertRules
import zone.disinfo.wx.data.AlertSettings
import zone.disinfo.wx.data.AppSettings
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.SettingsStore
import zone.disinfo.wx.location.BackgroundLocation
import zone.disinfo.wx.location.LocationAccess

/** Real Android storage, permission state, activity disclosure and worker target resolution. */
@RunWith(AndroidJUnit4::class)
class BackgroundLocationIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private lateinit var original: AppSettings
    private val store
        get() = SettingsStore(context)

    @Before
    fun preserveSettings() {
        original = store.load()
    }

    @After
    fun restoreSettings() {
        if (::original.isInitialized) store.save(original)
    }

    private fun fixture(background: Boolean) =
        AppSettings(
            // Fixture coordinates must never be sent to a real forecast server.
            serverUrl = "https://wx-location-e2e.invalid",
            currentPlace =
                Place(
                    "here",
                    "Current location",
                    PUEBLO_LAT,
                    PUEBLO_LON,
                    true,
                    System.currentTimeMillis(),
                ),
            locationEnabled = true,
            backgroundLocationEnabled = background,
            alerts =
                AlertSettings(
                    enabled = true,
                    currentLocationEnabled = true,
                    enabledPlaceIds = setOf("nyc"),
                ),
        )

    @Test
    fun legacySettingsAndExplicitOffNeverEnableBackgroundMode() = runBlocking {
        store.save(fixture(background = false))
        val prefs = context.getSharedPreferences("wx_settings_v1", Context.MODE_PRIVATE)
        val oldDocument =
            JSONObject(requireNotNull(prefs.getString("settings", null))).apply {
                remove("backgroundLocationEnabled")
            }
        assertTrue(prefs.edit().putString("settings", oldDocument.toString()).commit())
        val loaded = SettingsStore(context).load()
        assertFalse(loaded.backgroundLocationEnabled)
        val result = BackgroundLocation.resolve(context, store, loaded)
        assertEquals(loaded.currentPlace, result.settings.currentPlace)
        assertNull(result.skipReason)
        assertEquals(setOf("nyc"), result.settings.alerts.enabledPlaceIds)
    }

    @Test
    fun missingBackgroundPermissionSkipsCurrentWithoutLosingSavedTargets() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        // This test deliberately never grants or revokes OS permissions. It exercises
        // the ordinary denied-background state on the disposable test emulator.
        assumeFalse(LocationAccess.backgroundGranted(context))
        val requested = fixture(background = true)
        store.save(requested)
        assertTrue(SettingsStore(context).load().backgroundLocationEnabled)
        val result = BackgroundLocation.resolve(context, store, store.load())
        assertNull(result.settings.currentPlace)
        assertTrue(requireNotNull(result.skipReason).contains("permission"))
        assertEquals(requested.currentPlace, store.load().currentPlace)
        assertTrue(store.load().backgroundLocationEnabled)
        val targets =
            AlertRules.targets(
                result.settings,
                System.currentTimeMillis(),
                LocationAccess.foregroundGranted(context),
            )
        assertEquals(listOf("nyc"), targets.map { it.id })
        assertFalse(targets.any { it.isCurrent })
        assertTrue(LocationAccess.status(context, store.load()).contains("paused"))
        assertNull(BackgroundLocation.freshFix(context))
    }

    @Test
    fun decliningDisclosureLeavesBackgroundOptInOff() {
        val settings = fixture(background = false)
        store.save(settings.copy(alerts = settings.alerts.copy(enabled = false)))
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            compose.onNodeWithTag("tab_alerts").performClick()
            compose.onNodeWithTag("alerts_all").performScrollTo().performClick()
            compose.onNodeWithTag("alerts_where").performScrollTo().performClick()
            compose.onNodeWithTag("background_location").performScrollTo().performClick()
            compose.onNodeWithText("Update your location in the background?").assertIsDisplayed()
            compose.onNodeWithText("Not now").assertIsDisplayed().performClick()
            compose.onNodeWithText("Update your location in the background?").assertDoesNotExist()
            assertFalse(store.load().backgroundLocationEnabled)
            assertEquals(setOf("nyc"), store.load().alerts.enabledPlaceIds)
            assertFalse(store.load().alerts.enabled)
        } finally {
            scenario.close()
        }
    }
}
