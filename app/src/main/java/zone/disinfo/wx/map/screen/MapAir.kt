package zone.disinfo.wx.map.screen

import java.io.IOException
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.ui.RadarFrame
import zone.disinfo.wx.ui.RadarFrames
import zone.disinfo.wx.ui.RadarGrid

/** What the map can show, in the order in which it is offered. [word]: on the glass; [field]: the server's name for it, null for the rain. */
internal enum class MapLayer(val word: String, val field: String?, val beside: String?) {
    RAIN("Rain", null, null),
    WIND("Wind", "wind", "gust"),
    TEMPERATURE("Temperature", "temp", "dewpoint");

    /** In a sentence. */
    val said get() = word.lowercase()

    companion object {
        /** The one that was last chosen; the rain where there was none, or one that is not offered any more. */
        fun of(name: String?) = entries.firstOrNull { it.name == name } ?: RAIN
    }
}

/** Two sheets of the server between which a minute lies, and how far it lies from the first. */
internal data class AirMoment(val a: RadarFrame, val b: RadarFrame?, val over: Float)

/** What to fetch and which of it to show, without fetching. */
internal object AirPlan {
    /** Longer than that nothing is made up between two sheets. */
    private const val HOLE = 90 * 60L
    /** Seconds beyond the end of the scale, so that it does not run short before the lists are asked for again. */
    private const val SPARE = 900

    /**
     * One row of sheets, the oldest first: what was measured, from the first minute of the scale on, and after the last of that what is told, as far
     * as the scale goes. [thin]: every second of the measured ones.
     */
    fun row(seen: List<RadarFrame>, told: List<RadarFrame>, now: Long, thin: Boolean = false): List<RadarFrame> {
        fun List<RadarFrame>.fit() = filter { it.grid != null && it.time > 0 }.distinctBy { it.time }.sortedBy { it.time }
        val past = seen.fit().filter { it.time <= now + 600 }
        val last = past.lastOrNull()?.time ?: Long.MIN_VALUE
        val from = now - MapSpan.BACK.toLong()
        val first = past.indexOfLast { it.time <= from }.coerceAtLeast(0)
        val kept = past.drop(first).let { all -> if (thin) all.filterIndexed { i, _ -> (all.size - 1 - i) % 2 == 0 } else all }
        val coming = told.fit().filter { it.time > last + 600 }
        // Without anything measured the forecast has to tell the past too.
        val begin = if (kept.isEmpty()) coming.indexOfLast { it.time <= from }.coerceAtLeast(0) else 0
        val end = coming.indexOfFirst { it.time >= now + MapSpan.AHEAD.toLong() + SPARE }.let { if (it < 0) coming.size else it + 1 }
        return kept + if (begin < end) coming.subList(begin, end) else emptyList()
    }

    /** Null where nothing is known of that minute. */
    fun at(row: List<RadarFrame>, time: Double): AirMoment? {
        val b = row.indexOfFirst { it.time >= time }
        // The newest one may be a little old before the next comes.
        if (b < 0) return row.lastOrNull()?.takeIf { time - it.time <= HOLE }?.let { AirMoment(it, null, 0f) }
        if (b == 0 || row[b].time.toDouble() == time) return row[b].takeIf { it.time - time <= HOLE }?.let { AirMoment(it, null, 0f) }
        val a = row[b - 1]
        val gap = row[b].time - a.time
        if (gap > HOLE) return (if (time - a.time < gap / 2) a else row[b]).let { AirMoment(it, null, 0f) }
        return AirMoment(a, row[b], ((time - a.time) / gap).toFloat())
    }

    /** In what order they come: those around [now], what is still to be, and then back in time. */
    fun order(row: List<RadarFrame>, now: Double): List<RadarFrame> {
        val here = at(row, now) ?: return row.reversed()
        val near = listOfNotNull(here.a, here.b)
        return near + row.filter { it.time > near.last().time } + row.filter { it.time < near.first().time }.reversed()
    }

