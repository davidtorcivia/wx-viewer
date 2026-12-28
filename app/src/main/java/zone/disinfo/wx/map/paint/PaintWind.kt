package zone.disinfo.wx.map.paint

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import zone.disinfo.wx.ui.RadarGrid

/**
 * The wind of one hour as strokes of the graver over a piece of [ground]: each lies along the wind, thin where it begins and swelling to its
 * head, which is barbed on both sides; the stronger the wind, the longer, broader and closer they lie. [data]: a strip for the chip, [EACH] numbers a
 * corner: its place and the way across the stroke, dp from the middle of the ground; half the width, below 0 on the left side; dp from the tail;
 * miles an hour; and the dice of the stroke, by which it comes and goes.
 */
internal class PaintStrokes(override val ground: AirGround, val data: FloatArray, val corners: Int, val count: Int) : AirPicture {
    companion object {
        const val EACH = 8
        /** The server counts wind in half metres a second. */
        const val MPH = 2.23694f / 2

        /** dp between two strokes by miles an hour, and how long half of one is. */
        private val APART = floatArrayOf(0f, 34f, 6f, 26f, 12f, 17f, 20f, 10f, 32f, 7f, 45f, 5.8f)
        private val HALF = floatArrayOf(0f, 5f, 5f, 11f, 12f, 30f, 25f, 72f, 45f, 120f)
        /** Half the width at the head, dp. */
        private val WIDE = floatArrayOf(0f, .30f, 6f, .36f, 12f, .52f, 20f, .80f, 30f, 1.2f, 45f, 1.75f)
        /** dp of a step along the wind, and steps from corner to corner. */
        private const val STEP = 1.5f
        private const val PACE = 3
        /** Less is no wind that has a way. */
        private const val CALM = 1.2f
        private const val SEED = 5.0
        private const val BIN = 8f
        /** Where a stroke is broadest, in parts of its length. */
        private const val BELLY = .74f
        /** A stroke that turns by more than this, radians, within [BEND] steps has met a whirl too small to be drawn: it is left out. */
        private const val KINK = .62f
        private const val BEND = 6
        /** dp from one rest of a city's wind to the next, and how much of the ground rests. */
        private const val REST = 130.0
        private const val RESTS = .40f

        private fun line(x: Float, p: FloatArray): Float {
            var i = 0
            while (i < p.size - 4 && x > p[i + 2]) i += 2
            return p[i + 1] + (p[i + 3] - p[i + 1]) * ((x - p[i]) / (p[i + 2] - p[i])).coerceIn(0f, 1f)
        }

        /** Some tens of milliseconds of work; null where no wind is known. */
        fun of(ground: AirGround, wind: RadarGrid): PaintStrokes? {
            val net = AirNet.of(ground, wind, 3.0) ?: return null
            return Graver(net).run { engrave() }
        }

        /** Near the ground the strokes lie wider apart: there the streets come first. */
        internal fun near(zoom: Double) = ((zoom - 4.5) / 4.5).coerceIn(0.0, 1.0).toFloat()

        /** Whether a stroke of points [p], x and y in turn, has a corner. */
        internal fun kinked(p: FloatArray): Boolean {
            val n = p.size / 2
            for (i in BEND until n - BEND) {
                val ax = p[2 * i] - p[2 * (i - BEND)]
                val ay = p[2 * i + 1] - p[2 * (i - BEND) + 1]
                val bx = p[2 * (i + BEND)] - p[2 * i]
                val by = p[2 * (i + BEND) + 1] - p[2 * i + 1]
                if (abs(atan2(ax * by - ay * bx, ax * bx + ay * by)) > KINK) return true
            }
            return false
        }
    }

    /** The work on one piece. Places are dp from its corner. */
    private class Graver(private val net: AirNet) {
        private val ground = net.ground
        private val east = net.layers[0].also { for (o in it.indices) it[o] *= MPH }
        /** Down the glass is south. */
        private val south = net.layers[1].also { for (o in it.indices) it[o] *= -MPH }
        private val speed = FloatArray(east.size) { hypot(east[it], south[it]) }
        private val width = ((ground.columns - 1) * AirGround.CELL).toFloat()
        private val height = ((ground.rows - 1) * AirGround.CELL).toFloat()
        private val near = near(ground.zoom)
        private val across = ceil(width / BIN).toInt() + 1
        private val down = ceil(height / BIN).toInt() + 1
        /** The points of the strokes that lie already, a chain for each bin. */
        private val first = IntArray(across * down) { -1 }
        private var next = IntArray(1 shl 14)
        private var spots = FloatArray(1 shl 15)
        private var points = 0

