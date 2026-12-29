package zone.disinfo.wx.map.screen

import java.io.IOException
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.map.paint.AirInks
import zone.disinfo.wx.map.paint.CloudSheet
import zone.disinfo.wx.map.paint.PaintAir
import zone.disinfo.wx.map.paint.PaintCloud
import zone.disinfo.wx.ui.RadarBounds
import zone.disinfo.wx.ui.RadarFrame
import zone.disinfo.wx.ui.RadarFrames
import zone.disinfo.wx.ui.RadarGrid

/**
 * What the map can show, in the order in which it is offered. [word]: on the glass; [field]: the app's name for its sheets, null where the map is made of
 * the radar's scans; [parts]: which lists the server has of them, what was measured and what is told; [said]: in a sentence.
 */
internal enum class MapLayer(val word: String, val field: String?, val beside: String? = null, val parts: List<String> = listOf("now", "hourly"), val said: String = word.lowercase(), val kind: PaintAir.Kind? = null) {
    RAIN("Rain", null),
    WIND("Wind", "wind", "gust", kind = PaintAir.Kind.WIND),
    TEMPERATURE("Temperature", "temp", kind = PaintAir.Kind.WARMTH),
    CLOUD("Cloud", "sky", parts = listOf("now"), kind = PaintAir.Kind.CLOUD),
    SNOW("Snow depth", "snowdep", parts = listOf("hourly"), said = "snow on the ground", kind = PaintAir.Kind.SNOW),
    SMOKE("Smoke", "smoke", parts = listOf("hourly"), kind = PaintAir.Kind.SMOKE),
    LIGHTNING("Lightning", null, kind = PaintAir.Kind.STORM);

    /** Every server has it, and there is always some. The others are offered only where there is something to show, see [MapOffer]. */
    val always get() = this == RAIN || this == WIND || this == TEMPERATURE

    /** All of it is cut out for the ground on the glass; there is no sheet of the whole country. */
    val cut get() = this == CLOUD

    /** Close by, finer numbers show more of it than the sheet of the whole country does. */
    val finer get() = this == CLOUD || this == SNOW || this == SMOKE

    /** It is made of the radar's scans. */
    val wet get() = field == null

    companion object {
        /** The one that was last chosen; the rain where there was none, or one that is not offered any more. */
        fun of(name: String?) = entries.firstOrNull { it.name == name } ?: RAIN
    }
}

/** Two sheets of the server between which a minute lies, and how far it lies from the first. */
internal data class AirMoment(val a: RadarFrame, val b: RadarFrame?, val over: Float)

/** A part of the land for which numbers or pictures are cut out. [step]: degrees from one to the next, of a cloud's picture whole cells of the satellite. */
internal data class AirArea(val bounds: RadarBounds, val step: Double)

/** What is here of one hour: a sheet of the whole country and [near] a finer one of a part of it, or the clouds over [area], null where no satellite looks. */
internal class AirPiece(val grid: RadarGrid? = null, val near: RadarGrid? = null, val clouds: CloudSheet? = null, val area: AirArea? = null)

/** What is here of one minute of [layer]. Nothing that comes later changes it, so it may be read beside the main thread. */
internal class AirLook(private val layer: MapLayer, private val a: AirPiece?, private val b: AirPiece?, private val over: Float) {
    private fun between(a: Double?, b: Double?) = if (a != null && b != null) a + (b - a) * over else a ?: b

    fun read(of: (RadarGrid) -> Double?): Double? {
        fun told(p: AirPiece?) = p?.near?.let(of) ?: p?.grid?.let(of)
        return between(told(a), told(b))
    }

    fun sky(of: (CloudSheet) -> Double?): Double? = between(a?.clouds?.let(of), b?.clouds?.let(of))