    /** What the time scale says of it: until now it is drawn through, and what is told is dotted. */
    fun span(row: List<RadarFrame>, here: (RadarFrame) -> Boolean, now: Double, whole: Boolean): MapSpan {
        val last = row.lastOrNull() ?: return MapSpan(now, null, whole = whole)
        val scan = if (last.time >= now) Math.floorDiv(now.toLong(), 60L) * 60.0 else last.time.toDouble()
        // Without a hole back from now, as far as it is here.
        val oldest = row.filter { it.time <= scan }.asReversed().takeWhile(here).lastOrNull() ?: row.lastOrNull { it.time <= scan }
        return MapSpan(now, scan, oldest?.time?.toDouble(), whole, moves = last.time >= scan + MapSpan.AHEAD)
    }
}

/** The numbers of the air for one spot. */
internal data class WindAt(val east: Double, val north: Double, val gust: Double?) {
    /** Miles an hour. */
    val mph get() = hypot(east, north)

    /** Where it comes from. */
    val from: String get() = WAYS[Math.floorMod(((Math.toDegrees(atan2(-east, -north)) / 45).roundToInt()), 8)]

    /** "West 14 mph", and below it "gusts 21" where they are stronger. */
    fun words(units: DisplayUnits): Pair<String, String?> {
        val speed = units.toWind(mph).roundToInt()
        val most = gust?.let { units.toWind(it).roundToInt() }?.takeIf { it > speed }
        return (if (speed < 1) "Calm" else "$from $speed ${units.windLabel}") to most?.let { if (speed < 1) "gusts $it ${units.windLabel}" else "gusts $it" }
    }

    private companion object {
        val WAYS = listOf("North", "Northeast", "East", "Southeast", "South", "Southwest", "West", "Northwest")
    }
}

/** Degrees Fahrenheit at one spot, and those at which its air would turn to dew. */
internal data class WarmthAt(val degrees: Double, val dew: Double?) {
    /** "41°", and below it "dew point 30°". */
    fun words(units: DisplayUnits) = "${said(units, degrees)}" to dew?.let { "dew point ${said(units, it)}" }

    companion object {
        /** Never "-0°". */
        fun said(units: DisplayUnits, f: Double) = "${units.toTemp(f).roundToInt()}°"
    }
}

/**
 * The sheets of one layer of the air for the time scale. Everything here runs on the main thread; [index] and [load] leave it by themselves,
 * and are the app's own ways to the server and to what it has saved.
 */
