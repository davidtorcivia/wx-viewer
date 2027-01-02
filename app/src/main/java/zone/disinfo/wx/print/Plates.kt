package zone.disinfo.wx.print

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** The seven grey pictures all texture comes from: seamless, made once from fixed numbers, the same on every phone. */
class Tiles(
    /** 512 x 4096, what a wide damp brush leaves. */
    val streak: FloatArray,
    /** 512 x 512 each. */
    val fleck: FloatArray, val teeth: FloatArray, val felt: FloatArray, val arcs: FloatArray, val pricks: FloatArray,
    /** 1024 x 1024, where the pad skipped. */
    val breaks: FloatArray,
) {
    companion object {
        private const val N = 512
        private const val M = 511
        private const val TALL = 4096

        /** Only the four reckoned procedural grain maps; avoids computing and discarding stroke tiles when arcs/breaks/pricks come from WebP assets. */
        internal class GrainOnly(val streak: FloatArray, val fleck: FloatArray, val teeth: FloatArray, val felt: FloatArray, val nextRandom: PrintRandom)

        internal fun makeGrainOnly(): GrainOnly {
            val r = PrintRandom(90211)
            /** Each noise begins where the one before it ends, so all of them can be made side by side. */
            fun white(n: Int): () -> FloatArray {
                val own = r.ahead(n * 3)
                return { FloatArray(n) { (own.next() + own.next() + own.next() - 1.5).toFloat() } }
            }
            fun soft(a: FloatArray, w: Int, h: Int, rx: Int, ry: Int, times: Int = 2): FloatArray {
                var v = a
                repeat(times) { v = blurDown(blurAcross(v, w, h, rx), w, h, ry) }
                return v
            }
            fun brush(rx: Int, ry: Int) = white(N * TALL).let { { soft(it(), N, TALL, rx, ry) } }
            fun small(rx: Int, ry: Int, times: Int = 2) = white(N * N).let { { soft(it(), N, N, rx, ry, times) } }

            // Whoever needs a noise asks for it here, one after the other, for that is their order in the row of chances.
            val streaks = arrayOf(.62 to brush(80, 7), .70 to brush(34, 3), .80 to brush(13, 1), .72 to brush(5, 0))
            val flecks = arrayOf(1.0 to small(3, 0), .5 to small(1, 1, 1), .34 to small(9, 1))
            val toothed = arrayOf(1.0 to small(1, 1, 1), .32 to small(2, 2))
            // Felt: noise smeared a short way along a turning flow.
            val flowing = small(9, 9)
            val sources = white(N * N)
            val felts = arrayOf(.75 to small(4, 4), .5 to small(10, 8))
            fun smeared(): FloatArray {
                val flow = unit(flowing())
                val source = sources()
                val c = FloatArray(N * N) { cos(flow[it] * 1.5).toFloat() }
                val s = FloatArray(N * N) { sin(flow[it] * 1.5).toFloat() }
                val smear = FloatArray(N * N)
                inBands(N) { from, to ->
                    for (at in from * N until to * N) {
                        var t = 0.0
                        for (d in intArrayOf(-1, 1)) {
                            var u = (at and M).toDouble()
                            var v = (at / N).toDouble()
                            repeat(7) {
                                val k = (v.toInt() and M) * N + (u.toInt() and M)
                                t += source[k]
                                u += d * c[k]
                                v += d * s[k]
                            }
                        }
                        smear[at] = t.toFloat()
                    }
                }
                return soft(smear, N, N, 1, 1, 1)
            }
            var streak = FloatArray(0)
            var fleck = streak
            var teeth = streak
            var felt = streak
            // The tall one needs the most room, so its parts come two at a time; the small ones run beside it.
            val works = listOf({ streak = mix(*streaks) }, { fleck = mix(*flecks); teeth = mix(*toothed) }, { felt = mix(1.0 to ::smeared, *felts) })
            inBands(works.size) { from, to -> for (i in from until to) works[i]() }
            return GrainOnly(streak, fleck, teeth, felt, r)
        }

        fun make(cutter: Cutter): Tiles {
            val g = makeGrainOnly()
            return Tiles(g.streak, g.fleck, g.teeth, g.felt, unit(arcs(g.nextRandom, cutter)), breaks = breaks(g.nextRandom, cutter), pricks = pricks(g.nextRandom, cutter))
        }

        private fun blurAcross(a: FloatArray, w: Int, h: Int, r: Int): FloatArray {
            if (r == 0) return a
            val o = FloatArray(a.size)
            val k = 1.0 / (2 * r + 1)
            for (y in 0 until h) {
                val b = y * w
                var s = 0.0
                for (i in -r..r) s += a[b + Math.floorMod(i, w)]
                for (i in 0 until w) {
                    o[b + i] = (s * k).toFloat()
                    s += a[b + (i + r + 1) % w] - a[b + (i - r + w) % w].toDouble()
                }
            }
            return o
        }

        private fun blurDown(a: FloatArray, w: Int, h: Int, r: Int): FloatArray {
            if (r == 0) return a
            val o = FloatArray(a.size)
            val k = 1.0 / (2 * r + 1)
            val s = DoubleArray(w)
            for (i in -r..r) for (x in 0 until w) s[x] += a[Math.floorMod(i, h) * w + x]
            for (y in 0 until h) {
                val on = (y + r + 1) % h * w
                val off = (y - r + h) % h * w
                for (x in 0 until w) {
                    o[y * w + x] = (s[x] * k).toFloat()
                    s[x] += a[on + x] - a[off + x].toDouble()
                }
            }
            return o
        }

        /** Mean 0, spread 1. Changes [a]. */
        private fun unit(a: FloatArray): FloatArray {
            var m = 0.0
            for (x in a) m += x
            m /= a.size
            var v = 0.0
            for (x in a) v += (x - m) * (x - m)
            v = sqrt(v / a.size)
            for (i in a.indices) a[i] = ((a[i] - m) / v).toFloat()
            return a
        }

        private fun mix(vararg parts: Pair<Double, () -> FloatArray>): FloatArray {
            var o = FloatArray(0)
            for (two in parts.toList().chunked(2)) {
                val made = arrayOfNulls<FloatArray>(two.size)
                inBands(two.size) { from, to -> for (i in from until to) made[i] = unit(two[i].second()) }
                if (o.isEmpty()) o = FloatArray(made[0]!!.size)
                two.forEachIndexed { n, (k, _) ->
                    val a = made[n]!!
                    for (i in o.indices) o[i] = (o[i] + k * a[i]).toFloat()
                }
            }
            return unit(o)
        }

        private class Strokes(val n: Int) {
            val cuts = ArrayList<Cut>()

            /** Puts a stroke down again on the far side wherever it runs over an edge. */
            fun put(x: Double, y: Double, reach: Double, stroke: (Double, Double) -> Unit) {
                for (dx in intArrayOf(-n, 0, n)) for (dy in intArrayOf(-n, 0, n)) {
                    if (x + dx + reach < 0 || x + dx - reach > n || y + dy + reach < 0 || y + dy - reach > n) continue
                    stroke(dx.toDouble(), dy.toDouble())
                }
            }

            fun line(alpha: Double, width: Double, vararg p: Double) {
                cuts += Cut(Shape(listOf(Shape.Line(FloatArray(p.size) { p[it].toFloat() }, false))), width.toFloat(), false, alpha.toFloat())
            }

            fun done(cutter: Cutter): FloatArray {
                val out = ByteArray(n * n)
                cutter.cut(cuts, 1f, 0, 0, n, n, out)
                return FloatArray(out.size) { (out[it].toInt() and 255) / 255f }
            }
        }

        /** The baren going round: bundles of fine arcs. */
        private fun arcs(r: PrintRandom, cutter: Cutter) = Strokes(N).apply {
            repeat(330) {
                val x = r.next() * N
                val y = r.next() * N
                val radius = 16 + r.next() * 34
                val a = r.next() * 6.3
                val l = 1 + r.next() * 1.7
                val n = (5 + r.next() * 7).toInt()
                val g = 1.6 + r.next() * 1.1
                val alpha = .10 + .16 * r.next()
                val widths = DoubleArray(n) { .5 + 1.1 * r.next() }
                put(x, y, radius + n * g) { dx, dy ->
                    for (k in 0 until n) {
                        val from = a + k * .03
                        val turn = l - k * .08
                        val p = DoubleArray(66) { i ->
                            val t = from + turn * (i / 2) / 32
                            if (i % 2 == 0) x + dx + cos(t) * (radius + k * g) else y + dy + sin(t) * (radius + k * g)
                        }
                        line(alpha * (1 - abs(k / (n - 1.0) - .5)), widths[k], *p)
                    }
                }
            }
        }.done(cutter)

        /** Long thin breaks standing in rows, many rows empty. */
        private fun breaks(r: PrintRandom, cutter: Cutter) = Strokes(1024).apply {
            repeat(74) {
                val y = r.next() * 1024
                val x0 = r.next() * 1024
                val m = (1 + r.next() * r.next() * 13).toInt()
                val spread = 60 + r.next() * 380
                repeat(m) {
                    val x = x0 + (r.next() - .5) * 2 * spread
                    val l = 2 + r.next() * r.next() * 30
                    val h = y + (r.next() - .5) * 5
                    val b = (r.next() - .5) * 1.4
                    val w = .7 + r.next() * 1.1
                    val alpha = .35 + .65 * r.next()
                    put(x, h, l + 2) { dx, dy ->
                        line(alpha, w, x - l / 2 + dx, h + dy, x + l * .1 + dx, h + b + dy, x + l / 2 + dx, h + b * .4 + dy)
                    }
                }
            }
        }.done(cutter)

        private fun pricks(r: PrintRandom, cutter: Cutter) = Strokes(N).apply {
            repeat(620) {
                val x = r.next() * N
                val y = r.next() * N
                val l = if (r.next() < .3) 1 + r.next() * 2.5 else .2
                val a = (r.next() - .5) * 1.2
                val alpha = .25 + .75 * r.next() * r.next()
                put(x, y, 4.0) { dx, dy -> line(alpha, .8 + r.next() * .8, x + dx, y + dy, x + dx + l * cos(a), y + dy + l * sin(a)) }
            }
        }.done(cutter)
    }
}

