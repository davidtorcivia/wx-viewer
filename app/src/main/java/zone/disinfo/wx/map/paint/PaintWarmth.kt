package zone.disinfo.wx.map.paint

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import zone.disinfo.wx.ui.RadarGrid

/** The warmth of one hour over a piece of ground: degrees Fahrenheit, and how they rise. */
internal object PaintWarmth {
    /**
     * dp over which small unrest is smoothed: more of them nearer the ground, for the server tells whole degrees, and close by the seam between two
     * of these would be a staircase.
     */
    fun soft(zoom: Double) = (5 * 2.0.pow((zoom - 4) * .45)).coerceIn(5.0, 28.0)

    /** dp: a patch that is less than this wide each way is too small for a line of its own. */
    private const val ISLAND = 46.0
    /** How far past the line it is filled, in parts of the way to the next: nearer to it the tide mark, which is broad on a steep slope, would still blot. */
    private const val PAST = .42f
    private const val AROUND = 7

    /**
     * Small patches on the far side of a line of [ladder] are filled up to it, so that no line runs round a speck: their numbers stay on the
     * side of all that lies around. What touches the end of the ground may go on beyond it, and stays.
     */
    internal fun fill(t: FloatArray, columns: Int, rows: Int, ladder: Ladder) {
        val most = (ISLAND * ISLAND / (AirGround.CELL * AirGround.CELL)).toInt()
        var low = Float.MAX_VALUE
        var high = -Float.MAX_VALUE
        for (v in t) {
            low = min(low, v)
            high = max(high, v)
        }
        val queue = IntArray(t.size)
        for (k in ladder.wash(low) + 1..ladder.wash(high)) {
            val line = ladder.line(k)
            val past = PAST * min(ladder.line(k + 1) - line, line - ladder.line(k - 1))
            val seen = BooleanArray(t.size)
            for (from in t.indices) {
                if (seen[from]) continue
                val above = t[from] >= line
                var head = 0
                var tail = 0
                var rim = false
                queue[tail++] = from
                seen[from] = true
                while (head < tail) {
                    val o = queue[head++]
                    val i = o % columns
                    val j = o / columns
                    if (i == 0 || j == 0 || i == columns - 1 || j == rows - 1) rim = true
                    fun next(n: Int) {
                        if (seen[n] || t[n] >= line != above) return
                        seen[n] = true
                        queue[tail++] = n
                    }
                    if (i > 0) next(o - 1)
                    if (i < columns - 1) next(o + 1)
                    if (j > 0) next(o - columns)
                    if (j < rows - 1) next(o + columns)
                }
                if (rim || tail >= most) continue
                for (n in 0 until tail) t[queue[n]] = if (above) line - past else line + past
                // What lay round about was all but on the line, and the tremor of the paper would still find specks of it there: it is
                // moved off too, less and less with the distance, so that no new slope stands there.
                for (n in 0 until tail) for (j in -AROUND..AROUND) for (i in -AROUND..AROUND) {
                    val x = queue[n] % columns + i
                    val y = queue[n] / columns + j
                    val left = 1 - hypot(i.toFloat(), j.toFloat()) / (AROUND + 1)
                    if (x !in 0 until columns || y !in 0 until rows || left <= 0) continue
                    val o = y * columns + x
                    if (above && t[o] < line) t[o] = min(t[o], line - past * left)
                    if (!above && t[o] >= line) t[o] = max(t[o], line + past * left)
                }
            }
        }
    }