        private fun apart(mph: Float) = line(mph, APART) * (1 + 1.25f * near + 1.2f * max(0f, near - .5f))

        private fun note(x: Float, y: Float) {
            if (points == next.size) {
                next = next.copyOf(points * 2)
                spots = spots.copyOf(points * 4)
            }
            val bin = (y / BIN).toInt().coerceIn(0, down - 1) * across + (x / BIN).toInt().coerceIn(0, across - 1)
            spots[2 * points] = x
            spots[2 * points + 1] = y
            next[points] = first[bin]
            first[bin] = points++
        }

        private fun crowded(x: Float, y: Float, d: Float): Boolean {
            val a0 = max(0, ((x - d) / BIN).toInt())
            val a1 = min(across - 1, ((x + d) / BIN).toInt())
            val b0 = max(0, ((y - d) / BIN).toInt())
            val b1 = min(down - 1, ((y + d) / BIN).toInt())
            for (b in b0..b1) for (a in a0..a1) {
                var p = first[b * across + a]
                while (p >= 0) {
                    val dx = spots[2 * p] - x
                    val dy = spots[2 * p + 1] - y
                    if (dx * dx + dy * dy < d * d) return true
                    p = next[p]
                }
            }
            return false
        }

        private class Seed(val x: Float, val y: Float, val mph: Float, val dice: Float)

        /** One for each small square of the ground, the strong wind first, so that a gale has the longest strokes and the calm takes what is left. */
        private fun seeds(): List<Seed> {
            val x0 = ground.left * AirGround.CELL
            val y0 = ground.top * AirGround.CELL
            val out = ArrayList<Seed>()
            for (b in floor(y0 / SEED).toLong()..floor((y0 + height) / SEED).toLong()) for (a in floor(x0 / SEED).toLong()..floor((x0 + width) / SEED).toLong()) {
                val x = ((a + dice(a, b, 1)) * SEED - x0).toFloat()
                val y = ((b + dice(a, b, 2)) * SEED - y0).toFloat()
                if (x < 0 || y < 0 || x > width || y > height) continue
                val mph = net.at(speed, x, y)
                if (mph >= CALM && !rests(ground.left * AirGround.CELL + x, ground.top * AirGround.CELL + y)) out += Seed(x, y, mph, dice(a, b, 3))
            }
            return out.sortedWith(compareBy({ -(it.mph / 7).toInt() }, { it.dice }))
        }

        /** Over a city the wind is the same everywhere, and strokes of one length side by side would be ruled lines: so it has rests, soft patches of bare ground. */
        private fun rests(x: Double, y: Double): Boolean {
            if (near < .5f) return false
            val a = floor(x / REST).toLong()
            val b = floor(y / REST).toLong()
            val u = (x / REST - a).let { it * it * (3 - 2 * it) }.toFloat()
            val v = (y / REST - b).let { it * it * (3 - 2 * it) }.toFloat()
            val top = dice(a, b, 11) * (1 - u) + dice(a + 1, b, 11) * u
            val foot = dice(a, b + 1, 11) * (1 - u) + dice(a + 1, b + 1, 11) * u
            return top * (1 - v) + foot * v < RESTS * (near - .5f) * 2 * 1.2f
        }

        /** From [s] along the wind, or against it, until [far] is gone, another stroke is near or the numbers end. x and y in turn. */
        private fun go(s: Seed, way: Int, far: Float, ends: Float): FloatArray {
            val out = FloatArray((far / STEP).toInt() * 2 + 2)
            var n = 0
            var x = s.x
            var y = s.y
            while (n + 1 < out.size) {
                var u = net.at(east, x, y)
                var v = net.at(south, x, y)
                var k = hypot(u, v)
                if (k < 1) break
                val mx = x + way * u / k * STEP / 2
                val my = y + way * v / k * STEP / 2
                u = net.at(east, mx, my)
                v = net.at(south, mx, my)
                k = hypot(u, v)
                if (k < 1) break
                x += way * u / k * STEP
                y += way * v / k * STEP
                if (x < 0 || y < 0 || x > width || y > height || net.at(net.deep, x, y) < ends) break
                if (crowded(x, y, .62f * apart(net.at(speed, x, y)))) break
                out[n++] = x
                out[n++] = y
            }
            return out.copyOf(n)
        }

        private var data = FloatArray(1 shl 16)
        private var size = 0
        private var count = 0

