package zone.disinfo.wx.map.words

import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** A smooth line, evenly walked: [x], [y] in dp from the origin of its [Region]. */
internal class Walk(val x: FloatArray, val y: FloatArray) {
    val size
        get() = x.size

    val length
        get() = (size - 1) * Fronts.PACE

    fun part(from: Int, to: Int) = Walk(x.copyOfRange(from, to), y.copyOfRange(from, to))
}

/**
 * A piece of ground to read, laid on a net that belongs to the ground: panning by a little reads
 * the same places again and gives the same lines.
 */
internal data class Region(
    val west: Double,
    val north: Double,
    val cell: Double,
    val columns: Int,
    val rows: Int,
    val zoom: Double,
) {
    val scale = World.dp(zoom)
    val cellDp = (cell * scale).toFloat()

    companion object {
        /** The glass and [air] dp around it. */
        fun of(c: Camera, air: Float = 96f): Region {
            val s = World.dp(c.zoom)
            var x0 = Double.MAX_VALUE
            var y0 = Double.MAX_VALUE
            var x1 = -Double.MAX_VALUE
            var y1 = -Double.MAX_VALUE
            for (i in 0..3) {
                val sx = if (i and 1 == 0) 0f else c.width
                val sy = if (i < 2) 0f else c.height
                x0 = min(x0, c.worldX(sx, sy))
                x1 = max(x1, c.worldX(sx, sy))
                y0 = min(y0, c.worldY(sx, sy))
                y1 = max(y1, c.worldY(sx, sy))
            }
            // 8 to 11 dp to a cell, halved every zoom level; the net's corners step by 12 cells.
            // The radar knows a kilometre: close in, a fifth of it is fine enough.
            val cell =
                max(8 / World.dp(floor(c.zoom * 2) / 2), .2 / World.km(World.y(0.0)))
            val block = cell * 12
            val w = floor((x0 - air / s) / block)
            val n = floor((y0 - air / s) / block)
            val e = ceil((x1 + air / s) / block)
            val b = ceil((y1 + air / s) / block)
            return Region(
                w * block,
                n * block,
                cell,
                ((e - w) * 12).toInt().coerceIn(2, 600) + 1,
                ((b - n) * 12).toInt().coerceIn(2, 600) + 1,
                c.zoom,
            )
        }
    }
}

/** The field on a [Region] at one minute, and how fast it grows there (steps a minute). */
internal class Sheet(val region: Region, val at: Long, rain: RainOverTime) {
    val level: FloatArray
    val rise: FloatArray

    init {
        val w = region.columns
        val h = region.rows
        val now = FloatArray(w * h)
        val before = FloatArray(w * h)
        val back = max(rain.from, at - BACK)
        for (j in 0 until h) {
            val y = region.north + j * region.cell
            for (i in 0 until w) {
                val x = region.west + i * region.cell
                now[j * w + i] = rain.strength(x, y, at)
                before[j * w + i] = rain.strength(x, y, back)
            }
        }
        level = soft(soft(now, w, h), w, h)
        val old = soft(soft(before, w, h), w, h)
        val minutes = max(1L, at - back) / 60_000f
        rise = FloatArray(w * h) { (level[it] - old[it]) / minutes }
    }

    /** One pass of 1 2 1 both ways. Unknown stays unknown and is not mixed in. */
    private fun soft(a: FloatArray, w: Int, h: Int): FloatArray {
        val out = FloatArray(w * h)
        for (j in 0 until h) for (i in 0 until w) {
            val c = a[j * w + i]
            if (c.isNaN()) {
                out[j * w + i] = c
                continue
            }
            var s = 0f
            var n = 0f
            for (dj in -1..1) for (di in -1..1) {
                val y = j + dj
                val x = i + di
                if (x < 0 || y < 0 || x >= w || y >= h) continue
                val v = a[y * w + x]
                if (v.isNaN()) continue
                val k = (2 - di * di) * (2 - dj * dj).toFloat()
                s += v * k
                n += k
            }
            out[j * w + i] = s / n
        }
        return out
    }

    private companion object {
        const val BACK = 90_000L
    }
}

/**
 * Where the front of a step stands at one minute: the leading side only, that is the part of the
 * edge at which the rain is coming on. Flanks, along which it merely passes, and backs, at which
 * it leaves, are no arrival and get no line.
 */
