package zone.disinfo.wx.data

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Air quality and pollen for a place, kept in memory for ten minutes and backed by [DisplayCache]. */
object AirRepository {
    private const val FRESH_MILLIS = 10 * 60_000L
    private val kept = ConcurrentHashMap<String, Pair<Long, AirReport>>()
    private val http = WeatherHttpClient()

    private fun key(server: String, place: Place): String =
        "${normalizeServerUrl(server)}/api/air?lat=%.4f&lon=%.4f"
            .format(Locale.US, place.lat, place.lon)

    suspend fun seed(server: String, place: Place, body: String, now: Long = System.currentTimeMillis()): AirReport? =
        runCatching {
            val report = OutlookParser.air(body)
            val url = key(server, place)
            if (kept.size > 32) kept.clear()
            kept[url] = now to report
            DisplayCache.write("air", url, body.toByteArray(), now)
            report
        }.getOrNull()

    fun clearMemoryCache() = kept.clear()

    suspend fun report(server: String, place: Place, now: Long = System.currentTimeMillis()): AirReport? =
        withContext(Dispatchers.IO) {
            val url = key(server, place)
            kept[url]?.takeIf { now - it.first < FRESH_MILLIS }?.second?.let { return@withContext it }
            if (!DisplayCache.isOnline()) {
                val cached = DisplayCache.read("air", url) ?: return@withContext null
                return@withContext runCatching { OutlookParser.air(cached.bytes.toString(Charsets.UTF_8)) }.getOrNull()
            }
            val body = http.get(url).body
            OutlookParser.air(body).also {
                if (kept.size > 32) kept.clear()
                kept[url] = now to it
                DisplayCache.write("air", url, body.toByteArray(), now)
            }
        }
}