/** Adds [noise] times a weight over a whole grid. Its lattice is worked out once, not four times for every point. */
internal class Field(val w: Int, val h: Int, private val channels: Int) {
    val data = FloatArray(w * h * channels)

    fun add(channel: Int, weight: Double, fx: Double, ox: Double, fy: Double, oy: Double) {
        val i0 = floor(ox).toInt()
        val n = floor((w - 1) * fx + ox).toInt() - i0 + 2
        var upper = DoubleArray(n)
        var lower = DoubleArray(n)
        fun fill(a: DoubleArray, j: Int) {
            for (i in 0 until n) a[i] = (sin((i0 + i) * 127.1 + j * 311.7) * 43758.5453).let { it - floor(it) }
        }
        val cell = IntArray(w)
        val part = DoubleArray(w)
        for (x in 0 until w) {
            val p = x * fx + ox
            val i = floor(p)
            cell[x] = i.toInt() - i0
            part[x] = (p - i).let { it * it * (3 - 2 * it) }
        }
        var row = Int.MIN_VALUE
        for (y in 0 until h) {
            val p = y * fy + oy
            val j = floor(p).toInt()
            val v = (p - j).let { it * it * (3 - 2 * it) }
            if (j != row) {
                if (j == row + 1) upper = lower.also { lower = upper } else fill(upper, j)
                fill(lower, j + 1)
                row = j
            }
            for (x in 0 until w) {
                val i = cell[x]
                val u = part[x]
                val s = (upper[i] * (1 - u) + upper[i + 1] * u) * (1 - v) + (lower[i] * (1 - u) + lower[i + 1] * u) * v
                val at = (y * w + x) * channels + channel
                data[at] = (data[at] + (s - .5) * weight).toFloat()
            }
        }
    }
}

