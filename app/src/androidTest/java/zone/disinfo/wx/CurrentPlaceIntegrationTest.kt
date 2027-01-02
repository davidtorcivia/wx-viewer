package zone.disinfo.wx

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import zone.disinfo.wx.data.*

/** The weather on screen must belong to the place named above it. No real server is contacted. */
@RunWith(AndroidJUnit4::class)
class CurrentPlaceIntegrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val store = SettingsStore(context)
    private val server = "https://wx-current-place-${UUID.randomUUID()}.invalid"
    private val measuredAt = System.currentTimeMillis() - 60 * 60_000
    private val hoboken = Place("here", "Hoboken, New Jersey", 40.7440, -74.0324, true, measuredAt)
    private val viewModels = ViewModelStore()
    private lateinit var original: AppSettings
    private lateinit var model: WxViewModel

    @Before
    fun prepare() = runBlocking {
        original = store.load()
        DisplayCache.initialize(context)
        store.save(
            AppSettings(
                serverUrl = server,
                places = listOf(Place("a", "A", 1.0, 1.0), Place("b", "B", 2.0, 2.0),
                    Place("c", "C", 3.0, 3.0)),
                currentPlace = hoboken,
                locationEnabled = true,
                alerts = AlertSettings(enabledPlaceIds = setOf("a", "b")),
            )
        )
        DisplayCache.write("forecast", forecastCacheKey(server, hoboken),
            forecastFixture(instrumentation.context, System.currentTimeMillis()).toString().toByteArray())
        assertNotNull(WeatherRepository(context, server).cachedForecast(hoboken))
        onMain {
            model = ViewModelProvider(viewModels,
                ViewModelProvider.AndroidViewModelFactory(context.applicationContext as Application)
            )[WxViewModel::class.java]
        }
        assertNotNull(model.state.forecast)
    }

    @After
    fun restore() {
        onMain { viewModels.clear() }
        store.save(original)
        WeatherRepository.clearMemoryCache()
    }

    @Test
    fun aNearbyFixKeepsTheNameAndWeatherAndAFarOneClearsBoth() = onMain {
        val shown = model.state.forecast
        model.setLocating(true)
        model.locationReceived(40.7480, -74.0300, measuredAt + 1)
        assertEquals("Hoboken, New Jersey", model.state.place!!.name)
        assertEquals(40.7480, model.state.place!!.lat, 0.0)
        assertEquals(shown, model.state.forecast)
        assertTrue(model.state.loading)
        assertFalse(model.state.locating)

        model.setLocating(true)
        model.locationReceived(45.6770, -111.0429, measuredAt + 2)
        assertEquals("Current location", model.state.place!!.name)
        assertNull(model.state.forecast)
        assertTrue(model.state.loading)
    }

    @Test
    fun aQuietFixAFewMetresOnLeavesTheRunningRequestAlone() = onMain {
        fun generation() = WxViewModel::class.java.getDeclaredField("generation").run { isAccessible = true; getInt(model) }
        val before = generation()
        model.locationRefreshed(40.7441, -74.0324, measuredAt + 1)
        assertEquals(40.7441, model.state.place!!.lat, 0.0)
        assertEquals(before, generation())
        model.locationRefreshed(45.6770, -111.0429, measuredAt + 2)
        assertTrue(generation() > before)
    }

    @Test
    fun aQuietFixNeverLeavesThePlaceBeingReadOrTurnsLocationBackOn() = onMain {
        model.selectPlace("b")
        model.locationRefreshed(45.6770, -111.0429, measuredAt + 1)
        assertEquals("b", model.state.place!!.id)
        assertEquals(45.6770, store.load().currentPlace!!.lat, 0.0)

        model.setLocating(true)
        model.disableLocation()
        model.locationRefreshed(40.0, -100.0, measuredAt + 2)
        model.locationReceived(40.0, -100.0, measuredAt + 2)
        assertFalse(store.load().locationEnabled)
        assertNull(store.load().currentPlace)
    }

    @Test
    fun aBackgroundFixSurvivesSwitchesAndResumeWithoutBlankingTheScreen() = onMain {
        val newer = hoboken.copy(lat = 40.7441, updatedAt = measuredAt + 1)
        store.update { it.copy(currentPlace = newer) }
        model.updateSettings(model.state.settings.copy(themeMode = ThemeMode.DARK))
        assertEquals(newer, store.load().currentPlace)
        assertEquals(ThemeMode.DARK, store.load().themeMode)
        assertEquals(newer, model.state.place)
        assertNotNull(model.state.forecast)

        val newest = newer.copy(lat = 40.7442, updatedAt = measuredAt + 2)
        store.update { it.copy(currentPlace = newest) }
        model.reloadSettings()
        assertEquals(newest, model.state.place)
        assertNotNull(model.state.forecast)
    }

    @Test
    fun undoPutsAPlaceBackWhereItWasWithItsAlertChoice() = onMain {
        val b = model.state.settings.places[1]
        model.selectPlace("b")
        model.removePlace("b")
        assertEquals("here", model.state.place!!.id)
        model.restorePlace(b, 1, alertsEnabled = true)
        model.restorePlace(b, 1, alertsEnabled = true)
        assertEquals(listOf("a", "b", "c"), store.load().places.map { it.id })
        assertEquals(setOf("a", "b"), store.load().alerts.enabledPlaceIds)
        assertEquals("b", model.state.place!!.id)

        val c = model.state.settings.places[2]
        model.removePlace("c")
        model.restorePlace(c, 99, alertsEnabled = false)
        assertEquals(listOf("a", "b", "c"), store.load().places.map { it.id })
        assertEquals(setOf("a", "b"), store.load().alerts.enabledPlaceIds)
        assertEquals("b", model.state.place!!.id)
    }

    @Test
    fun aFailedWarningRequestIsNeverAnAllClear() {
        val deadline = System.currentTimeMillis() + 45_000
        while (onMain { model.state.loading || !model.state.warningsUnavailable }) {
            assertTrue("Warnings never settled", System.currentTimeMillis() < deadline)
            instrumentation.waitForIdleSync()
            Thread.sleep(50)
        }
        assertTrue(model.state.warnings.isEmpty())
        // The old place's failure says nothing about the new one.
        assertFalse(model.state.withoutWeather().warningsUnavailable)
        onMain {
            // The old place has a forecast, so its failure never reads like that of a place without one.
            assertNotNull(model.state.forecast)
            val ofAPlaceWithoutForecast =
                setOf("Offline · no saved forecast", "Couldn't reach the weather server")
            assertFalse(model.state.error in ofAPlaceWithoutForecast)
            model.selectPlace("a")
            assertEquals("a", model.state.place!!.id)
            assertNull(model.state.forecast)
            // Without a connection, or without the server, the new place can fail on its own
            // before this call returns.
            if (model.state.warningsUnavailable) {
                assertFalse("A failure was carried over from the old place", model.state.loading)
                assertTrue("Not the new place's own failure: ${model.state.error}",
                    model.state.error in ofAPlaceWithoutForecast)
            }
        }
    }

    private fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return requireNotNull(result).getOrThrow()
    }
}