    /** The number of the layer: miles an hour, degrees, percent of the sky, inches, or millionths of a gram. */
    fun value(lon: Double, lat: Double): Double? = when (layer) {
        MapLayer.WIND -> read { it.value(lon, lat, 0) }?.let { east -> read { it.value(lon, lat, 1) }?.let { north -> hypot(east, north) * STEP } }
        MapLayer.TEMPERATURE, MapLayer.SNOW, MapLayer.SMOKE -> read { it.scalar(lon, lat) }
        MapLayer.CLOUD -> sky { it.share(lon, lat) }
        MapLayer.RAIN, MapLayer.LIGHTNING -> null
    }

    /** The same as the pigments of the layer count it. */
    fun number(lon: Double, lat: Double): Double? = when (layer) {
        MapLayer.CLOUD -> sky { it.ink(lon, lat) }
        MapLayer.SNOW -> value(lon, lat)?.let { checkNotNull(AirInks.Snow.shores).number(it.toFloat()).toDouble() }
        MapLayer.SMOKE -> value(lon, lat)?.let { checkNotNull(AirInks.Smoke.shores).number(it.toFloat()).toDouble() }
        else -> value(lon, lat)
    }

    companion object {
        /** Miles an hour in one step of the server's. */
        const val STEP = 2.23694 / 2
    }
}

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
        fun List<RadarFrame>.fit() = filter { (it.grid != null || it.source == RadarFrame.SKY) && it.time > 0 }.distinctBy { it.time }.sortedBy { it.time }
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

    /**
     * The view, and half a degree more, in whole degrees as the server cuts them; null from so far that the sheet of the whole country is as fine as the
     * glass, or that more than the server gives would be wanted.
     */
    fun near(view: RadarBounds, zoom: Double): AirArea? {
        if (zoom < NEAR) return null
        val b = RadarBounds(floor(view.west - .5).coerceAtLeast(-180.0), floor(view.south - .5).coerceAtLeast(-85.0), ceil(view.east + .5).coerceAtMost(180.0), ceil(view.north + .5).coerceAtMost(85.0))
        return if (b.east - b.west > WIDEST || b.north - b.south > WIDEST) null else AirArea(b, if (zoom < NEARER) .05 else .025)
    }

    /**
     * The view and a quarter of it on every side, for clouds. [fine]: a cell to a dp or finer, for the minute that rests on the glass; else so that all
     * of the scale is no more to fetch and to hold than the rain is. Its rim lies on round degrees, so that small moves find the same pictures. Null
     * where no satellite of the server looks.
     */
    fun sky(view: RadarBounds, zoom: Double, fine: Boolean): AirArea? {
        val grid = if (view.east - view.west > 10) 1.0 else if (view.east - view.west > 4) .5 else .25
        val mx = max((view.east - view.west) / 4, .5)
        val my = max((view.north - view.south) / 4, .5)
        val all = PaintCloud.WHOLE
        val west = max(floor((view.west - mx) / grid) * grid, all.west)
        val east = min(ceil((view.east + mx) / grid) * grid, all.east)
        val south = max(floor((view.south - my) / grid) * grid, all.south)
        val north = min(ceil((view.north + my) / grid) * grid, all.north)
        if (west >= east || south >= north) return null
        val cells = max(east - west, north - south) / PaintCloud.CELL
        val step = maxOf(1.0, floor(360 / (512 * 2.0.pow(zoom)) / PaintCloud.CELL), ceil(cells / if (fine) FINE else COARSE)).coerceAtMost(64.0)
        return AirArea(RadarBounds(west, south, east, north), step)
    }

    /** Whether what was cut out for [area] does for [view], which would rather have [wanted]. */
    fun serves(area: AirArea?, wanted: AirArea?, view: RadarBounds): Boolean {
        if (area == null || wanted == null) return area == wanted
        val b = area.bounds
        val all = PaintCloud.WHOLE
        // Beyond the end of what there is no more would come.
        return area.step <= wanted.step && b.west <= max(view.west, all.west) && b.east >= min(view.east, all.east) && b.south <= max(view.south, all.south) && b.north >= min(view.north, all.north)
    }

    private const val NEAR = 5.5
    private const val NEARER = 6.75
    /** Degrees a side, as the server allows. */
    private const val WIDEST = 10.0
    /** Cells a side of a cloud's picture. */
    private const val FINE = 1000.0
    private const val COARSE = 400.0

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

    /** "14 mph", and below it "from the west, gusts 21" where they are stronger. */
    fun words(units: DisplayUnits): Pair<String, String?> {
        val speed = units.toWind(mph).roundToInt()
        val most = gust?.let { units.toWind(it).roundToInt() }?.takeIf { it > speed }
        return if (speed < 1) "Calm" to most?.let { "gusts $it ${units.windLabel}" }
        else "$speed ${units.windLabel}" to listOfNotNull("from the ${from.lowercase()}", most?.let { "gusts $it" }).joinToString(", ")
    }

    private companion object {
        val WAYS = listOf("North", "Northeast", "East", "Southeast", "South", "Southwest", "West", "Northwest")
    }
}