/** A [Wash] after the brush has dragged it. The rest happens at every pixel, in PressCpu or in PressShaders.COLOUR. */
internal class WashPlate(val wash: Wash, block: Block) {
    /** The dragged grade and the grade as it was put on, side by side. */
    val grid: FloatArray
    /** Sideways pull of every third of a row, dp. */
    val pull = FloatArray((wash.rows + 2) * 3)
    /** Sideways shift of the cut edges, every half row. */
    val steps = FloatArray(wash.rows * 2)
    /** How far the end of the wipe wavers, by row. */
    val unrest = FloatArray(wash.rows)
    val waverRows = wash.rows / 12 + 3
    /** 48 columns of 10 dp by [waverRows] of 12 dp. */
    val waver: FloatArray
    val varies: Boolean
    val top: Float
    val push: Float
    val dry: Float
    val softness = (1 - wash.streaks) * .9f

    init {
        val w = wash.columns
        val h = wash.rows
        val g = wash.load.copyOf()
        val raw = FloatArray(g.size) { 9f }
        val reach = FloatArray(h)
        val sum = DoubleArray(max(w, h) + 1)
        val count = IntArray(w + 1)
        var any = false
        for (j in 0 until h) {
            val b = j * w
            var lo = 9f
            var hi = -9f
            for (i in 0 until w) if (wash.on[b + i]) {
                lo = min(lo, g[b + i])
                hi = max(hi, g[b + i])
            }
            if (hi - lo <= .02 || wash.drag <= 1) continue
            any = true
            var inked = 0
            for (i in 0 until w) {
                if (wash.on[b + i] && g[b + i] > hi * .12) inked++
                count[i + 1] = count[i] + if (wash.on[b + i]) 1 else 0
            }
            g.copyInto(raw, b, b, b + w)
            reach[j] = min(wash.drag, inked * .30f)
            val r = max(1, (reach[j] * .5).toInt())
            repeat(2) {
                for (i in 0 until w) sum[i + 1] = sum[i] + if (wash.on[b + i]) g[b + i] else 0f
                for (i in 0 until w) {
                    val p = max(0, i - r)
                    val q = min(w, i + r + 1)
                    val c = count[q] - count[p]
                    if (c > 0) g[b + i] = ((sum[q] - sum[p]) / c).toFloat()
                }
            }
        }
        if (wash.flats > 0) {
            fun even(from: Int, n: Int, stride: Int) {
                for (i in 0 until n) sum[i + 1] = sum[i] + g[from + i * stride]
                for (i in 0 until n) {
                    val p = max(0, i - 12)
                    val q = min(n, i + 13)
                    g[from + i * stride] = ((sum[q] - sum[p]) / (q - p)).toFloat()
                }
            }
            repeat(2) {
                for (j in 0 until h) even(j * w, w, 1)
                for (i in 0 until w) even(i, h, w)
            }
        }
        varies = any
        top = max(0f, g.max())
        dry = .34f * (top / .7f).coerceIn(.3f, 1f)
        push = .036f * (top / .6f).coerceIn(.4f, 1f) * (.25f + .75f * wash.streaks)
        val sd = block.shift.toDouble()
        if (any) for (i in pull.indices) {
            val v = i / 3.0
            val k = v.toInt()
            val l = reach[min(h - 1, k)].toDouble()
            val m = l + (reach[min(h - 1, k + 1)] - l) * (v - k)
            pull[i] = (m * smoothstep(10.0, 46.0, l) * 1.15 *
                ((noise(v * .10 + sd, 1.0) - .5) * 1.3 + (noise(v * .30 + sd, 5.0) - .5) * .5 + (noise(v * .9 + sd, 9.0) - .5) * .20)).toFloat()
        }
        if (wash.flats > 0) for (i in steps.indices) {
            val v = i / 2.0
            steps[i] = ((smoothstep(.25, .75, noise(v * .062 + sd, 3.0) + (noise(v * .21 + sd, 8.0) - .5) * .30) - .5) * 38).toFloat()
        }
        for (j in 0 until h) unrest[j] = if (any && reach[j] > 0) (.25 + .75 * smoothstep(8.0, 44.0, reach[j].toDouble())).toFloat() else 1f
        waver = Field(48, waverRows, 1).apply {
            add(0, 7.0, .16, sd, .22, 0.0)
            add(0, 2.6, .5, 0.0, .5, sd)
        }.data
        grid = FloatArray(g.size * 2) { if (it % 2 == 0) g[it / 2] else raw[it / 2] }
    }
}