    /** Some tens of milliseconds of work; where no number is known, nothing but the end of them. */
    fun of(ground: AirGround, grid: RadarGrid, celsius: Boolean = false, near: RadarGrid? = null): AirHour {
        val columns = ground.columns
        val rows = ground.rows
        val out = FloatArray(columns * rows * AirHour.EACH)
        val net = AirNet.of(ground, grid, near, soft(ground.zoom)) ?: return AirHour.nothing(ground)
        val t = net.layers[0]
        val scale = grid.meta.scale.toFloat()
        for (o in t.indices) t[o] /= scale
        fill(t, columns, rows, Ladder.of(ground.zoom, celsius))
        for (j in 0 until rows) for (i in 0 until columns) {
            val o = j * columns + i
            val west = max(i - 1, 0)
            val east = min(i + 1, columns - 1)
            val north = max(j - 1, 0)
            val south = min(j + 1, rows - 1)
            out[o * AirHour.EACH] = t[o]
            out[o * AirHour.EACH + 2] = (t[j * columns + east] - t[j * columns + west]) / ((east - west) * AirGround.CELL.toFloat())
            out[o * AirHour.EACH + 3] = (t[south * columns + i] - t[north * columns + i]) / ((south - north) * AirGround.CELL.toFloat())
            out[o * AirHour.EACH + 1] = net.deep[o]
        }
        return AirHour(ground, out)
    }
}

/** The lines of round degrees in a minute of the warmth, and where on them a number can stand. */
internal object WarmLines {
    /** A spot on a line, web mercator; which way the line runs there on the ground, degrees clockwise from the east; and its number, Fahrenheit. */
    data class Spot(val x: Double, val y: Double, val turn: Float, val level: Float)

    /** Those on which it freezes, and no others: every other number of degrees stands on the ground of which it tells, upright. */
    fun freezing(minute: AirMinute) = spots(minute, Ladder(1000f, Ladder.ICE, false))

    /** Spots where a number can stand on its line, for each line the best first: where it runs straight, not all but flat, and nearly level. Freezing comes first, then the longest. */
    fun spots(minute: AirMinute, ladder: Ladder): List<List<Spot>> {
        val (a, b, over) = minute
        val g = a.ground
        val cell = AirGround.CELL.toFloat()
        fun read(o: Int, n: Int): Float {
            val x = a.data[o * AirHour.EACH + n]
            return if (b == null) x else x + (b.data[o * AirHour.EACH + n] - x) * over
        }
        class Found(val spot: Spot, val worth: Float, val i: Int, val j: Int)
        val found = HashMap<Float, ArrayList<Found>>()
        val lines = HashMap<Float, Lines>()
        // Every row to the east, every column to the south: a line that runs along the one crosses the other. Between close names a few dp decide.
        for (east in listOf(true, false)) for (j in REACH until g.rows - REACH - 1) for (i in REACH until g.columns - REACH - 1) {
            val o = j * g.columns + i
            val t0 = read(o, 0)
            val t1 = read(if (east) o + 1 else o + g.columns, 0)
            val level = ladder.between(t0, t1) ?: continue
            if (read(o, 1) < SHORE) continue
            lines.getOrPut(level) { Lines() }.add(i, j)
            val sx = read(o, 2)
            val sy = read(o, 3)
            val steep = hypot(sx, sy)
            if (steep < FLAT) continue
            // Some way along the line it must still be there and run the same way.
            var bend = 0f
            for (side in intArrayOf(-1, 1)) {
                val u = (i - sy / steep * side * REACH).toInt()
                val v = (j + sx / steep * side * REACH).toInt()
                val to = v.coerceIn(0, g.rows - 1) * g.columns + u.coerceIn(0, g.columns - 1)
                val ex = read(to, 2)
                val ey = read(to, 3)
                bend = max(bend, 1 - (ex * sx + ey * sy) / (hypot(ex, ey) * steep).coerceAtLeast(1e-6f))
                bend = max(bend, abs(read(to, 0) - level) / steep / BESIDE)
            }
            if (bend > BENT) continue
            var turn = Math.toDegrees(atan2(sx.toDouble(), -sy.toDouble())).toFloat()
            if (turn > 90) turn -= 180 else if (turn <= -90) turn += 180
            val on = (level - t0) / (t1 - t0)
            val x = (g.left + i + if (east) on else 0f) * cell / g.world
            val y = (g.top + j + if (east) 0f else on) * cell / g.world
            val worth = bend * 6 + abs(turn) / 90 * .5f + dice(g.left + i, g.top + j, 7) * .3f
            found.getOrPut(level) { ArrayList() } += Found(Spot(x, y, turn, level), worth, i, j)
        }
        class Line(val spots: List<Spot>, val long: Int)
        return found.flatMap { (level, all) ->
            val of = lines.getValue(level)
            all.groupBy { of.line(it.i, it.j) }.map { (line, some) ->
                val kept = ArrayList<Found>()
                for (f in some.sortedBy { it.worth }) if (kept.size < EACH_LINE && kept.none { hypot((it.i - f.i).toFloat(), (it.j - f.j).toFloat()) * cell < APART }) kept += f
                Line(kept.map { it.spot }, of.long(line))
            }
        }.filter { it.long >= LONG }.sortedWith(compareBy({ abs(it.spots.first().level - Ladder.ICE) > .01f }, { -it.long })).map { it.spots }
    }

