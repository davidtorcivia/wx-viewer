package zone.disinfo.wx.data

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Air quality and pollen for a place, kept in memory for ten minutes. */
object AirRepository {
    private val kept = ConcurrentHashMap<String, Pair<Long, AirReport>>()
    private val http = WeatherHttpClient()

    suspend fun report(server: String, place: Place, now: Long = System.currentTimeMillis()): AirReport? =
        withContext(Dispatchers.IO) {
            val url =
                "${normalizeServerUrl(server)}/api/air?lat=%.4f&lon=%.4f"
                    .format(Locale.US, place.lat, place.lon)
            kept[url]?.takeIf { now - it.first < 10 * 60_000L }?.second
                ?: OutlookParser.air(http.get(url).body).also {
                    if (kept.size > 32) kept.clear()
                    kept[url] = now to it
                }
        }
}
