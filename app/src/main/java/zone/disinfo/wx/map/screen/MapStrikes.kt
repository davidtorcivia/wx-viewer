package zone.disinfo.wx.map.screen

import java.io.IOException
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject
import zone.disinfo.wx.map.paint.PaintStrokes
import zone.disinfo.wx.map.words.World
import zone.disinfo.wx.ui.RadarBounds

/**
 * Lightning that went to the ground in the last two hours, every stroke where the server says it was. It tells them in runs of five minutes, each with the time
 * at which it ended, on squares of a hundredth of a degree: that is how its source gives them, and the app moves none.
 */
internal class Strikes(val slots: List<Slot>) {
    class Slot(val time: Long, val lon: DoubleArray, val lat: DoubleArray)

    /** The nearest stroke: miles, null where none is near; and its age in minutes. */
    data class Near(val miles: Double?, val minutes: Int = 0)

    val newest = slots.maxOfOrNull { it.time }
    val count = slots.sumOf { it.lon.size }

    /** All of them for the chip, once: which of them are to be seen it finds out by itself. */
    val strokes: PaintStrokes? by lazy {
        val first = slots.firstOrNull { it.lon.isNotEmpty() } ?: return@lazy null
        val x = World.x(first.lon[0])
        val y = World.y(first.lat[0])
        val time = checkNotNull(newest)
        val data = FloatArray(count * PaintStrokes.EACH)
        var o = 0
        for (s in slots) for (i in s.lon.indices) {
            data[o++] = (World.x(s.lon[i]) - x).toFloat()
            data[o++] = (World.y(s.lat[i]) - y).toFloat()
            data[o++] = ((s.time - time) / 60.0).toFloat()
        }
        PaintStrokes(x, y, time, data)
    }

    /** Strokes that were between so many minutes old at [time], web mercator. */
    fun each(time: Double, from: Double, to: Double, of: (Double, Double) -> Unit) {
        for (s in slots) if ((time - s.time) / 60 in from..to) for (i in s.lon.indices) of(World.x(s.lon[i]), World.y(s.lat[i]))
    }

    /** Null where the network does not reach, or nothing is known of that minute. */
    fun near(lon: Double, lat: Double, time: Double): Near? {
        val last = newest ?: return null
        if (lon < WHOLE.west || lon > WHOLE.east || lat < WHOLE.south || lat > WHOLE.north || time - last > SILENT) return null
        // Young ones first, however far; an old one only where the storm itself was here.
        for ((ages, reach) in listOf(0.0..YOUNG.toDouble() to FAR, YOUNG.toDouble()..120.0 to HERE)) {
            var best = Double.MAX_VALUE
            var age = 0.0
            for (s in slots) {
                val old = (time - s.time) / 60
                if (old in ages) for (i in s.lon.indices) {
                    val d = miles(lon, lat, s.lon[i], s.lat[i])
                    if (d < best - .05 || d < best + .05 && old < age) {
                        best = d
                        age = old
                    }
                }
            }
            if (best <= reach) return Near(best, age.roundToInt())
        }
        return Near(null)
    }

    fun any(within: RadarBounds, now: Long) = slots.any { s -> now - s.time <= 7200 && s.lon.indices.any { s.lon[it] in within.west..within.east && s.lat[it] in within.south..within.north } }

    companion object {
        /** Minutes for which a stroke is fresh; so long it is yellow. */
        const val YOUNG = 10
        /** Miles. */
        private const val FAR = 50.0
        private const val HERE = 10.0
        /** Seconds after the last run beyond which "in the last 10 minutes" would not be true. */
        private const val SILENT = 900
        /** The square that the source covers. */
        private val WHOLE = RadarBounds(-130.0, 20.0, -60.0, 55.0)

        fun parse(json: JSONObject): Strikes {
            val frames = json.optJSONArray("frames") ?: return Strikes(emptyList())
            return Strikes((0 until frames.length()).mapNotNull { k ->
                val f = frames.optJSONObject(k) ?: return@mapNotNull null
                val time = f.optLong("time").takeIf { it > 0 } ?: return@mapNotNull null
                val cells = f.optJSONArray("cells")
                val at = (0 until (cells?.length() ?: 0)).mapNotNull { i ->
                    val c = cells?.optJSONArray(i) ?: return@mapNotNull null
                    (c.optDouble(1) to c.optDouble(0)).takeIf { (lon, lat) -> lon in -180.0..180.0 && lat in -85.0..85.0 }
                }
                Slot(time, DoubleArray(at.size) { at[it].first }, DoubleArray(at.size) { at[it].second })
            }.sortedBy { it.time })
        }

        fun miles(lon0: Double, lat0: Double, lon1: Double, lat1: Double): Double {
            val a = Math.toRadians(lat0)
            val b = Math.toRadians(lat1)
            val h = sin((b - a) / 2).pow(2) + cos(a) * cos(b) * sin(Math.toRadians(lon1 - lon0) / 2).pow(2)
            return 2 * 3958.8 * asin(sqrt(h.coerceIn(0.0, 1.0)))
        }
    }
}

/** Keeps the strokes fresh while they are looked at. On the main thread; [load] leaves it by itself. */
internal class MapStrikes(private val scope: CoroutineScope, private val load: suspend () -> Strikes, private val now: () -> Long, private val changed: () -> Unit) {
    var strikes: Strikes? = null
        private set
    /** The last ones could not be had, and those that are here are no longer fresh. */
    val missed get() = failed && strikes?.newest.let { it == null || now() - it > OLD }
    private var failed = false
    private var asked = 0L
    private var job: Job? = null

    fun refresh() {
        if (job?.isActive == true || !failed && now() - asked < AGAIN) return
        job = scope.launch {
            try {
                take(load())
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                failed = true
            }
            changed()
        }
    }

    /** They came another way. */
    fun take(new: Strikes) {
        strikes = new
        failed = false
        asked = now()
    }

    fun close() {
        job?.cancel()
    }

    private companion object {
        /** Seconds: a new run ends every five minutes, and is there soon after. */
        const val AGAIN = 100L
        const val OLD = 1200L
    }
}