        private fun corner(x: Float, y: Float, nx: Float, ny: Float, half: Float, tail: Float, mph: Float, dice: Float) {
            if (size + EACH > data.size) data = data.copyOf(data.size * 2)
            for (v in floatArrayOf(x - width / 2, y - height / 2, nx, ny, half, tail, mph, dice)) data[size++] = v
        }

        /** Both corners of the strip at a point; [open]: the first of a stroke, to which an unseen thread leads from the one before. */
        private fun pair(x: Float, y: Float, tx: Float, ty: Float, half: Float, tail: Float, mph: Float, dice: Float, open: Boolean, close: Boolean) {
            val h = max(half, .001f)
            val again = size > 0 && open
            if (again) corner(x, y, -ty, tx, h, tail, mph, dice)
            corner(x, y, -ty, tx, h, tail, mph, dice)
            corner(x, y, -ty, tx, -h, tail, mph, dice)
            if (close) corner(x, y, -ty, tx, -h, tail, mph, dice)
        }

        private fun stroke(p: FloatArray, s: Seed) {
            val n = p.size / 2
            val long = (n - 1) * STEP
            // Close by a stroke lies among streets, so it is broader; and there no two are alike.
            // How broad it is follows the wind under each part of it, and not that of the spot where it was begun: a number beside it says the same.
            val much = (1 + .85f * near) * (1 - .4f * near * (s.dice * 7 % 1))
            val at = ((0 until n - 1 step PACE) + (n - 1)).toList()
            var tx = 1f
            var ty = 0f
            var mph = s.mph
            for ((k, i) in at.withIndex()) {
                val a = max(0, i - 1)
                val b = min(n - 1, i + 1)
                val dx = p[2 * b] - p[2 * a]
                val dy = p[2 * b + 1] - p[2 * a + 1]
                val d = hypot(dx, dy).coerceAtLeast(1e-3f)
                tx = dx / d
                ty = dy / d
                val t = i / (n - 1f)
                mph = net.at(speed, p[2 * i], p[2 * i + 1])
                val swell = if (t < BELLY) (t / BELLY).pow(.8f) else (1 - (t - BELLY) / (1 - BELLY)).coerceAtLeast(0f).pow(.75f)
                pair(p[2 * i], p[2 * i + 1], tx, ty, line(mph, WIDE) * much * swell, i * STEP, mph, s.dice, k == 0, k == at.lastIndex)
            }
            // Which way it goes must be seen at a glance: a barb on either side of the head.
            if (mph > 3 && long > 14) for (side in intArrayOf(-1, 1)) {
                val back = min(min(11f, 4.4f + .15f * mph) * (1 + .35f * near), long * .4f)
                val c = cos(.46f)
                val e = side * sin(.46f)
                val bx = -tx * c - ty * e
                val by = -ty * c + tx * e
                val x = p[2 * n - 2]
                val y = p[2 * n - 1]
                for (k in 0..2) {
                    val t = k / 2f
                    pair(x + bx * back * t, y + by * back * t, bx, by, max(.55f, line(mph, WIDE) * much * .8f) * (1 - .8f * t), long, mph, s.dice, k == 0, k == 2)
                }
            }
            count++
        }

        fun engrave(): PaintStrokes {
            for (s in seeds()) {
                // Where the numbers end the strokes end here and there, and not along a line.
                val ends = 6 + 46 * s.dice
                if (net.at(net.deep, s.x, s.y) < ends || crowded(s.x, s.y, apart(s.mph))) continue
                val half = line(s.mph, HALF) * ((.75f - .4f * near) + (.5f + .8f * near) * (s.dice * 13 % 1)) * (1 + .45f * near)
                val before = go(s, -1, half, ends)
                val after = go(s, 1, half, ends)
                val n = before.size / 2 + 1 + after.size / 2
                if (n * STEP < max(6f, half * .5f)) continue
                val p = FloatArray(2 * n)
                for (i in 0 until before.size / 2) {
                    p[before.size - 2 * i - 2] = before[2 * i]
                    p[before.size - 2 * i - 1] = before[2 * i + 1]
                }
                p[before.size] = s.x
                p[before.size + 1] = s.y
                after.copyInto(p, before.size + 2)
                if (kinked(p)) continue
                for (i in 0 until n step 2) note(p[2 * i], p[2 * i + 1])
                stroke(p, s)
            }
            return PaintStrokes(ground, data.copyOf(size), size / EACH, count)
        }
    }
}