/** Degrees Fahrenheit at one spot. */
internal data class WarmthAt(val degrees: Double) {
    fun words(units: DisplayUnits) = said(units, degrees) to null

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

    /** Cuts a part out of a sheet, finer than the whole; null where the server can only send the whole. Without it only that is asked for. */
    var cut: (suspend (RadarFrame, AirArea) -> AirPiece?)? = null
    private val sheets = HashMap<String, AirPiece>()
    /** The same finer, of the minute that rests on the glass. */
    private val close = LinkedHashMap<String, AirPiece>()
    /** What could not be had finer, until the next list. */
    private val refused = HashSet<Pair<String, AirArea>>()
    /** The server only has whole sheets. */
    private var uncut = false
    private var view: Pair<RadarBounds, Double>? = null
    private var nearer: Job? = null
    private var beside = emptyList<RadarFrame>()
    private var asked = 0L
    /** For which list of the layer that beside it was asked for. */
    private var besideOf = 0L

    /** What is kept of a layer that is not shown, so that it is there at once when it comes back. */
    private class Left(val row: List<RadarFrame>, val beside: List<RadarFrame>, val sheets: Map<String, AirPiece>, val asked: Long, val besideOf: Long, val savedAt: Long?)

    private val left = HashMap<MapLayer, Left>()
    private var job: Job? = null
    private var side: Job? = null

    fun show(to: MapLayer) {
        if (to == layer) return
        if (row.isNotEmpty() && !missed && !layer.cut) {
            val near = AirPlan.order(row, now().toDouble()).take(KEPT).map { it.key }
            left[layer] = Left(row, beside, sheets.filterKeys { it in near }, asked, besideOf, savedAt)
        }
        layer = to
        job?.cancel()
        side?.cancel()
        nearer?.cancel()
        job = null
        side = null
        nearer = null
        row = emptyList()
        beside = emptyList()
        sheets.clear()
        close.clear()
        refused.clear()
        whole = false
        missed = false
        savedAt = null
        asked = 0
        besideOf = 0
        left.remove(to)?.takeIf { now() - it.asked < AGAIN }?.let {
            row = it.row
            beside = it.beside
            sheets.putAll(it.sheets)
            asked = it.asked
            besideOf = it.besideOf
            savedAt = it.savedAt
        }
        refresh()
    }

    /** The map rests over [bounds]: what is cut out for the ground is cut for that. */
    fun look(bounds: RadarBounds, zoom: Double) {
        view = bounds to zoom
        if (layer.cut && row.any(::lacks)) {
            whole = false
            refresh()
        }
    }

    fun piece(of: RadarFrame): AirPiece? {
        val fine = close[of.key]
        val all = sheets[of.key] ?: return fine
        // Of clouds the finer piece counts only as long as it was cut for this ground.
        return if (fine == null || layer.cut && !lies(fine, true) && lies(all, false)) all else fine
    }

    fun sheet(of: RadarFrame): RadarGrid? = piece(of)?.grid

    private fun area(fine: Boolean) = view?.let { (b, z) -> if (layer.cut) AirPlan.sky(b, z, fine) else AirPlan.near(b, z) }

    private fun lies(piece: AirPiece, fine: Boolean) = view?.let { (b, _) -> AirPlan.serves(piece.area, area(fine), b) } ?: true

