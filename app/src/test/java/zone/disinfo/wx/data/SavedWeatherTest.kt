package zone.disinfo.wx.data

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** The real store and transport of the weather, on a phone that is no more than a folder. */
class SavedWeatherTest {
    private val folder: File = Files.createTempDirectory("wx-saved").toFile()
    private val server = "https://saved-weather.invalid"
    private val here = Place("here", "Hoboken", 40.7440, -74.0324, true, 1)

    private val phone = object : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = folder
        override fun getSystemService(name: String): Any? = null
        override fun getSystemServiceName(serviceClass: Class<*>): String? = null
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, _, _ -> null } as SharedPreferences
    }

    private fun forecast() = JSON.format(System.currentTimeMillis() / 3_600_000 * 3_600)

    @Before
    fun prepare() {
        FakeHttps.asked.clear()
        FakeHttps.answer = { url -> if ("place-bundle" in url) """{"forecast": ${forecast()}, "history": {"station": {"id": "KNYC"}, "hours": [{"t": ${System.currentTimeMillis()}, "tmp": 40}]}}""" else """{"aqi": null}""" }
        WeatherRepository.clearMemoryCache()
    }

    /** Other tests of this process have no phone. */
    @After
    fun forget() {
        WeatherRepository.clearMemoryCache()
        DisplayCache::class.java.getDeclaredField("application").apply { isAccessible = true }.set(DisplayCache, null)
        folder.deleteRecursively()
    }

    @Test
    fun theSavedForecastIsFoundAgainAFewMetresOnEvenByAnAppThatStartsAnew() = runBlocking {
        val repository = WeatherRepository(phone, server)
        assertEquals(41.0, repository.placeBundle(here)!!.forecast!!.hours.first().tempF!!, 0.0)
        val beside = here.copy(lat = 40.7452, updatedAt = 2)
        assertNotNull("at once, before the first picture", repository.peekCachedForecast(beside))
        WeatherRepository.clearMemoryCache()
        assertNotNull("without network, after the night", repository.cachedForecast(beside))
        WeatherRepository.clearMemoryCache()
        assertNotNull(repository.cachedHistory(beside))
        assertNull("another town has other weather", repository.cachedForecast(here.copy(lat = 45.6770, lon = -111.0429)))
        assertNull("nor is it that of a saved place", repository.cachedForecast(beside.copy(id = "a", isCurrent = false)))
    }

    @Test
    fun everyRequestForTheBundleReachesTheServer() = runBlocking {
        val repository = WeatherRepository(phone, server)
        repeat(3) { repository.placeBundle(here) }
        assertEquals(3, FakeHttps.asked.count { "place-bundle" in it })
        assertNull("no store of the transport stands between the app and the server", WeatherHttpClient.sharedOkHttp.cache)
    }

    @Test
    fun theAirOfAMomentAgoDoesNotAnswerAnOpening() = runBlocking {
        fun asked() = FakeHttps.asked.count { "/api/air" in it }
        AirRepository.report(server, here)
        AirRepository.report(server, here)
        assertEquals("a round of the page", 1, asked())
        AirRepository.report(server, here, anew = true)
        assertEquals("an opening", 2, asked())
    }

    private companion object {
        const val JSON = """{"tz": "America/New_York", "now": null, "hourly": {"start": %d, "step": 3600, "run": "r", "tmp": [41, 42, 43]}}"""
    }
}
