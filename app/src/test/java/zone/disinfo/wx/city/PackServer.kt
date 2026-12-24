package zone.disinfo.wx.city

import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.sync.Semaphore
import zone.disinfo.wx.data.WeatherHttpClient

/**
 * A host of packs on this machine, which can be made to misbehave. The app's client is led to it by [client]: it still
 * asks for an https address, so that rule is not loosened for the tests.
 */
internal class PackServer : AutoCloseable {
    class Asked(val path: String, val headers: Map<String, String>)

    val files = HashMap<String, ByteArray>()
    val asked = CopyOnWriteArrayList<Asked>()
    var tag: String? = null
    var ranges = true
    /** Hangs up after so many bytes of the body; each number is used once. */
    val cuts = ArrayDeque<Int>()
    /** Answers with this code instead. */
    var code: Int? = null
    /** Whether it says how long the answer is. */
    var tellLength = true
    /** Called with each answer that is on its way, before its last byte. */
    var meanwhile: () -> Unit = {}
    val atOnce = AtomicInteger()
    val mostAtOnce = AtomicInteger()

    private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private val listener = thread(isDaemon = true) {
        while (!socket.isClosed) {
            val s = try { socket.accept() } catch (_: java.io.IOException) { break }
            thread(isDaemon = true) { s.use { try { answer(it) } catch (_: java.io.IOException) {} } }
        }
    }

    fun client() = WeatherHttpClient(Semaphore(4)) { url ->
        check(url.host == "packs.test" && url.protocol == "https") { "asked for $url" }
        URL("http", "127.0.0.1", socket.localPort, url.file).openConnection(Proxy.NO_PROXY) as HttpURLConnection
    }

    private fun InputStream.line(): String = buildString {
        while (true) {
            val c = read()
            if (c < 0 || c == '\n'.code) break
            if (c != '\r'.code) append(c.toChar())
        }
    }

    private fun answer(s: Socket) {
        val input = s.getInputStream().buffered()
        val path = input.line().split(' ')[1]
        val headers = generateSequence { input.line().takeIf { it.isNotEmpty() } }.associate { it.substringBefore(": ").lowercase() to it.substringAfter(": ") }
        asked += Asked(path, headers)
        val now = atOnce.incrementAndGet()
        mostAtOnce.updateAndGet { maxOf(it, now) }
        var here = true
        fun left() {
            if (here) atOnce.decrementAndGet()
            here = false
        }
        try {
            val file = files[path]
            val from = headers["range"]?.takeIf { ranges }?.let { Regex("bytes=(\\d+)-").matchEntire(it)!!.groupValues[1].toInt() }
            val out = s.getOutputStream()
            fun head(line: String, vararg more: String) = out.write(("HTTP/1.1 $line\r\nConnection: close\r\n" + more.joinToString("") { "$it\r\n" } + "\r\n").toByteArray())
            when {
                code != null -> head("$code So", "Content-Length: 0")
                file == null -> head("404 None", "Content-Length: 0")
                tag != null && headers["if-none-match"] == tag -> head("304 Same")
                from != null && from >= file.size -> head("416 No", "Content-Length: 0")
                else -> {
                    val body = if (from == null) file else file.copyOfRange(from, file.size)
                    val more = listOfNotNull("Content-Length: ${body.size}".takeIf { tellLength }, tag?.let { "ETag: $it" }, from?.let { "Content-Range: bytes $it-${file.size - 1}/${file.size}" })
                    head(if (from == null) "200 OK" else "206 Part", *more.toTypedArray())
                    val until = cuts.removeFirstOrNull() ?: body.size
                    // Whoever has the last byte is done, and may come again before we have left here.
                    out.write(body, 0, until - 1)
                    out.flush()
                    meanwhile()
                    left()
                    out.write(body, until - 1, 1)
                }
            }
            out.flush()
        } finally {
            left()
        }
    }

    override fun close() {
        socket.close()
        listener.join(1000)
    }
}
