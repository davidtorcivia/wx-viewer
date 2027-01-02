package zone.disinfo.wx.data

import androidx.annotation.VisibleForTesting
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

data class WeatherHttpResponse(val body: String, val cacheStatus: String? = null)

/** What a server answered to [WeatherHttpClient.load], whatever its code. */
class HttpReply(val code: Int, val header: (String) -> String?, private val open: () -> InputStream) {
    /** Only for the codes 200 to 299. */
    val body: InputStream
        get() = open()
}

/**
 * Bounded HTTPS transport backed by a single shared HTTP/2 [OkHttpClient] (with TLS session reuse,
 * connection pooling, transparent gzip on JSON, and instant cancellation). Custom [connect] lambdas
 * keep using [HttpURLConnection] for isolated unit-test fixtures.
 */
class WeatherHttpClient(
    private val slots: Semaphore = sharedSlots,
    /** Tests lead an address to a server of their own here; null uses the shared HTTP/2 client. */
    private val connect: ((URL) -> HttpURLConnection)? = null,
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
    ): T {
        val parsed = URL(url)
        require(parsed.protocol == "https" && parsed.userInfo == null && parsed.ref == null) {
            "HTTPS required"
        }
        val custom = connect
        if (custom != null) return getLegacy(parsed, custom, readTimeoutMs, headers, take)
        val probe = runCatching { parsed.openConnection() as? HttpURLConnection }.getOrNull()
        if (probe != null && isCustomHandler(probe)) {
            return getLegacy(parsed, { probe }, readTimeoutMs, headers, take)
        }
        return getOkHttp(url, readTimeoutMs, headers, take)
    }

    private fun isCustomHandler(conn: HttpURLConnection): Boolean {
        val name = conn.javaClass.name
        return !name.startsWith("sun.") &&
            !name.startsWith("java.") &&
            !name.startsWith("javax.") &&
            !name.startsWith("com.android.") &&
            !name.startsWith("com.google.") &&
            !name.startsWith("org.conscrypt.") &&
            !name.startsWith("libcore.")
    }

    private suspend fun <T : Any> getOkHttp(
        url: String,
        readTimeoutMs: Int,
        headers: Map<String, String>,
        take: (reply: HttpReply, wanted: () -> Boolean) -> T?,
    ): T =
        suspendCancellableCoroutine { continuation ->
            val requestBuilder =
                Request.Builder().url(url).header("User-Agent", "WX-Viewer-Android/1.0")
            headers.forEach { (name, value) -> requestBuilder.header(name, value) }
            val client =
                if (readTimeoutMs == DEFAULT_READ_TIMEOUT_MS) sharedOkHttp
                else
                    sharedOkHttp
                        .newBuilder()
                        .readTimeout(readTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
                        .build()
            val call = client.newCall(requestBuilder.build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (!continuation.isActive) return
                        val wrapped =
                            if (e is SocketTimeoutException) WeatherTimeoutException(e)
                            else WeatherUnreachableException(e)
                        continuation.resumeWithException(wrapped)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        response.use { res ->
                            try {
                                if (!continuation.isActive) return
                                val body = res.body
                                val reply =
                                    HttpReply(
                                        code = res.code,
                                        header = { name -> res.header(name) },
                                        open = { body?.byteStream() ?: java.io.ByteArrayInputStream(ByteArray(0)) },
                                    )
                                val result = take(reply) { continuation.isActive } ?: return
                                if (continuation.isActive) continuation.resume(result)
                            } catch (error: Exception) {
                                if (continuation.isActive) continuation.resumeWithException(error)
                            }
                        }
                    }
                }
            )
        }

    private suspend fun <T : Any> getLegacy(
        parsed: URL,
        custom: (URL) -> HttpURLConnection,
        readTimeoutMs: Int,
        headers: Map<String, String>,
        take: (reply: HttpReply, wanted: () -> Boolean) -> T?,
    ): T =
        suspendCancellableCoroutine { continuation ->
            val active = AtomicReference<HttpURLConnection?>(null)
            val future = executor.submit {
                var connection: HttpURLConnection? = null
                var finished = false
                try {
                    if (!continuation.isActive) return@submit
                    connection = custom(parsed)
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
        private const val DEFAULT_READ_TIMEOUT_MS = 25_000
        const val CONNECTION_MINUTES = 5L
        private val executor =
            Executors.newCachedThreadPool { runnable ->
                Thread(runnable, "wx-http").apply { isDaemon = true }
            }
        private val sharedSlots = Semaphore(12)

        /** For tests on a phone: answers every request of [sharedOkHttp] itself, so that no network is needed. */
        @VisibleForTesting
        @Volatile
        internal var answers: Interceptor? = null

        /**
         * Shuts the connections that nobody uses. The pool keeps one for five minutes, but by a clock that stands still while the phone sleeps: in the
         * morning it would still trust a line from before the night, and the first request would wait on it for its whole time. Not for the main thread.
         */
        fun dropIdleConnections() = sharedOkHttp.connectionPool.evictAll()

        /** Nothing in front of it answers from a store of its own: the client has no cache, and every request goes to the server. */
        internal val sharedOkHttp: OkHttpClient by lazy {
            val dispatcher =
                Dispatcher().apply {
                    maxRequests = 32
                    maxRequestsPerHost = 12
                }
            OkHttpClient.Builder()
                .addInterceptor { chain -> answers?.intercept(chain) ?: chain.proceed(chain.request()) }
                .dispatcher(dispatcher)
                .connectionPool(ConnectionPool(8, CONNECTION_MINUTES, TimeUnit.MINUTES))
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(DEFAULT_READ_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(true)
                .build()
        }
    }
}

/** The request failed before any response, so the server never answered it. */
class WeatherUnreachableException(cause: Throwable? = null) :
    IOException("Couldn't reach the weather server", cause)

/** Ambiguous: the server may be slow, or the connection may have gone quiet. */
class WeatherTimeoutException(cause: Throwable? = null) :
    IOException("The weather server took too long to respond", cause)

class WeatherHttpException(val statusCode: Int, message: String) : IOException(message)
