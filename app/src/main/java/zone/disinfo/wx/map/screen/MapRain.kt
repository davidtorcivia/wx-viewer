package zone.disinfo.wx.map.screen

import java.io.IOException
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import zone.disinfo.wx.map.paint.PaintScan
import zone.disinfo.wx.map.paint.PaintTimeline
import zone.disinfo.wx.map.words.PaintedRain
import zone.disinfo.wx.ui.RadarBounds
import zone.disinfo.wx.ui.RadarCrop
import zone.disinfo.wx.ui.RadarFrame
import zone.disinfo.wx.ui.RadarFrames
import zone.disinfo.wx.ui.RadarPixels

/** One scan to fetch. [revision] names the picture of the near radars that belongs to it. */
internal data class ScanPlan(val time: Long, val revision: Long?)

/** The ground for which scans are fetched. [near]: with the finer picture of the near radars. */
internal data class RainArea(val crop: RadarCrop, val near: Boolean, val cell: Double = .01)

/** What to fetch, without fetching. */
internal object RainPlan {
    private const val STEP = 360L
    /** The server's widest look back; one step more, so that the scale's first minute has a scan before it. */
    private const val BACK = 7200 + STEP

    /**
     * One scan for each six minutes, always the same one for the same six minutes, and the newest.
     * [thin] (Data Saver, little memory): every twelve minutes.
     */
    fun scans(frames: List<RadarFrame>, now: Long, thin: Boolean = false): List<ScanPlan> {
        val seen =
            frames.filter { it.source == "mrms" && !it.satellite && it.field == null && it.leadMinutes == 0 }
                .distinctBy { it.time }
                .sortedBy { it.time }
        val last = seen.lastOrNull() ?: return emptyList()
        val step = if (thin) 2 * STEP else STEP
        val from = (min(now, last.time) - BACK) / step
        val chosen =
            seen.groupBy { it.time / step }
                .filterKeys { it >= from }
                .values
                .map { it.first() }
        return (chosen + last).distinctBy { it.time }.sortedByDescending { it.time }
            .map { ScanPlan(it.time, it.revision) }
    }

    /**
     * The view and half of it more on every side, at least a degree: an hour of motion. Its rim lies
     * on whole quarters of a degree, so that small moves and the next start find the same pictures.
     */
    fun area(view: RadarBounds, zoom: Double, thin: Boolean = false): RainArea? {
        val mx = max((view.east - view.west) / 2, 1.0)
        val my = max((view.north - view.south) / 2, 1.0)
        val grid = when {
            view.east - view.west > 10 -> 1.0
            view.east - view.west > 4 -> .5
            else -> .25
        }
        val sheet = sheets.maxBy { it.shared(view.west - mx, view.south - my, view.east + mx, view.north + my) }
        val west = max(floor((view.west - mx) / grid) * grid, sheet.west)
        val east = min(ceil((view.east + mx) / grid) * grid, sheet.east)
        val south = max(floor((view.south - my) / grid) * grid, sheet.south)
        val north = min(ceil((view.north + my) / grid) * grid, sheet.north)
        if (west >= east || south >= north) return null
        val step =
            maxOf(1, floor(360 / (512 * 2.0.pow(zoom)) / sheet.cell).toInt(), ceil(max(east - west, north - south) / sheet.cell / WIDE).toInt())
                .coerceAtMost(64)
        return RainArea(RadarCrop(RadarBounds(west, south, east, north), step), zoom >= NEAR && !thin, sheet.cell)
    }

    /** Whether what was fetched for [area] still serves this view. */
    fun serves(area: RainArea, view: RadarBounds, zoom: Double, thin: Boolean = false): Boolean {
        val wanted = area(view, zoom, thin) ?: return false
        return area.crop.bounds.contains(view) && area.crop.step <= wanted.crop.step && area.near == wanted.near && area.cell == wanted.cell
    }