/** Everything about a sheet that is worked out once, before any pixel, and used by both ways of printing. */
internal class Plates(val sheet: Sheet) {
    val keys = sheet.blocks.indices.filter { sheet.blocks[it].isKey }
    val colours = sheet.blocks.indices.filter { !sheet.blocks[it].isKey }
    val washes: Map<Wash, WashPlate> = sheet.steps.filterIsInstance<Step.Print>()
        .mapNotNull { s -> s.wash?.let { it to WashPlate(it, sheet.blocks[s.block]) } }.toMap()

    /** Unsteadiness of the hand, one point per dp: x and y. */
    val knife = Field(sheet.width + 8, sheet.height + 8, 2).apply {
        for (k in 0..1) {
            add(k, 1.5, .10, k * 31.0, .10, 0.0)
            add(k, .5, .29, 0.0, .29, k * 53.0)
        }
    }

    /** One point per 8 dp: how the pad leaned on a block, and how its rows waver. */
    val leans: Map<Int, Field> = colours.associateWith { at ->
        val b = sheet.blocks[at]
        val m = checkNotNull(b.plank).uneven.toDouble()
        val s = b.shift.toDouble()
        val seed = sheet.seed.toDouble()
        coarse().apply {
            add(0, m * 1.5, .13, s, .17, 0.0)
            add(0, m * .9, .34, 0.0, .40, s)
            add(0, m * .5, .03, s, .42, 0.0)
            // How the sheet took the ink, the same for every block.
            add(0, .10, .09, seed * 3, .075, 0.0)
            add(0, .045, .30, 0.0, .26, seed)
            add(1, 3.2, .14, 0.0, .2, s)
        }
    }

