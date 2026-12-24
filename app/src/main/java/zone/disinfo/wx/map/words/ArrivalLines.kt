package zone.disinfo.wx.map.words

import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import zone.disinfo.wx.data.PrecipKind

/** One line: where the front of [step] stands at [at]. Its shape and its time belong to the land. */
class ArrivalLine
internal constructor(
    val at: Long,
    val step: Int,
    val kind: PrecipKind,
    /** Web mercator 0..1, in even steps. */
    val x: DoubleArray,
    val y: DoubleArray,
    /** Where the time stands. */
    val timeX: Double,
    val timeY: Double,
    val figure: Figure,
    /** Minutes between this line and its neighbours in time. */
    val every: Int,
    /** The zoom for which it was drawn. */
    val zoom: Double,
) {
    internal fun near(px: Double, py: Double): Double {
        var best = Double.MAX_VALUE
        for (i in x.indices) best = minOf(best, hypot(x[i] - px, y[i] - py))
        return best
    }
}

/** What is asked of the planner. All of it is copied values: it may run on another thread. */
data class LinesRequest(
    val rain: RainOverTime,
    val camera: Camera,
    val shown: Long,
    val clock: PlaceClock,
    val around: Surroundings,
    val measure: Measure,
    val largeType: Float = 1f,
    /** The last minute that may be told, as the time scale has it: an old scan says nothing of the time after it. */
    val until: Long = rain.until,
    /** What lies before this minute has come already, whatever is shown. */
    val after: Long = Long.MIN_VALUE,
    /** Of the glass, for all times together: large type and a reading leave less. */
    val share: Float = LinesPlanner.SHARE,
    /** While a finger moves the map or the hour, times that still fit stay where they are. */
    val settled: Boolean = true,
)

/** The lines of a moment and the choices behind them, to be handed to the next planning. */
class LinesPlan
internal constructor(
    val lines: List<ArrivalLine>,
    val step: Int,
    val every: Int,
    val camera: Camera?,
    val revision: Long,
) {
    companion object {
        val NONE = LinesPlan(emptyList(), 0, 0, null, 0)
    }
}

/**
 * Chooses the lines: which step is coming, how many minutes lie between two of them, where they
 * run and where their times stand. Keeps the sheets it has read; use one planner on one thread.
 */
class LinesPlanner {
    private val sheets =
        object : LinkedHashMap<Any, Any>(32, .75f, true) {
            override fun removeEldestEntry(e: MutableMap.MutableEntry<Any, Any>) = size > 40
        }

    fun plan(q: LinesRequest, before: LinesPlan = LinesPlan.NONE): LinesPlan {
        if (q.until <= maxOf(q.shown, q.after)) return LinesPlan(emptyList(), 0, 0, q.camera, q.rain.revision)
        val region = Region.of(q.camera)
        // The heaviest that is coming somewhere on the glass; rain at all where nothing heavier does.
        for (step in STEPS) {
            val first = pace(q, region, step, before.takeIf { it.step == step }) ?: continue
            val lines = lines(q, region, step, first, before)
            // The heavier step takes over from the lighter one only when it is there to stay.
            val passing =
                before.step == RainSteps.HEAVY &&
                    step == RainSteps.VERY_HEAVY &&
                    lines.sumOf { it.x.size } * Fronts.PACE < 2.5f * SHORTEST
            if (lines.isNotEmpty() && !passing)
                return LinesPlan(lines, step, first, q.camera, q.rain.revision)
        }
        return LinesPlan(emptyList(), 0, 0, q.camera, q.rain.revision)
    }

    private fun sheet(q: LinesRequest, region: Region, at: Long): Sheet =
        sheets.getOrPut(listOf("sheet", region, at, q.rain.revision)) {
            Sheet(region, at, q.rain)
        } as Sheet

    private fun front(q: LinesRequest, region: Region, at: Long, step: Int): Front? {
        if (at <= q.rain.from || at > last(q.rain, step)) return null
        return sheets.getOrPut(listOf("front", region, at, step, q.rain.revision)) {
            Fronts.trace(sheet(q, region, at), step)
        } as Front
    }

    /**
     * Minutes from line to line, so that neighbours stand about [WIDE] dp apart. The choice stays
     * while it is still tolerable, or the lines would jump whenever the storm takes a breath.
     */
    private fun pace(q: LinesRequest, region: Region, step: Int, before: LinesPlan?): Int? {
        val speeds = ArrayList<Float>()
        val base = q.clock.floor(q.shown, 5)
        for (m in intArrayOf(5, 10, 15)) {
            val f = front(q, region, base + m * PlaceClock.MINUTE, step) ?: continue
            if (f.walks.isNotEmpty()) speeds += f.speed
        }
        if (speeds.isEmpty()) return null
        speeds.sort()
        val v = speeds[speeds.size / 2]
        val old = before?.every ?: 0
        if (old > 0 && v * old >= 40) {
            val finer = EVERY.lastOrNull { it < old }
            if (finer == null || v * finer < 62) return old
        }
        return EVERY.firstOrNull { v * it >= WIDE }
    }