    /** The newest first, as far as no more than [HOLE] seconds lie between two: over a longer hole nothing is made up. */
    fun <T> row(newestFirst: List<T>, time: (T) -> Long): List<T> {
        val end = (1 until newestFirst.size).firstOrNull { time(newestFirst[it - 1]) - time(newestFirst[it]) > HOLE }
        return newestFirst.take(end ?: newestFirst.size)
    }

    fun wide(base: String, area: RainArea, scan: ScanPlan) =
        "$base/api/radar/mrms/${scan.time}/crop.png?${area.crop.query}&v=rg"

    fun flow(base: String, area: RainArea, scan: ScanPlan, mean: Boolean) =
        "$base/api/radar/mrms/${scan.time}/flow.png?${area.crop.query}" + if (mean) "&mean=1" else ""

    fun local(base: String, area: RainArea, scan: ScanPlan): String? {
        if (!area.near || scan.revision == null) return null
        val b = area.crop.bounds
        val step = ceil(max(b.east - b.west, b.north - b.south) / FINE / CLOSE).toInt().coerceIn(1, 64)
        return "$base/api/radar/nexrad/${scan.time}/crop.png?${area.crop.copy(step = step).query}&r=${scan.revision}"
    }

    private const val HOLE = 25 * 60

    /** The server's two national pictures, by their outer rims: the lower 48 and Hawaii, whose cells are half as large. */
    private class Sheet(val west: Double, val south: Double, val east: Double, val north: Double, val cell: Double) {
        fun shared(w: Double, s: Double, e: Double, n: Double) = max(0.0, min(e, east) - max(w, west)) * max(0.0, min(n, north) - max(s, south))
    }

    private val sheets = listOf(Sheet(-130.0, 20.0, -60.0, 55.0, .01), Sheet(-164.0, 15.0, -151.0, 26.0, .005))
    private const val FINE = .0025
    /** Cells to a side of the national picture and of the near one: 21 scans must fit into memory. */
    private const val WIDE = 512
    private const val CLOSE = 640
    private const val NEAR = 6.0
}

/**
 * Keeps the scans of the last two hours for the ground on the glass. Everything here runs on the
 * main thread; [pixels] and [frames] leave it by themselves. The scans come newest first and are
 * shown only as an unbroken row, so that no two scans are ever morphed over a missing one.
 */
