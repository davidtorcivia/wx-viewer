package zone.disinfo.wx.data

import java.io.IOException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RainRequestRetentionTest {
    private val clock = AtomicLong(1_000)
    private var calls = 0

    private suspend fun RainRequestCache.failing(error: Exception) {
        assertTrue(runCatching { get<String>("point") { calls++; throw error } }.isFailure)
    }

    @Test
    fun aRequestThatNeverReachedTheServerIsAskedAgainAtOnce() = runBlocking {
        val cache = RainRequestCache(clock::get, this)
        cache.failing(WeatherUnreachableException(UnknownHostException("offline")))
        assertEquals("rain", cache.get("point") { calls++; "rain" })
        assertEquals(2, calls)
    }

    @Test
    fun aTimeoutWaitsTwentySecondsAndAnAnswerWaitsTwoMinutes() = runBlocking {
        val cache = RainRequestCache(clock::get, this)
        for ((error, wait) in listOf(
            WeatherTimeoutException() to 20_000L,
            WeatherHttpException(503, "busy") to 120_000L,
            IOException("Radar nowcast is temporarily stale") to 120_000L,
        )) {
            calls = 0
            cache.failing(error)
            clock.addAndGet(wait - 1)
            cache.failing(error)
            assertEquals(1, calls)
            clock.addAndGet(1)
            cache.failing(error)
            assertEquals(2, calls)
            clock.addAndGet(wait)
        }
    }
}