internal class Front(
    val region: Region,
    val at: Long,
    /** Leading pieces, longest first, smooth. */
    val walks: List<Walk>,
    /** How fast it comes on, dp a minute: the middle one of all points of its walks. */
    val speed: Float,
)

internal object Fronts {
    /** dp between two points of a walk. */
    const val PACE = 5f
    /** A line is drawn at most this far from the painted edge, and never more than a kilometre. */
    const val STRAY = 12f
    private const val SIGMA = 14f

    fun trace(sheet: Sheet, step: Int): Front {
        val r = sheet.region
        val km = World.km(r.north + r.rows * r.cell / 2)
        val stray = min(STRAY, (r.scale / km).toFloat())
        // 180 km an hour and more is no movement but a wide field crossing the step all at once.
        val wild = (3 * r.scale / km).toFloat()
        val lines = contour(sheet, step.toFloat()).map { smooth(it, stray) }.filter { it.size > 8 }
        val speeds = lines.map { comingOn(sheet, it) }
        val all = ArrayList<Float>()
        for (s in speeds) for (v in s) if (v > .05f && v < wild) all += v
        if (all.isEmpty()) return Front(r, sheet.at, emptyList(), 0f)
        all.sort()
        val typical = all[all.size / 2]
        val walks = ArrayList<Walk>()
        val leading = ArrayList<Float>()
        for ((k, line) in lines.withIndex()) {
            val v = average(speeds[k].map { it.coerceIn(-2 * typical, 3 * typical) }, 4)
            runs(line.size) { v[it] >= .32f * typical && speeds[k][it] < wild }
                .map { unhook(line, it) }
                .filter { it.last - it.first >= 6 }
                .forEach { run ->
                    walks += line.part(run.first, run.last + 1)
                    for (i in run) leading += speeds[k][i]
                }
        }
        leading.sort()
        walks.sortByDescending { it.size }
        return Front(r, sheet.at, walks, leading.getOrElse(leading.size / 2) { 0f })
    }

    /**
     * At the tip of a storm its edge bends round to the flank. A line that curls over there looks
     * like a hook and says nothing: it is taken off as far as it turns 45 degrees from its own way.
     */
    private fun unhook(w: Walk, run: IntRange): IntRange {
        var a = run.first
        var b = run.last
        fun bent(at: Int, inward: Int): Boolean {
            val n = 3 * inward
            val from = at + 6 * inward
            val to = (at + 24 * inward).coerceIn(a, b)
            if ((to - from) * inward < 6) return false
            val x = w.x[at + n] - w.x[at]
            val y = w.y[at + n] - w.y[at]
            val u = w.x[to] - w.x[from]
            val v = w.y[to] - w.y[from]
            return x * u + y * v < .71f * hypot(x, y) * hypot(u, v)
        }
        while (b - a > 12 && bent(a, 1)) a++
        while (b - a > 12 && bent(b, -1)) b--
        return a..b
    }

    /**
     * The parts of [walks] that keep [air] dp from everything in [others] and from each other;
     * of two that come too near the longer one stays.
     */
    fun apart(walks: List<Walk>, others: List<Walk>, air: Float, shortest: Float): List<Walk> {
        val net = Net(air)
        others.forEach { w -> for (i in 0 until w.size) net.add(w.x[i], w.y[i], -1f) }
        val out = ArrayList<Walk>()
        for (w in walks) {
            val own = Net(air)
            val free = BooleanArray(w.size)
            for (i in 0 until w.size) {
                val s = i * PACE
                // A line folded back upon itself is cut at the fold.
                free[i] = !net.near(w.x[i], w.y[i]) && !own.near(w.x[i], w.y[i], s - air * 1.8f)
                if (free[i]) own.add(w.x[i], w.y[i], s)
            }
            val kept = runs(w.size) { free[it] }.filter { (it.last - it.first) * PACE >= shortest }
            for (k in kept) {
                val part = w.part(k.first, k.last + 1)
                out += part
                for (i in 0 until part.size) net.add(part.x[i], part.y[i], -1f)
            }
        }
        out.sortByDescending { it.size }
        return out
    }

    /** Points found by nearness. */
    class Net(private val air: Float) {
        private val cells = HashMap<Long, ArrayList<FloatArray>>()

        private fun key(i: Int, j: Int) = (i.toLong() shl 32) xor (j.toLong() and 0xffffffffL)

