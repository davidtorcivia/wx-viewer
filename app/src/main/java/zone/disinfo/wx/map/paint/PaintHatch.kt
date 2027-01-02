package zone.disinfo.wx.map.paint

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Ground that is hatched in red. [rings]: longitude and latitude in turn; a point within an odd number of them lies in it. [grave]: a warning,
 * and not only a watch or an advisory.
 */
internal class PaintArea(val rings: List<DoubleArray>, val grave: Boolean) {
    /** A ring on the map of the world, 0 to 1 each way, and its box. Over the 180th meridian it goes the short way and so may leave the world. */
    class Outline(val x: DoubleArray, val y: DoubleArray) {
        val west = x.min()
        val east = x.max()
        val north = y.min()
        val south = y.max()
    }

    /** Reckoned once, by whoever asks first: a pan asks for the same rings again and again. What is no ring is left out. */
    val outlines: List<Outline> by lazy {
        rings.filter { r -> r.size >= 6 && r.all { it.isFinite() } }.map { r ->
            val n = r.size / 2
            val x = DoubleArray(n)
            for (i in 0 until n) {
                x[i] = (r[2 * i] + 180) / 360
                if (i > 0) x[i] -= round(x[i] - x[i - 1])
            }
            Outline(x, DoubleArray(n) { (1 - asinh(tan(Math.toRadians(r[2 * it + 1].coerceIn(-85.0, 85.0)))) / PI) / 2 })
        }
    }

    /** The server is asked again and again and mostly says the same; then nothing is worked out anew. */
    override fun equals(other: Any?) = other is PaintArea && grave == other.grave && rings.size == other.rings.size &&
        rings.indices.all { rings[it].contentEquals(other.rings[it]) }

    override fun hashCode() = rings.fold(grave.hashCode()) { h, r -> 31 * h + r.contentHashCode() }
}

/**
 * How far each spot lies within the hatched ground: the [far] numbers of a coarse north-up grid, two for a cell, first of all areas together,
 * then of the grave ones alone. They are dp at the zoom [Ground.step], below zero outside. `print.frag` draws the lines from them.
 *
 * What the server sends is no fit border: it follows every island of a coast, and so coarsely that the islands are triangles. So the
 * areas are joined, bays and sounds are closed, and the border is smoothed. What would be lost by that, a barrier beach, an island, a
 * small city, is not cut off but made wider, for it is warned like the rest. The border then lies a little over the shore, and there the
 * map's own water ends it. [areas]: those it was made of.
 */
internal class PaintHatch(val ground: Ground, val far: FloatArray, val areas: List<PaintArea> = emptyList()) {
    /** Whether [other] is the same hatching at the same step, only for another piece of the world: where both reach, they say the same. */
    fun agrees(other: PaintHatch) = ground.step == other.ground.step && areas == other.areas

    /** A piece of the world, counted in cells of [CELL] dp at the whole zoom [step]. */
    data class Ground(val step: Int, val left: Long, val top: Long, val columns: Int, val rows: Int) {
        val world get() = PaintCamera.TILE * 2.0.pow(step)

        /** Whether [camera] sees only what lies in here, and at a zoom for which the border was smoothed. */
        fun serves(camera: PaintCamera): Boolean {
            if (abs(camera.zoom.coerceIn(FIRST.toDouble(), LAST.toDouble()) - step) > STAYS) return false
            return left(camera) >= GUARD
        }

        /** Whether the glass of [camera] lies within, whatever the zoom. */
        fun covers(camera: PaintCamera) = left(camera) >= 0

        /** dp from the rim of the glass to the nearest end of this ground, below 0 where the glass shows more. */
        private fun left(camera: PaintCamera): Double {
            val (hx, hy) = half(camera, step)
            // The short way round the world.
            val x = camera.x - round(camera.x - (left + columns / 2.0) * CELL / world)
            val fromLeft = x * world - left * CELL - hx
            val fromTop = camera.y * world - top * CELL - hy
            return minOf(fromLeft, columns * CELL - fromLeft - 2 * hx, fromTop, rows * CELL - fromTop - 2 * hy)
        }

        /** Units of [plan] from the middle of its map -> place in this picture (0 to 1, from the north-west): xy + p * zw. */
        fun place(plan: PaintPlan): FloatArray {
            val k = world / plan.world
            val x = plan.camera.x - round(plan.camera.x - (left + columns / 2.0) * CELL / world)
            return floatArrayOf(
                ((x * world / CELL - left) / columns).toFloat(), ((plan.camera.y * world / CELL - top) / rows).toFloat(),
                (k / CELL / columns).toFloat(), (k / CELL / rows).toFloat(),
            )
        }
    }