    /** Which of the spots of one number of degrees lie on the same line: those that hang together. */
    private class Lines {
        private val cells = HashMap<Long, Int>()
        private val up = ArrayList<Int>()
        private val count = ArrayList<Int>()

        private fun key(i: Int, j: Int) = i.toLong() shl 32 or j.toLong()

        private fun root(of: Int): Int {
            var n = of
            while (up[n] != n) n = up[n]
            return n
        }

        fun add(i: Int, j: Int) {
            var mine = -1
            // Every row and column was looked at, so the next spot of a line is no farther than this.
            for (b in -NEXT..NEXT) for (a in -NEXT..NEXT) {
                val other = root(cells[key(i + a, j + b)] ?: continue)
                if (mine < 0) mine = other
                if (other == mine) continue
                up[other] = mine
                count[mine] += count[other]
            }
            if (mine < 0) {
                mine = up.size
                up += mine
                count += 0
            }
            cells[key(i, j)] = mine
            count[mine]++
        }

        fun line(i: Int, j: Int) = root(cells.getValue(key(i, j)))

        /** About as many as it has thirds of cells. */
        fun long(line: Int) = count[line]

        private companion object {
            const val NEXT = 2
        }
    }

    /** Cells along the line to either side that must run straight, what divides the dp by which it strays there, dp from the end of the numbers, degrees for a dp, and how bent it may be. */
    private const val REACH = 5
    private const val BESIDE = 60f
    private const val SHORE = 60f
    private const val FLAT = .01f
    private const val BENT = .22f
    private const val EACH_LINE = 200
    /** A line that crosses fewer rows and columns than this is too short for a number. */
    private const val LONG = 30
    private const val APART = 6f
}

/** Which degrees have a line: every [step] of them, counted from [from], all in Fahrenheit. [swaps]: 32 has the line that 30 would have. */
internal data class Ladder(val step: Float, val from: Float, val swaps: Boolean) {
    /** Number of the wash in which [t] lies: it begins at the line of the same number. */
    fun wash(t: Float): Int {
        val k = floor((t - from) / step).toInt()
        return if (t < line(k)) k - 1 else k
    }

    fun line(k: Int): Float {
        val v = from + k * step
        return if (swaps && abs(v - 30) < .01f) ICE else v
    }

    /** The line that runs between two spots, null when there is none. */
    fun between(a: Float, b: Float): Float? {
        val low = wash(min(a, b))
        val high = wash(max(a, b))
        return if (low == high) null else line(high)
    }

    companion object {
        const val ICE = 32f

        /** Ten degrees from afar, five over a state, two over a city; Celsius five, two and one. */
        fun of(zoom: Double, celsius: Boolean) = when {
            celsius -> Ladder(if (zoom < 7) 9f else if (zoom < 8.6) 3.6f else 1.8f, ICE, false)
            zoom < 7 -> Ladder(10f, 0f, true)
            zoom < 8.6 -> Ladder(5f, 0f, true)
            else -> Ladder(2f, 0f, false)
        }
    }
}
