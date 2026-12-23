package zone.disinfo.wx.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WeatherHttpClientTest {
    private val refused = "https://refused.invalid/"
    private val silent = "https://silent.invalid/"

    @Before
    fun install() {
        FakeHttps
    }

    private suspend fun failure(client: WeatherHttpClient, url: String) =
        runCatching { client.get(url, 1_000, 1_000) }.exceptionOrNull()

    @Test
    fun aRefusedConnectionIsUnreachableAndASilentServerIsATimeout() = runBlocking {
        val client = WeatherHttpClient(Semaphore(1))
        assertTrue(failure(client, refused) is WeatherUnreachableException)
        assertTrue(failure(client, silent) is WeatherTimeoutException)
        assertTrue(failure(client, refused) is WeatherUnreachableException)
    }

    @Test
    fun slowDownloadsWithTheirOwnSlotsDoNotDelayAnotherClient() = runBlocking {
        val plumes = WeatherHttpClient(Semaphore(3))
        val slow = List(12) { launch { runCatching { plumes.get(silent, 60_000, 60_000) } } }
        delay(100)
        assertTrue(failure(WeatherHttpClient(), refused) is WeatherUnreachableException)
        slow.forEach { it.cancel() }
    }

    @Test
    fun waitingForASlotDoesNotSpendTheRequestsOwnTimeAndNeverLeaksIt() = runBlocking {
        val slots = Semaphore(1, acquiredPermits = 1)
        val client = WeatherHttpClient(slots)
        val started = System.nanoTime()
        launch { delay(800); slots.release() }
        assertTrue(failure(client, silent) is WeatherTimeoutException)
        assertTrue((System.nanoTime() - started) / 1_000_000 >= 1_750)
        assertEquals(1, slots.availablePermits)

        slots.acquire()
        assertTrue(failure(client, silent) is WeatherTimeoutException)
        assertEquals(0, slots.availablePermits)
    }
}