    companion object {
        private const val OUT: Byte = 0
        private const val TOUCHED: Byte = 1
        private const val IN: Byte = 2

        /** dp of a cell at its own zoom. */
        const val CELL = 5.0
        /** No area is so deep that more would be seen, nor so far away. */
        const val DEEP = 160f
        /** From line to line, dp. So chosen that a whole number of lines goes round the world. */
        val GAP = PaintCamera.TILE / sqrt(2.0) / 58

        /** Beyond the last step the border only grows with the ground: it is as true there as a county's border has to be. */
        private const val FIRST = 3
        private const val LAST = 10
        /** Zooms from its own step at which a picture is still good. More than a half, so that a hand that trembles there changes nothing. */
        private const val STAYS = .6
        /** dp round the glass, so that a finger finds no end, and how much of that may be left when the next picture is begun. */
        private const val RIM = 192.0
        private const val GUARD = 88.0
        /** Kilometres and dp of the bays and gaps that are closed: twice that wide, and at least and at most so many dp. */
        private const val CLOSED = 2.2
        private const val LEAST = 5.0
        private const val MOST = 42.0
        /** Kilometres by which land too thin for that is made wider, for the server draws it beside the true shore, and at least so many dp. */
        private const val WIDER = .8
        private const val WIDER_LEAST = 5.5
        /** Kilometres and dp by which the smoothed ground is wider, so that it reaches the shore. */
        private const val OVER = .2
        private const val OVER_LEAST = 3.5
        private const val NEVER = 1e12f

        private fun half(camera: PaintCamera, step: Int): Pair<Double, Double> {
            val a = Math.toRadians(camera.bearing)
            val k = 2.0.pow(camera.zoom - step)
            return (abs(cos(a)) * camera.width + abs(sin(a)) * camera.height) / 2 / k to (abs(sin(a)) * camera.width + abs(cos(a)) * camera.height) / 2 / k
        }

        /** What [camera] sees and some more around it. Its cells are nailed to the world, so that two pictures of the same ground agree. */
        fun around(camera: PaintCamera): Ground {
            val step = round(camera.zoom).toInt().coerceIn(FIRST, LAST)
            val (hx, hy) = half(camera, step)
            val world = PaintCamera.TILE * 2.0.pow(step)
            val left = floor((camera.x * world - hx - RIM) / CELL).toLong()
            val top = floor((camera.y * world - hy - RIM) / CELL).toLong()
            return Ground(step, left, top, ceil((camera.x * world + hx + RIM) / CELL).toInt() - left.toInt(), ceil((camera.y * world + hy + RIM) / CELL).toInt() - top.toInt())
        }

        /** Tens of milliseconds of work. Null when nothing of [areas] lies on this [ground]. */
        fun of(ground: Ground, areas: List<PaintArea>): PaintHatch? {
            if (areas.isEmpty()) return null
            val world = ground.world
            val middle = PaintCamera.lat((ground.top + ground.rows / 2.0) * CELL / world).coerceIn(-80.0, 80.0)
            val km = world / 40_075.0 / cos(Math.toRadians(middle))
            val r = ((CLOSED * km).coerceIn(LEAST, MOST) / CELL).toFloat()
            val over = max(OVER_LEAST, OVER * km).toFloat()
            // What lies beyond the rim still has a say in what is closed and smoothed within it.
            val more = ceil(3.6 * r).toInt()
            val wider = (max(WIDER_LEAST, WIDER * km) / CELL).toFloat()
            val grid = Grid(ground.left - more, ground.top - more, ground.columns + 2 * more, ground.rows + 2 * more, world)
            val all = grid.lay(areas) ?: return null
            val grave = areas.filter { it.grave }
            val near = grid.within(all, r, wider)
            val worst = when {
                grave.isEmpty() -> null
                grave.size == areas.size -> near
                else -> grid.lay(grave)?.let { grid.within(it, r, wider) }
            }
            val far = FloatArray(ground.columns * ground.rows * 2)
            var some = false
            for (j in 0 until ground.rows) for (i in 0 until ground.columns) {
                val at = (j + more) * grid.width + i + more
                val o = (j * ground.columns + i) * 2
                far[o] = (near[at] * CELL.toFloat() + over).coerceIn(-DEEP, DEEP)
                far[o + 1] = if (worst == null) -DEEP else min(far[o], (worst[at] * CELL.toFloat() + over).coerceIn(-DEEP, DEEP))
                if (far[o] > 0) some = true
            }
            return if (some) PaintHatch(ground, far, areas) else null
        }
    }

