package zone.disinfo.wx.data

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull

data class WeatherHttpResponse(val body: String, val cacheStatus: String? = null)

/** What a server answered to [WeatherHttpClient.load], whatever its code. */
class HttpReply(val code: Int, val header: (String) -> String?, private val open: () -> InputStream) {
    /** Only for the codes 200 to 299. */
    val body: InputStream
        get() = open()
}

/**
 * Bounded HTTPS transport; cancellation disconnects the active socket. Clients share one set of
 * slots unless given their own, so slow bulk downloads can be kept from delaying live weather.
 */
class WeatherHttpClient(
    private val slots: Semaphore = sharedSlots,
    /** Tests lead an address to a server of their own here. */
    private val connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    /** Waiting for a slot has its own allowance, equal to the one the request itself then gets. */
    suspend fun get(
        url: String,
        readTimeoutMs: Int = 25_000,
        totalTimeoutMs: Long = 30_000,
    ): WeatherHttpResponse =
        within(readTimeoutMs, totalTimeoutMs) {
            getCancellable(url, readTimeoutMs, mapOf("Accept" to "application/json")) { reply, wanted ->
                val code = reply.code
                if (code !in 200..299) {
                    val message =
                        when (code) {
                            404 -> "Weather data is unavailable for this location"
                            429 -> "The weather server is busy. Try again shortly"
                            in 300..399 ->
                                "The server redirected this request. Check its HTTPS address"
                            else -> "Weather server returned HTTP $code"
                        }
                    throw WeatherHttpException(code, message)
                }
                val bytes = ByteArrayOutputStream()
                reply.body.use { stream ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        if (!wanted()) return@getCancellable null
                        val count = stream.read(buffer)
                        if (count == -1) break
                        if (bytes.size() + count > MAX_RESPONSE_BYTES)
                            throw IOException("Weather response is too large")
                        bytes.write(buffer, 0, count)
                    }
                }
                WeatherHttpResponse(bytes.toString(Charsets.UTF_8.name()), reply.header("X-Cache"))
            }
        }

    /**
     * For files instead of words: [take] reads the answer, whatever its code, on a thread of this
     * client, and has to bound what it reads. After a cancellation or a timeout nobody waits for it
     * any more, but it may still run on until its next read fails.
     */
    suspend fun <T : Any> load(
        url: String,
        headers: Map<String, String> = emptyMap(),
        readTimeoutMs: Int = 25_000,
        totalTimeoutMs: Long = 180_000,
        take: (HttpReply) -> T,
    ): T =
        within(readTimeoutMs, totalTimeoutMs) {
            // Packed on the way, neither the length nor a range would be that of the file.
            getCancellable(url, readTimeoutMs, mapOf("Accept" to "*/*", "Accept-Encoding" to "identity") + headers) {
                reply,
                _ ->
                take(reply)
            }
        }

    private suspend fun <T : Any> within(
        readTimeoutMs: Int,
        totalTimeoutMs: Long,
        request: suspend () -> T,
    ): T {
        require(readTimeoutMs in 1_000..180_000 && totalTimeoutMs in 1_000..180_000) {
            "Invalid request timeout"
        }
        var acquired = false
        try {
            withTimeoutOrNull(totalTimeoutMs) {
                slots.acquire()
                acquired = true
            }
            if (!acquired) throw WeatherTimeoutException()
            return withTimeoutOrNull(totalTimeoutMs) { request() } ?: throw WeatherTimeoutException()
        } finally {
            if (acquired) slots.release()
        }
    }

    /** [take] gives null when it stopped because nobody wants the answer any more. */
    private suspend fun <T : Any> getCancellable(
        url: String,
        readTimeoutMs: Int,
        headers: Map<String, String>,
        take: (reply: HttpReply, wanted: () -> Boolean) -> T?,
    ): T =
        suspendCancellableCoroutine { continuation ->
            val parsed = URL(url)
            require(parsed.protocol == "https" && parsed.userInfo == null && parsed.ref == null) {
                "HTTPS required"
            }
            val active = AtomicReference<HttpURLConnection?>(null)
            val future = executor.submit {
                var connection: HttpURLConnection? = null
                var finished = false
                try {
                    if (!continuation.isActive) return@submit
                    connection = connect(parsed)
                    active.set(connection)
                    if (!continuation.isActive) return@submit
                    connection.apply {
                        requestMethod = "GET"
                        connectTimeout = 12_000
                        readTimeout = readTimeoutMs
                        instanceFollowRedirects = false
                        useCaches = false
                        headers.forEach { (name, value) -> setRequestProperty(name, value) }
                        setRequestProperty("User-Agent", "WX-Viewer-Android/1.0")
                    }
                    val code =
                        try {
                            connection.responseCode
                        } catch (error: SocketTimeoutException) {
                            throw WeatherTimeoutException(error)
                        } catch (error: IOException) {
                            throw WeatherUnreachableException(error)
                        }
                    val reply = HttpReply(code, connection::getHeaderField, connection::getInputStream)
                    val response = take(reply) { continuation.isActive } ?: return@submit
                    finished = code in 200..299
                    if (continuation.isActive) continuation.resume(response)
                } catch (error: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(error)
                } finally {
                    active.set(null)
                    // A fully read connection goes back to the pool for the next request.
                    if (!finished) connection?.disconnect()
                }
            }
            continuation.invokeOnCancellation {
                active.getAndSet(null)?.disconnect()
                future.cancel(true)
            }
        }

    companion object {
        private const val MAX_RESPONSE_BYTES = 5 * 1024 * 1024
        private val executor =
            Executors.newCachedThreadPool { runnable ->
                Thread(runnable, "wx-http").apply { isDaemon = true }
            }
        private val sharedSlots = Semaphore(4)
    }
}

/** The request failed before any response, so the server never answered it. */
class WeatherUnreachableException(cause: Throwable? = null) :
    IOException("Couldn't reach the weather server", cause)

/** Ambiguous: the server may be slow, or the connection may have gone quiet. */
class WeatherTimeoutException(cause: Throwable? = null) :
    IOException("The weather server took too long to respond", cause)

class WeatherHttpException(val statusCode: Int, message: String) : IOException(message)