    private fun lacks(f: RadarFrame) = sheets[f.key].let { it == null || layer.cut && !lies(it, false) }

    /** Asks the server for its lists, when the last ones are some minutes old, and for the sheets that are not here. */
    fun refresh(atOnce: Boolean = false) {
        val of = layer
        val field = of.field ?: return
        if (job?.isActive == true) return
        job = scope.launch {
            if (atOnce || missed || row.isEmpty() || now() - asked >= AGAIN) lists(of, field)
            // Until the map has a size nobody knows what to cut out.
            if (!of.cut || view != null) {
                // The two hours about now at once: until they are here there is nothing to see. What is only told of a touched spot comes after them.
                coroutineScope { for (f in AirPlan.order(row, now().toDouble()).take(2).filter(::lacks)) launch { fetch(f) } }
            }
            of.beside?.let { second -> if (besideOf != asked) besides(of, second) }
            if (!of.cut || view != null) while (true) fetch(AirPlan.order(row, now().toDouble()).firstOrNull(::lacks) ?: break)
            whole = true
            changed()
        }
    }

    /** The server's lists of what was measured and of what is told, both at once, as one row. */
    private suspend fun lists(of: MapLayer, field: String) {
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
        val new = coroutineScope {
            val seen = async { if ("now" in of.parts) list(field, "now") else emptyList() }
            val told = async { if ("hourly" in of.parts) list(field, "hourly") else emptyList() }
            AirPlan.row(seen.await(), told.await(), now(), thin)
        }
        // What stands is better than nothing.
        if (new.isNotEmpty() || !failed) row = new
        missed = failed
        savedAt = old
        asked = now()
        known()
        refused.clear()
        changed()
    }

    /** The list of what is told beside the layer's own number. Where it cannot be had the old one serves on, and nothing is said of it. */
    private suspend fun besides(of: MapLayer, field: String) {
        suspend fun list(part: String): List<RadarFrame> {
            for (saved in listOf(false, true)) try {
                return index(field, part, saved).frames
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                continue
            }
            return emptyList()
        }
        beside = coroutineScope {
            val seen = async { list("now") }
            val told = async { list("hourly") }
            AirPlan.row(seen.await(), told.await(), now(), thin)
        }.ifEmpty { beside }
        besideOf = asked
        known()
        changed()
    }

    /** Sheets of which no list speaks any more go. */
    private fun known() {
        val known = (row + beside).mapTo(HashSet()) { it.key }
        sheets.keys.retainAll(known)
        close.keys.retainAll(known)
    }

    private suspend fun fetch(f: RadarFrame): Boolean {
        val area = area(false)
        val piece = try {
            if (!layer.cut || f.source != RadarFrame.SKY) load(f)?.let { AirPiece(it) } else if (area == null) AirPiece() else cut?.invoke(f, area)
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            null
        }
        // One that cannot be read is left out until the next list; between its neighbours the air is told on.
        if (piece == null) {
            row = row - f
            beside = beside - f
            asked = 0
            return false
        }
        sheets[f.key] = piece
        changed()
        return true
    }

    /** The minute that rests on the glass is worth finer sheets, for as much of the land as is seen. */
    fun closer(time: Double) {
        val cut = cut ?: return
        if (!layer.finer || uncut || nearer?.isActive == true) return
        val area = area(true) ?: return
        if (layer.cut && area(false)?.step == area.step) return
        val m = AirPlan.at(row, time) ?: return
        val f = listOfNotNull(m.a, m.b).firstOrNull { f -> piece(f).let { it != null && it.area != area } && (f.key to area) !in refused } ?: return
        val whole = sheets[f.key]
        nearer = scope.launch {
            val fine = try {
                cut(f, area).also { if (it == null) uncut = true }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                null
            }
            nearer = null
            if (fine == null) refused += f.key to area
            else {
                close[f.key] = if (whole?.grid == null) fine else AirPiece(whole.grid, fine.near, area = area)
                while (close.size > CLOSE) close.remove(close.keys.first())
                changed()
            }
        }
    }

