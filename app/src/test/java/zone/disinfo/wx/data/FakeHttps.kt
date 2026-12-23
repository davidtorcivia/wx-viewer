package zone.disinfo.wx.data

import java.net.ConnectException
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.util.Collections
import java.util.concurrent.CountDownLatch
import javax.net.ssl.HttpsURLConnection

/**
 * The transport opens java.net URLs, so replacing the JVM's one https handler tests all of it.
 * refused.invalid never connects and silent.invalid never answers.
 */
internal object FakeHttps {
    @Volatile var answer: (String) -> String = { "" }
    val asked: MutableList<String> = Collections.synchronizedList(mutableListOf<String>())

    init {
        URL.setURLStreamHandlerFactory { protocol ->
            if (protocol != "https") null
            else object : URLStreamHandler() {
                override fun openConnection(url: URL): URLConnection = Connection(url)
            }
        }
    }

    private class Connection(url: URL) : HttpsURLConnection(url) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode(): Int {
            if (url.host == "refused.invalid") throw ConnectException("refused")
            if (url.host == "silent.invalid") CountDownLatch(1).await()
            return 202
        }
        override fun getInputStream() =
            url.toString().let { asked += it; answer(it) }.byteInputStream()
        override fun getCipherSuite() = ""
        override fun getLocalCertificates() = null
        override fun getServerCertificates() = null
    }
}