    private fun lines(
        q: LinesRequest,
        region: Region,
        step: Int,
        every: Int,
        before: LinesPlan,
    ): List<ArrivalLine> {
        val pace = every * PlaceClock.MINUTE
        val out = ArrayList<ArrivalLine>()
        val s = region.scale
        val glass = Box(0f, 0f, q.camera.width, q.camera.height)
        val names = q.around.names.map { it.on(q.camera) }
        val placed = ArrayList<Box>()
        var at = q.clock.ceil(maxOf(q.shown, q.after) + 1, every)
        val end = minOf(q.until, last(q.rain, step))
        // One line more than can be seen, so that it is ready when it fades up.
        while (at <= q.shown + LIVES * pace + pace / 2 && at <= end) {
            val here = front(q, region, at, step)
            if (here != null && here.walks.isNotEmpty() && out.size < MOST) {
                // Kept clear of the lines before it wherever these run, seen or not: so a line
                // never depends on which others happen to be alive.
                val others =
                    (1..LIVES).flatMap { front(q, region, at - it * pace, step)?.walks.orEmpty() }
                val next = (1..2).flatMap { front(q, region, at + it * pace, step)?.walks.orEmpty() }
                val pieces =
                    Fronts.apart(here.walks, others, AIR, SHORTEST)
                        .filterIndexed { i, w ->
                            inView(w, region, q.camera, names) >= if (i == 0) SEEN else SEEN * 1.6f
                        }
                        .take(2)
                for (w in pieces) {
                    val x = DoubleArray(w.size) { region.west + w.x[it] / s }
                    val y = DoubleArray(w.size) { region.north + w.y[it] / s }
                    val mid = w.size / 2
                    val kind = q.rain.kind(x[mid], y[mid], at)
                    val caption =
                        if (q.camera.zoom >= CLOSE_IN || step != RainSteps.VERY_HEAVY)
                            caption(step, kind)
                        else null
                    val figure = Figure.of(q.clock.short(at), caption, q.largeType, q.measure)
                    val candidate =
                        Candidate(q, x, y, figure, glass, names, placed, others + next, region)
                    val kept =
                        before.lines
                            .filter { it.at == at && it.step == step }
                            .minByOrNull { l -> distance(x, y, l.timeX, l.timeY) }
                    val spot = candidate.stay(kept) ?: candidate.find(placed.lastOrNull()) ?: continue
                    val box =
                        figure.box(
                            q.camera.screenX(spot.first, spot.second),
                            q.camera.screenY(spot.first, spot.second),
                        )
                    // However large the type: the times leave the map to be seen.
                    if (placed.sumOf { it.area.toDouble() } + box.area > q.share * glass.area) continue
                    // A time without a line to belong to says nothing.
                    if (inView(w, region, q.camera, names + box) < SEEN * .6f) continue
                    placed += box
                    out +=
                        ArrivalLine(
                            at, step, kind, x, y, spot.first, spot.second, figure, every,
                            q.camera.zoom,
                        )
                    if (out.size >= MOST) break
                }
            }
            at += pace
        }
        return out
    }