    /** What is told of a spot beside the layer's own number is fetched only for the minute that is shown. */
    fun beside(time: Double) {
        if (side?.isActive == true) return
        val m = AirPlan.at(beside, time) ?: return
        val missing = listOfNotNull(m.a, m.b).filter { sheet(it) == null }
        if (missing.isEmpty()) return
        side = scope.launch { for (f in missing) fetch(f) }
    }

    fun span(at: Double) = AirPlan.span(row, { piece(it) != null }, at, whole).let { if (layer.cut) it.copy(lasts = SEEN) else it }

    /** The two sheets of a minute as far as they are here: where one is still to come, the other stands for both. */
    fun at(time: Double): AirMoment? {
        val m = AirPlan.at(row, time) ?: return null
        val b = m.b ?: return m.takeIf { piece(m.a) != null }
        return when {
            piece(m.a) != null && piece(b) != null -> m
            piece(m.a) != null -> AirMoment(m.a, null, 0f)
            piece(b) != null -> AirMoment(b, null, 0f)
            else -> null
        }
    }

    /** What is here of a minute, for whoever has many spots to ask about; null where nothing is known of it. */
    fun look(time: Double): AirLook? = look(row, time)

    private fun look(row: List<RadarFrame>, time: Double) = AirPlan.at(row, time)?.let { AirLook(layer, piece(it.a), it.b?.let(::piece), it.over) }

    /** The wind at a spot; null where the server's sheet does not reach, or is not here. */
    fun wind(lon: Double, lat: Double, time: Double): WindAt? {
        val here = look(time) ?: return null
        // Two parts of one wind come from one sheet.
        val east = here.read { it.value(lon, lat, 0) } ?: return null
        val north = here.read { it.value(lon, lat, 1) } ?: return null
        return WindAt(east * AirLook.STEP, north * AirLook.STEP, look(beside, time)?.read { it.scalar(lon, lat) })
    }

    /** The warmth at a spot; null where the server's sheet does not reach, or is not here. */
    fun warmth(lon: Double, lat: Double, time: Double): WarmthAt? = look(time)?.read { it.scalar(lon, lat) }?.let(::WarmthAt)

    /** Snow on the ground in inches, or smoke in millionths of a gram a cubic metre. */
    fun much(lon: Double, lat: Double, time: Double): Double? = look(time)?.read { it.scalar(lon, lat) }

    /** Percent of the sky that is cloud; null where the satellites do not look, or that is not here. */
    fun cloud(lon: Double, lat: Double, time: Double) = look(time)?.sky { it.share(lon, lat) }

    /** The number of the layer there as its pigments count it. */
    fun number(lon: Double, lat: Double, time: Double): Double? = look(time)?.number(lon, lat)

    /** What the layer says of a spot, in a word and a smaller one below it. */
    fun words(lon: Double, lat: Double, time: Double, units: DisplayUnits): Pair<String, String?>? = when (layer) {
        MapLayer.RAIN, MapLayer.LIGHTNING -> null
        MapLayer.WIND -> wind(lon, lat, time)?.words(units)
        MapLayer.TEMPERATURE -> warmth(lon, lat, time)?.words(units)
        MapLayer.CLOUD -> cloud(lon, lat, time)?.let { SkyWords.word(it) to null }
        MapLayer.SNOW -> much(lon, lat, time)?.let { SnowWords.words(it, units) }
        MapLayer.SMOKE -> much(lon, lat, time)?.let(SmokeWords::words)
    }

    fun close() {
        job?.cancel()
        side?.cancel()
        nearer?.cancel()
    }

    private companion object {
        /** Seconds for which a picture of the satellites is news: they need a quarter of an hour to get here. */
        const val SEEN = 1800.0
        /** Finer sheets that are kept: those of the minute on the glass and of the last ones. */
        const val CLOSE = 4
        /** Seconds after which the lists are asked for again: the server has a new sheet every quarter of an hour. */
        const val AGAIN = 300
        /** Sheets that are kept of a layer that is not shown. */
        const val KEPT = 3
    }
}