internal class MapAir(
    private val scope: CoroutineScope,
    /** The server's list of a field: its name in the app, which part of it, and whether only what was saved is wanted. */
    private val index: suspend (String, String, Boolean) -> RadarFrames,
    private val load: suspend (RadarFrame) -> RadarGrid?,
    /** Seconds since 1970. */
    private val now: () -> Long,
    private val changed: () -> Unit,
) {
    var layer = MapLayer.RAIN
        private set
    var row = emptyList<RadarFrame>()
        private set
    var thin = false
    /** Everything that was asked for is here or will not come. */
    var whole = false
        private set
    /** The server could not be asked. */
    var missed = false
        private set
    /** When the lists that are shown were saved, null while they are fresh. */
    var savedAt: Long? = null
        private set

    private val sheets = LinkedHashMap<String, RadarGrid>(16, .75f, true)
    private var beside = emptyList<RadarFrame>()
    private var asked = 0L
    private var job: Job? = null
    private var side: Job? = null

    fun show(to: MapLayer) {
        if (to == layer) return
        layer = to
        job?.cancel()
        side?.cancel()
        job = null
        side = null
        row = emptyList()
        beside = emptyList()
        sheets.clear()
        whole = false
        missed = false
        savedAt = null
        asked = 0
        if (to != MapLayer.RAIN) refresh()
    }

    fun sheet(of: RadarFrame): RadarGrid? = sheets[of.key]

    /** Asks the server for its lists, when the last ones are some minutes old, and for the sheets that are not here. */
    fun refresh(atOnce: Boolean = false) {
        val of = layer
        val field = of.field ?: return
        if (job?.isActive == true) return
        job = scope.launch {
            if (atOnce || missed || row.isEmpty() || now() - asked >= AGAIN) lists(field, of.beside)
            for (f in AirPlan.order(row, now().toDouble())) if (sheet(f) == null) fetch(f)
            whole = true
            changed()
        }
    }

    private suspend fun lists(field: String, second: String?) {
        var old: Long? = null
        var failed = false
        suspend fun list(name: String, part: String): List<RadarFrame> {
            for (saved in listOf(false, true)) try {
                val found = index(name, part, saved)
                found.savedAt?.let { old = minOf(it, old ?: it) }
                return found.frames
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (!saved) failed = true
            }
            return emptyList()
        }
        val new = AirPlan.row(list(field, "now"), list(field, "hourly"), now(), thin)
        // What stands is better than nothing.
        if (new.isNotEmpty() || !failed) row = new
        if (second != null) beside = AirPlan.row(list(second, "now"), list(second, "hourly"), now(), thin).ifEmpty { beside }
        missed = failed
        savedAt = old
        asked = now()
        val known = (row + beside).mapTo(HashSet()) { it.key }
        sheets.keys.retainAll(known)
        changed()
    }

    private suspend fun fetch(f: RadarFrame): Boolean {
        val grid = try {
            load(f)
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            null
        }
        // One that cannot be read is left out until the next list; between its neighbours the air is told on.
        if (grid == null) {
            row = row - f
            beside = beside - f
            asked = 0
            return false
        }
        sheets[f.key] = grid
        changed()
        return true
    }

    /** What is told of a spot beside the layer's own number is fetched only for the minute that is shown. */
    fun beside(time: Double) {
        if (side?.isActive == true) return
        val m = AirPlan.at(beside, time) ?: return
        val missing = listOfNotNull(m.a, m.b).filter { sheet(it) == null }
        if (missing.isEmpty()) return
        side = scope.launch { for (f in missing) fetch(f) }
    }

    fun span(at: Double) = AirPlan.span(row, { sheet(it) != null }, at, whole)

    /** The two sheets of a minute as far as they are here: where one is still to come, the other stands for both. */
    fun at(time: Double): AirMoment? {
        val m = AirPlan.at(row, time) ?: return null
        val b = m.b ?: return m.takeIf { sheet(m.a) != null }
        return when {
            sheet(m.a) != null && sheet(b) != null -> m
            sheet(m.a) != null -> AirMoment(m.a, null, 0f)
            sheet(b) != null -> AirMoment(b, null, 0f)
            else -> null
        }
    }

    private fun read(row: List<RadarFrame>, lon: Double, lat: Double, time: Double, of: (RadarGrid) -> Double?): Double? {
        val m = AirPlan.at(row, time) ?: return null
        val a = sheet(m.a)?.let(of)
        val b = m.b?.let(::sheet)?.let(of)
        return if (a != null && b != null) a + (b - a) * m.over else a ?: b
    }

    /** The wind at a spot; null where the server's sheet does not reach, or is not here. */
    fun wind(lon: Double, lat: Double, time: Double): WindAt? {
        // Two parts of one wind come from one sheet.
        val east = read(row, lon, lat, time) { it.value(lon, lat, 0) } ?: return null
        val north = read(row, lon, lat, time) { it.value(lon, lat, 1) } ?: return null
        return WindAt(east * STEP, north * STEP, read(beside, lon, lat, time) { it.scalar(lon, lat) })
    }

    /** The warmth at a spot; null where the server's sheet does not reach, or is not here. */
    fun warmth(lon: Double, lat: Double, time: Double): WarmthAt? =
        read(row, lon, lat, time) { it.scalar(lon, lat) }?.let { WarmthAt(it, read(beside, lon, lat, time) { b -> b.scalar(lon, lat) }) }

    /** What the layer says of a spot, in a word and a smaller one below it. */
    fun words(lon: Double, lat: Double, time: Double, units: DisplayUnits): Pair<String, String?>? = when (layer) {
        MapLayer.RAIN -> null
        MapLayer.WIND -> wind(lon, lat, time)?.words(units)
        MapLayer.TEMPERATURE -> warmth(lon, lat, time)?.words(units)
    }

    fun close() {
        job?.cancel()
        side?.cancel()
    }

    private companion object {
        /** Seconds after which the lists are asked for again: the server has a new sheet every quarter of an hour. */
        const val AGAIN = 300
        /** Miles an hour in one step of the server's. */
        const val STEP = 2.23694 / 2
    }
}