        fun add(x: Float, y: Float, s: Float) {
            cells
                .getOrPut(key(floor(x / air).toInt(), floor(y / air).toInt())) { ArrayList() }
                .add(floatArrayOf(x, y, s))
        }

        fun near(x: Float, y: Float, before: Float = Float.MAX_VALUE): Boolean {
            val i = floor(x / air).toInt()
            val j = floor(y / air).toInt()
            for (a in i - 1..i + 1) for (b in j - 1..j + 1)
                cells[key(a, b)]?.forEach {
                    if (it[2] <= before && hypot(it[0] - x, it[1] - y) < air) return true
                }
            return false
        }
    }

    inline fun runs(n: Int, good: (Int) -> Boolean): List<IntRange> {
        val out = ArrayList<IntRange>()
        var a = -1
        for (i in 0..n) {
            val ok = i < n && good(i)
            if (ok && a < 0) a = i
            if (!ok && a >= 0) {
                out += a until i
                a = -1
            }
        }
        return out
    }

    private fun average(v: List<Float>, reach: Int) =
        FloatArray(v.size) { i ->
            var s = 0f
            var n = 0
            for (j in max(0, i - reach)..min(v.size - 1, i + reach)) {
                s += v[j]
                n++
            }
            s / n
        }

    /** The speed of the edge across itself at each point, dp a minute; below zero it withdraws. */
    private fun comingOn(sheet: Sheet, w: Walk): FloatArray {
        val r = sheet.region
        val c = r.cellDp
        return FloatArray(w.size) { i ->
            val x = w.x[i] / c
            val y = w.y[i] / c
            val rise = read(sheet.rise, r, x, y)
            val gx = (read(sheet.level, r, x + 1, y) - read(sheet.level, r, x - 1, y)) / (2 * c)
            val gy = (read(sheet.level, r, x, y + 1) - read(sheet.level, r, x, y - 1)) / (2 * c)
            val v = rise / max(1e-5f, hypot(gx, gy))
            if (v.isNaN()) -1f else v
        }
    }

    private fun read(a: FloatArray, r: Region, x: Float, y: Float): Float {
        val i = floor(x).toInt().coerceIn(0, r.columns - 2)
        val j = floor(y).toInt().coerceIn(0, r.rows - 2)
        val fx = (x - i).coerceIn(0f, 1f)
        val fy = (y - j).coerceIn(0f, 1f)
        val o = j * r.columns + i
        return (a[o] * (1 - fx) + a[o + 1] * fx) * (1 - fy) +
            (a[o + r.columns] * (1 - fx) + a[o + r.columns + 1] * fx) * fy
    }

    /** Marching squares; the heavier side always lies to the left of the way. */
    private fun contour(sheet: Sheet, k: Float): List<Walk> {
        val r = sheet.region
        val w = r.columns
        val h = r.rows
        val a = sheet.level
        val c = r.cellDp
        // An edge is known by its upper or left node: even numbers lie across, odd ones stand.
        val next = IntArray(2 * w * h) { -1 }
        val entered = BooleanArray(2 * w * h)
        fun join(from: Int, to: Int) {
            next[from] = to
            entered[to] = true
        }
        for (j in 0 until h - 1) for (i in 0 until w - 1) {
            val o = j * w + i
            val p = a[o]
            val q = a[o + 1]
            val s = a[o + w + 1]
            val t = a[o + w]
            if (p.isNaN() || q.isNaN() || s.isNaN() || t.isNaN()) continue
            val top = 2 * o
            val right = 2 * (o + 1) + 1
            val bottom = 2 * (o + w)
            val left = 2 * o + 1
            val m =
                (if (p >= k) 1 else 0) +
                    (if (q >= k) 2 else 0) +
                    (if (s >= k) 4 else 0) +
                    (if (t >= k) 8 else 0)
            when (m) {
                1 -> join(top, left)
                2 -> join(right, top)
                3 -> join(right, left)
                4 -> join(bottom, right)
                6 -> join(bottom, top)
                7 -> join(bottom, left)
                8 -> join(left, bottom)
                9 -> join(top, bottom)
                11 -> join(right, bottom)
                12 -> join(left, right)
                13 -> join(top, right)
                14 -> join(left, top)
                5, 10 -> {
                    val middle = (p + q + s + t) / 4 >= k
                    if (m == 5) {
                        if (middle) {
                            join(top, right)
                            join(bottom, left)
                        } else {
                            join(top, left)
                            join(bottom, right)
                        }
                    } else if (middle) {
                        join(left, top)
                        join(right, bottom)
                    } else {
                        join(right, top)
                        join(left, bottom)
                    }
                }
            }
        }
        val used = BooleanArray(next.size)
        val out = ArrayList<Walk>()
        fun follow(start: Int, closed: Boolean) {
            val xs = ArrayList<Float>()
            val ys = ArrayList<Float>()
            val rises = ArrayList<Float>()
            var e = start
            while (e >= 0 && !used[e]) {
                used[e] = true
                val o = e / 2
                val o2 = if (e and 1 == 0) o + 1 else o + w
                val f = ((k - a[o]) / (a[o2] - a[o])).let { if (it.isNaN()) .5f else it }
                val i = o % w
                val j = o / w
                xs += (i + if (e and 1 == 0) f else 0f) * c
                ys += (j + if (e and 1 == 0) 0f else f) * c
                rises += sheet.rise[o] * (1 - f) + sheet.rise[o2] * f
                e = next[e]
            }
            if (xs.size < 3) return
            if (closed) {
                // Open a ring where the rain leaves fastest: nobody looks for a line there.
                val cut = rises.indices.minBy { rises[it] }
                java.util.Collections.rotate(xs, -cut)
                java.util.Collections.rotate(ys, -cut)
                xs += xs[0]
                ys += ys[0]
            }
            pace(xs.toFloatArray(), ys.toFloatArray())?.let { out += it }
        }
        for (e in next.indices) if (next[e] >= 0 && !entered[e] && !used[e]) follow(e, false)
        for (e in next.indices) if (next[e] >= 0 && !used[e]) follow(e, true)
        return out
    }