    private class Candidate(
        val q: LinesRequest,
        val x: DoubleArray,
        val y: DoubleArray,
        val figure: Figure,
        val glass: Box,
        val names: List<Box>,
        val placed: List<Box>,
        val strangers: List<Walk>,
        val region: Region,
    ) {
        private val sx = FloatArray(x.size) { q.camera.screenX(x[it], y[it]) }
        private val sy = FloatArray(x.size) { q.camera.screenY(x[it], y[it]) }
        private val foreign: List<FloatArray> =
            strangers.map { w ->
                FloatArray(w.size * 2) {
                    val i = it / 2
                    val wx = region.west + w.x[i] / region.scale
                    val wy = region.north + w.y[i] / region.scale
                    if (it % 2 == 0) q.camera.screenX(wx, wy) else q.camera.screenY(wx, wy)
                }
            }

        private fun fits(b: Box): Boolean =
            b.inside(glass) >= RIM &&
                q.around.furniture.all { it.gap(b) >= RIM } &&
                placed.all { it.gap(b) >= RIM } &&
                names.all { it.gap(b) >= NAME_AIR } &&
                foreign.none { f ->
                    var hit = false
                    var i = 0
                    while (i < f.size && !hit) {
                        hit = b.holds(f[i], f[i + 1], LINE_AIR)
                        i += 2
                    }
                    hit
                }

        /** The place it had, if the line still runs there. */
        fun stay(old: ArrivalLine?): Pair<Double, Double>? {
            if (old == null) return null
            var best = 0
            var d = Double.MAX_VALUE
            for (i in x.indices) {
                val e = hypot(x[i] - old.timeX, y[i] - old.timeY)
                if (e < d) {
                    d = e
                    best = i
                }
            }
            if (d * region.scale > 40) return null
            // Off by less than a hair's breadth it need not move at all.
            val spot =
                if (d * region.scale < 3) old.timeX to old.timeY else x[best] to y[best]
            if (!q.settled) return spot
            val b = figure.box(
                q.camera.screenX(spot.first, spot.second),
                q.camera.screenY(spot.first, spot.second),
            )
            return spot.takeIf { fits(b) }
        }

        /** Is the first bit of line beside the time covered by a name, or not there at all? */
        private fun hidden(i: Int, way: Int, b: Box): Boolean {
            var j = i
            while (j in x.indices && b.holds(sx[j], sy[j], 3f)) j += way
            for (k in 0..4) {
                val m = j + k * way
                if (m !in x.indices || names.any { it.holds(sx[m], sy[m], 2f) }) return true
            }
            return false
        }

        /** Near the middle of the glass, or level with its neighbour, where the line can be followed to either side. */
        fun find(neighbour: Box?): Pair<Double, Double>? {
            val end = 8 // points of line left on either side
            var best = -1
            var cost = Float.MAX_VALUE
            for (i in end until x.size - end) {
                val b = figure.box(sx[i], sy[i])
                if (!fits(b)) continue
                var c = 0f
                if (neighbour == null)
                    c += hypot(sx[i] - glass.right / 2, sy[i] - glass.bottom / 2) / 900
                else {
                    // Along the line's own way: times of lines from the west stand in a row, of
                    // lines from the north in a column.
                    val tx = sx[i + 2] - sx[i - 2]
                    val ty = sy[i + 2] - sy[i - 2]
                    val t = hypot(tx, ty).coerceAtLeast(1f)
                    val dx = sx[i] - (neighbour.left + neighbour.right) / 2
                    val dy = sy[i] - (neighbour.top + neighbour.bottom) / 2
                    c += abs(dx * tx + dy * ty) / t / 420
                }
                // Not right at an end of the line.
                val room = minOf(i, x.size - 1 - i) * Fronts.PACE
                if (room < 60) c += (60 - room) / 300
                // The eye must see the line go into the gap and come out of it again.
                if (hidden(i, -1, b)) c += .4f
                if (hidden(i, 1, b)) c += .4f
                if (c < cost) {
                    cost = c
                    best = i
                }
            }
            return if (best < 0) null else x[best] to y[best]
        }
    }

    private fun distance(x: DoubleArray, y: DoubleArray, px: Double, py: Double): Double {
        var d = Double.MAX_VALUE
        for (i in x.indices) d = minOf(d, hypot(x[i] - px, y[i] - py))
        return d
    }

    /** How much of a line can really be seen, between the names. */
    private fun inView(w: Walk, r: Region, c: Camera, names: List<Box>): Float {
        var n = 0
        for (i in 0 until w.size) {
            val wx = r.west + w.x[i] / r.scale
            val wy = r.north + w.y[i] / r.scale
            val sx = c.screenX(wx, wy)
            val sy = c.screenY(wx, wy)
            if (sx > 0 && sy > 0 && sx < c.width && sy < c.height &&
                    names.none { it.holds(sx, sy, 2f) }) n++
        }
        return n * Fronts.PACE
    }

    companion object {
        /** Lines never come nearer to each other than 30 dp; the rest is for their own rounding. */
        const val AIR = 31.5f
        const val WIDE = 48f
        const val SHORTEST = 130f
        const val SEEN = 100f
        /** Air between a time and glass, furniture and other times. */
        const val RIM = 10f
        const val NAME_AIR = 5f
        const val LINE_AIR = 6f
        /** A line lives for the last three paces before its hour. */
        const val LIVES = 3
        const val MOST = 5
        const val CLOSE_IN = 11.0
        /** Of the glass, for all times together. */
        const val SHARE = .055f
        private val STEPS = intArrayOf(RainSteps.VERY_HEAVY, RainSteps.HEAVY, RainSteps.LIGHT)
        val EVERY = intArrayOf(1, 2, 5, 10, 15, 30, 60)

        fun last(rain: RainOverTime, step: Int): Long =
            minOf(
                rain.until,
                rain.lastScan + RainSteps.reachMinutes(step) * PlaceClock.MINUTE,
            )

        fun caption(step: Int, kind: PrecipKind): String =
            if (step >= RainSteps.HEAVY) HeadlineTeller.name(step, kind).lowercase(Locale.US)
            else if (kind == PrecipKind.UNKNOWN) "precipitation"
            else kind.label
    }
}