    /** One point per 5 dp: where the pad left the key block short of ink. */
    val dry: Map<Int, Field> = keys.associateWith { at ->
        val s = sheet.blocks[at].shift.toDouble()
        Field(ceil(sheet.width / 5.0).toInt() + 3, ceil(sheet.height / 5.0).toInt() + 3, 1).apply {
            data.fill(.5f) // the three weights below add up to 1, and add() takes half of each away
            add(0, .50, .085, s, .10, 0.0)
            add(0, .34, .26, 0.0, .30, s)
            add(0, .16, .62, s, .7, 0.0)
        }
    }

    /** One point per 8 dp: lightness and warmth of the paper. */
    val tone: Field
    val paper: FloatArray
    /** A few long fibres in the sheet. */
    val hairs: List<Cut>

    init {
        val r = PrintRandom(sheet.seed * 61 + 3)
        hairs = List(30) { i ->
            var x = r.next() * sheet.width
            var y = r.next() * sheet.height
            var a = r.next() * 7
            val long = i < 7
            val l = if (long) 12 + r.next() * 22 else 2 + r.next() * r.next() * 11
            val alpha = if (long) .35 + .3 * r.next() else .2 + .45 * r.next()
            val width = if (long) .18 + .12 * r.next() else .14 + .16 * r.next()
            val bend = (r.next() - .5) * 1.4
            val p = FloatArray(18)
            for (k in 0..8) {
                p[k * 2] = x.toFloat()
                p[k * 2 + 1] = y.toFloat()
                if (k == 8) break
                x += cos(a) * l / 8
                y += sin(a) * l / 8
                a += bend / 3 + (r.next() - .5) * .3
            }
            Cut(Shape(listOf(Shape.Line(p, false))), width.toFloat(), false, alpha.toFloat())
        }
        val q = PrintRandom(sheet.seed * 29 + 11)
        repeat(4) { q.next() }
        val warm = 1 + (q.next() - .6) * .055
        val green = 1 + (q.next() - .5) * .010
        paper = Ink.Paper.rgb().let { floatArrayOf(it[0].toFloat(), (it[1] * green).toFloat(), (it[2] * warm).toFloat()) }
        val turn = r.next() * 6.28
        val seed = sheet.seed.toDouble()
        tone = coarse().apply {
            for (y in 0 until h) for (x in 0 until w) data[(y * w + x) * 2] = (cos(turn) * .016 * (x / 26.0 - 1) + sin(turn) * .016 * (y / 56.0 - 1)).toFloat()
            add(0, .095, .055, seed, .05, 0.0)
            add(0, .040, .15, 0.0, .13, seed)
            add(0, .012, .5, seed, .45, 0.0)
            add(1, .060, .045, 0.0, .04, seed * 5)
            add(1, .016, .2, seed, .17, 0.0)
        }
    }

    private fun coarse() = Field(ceil(sheet.width / 8.0).toInt() + 3, ceil(sheet.height / 8.0).toInt() + 3, 2)

    companion object {
        fun radians(degrees: Float) = degrees * PI / 180
    }
}