    /** The work on one piece of ground. Lengths are cells. */
    private class Grid(private val left: Long, private val top: Long, val width: Int, private val height: Int, private val world: Double) {
        private val size = width * height
        private val long = max(width, height)
        // For one line of [spread].
        private val line = FloatArray(long)
        private val foot = IntArray(long)
        private val from = FloatArray(long + 1)
        private val whose = IntArray(long)
        /** For each cell after [spread], the one that gave it its distance. */
        private val near = IntArray(size)
        /** Reusable scratch buffers for [depth], avoiding 9 large array allocations per [PaintHatch.of]. */
        private val depthD = FloatArray(size)
        private val depthX = FloatArray(size)
        private val depthY = FloatArray(size)
        private var touchMinRow = height
        private var touchMaxRow = -1

        /** [IN] for the cells whose middle lies in one of [areas], [TOUCHED] for those that only an outline runs through; null when there is none. */
        fun lay(areas: List<PaintArea>): ByteArray? {
            val all = ByteArray(size)
            val turns = BooleanArray(size)
            var some = false
            for (area in areas) {
                touchMinRow = height
                touchMaxRow = -1
                var here = false
                for (o in area.outlines) if (cross(o, turns, all)) here = true
                if (!here) continue
                some = true
                if (touchMinRow <= touchMaxRow) {
                    for (j in touchMinRow..touchMaxRow) {
                        var odd = false
                        for (o in j * width until (j + 1) * width) {
                            if (turns[o]) odd = !odd
                            turns[o] = false
                            if (odd) all[o] = IN
                        }
                    }
                }
            }
            return all.takeIf { some }
        }

        /** Notes in [turns] where each row crosses the border of [ring], and in [all] the cells it runs through. False when it lies elsewhere. */
        private fun cross(ring: PaintArea.Outline, turns: BooleanArray, all: ByteArray): Boolean {
            val around = world / CELL
            val down = -top - .5
            if (ring.south * around + down < -1 || ring.north * around + down > height) return false
            val home = round((left + width / 2.0) / around - (ring.west + ring.east) / 2)
            var seen = false
            for (turn in -1..1) {
                val right = (home + turn) * around - left - .5
                if (ring.east * around + right < -1 || ring.west * around + right > width) continue
                seen = true
                var bx = ring.x.last() * around + right
                var by = ring.y.last() * around + down
                for (i in ring.x.indices) {
                    val ax = ring.x[i] * around + right
                    val ay = ring.y[i] * around + down
                    val first = max(0, ceil(min(ay, by)).toInt())
                    val last = min(height - 1, ceil(max(ay, by)).toInt() - 1)
                    if (first <= last) {
                        if (first < touchMinRow) touchMinRow = first
                        if (last > touchMaxRow) touchMaxRow = last
                        val slope = (bx - ax) / (by - ay)
                        for (j in first..last) {
                            val at = max(0, ceil((ax + (j - ay) * slope).coerceIn(-1.0, width.toDouble())).toInt())
                            if (at < width) turns[j * width + at] = !turns[j * width + at]
                        }
                    }
                    touch(ax, ay, bx, by, all)
                    bx = ax
                    by = ay
                }
            }
            return seen
        }

        private fun touch(ax: Double, ay: Double, bx: Double, by: Double, all: ByteArray) {
            // Only the part of the way that lies on the grid: some rings go round half the world.
            var from = 0.0
            var to = 1.0
            fun cut(a: Double, way: Double, end: Double) {
                if (abs(way) < 1e-12) {
                    if (a < -.5 || a > end) to = -1.0
                    return
                }
                val s = (-.5 - a) / way
                val t = (end - a) / way
                from = max(from, min(s, t))
                to = min(to, max(s, t))
            }
            cut(ax, bx - ax, width - .5)
            cut(ay, by - ay, height - .5)
            if (from > to) return
            val steps = ceil(max(abs(bx - ax), abs(by - ay)) * (to - from) * 2).toInt()
            // The first corner is the last one of the way before.
            for (k in (if (from > 0) 0 else 1)..max(1, steps)) {
                val t = from + (to - from) * k / max(1, steps)
                val i = round(ax + (bx - ax) * t).toInt().coerceIn(0, width - 1)
                val j = round(ay + (by - ay) * t).toInt().coerceIn(0, height - 1)
                if (all[j * width + i] == OUT) all[j * width + i] = TOUCHED
            }
        }