internal class MapRain(
    private val scope: CoroutineScope,
    private val frames: suspend (savedOnly: Boolean) -> RadarFrames,
    private val pixels: suspend (url: String) -> RadarPixels,
    private val base: String,
    private val now: () -> Long,
    private val changed: () -> Unit,
) {
    enum class Trouble { NONE, NO_RADAR, OUT_OF_REACH, OTHER_SOURCE }

    var rain: PaintedRain? = null
        private set

    var timeline = PaintTimeline(emptyList())
        private set

    /** Every scan of this view is here, or will not come. */
    var whole = false
        private set

    var trouble = Trouble.NONE
        private set

    /** When these pictures were saved, if they come from the phone and not from the server. */
    var savedAt: Long? = null
        private set

    var thin = false
        set(value) {
            if (field == value) return
            field = value
            again()
        }

    /** The minute the map shows; pictures for it come before the old ones leave. */
    var shown = Double.MAX_VALUE

    private var known: RadarFrames? = null
    private var area: RainArea? = null
    private var view: Pair<RadarBounds, Double>? = null
    private var here = HashMap<ScanPlan, PaintScan>()
    private var gone = HashSet<ScanPlan>()
    private var job: Job? = null
    private var running: Pair<RainArea, List<ScanPlan>>? = null

    /** The newest list of scans. True when the server answered. */
    suspend fun refresh(): Boolean {
        if (known == null)
            try {
                val saved = frames(true)
                if (known == null) take(saved)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {}
        return try {
            take(frames(false))
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (known == null) {
                trouble = Trouble.OUT_OF_REACH
                whole = true
                changed()
            }
            false
        }
    }

    private fun take(list: RadarFrames) {
        known = list
        savedAt = list.savedAt
        trouble = when {
            list.frames.isEmpty() -> Trouble.NO_RADAR
            list.frames.none { it.source == "mrms" } -> Trouble.OTHER_SOURCE
            else -> Trouble.NONE
        }
        // What could not be had a minute ago is asked for once more.
        gone.clear()
        load()
    }

    /** The camera has come to rest over [bounds]. */
    fun look(bounds: RadarBounds, zoom: Double) {
        view = bounds to zoom
        val old = area
        if (old != null && RainPlan.serves(old, bounds, zoom, thin)) return
        val next = RainPlan.area(bounds, zoom, thin)
        if (next == old) return
        area = next
        here = HashMap()
        gone.clear()
        load()
    }

    private fun again() {
        area = null
        view?.let { (b, z) -> look(b, z) }
    }

    fun close() {
        job?.cancel()
    }

    private fun load() {
        val area = area
        val list = known ?: return
        val plan = RainPlan.scans(list.frames, now(), thin)
        // On a slow line the next list must not begin the same work anew.
        if (area != null && job?.isActive == true && running == area to plan) return
        job?.cancel()
        if (area == null || plan.isEmpty()) {
            // No national picture reaches here: that is no radar, not dry weather.
            whole = true
            timeline = PaintTimeline(emptyList())
            rain = null
            changed()
            return
        }
        val wanted = plan.toSet()
        here.keys.retainAll(wanted)
        val mine = here
        whole = false
        if (plan.all { it in mine || it in gone }) return publish(plan, mine)
        running = area to plan
        job = scope.launch {
            val turns = Semaphore(ATONCE)
            coroutineScope {
                for ((i, scan) in plan.withIndex()) {
                    if (scan in mine) continue
                    launch {
                        turns.withPermit {
                            val got = scan(area, scan, i == 0)
                            if (got == null) gone += scan else mine[scan] = got
                        }
                        publish(plan, mine)
                    }
                }
            }
        }
    }

    private fun publish(plan: List<ScanPlan>, mine: Map<ScanPlan, PaintScan>) {
        val row = RainPlan.row(plan.takeWhile { it in mine || it in gone }.mapNotNull(mine::get)) { it.time }
        whole = plan.all { it in mine || it in gone }
        // A new view waits until it can show the minute that is on the glass; the old one stays that long.
        val ready = row.isNotEmpty() && (row.last().time <= shown || whole)
        if (ready) {
            if (row.reversed() != timeline.scans) {
                timeline = PaintTimeline(row)
                rain = PaintedRain(timeline)
            }
        } else if (whole) {
            timeline = PaintTimeline(emptyList())
            rain = null
            if (trouble == Trouble.NONE) trouble = Trouble.OUT_OF_REACH
        }
        changed()
    }

    /** Null when the national picture cannot be had. Motion and the near radars may be missing: 404 is an honest answer. */
    private suspend fun scan(area: RainArea, scan: ScanPlan, newest: Boolean): PaintScan? =
        try {
            coroutineScope {
                val flow = async { maybe(RainPlan.flow(base, area, scan, false)) }
                val mean = async { if (newest) maybe(RainPlan.flow(base, area, scan, true)) else null }
                val local = async { RainPlan.local(base, area, scan)?.let { maybe(it) } }
                val wide = pixels(RainPlan.wide(base, area, scan))
                PaintScan(
                    String.format(Locale.US, "%d-%d-%s", scan.time, scan.revision ?: 0, area.crop.query),
                    scan.time,
                    wide,
                    flow.await(),
                    mean.await(),
                    local.await()?.takeIf { it.channels >= 3 },
                    area.cell,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            null
        }

    private suspend fun maybe(url: String): RadarPixels? =
        try {
            pixels(url)
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            null
        }

    private companion object {
        /** Scans at a time; the pictures themselves go over three connections. */
        const val ATONCE = 3
    }
}
