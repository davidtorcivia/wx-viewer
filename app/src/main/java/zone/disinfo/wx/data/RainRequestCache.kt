package zone.disinfo.wx.data

import android.os.SystemClock
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/**
 * One process-wide throttle shared by UI, workers and a foreground watch. Anything the server
 * answered is kept for the full interval, including failures. A request that never reached it is
 * not kept, so weather returns as soon as the network does.
 */
internal class RainRequestCache(
    private val elapsedRealtime: () -> Long = SystemClock::elapsedRealtime,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private class Entry {
        lateinit var request: Deferred<Result<Any>>
        @Volatile var retainMillis = MIN_INTERVAL_MILLIS
        var completedAt: Long? = null
    }

    private val lock = Any()
    private val entries = linkedMapOf<String, Entry>()

    /** Seeds an already-fetched value from `/api/place-bundle` so immediate duplicate polls hit cache. */
    fun <T : Any> seed(key: String, value: T) {
        synchronized(lock) {
            if (entries.size >= MAX_KEYS && key !in entries) return
            val created = Entry()
            created.request = kotlinx.coroutines.CompletableDeferred(Result.success(value as Any))
            created.completedAt = elapsedRealtime()
            entries[key] = created
        }
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun <T : Any> get(key: String, request: suspend () -> T): T {
        val entry =
            synchronized(lock) {
                val now = elapsedRealtime()
                entries.entries.removeAll { (_, entry) ->
                    entry.completedAt?.let { now - it >= entry.retainMillis } == true
                }
                entries[key]
                    ?: run {
                        // Do not evict an unexpired key: doing so would allow another request
                        // inside two minutes.
                        if (entries.size >= MAX_KEYS)
                            throw IOException("Radar request budget is busy; retry shortly")
                        val created = Entry()
                        created.request =
                            scope.async(start = CoroutineStart.LAZY) {
                                try {
                                    Result.success(request() as Any)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (error: Exception) {
                                    created.retainMillis = retention(error)
                                    Result.failure(error)
                                }
                            }
                        created.request.invokeOnCompletion {
                            synchronized(lock) { created.completedAt = elapsedRealtime() }
                        }
                        entries[key] = created
                        created
                    }
            }
        entry.request.start()
        // Cancelling one screen or worker only cancels its waiter, never another consumer's
        // request.
        return entry.request.await().getOrThrow() as T
    }

    private fun retention(error: Exception): Long =
        when (error) {
            is WeatherUnreachableException -> 0
            is WeatherTimeoutException -> TIMEOUT_INTERVAL_MILLIS
            else -> MIN_INTERVAL_MILLIS
        }

    companion object {
        const val MIN_INTERVAL_MILLIS = 120_000L
        const val TIMEOUT_INTERVAL_MILLIS = 20_000L
        const val MAX_KEYS = 128
        val shared = RainRequestCache()
    }
}