        /** How deep each cell lies within the closed and smoothed [mask], in which what is thin is [wider] on all sides. */
        fun within(mask: ByteArray, r: Float, wider: Float): FloatArray {
            val d = FloatArray(size) { if (mask[it] == IN) 0f else NEVER }
            spread(d)
            // Closed: grown by r and shrunk again. The border of a cell is half a cell from its middle.
            for (o in 0 until size) d[o] = r + .5f - sqrt(d[o])
            depth(d)
            val closed = BooleanArray(size) { d[it] > r || mask[it] == TOUCHED }
            // Opened: shrunk still more and grown again, so that the border has no spikes.
            for (o in 0 until size) d[o] -= 1.8f * r
            depth(d)
            for (o in 0 until size) d[o] = (.8f * r + d[o]).coerceIn(-.5f, .5f)
            blur(d, .62f * r)
            depth(d)
            // What is thin went with them. It comes back, wider, and melts into the rest.
            val lost = max(1.3f, .6f * r)
            var some = false
            val e = FloatArray(size) { if (closed[it] && d[it] < -lost) { some = true; 0f } else NEVER }
            if (some) {
                spread(e)
                for (o in 0 until size) d[o] = join(d[o], wider - sqrt(e[o]), wider)
            }
            // The last corners between one cell and the next.
            blur(d, .8f)
            return d
        }

        /** The greater of two depths, and where both are the same a little more, over [soft] of difference: so two grounds grow together. */
        private fun join(a: Float, b: Float, soft: Float): Float {
            val h = max(0f, soft - abs(a - b)) / soft
            return max(a, b) + h * h * soft / 4
        }

        /**
         * Makes of [f], which is above 0 inside, the distance to where it is 0, below 0 outside. Each cell at the border knows the way to it, also
         * between the cells, and the others measure to that very spot; else every pass would lose up to half a cell.
         */
        private fun depth(f: FloatArray) {
            val d = depthD
            val x = depthX
            val y = depthY
            d.fill(NEVER)
            x.fill(0f)
            y.fill(0f)
            for (j in 0 until height) for (i in 0 until width) {
                val o = j * width + i
                val w = f[if (i > 0) o - 1 else o]
                val e = f[if (i < width - 1) o + 1 else o]
                val n = f[if (j > 0) o - width else o]
                val s = f[if (j < height - 1) o + width else o]
                val inside = f[o] > 0
                if (w > 0 == inside && e > 0 == inside && n > 0 == inside && s > 0 == inside) continue
                val steep = sqrt((e - w) * (e - w) + (s - n) * (s - n)) / 2
                val way = if (steep > 0) (-f[o] / steep).coerceIn(-1f, 1f) else 0f
                if (steep > 0) {
                    x[o] = way * (e - w) / 2 / steep
                    y[o] = way * (s - n) / 2 / steep
                }
                d[o] = way * way
            }
            spread(d)
            for (o in 0 until size) {
                val at = near[o]
                val far = if (d[o] >= NEVER) sqrt(NEVER) else {
                    val dx = at % width + x[at] - o % width
                    val dy = at / width + y[at] - o / width
                    sqrt(dx * dx + dy * dy)
                }
                f[o] = if (f[o] > 0) far else -far
            }
        }

        /** Squared distances: each cell gets the least of what another holds and the square of the way there (Felzenszwalb and Huttenlocher). */
        private fun spread(d: FloatArray) {
            for (o in 0 until size) near[o] = o
            for (i in 0 until width) spread(d, i, width, height)
            for (j in 0 until height) spread(d, j * width, 1, width)
        }

        private fun spread(d: FloatArray, start: Int, step: Int, n: Int) {
            var k = -1
            for (q in 0 until n) {
                val v = d[start + q * step]
                line[q] = v
                whose[q] = near[start + q * step]
                if (v >= NEVER) continue
                var s = -NEVER
                while (k >= 0) {
                    val p = foot[k]
                    s = (v - line[p] + (q * q - p * p)) / (2 * (q - p))
                    if (s > from[k]) break
                    k--
                }
                if (k < 0) s = -NEVER
                foot[++k] = q
                from[k] = s
            }
            if (k < 0) return
            from[k + 1] = NEVER
            var m = 0
            for (q in 0 until n) {
                while (from[m + 1] < q) m++
                val way = q - foot[m]
                d[start + q * step] = way * way + line[foot[m]]
                near[start + q * step] = whose[foot[m]]
            }
        }

        private fun blur(f: FloatArray, sigma: Float) {
            val n = ceil(2.6f * sigma).toInt()
            val part = FloatArray(n + 1) { exp(-it * it / (2 * sigma * sigma)) }
            val sum = part[0] + 2 * (1..n).sumOf { part[it].toDouble() }.toFloat()
            for (i in 0..n) part[i] /= sum
            for (j in 0 until height) blur(f, j * width, 1, width, part)
            for (i in 0 until width) blur(f, i, width, height, part)
        }

        private fun blur(f: FloatArray, start: Int, step: Int, count: Int, part: FloatArray) {
            for (q in 0 until count) line[q] = f[start + q * step]
            for (q in 0 until count) {
                var v = line[q] * part[0]
                for (n in 1 until part.size) v += part[n] * (line[max(0, q - n)] + line[min(count - 1, q + n)])
                f[start + q * step] = v
            }
        }
    }
}
