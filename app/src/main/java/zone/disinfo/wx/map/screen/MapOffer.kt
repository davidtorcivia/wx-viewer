package zone.disinfo.wx.map.screen

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import zone.disinfo.wx.data.WeatherHttpException
import zone.disinfo.wx.ui.RadarBounds
import zone.disinfo.wx.ui.RadarGrid
import zone.disinfo.wx.ui.RadarImageHttpException

/** Whether there is something of a layer to be seen over a piece of the land, as the server last told it. */
internal fun interface Something {
    fun over(land: RadarBounds): Boolean
}

/**
 * Which layers are offered. The rain, the wind and the temperature always are. Any other only when the server has the way to it and there is something of
 * it in sight or near the place: nobody is led to an empty map. One after the other is asked, never two at once. Main thread; [ask] leaves it by itself.
 */
internal class MapOffer(
    private val scope: CoroutineScope,
    /** Asks the server for one layer. An [IOException] with 400 or 404 says that it has no such thing. */
    private val ask: suspend (MapLayer) -> Something,
    /** Seconds. */
    private val now: () -> Long,
    /** Optional single-shot bulk check (`GET /api/radar/offers`) returning per-layer presence or null to fall back. */
    private val askAll: (suspend (RadarBounds) -> Map<MapLayer, Boolean?>?)?,
    private val changed: () -> Unit,
) {
    constructor(
        scope: CoroutineScope,
        ask: suspend (MapLayer) -> Something,
        now: () -> Long,
        changed: () -> Unit,
    ) : this(scope, ask, now, null, changed)
    /** [something]: null when the server does not know the way; [known]: it has answered at all. */
    private class Answer(val something: Something?, val again: Long, val known: Boolean = true)

    private val answers = HashMap<MapLayer, Answer>()
    private var job: Job? = null
    private var land: RadarBounds? = null
    private var bulkDisabled = false

    /** The map or the place is elsewhere: what is near is another thing, and nothing need be asked for that. */
    fun look(bounds: RadarBounds) {
        land = bounds
    }

    /** Null while it is not known. */
    fun has(layer: MapLayer): Boolean? {
        if (layer.always) return true
        val a = answers[layer]?.takeIf { it.known } ?: return null
        val s = a.something ?: return false
        return land?.let(s::over)
    }

    /** In the order of the layers. [shown] is the one on the map: it does not vanish from under who looks at it. */
    fun offered(shown: MapLayer): List<MapLayer> = MapLayer.entries.filter { it == shown || has(it) == true }

    /** Asks for whatever is due, [first] before the others or, with [alone], nothing else. */
    fun refresh(first: MapLayer = MapLayer.RAIN, alone: Boolean = false) {
        if (job?.isActive == true) return
        val due = MapLayer.entries.filter { !it.always && (!alone || it == first) && now() >= (answers[it]?.again ?: 0) }.sortedByDescending { it == first }
        if (due.isEmpty()) return
        job = scope.launch {
            val bulk = askAll
            val area = land
            val remaining =
                if (!alone && bulk != null && !bulkDisabled && area != null) {
                    try {
                        val all = bulk(area)
                        if (all == null) {
                            bulkDisabled = true
                            due
                        } else {
                            val t = now()
                            val missing = ArrayList<MapLayer>()
                            for (layer in due) {
                                when (all[layer]) {
                                    true -> answers[layer] = Answer(Something { true }, t + LATER)
                                    false -> answers[layer] = Answer(NOTHING, t + SOON)
                                    null -> missing.add(layer)
                                }
                            }
                            changed()
                            missing
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IOException) {
                        if (e.gone) bulkDisabled = true
                        due
                    }
                } else due
            for (layer in remaining) {
                val old = answers[layer]
                answers[layer] = try {
                    val new = ask(layer)
                    // The server begins to gather clouds only when it is asked: a first empty answer is soon another.
                    Answer(new, now() + if (new === NOTHING) SOON else LATER)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    // What was known still holds when the server is only out of reach.
                    if (e.gone) Answer(null, now() + NEVER) else Answer(old?.something, now() + SOON, old?.known == true)
                }
                changed()
            }
        }
    }

    fun close() {
        job?.cancel()
    }

    companion object {
        /** There is none of it at all. */
        val NOTHING = Something { false }
        /** Seconds until it is asked for again: after an answer, after a failure or an empty one, and when the server does not know the way. */
        private const val LATER = 600L
        private const val SOON = 120L
        private const val NEVER = 3600L

        private val IOException.gone get() = when (this) {
            is WeatherHttpException -> statusCode == 400 || statusCode == 404
            is RadarImageHttpException -> status == 400 || status == 404
            else -> false
        }

        /** At least [least] of it somewhere there. */
        fun of(grid: RadarGrid, least: Double) = Something { b ->
            val m = grid.meta
            val from = least * m.scale
            val columns = Math.ceil((b.west - m.west) / m.step).toInt().coerceAtLeast(0)..Math.floor((b.east - m.west) / m.step).toInt().coerceAtMost(m.nx - 1)
            val rows = Math.ceil((m.north - b.north) / m.step).toInt().coerceAtLeast(0)..Math.floor((m.north - b.south) / m.step).toInt().coerceAtMost(m.ny - 1)
            rows.any { r -> columns.any { c -> grid.bytes[r * m.nx + c] >= from } }
        }
    }
}

/**
 * Tiny 90 s in-memory warm cache for `/api/radar/offers` so post-frame warmup can pre-populate
 * layer availability before the user taps Radar for the first time.
 */
internal object MapOfferWarmCache {
    private const val TTL_MS = 90_000L
    private data class Entry(val server: String, val bounds: RadarBounds, val offers: Map<MapLayer, Boolean?>, val atMs: Long)
    @Volatile private var cached: Entry? = null

    fun put(server: String, bounds: RadarBounds, offers: Map<MapLayer, Boolean?>) {
        cached = Entry(server, bounds, offers, System.currentTimeMillis())
    }

    fun take(server: String, bounds: RadarBounds): Map<MapLayer, Boolean?>? {
        val e = cached ?: return null
        if (e.server != server || System.currentTimeMillis() - e.atMs > TTL_MS) return null
        val overlap = e.bounds.west <= bounds.east && e.bounds.east >= bounds.west && e.bounds.south <= bounds.north && e.bounds.north >= bounds.south
        return if (overlap) e.offers else null
    }

    suspend fun warm(server: String, lat: Double, lon: Double) {
        if (!zone.disinfo.wx.data.DisplayCache.isOnline()) return
        val bounds = RadarBounds(
            (lon - 1.5).coerceIn(-180.0, 179.0),
            (lat - 1.5).coerceIn(-85.0, 84.0),
            (lon + 1.5).coerceIn(-179.0, 180.0),
            (lat + 1.5).coerceIn(-84.0, 85.0),
        )
        if (take(server, bounds) != null) return
        val query = "w=%.2f&s=%.2f&e=%.2f&n=%.2f".format(java.util.Locale.US, bounds.west, bounds.south, bounds.east, bounds.north)
        runCatching {
            val obj = zone.disinfo.wx.ui.nativeWeatherJson("$server/api/radar/offers?$query", 6_000)
            fun optBool(key: String): Boolean? = if (obj.isNull(key) || !obj.has(key)) null else obj.opt(key) as? Boolean
            put(
                server,
                bounds,
                mapOf(
                    MapLayer.CLOUD to optBool("cloud"),
                    MapLayer.LIGHTNING to optBool("lightning"),
                    MapLayer.SNOW to optBool("snow"),
                    MapLayer.SMOKE to optBool("smoke"),
                ),
            )
        }
    }
}