    /** The same way in even steps of [PACE]. */
    private fun pace(x: FloatArray, y: FloatArray): Walk? {
        var length = 0f
        for (i in 1 until x.size) length += hypot(x[i] - x[i - 1], y[i] - y[i - 1])
        val n = floor(length / PACE).toInt() + 1
        if (n < 8) return null
        val ox = FloatArray(n)
        val oy = FloatArray(n)
        var i = 1
        var s = 0f
        var d = hypot(x[1] - x[0], y[1] - y[0])
        for (k in 0 until n) {
            val at = k * PACE
            while (i < x.size - 1 && s + d < at) {
                s += d
                i++
                d = hypot(x[i] - x[i - 1], y[i] - y[i - 1])
            }
            val f = if (d > 0) ((at - s) / d).coerceIn(0f, 1f) else 0f
            ox[k] = x[i - 1] + (x[i] - x[i - 1]) * f
            oy[k] = y[i - 1] + (y[i] - y[i - 1]) * f
        }
        return Walk(ox, oy)
    }

    /** Calm the edge as an engraver would, without leaving it by more than [stray] dp. */
    private fun smooth(w: Walk, stray: Float): Walk {
        fun pass(ax: FloatArray, ay: FloatArray, sigma: Float): Pair<FloatArray, FloatArray> {
            val reach = ceil(2.5f * sigma / PACE).toInt()
            val k = FloatArray(reach + 1) { exp(-((it * PACE / sigma).pow(2)) / 2) }
            val bx = FloatArray(ax.size)
            val by = FloatArray(ax.size)
            for (i in ax.indices) {
                // Even at the ends, so that the line does not shrink.
                val m = min(reach, min(i, ax.size - 1 - i))
                var sx = 0f
                var sy = 0f
                var n = 0f
                for (j in -m..m) {
                    val q = k[if (j < 0) -j else j]
                    sx += ax[i + j] * q
                    sy += ay[i + j] * q
                    n += q
                }
                bx[i] = sx / n
                by[i] = sy / n
            }
            return bx to by
        }
        val (x, y) = pass(w.x, w.y, SIGMA)
        // The clamp itself must not leave a corner: press the way back softly.
        for (i in x.indices) {
            val dx = x[i] - w.x[i]
            val dy = y[i] - w.y[i]
            val d = hypot(dx, dy)
            val f = 1 / sqrt(1 + (d / stray).pow(2))
            x[i] = w.x[i] + dx * f
            y[i] = w.y[i] + dy * f
        }
        val (px, py) = pass(x, y, min(SIGMA / 2, stray / 2 + 1))
        return pace(px, py) ?: Walk(FloatArray(0), FloatArray(0))
    }
}
