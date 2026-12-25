package zone.disinfo.wx.sheet.press

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Where every cut stands at the marked moment: CUT_V and LEAF_V of [SheetShaders] with t = tb = TM, where all that is written as "now less then" is nought. */
internal class CutsAtRest(private val cuts: SheetCuts, private val wind: SheetWind, /** Units to a dot: so wide is a soft rim. */ private val dot: Float) {
    private val hang = cuts.head.hang
    private val pose = wind.poseAt(SheetWind.TM)
    private val hasFirst = 0 in wind.near(SheetWind.TM)

    /* Of every corner: its place, how much of a dot it covers there, and how far it has moved. */
    val x = FloatArray(cuts.cornerCount)
    val y = FloatArray(x.size)
    val cover = FloatArray(x.size)
    val movedX = FloatArray(x.size)
    val movedY = FloatArray(x.size)

    /* The place that was reckoned last. */
    private var px = 0f
    private var py = 0f

    init {
        val c = cuts.corners.duplicate().order(cuts.corners.order())
        val r = cuts.rims.duplicate()
        for (i in x.indices) {
            val ax = c.getShort(i * 8) / 32f
            val ay = c.getShort(i * 8 + 2) / 32f
            val h = c.getShort(i * 8 + 4).toInt() and 65535
            val s = (c.get(i * 8 + 6).toInt() and 255) / 255f
            place(h, ax, ay, s)
            var qx = px
            var qy = py
            movedX[i] = qx - ax
            movedY[i] = qy - ay
            var k = if (h == SheetCuts.STILL) s else 1f
            val nx = r.get(i * 4) / 127f
            val ny = r.get(i * 4 + 1) / 127f
            if (nx * nx + ny * ny > .1f) {
                place(h, ax + nx * .2f, ay + ny * .2f, s)
                val ux = px - qx
                val uy = py - qy
                val l = hypot(ux, uy)
                if (l > 1e-4f && l < 9) {
                    // How far to the middle of the cut, and whether this is its inner ring.
                    val wide = r.get(i * 4 + 2) / 127f * 8
                    val e = .5f * dot
                    val isInner = r.get(i * 4 + 3) > 63
                    val by = if (isInner) -min(e, wide) else e
                    qx += ux / l * by
                    qy += uy / l * by
                    k = if (isInner) min(1f, (wide + e) / dot) else 0f
                }
            }
            x[i] = qx
            y[i] = qy
            cover[i] = k
        }
    }

    fun ink(corner: Int): Int = cuts.corners.get(corner * 8 + 7).toInt() and 255

    /** Its six corners, and the six of its rim: [LEAF] makes triangles of them. */
    val leafX = FloatArray(12)
    val leafY = FloatArray(12)

    /** Puts leaf [i] into [leafX] and [leafY]; says in which ink. */
    fun leaf(i: Int): Int {
        val l = cuts.leaves
        val o = i * 8
        val cx = l[o]
        val cy = l[o + 1]
        val h = l[o + 6].toInt()
        val id = floor(cx * 32 + .5f).toInt() * 31 + floor(cy * 32 + .5f).toInt()
        val r = Chance.hc(id, 5, 1)
        val r2 = Chance.hc(id, 5, 2)
        val w = max(wind.marked(cx.toDouble(), .52), wind.markedSlow(cx.toDouble(), .52 + back(h, cx)))
        // The pale ones of the print turn under a whole wind, the dark ones above.
        val at = if (l[o + 7] > .5f) (if (r < .3) 0.0 else .55 + .44 * r) else 1.01 + .85 * r * r + .25 * r2
        val c = cos(l[o + 2]) * l[o + 3]
        val s = sin(l[o + 2]) * l[o + 3]
        val far = l[o + 4]
        place(h, cx, cy, far)
        val zx = px
        val zy = py
        for (j in 0..5) {
            place(h, cx + SHAPE[j * 2] * c - SHAPE[j * 2 + 1] * s, cy + SHAPE[j * 2] * s + SHAPE[j * 2 + 1] * c, far)
            val n = max(hypot(px - zx, py - zy), 1e-4f)
            val ox = (px - zx) / n * .5f * dot
            val oy = (py - zy) / n * .5f * dot
            leafX[j] = px - ox
            leafY[j] = py - oy
            leafX[j + 6] = px + ox
            leafY[j + 6] = py + oy
        }
        return checkNotNull(cuts.head.leaf).let { if (w > at) it.second else it.first }
    }

    private fun back(h: Int, x: Float): Double = .25 + 1.5 * Chance.hc(h, 7, 2).let { it * it } + x * .0022

    private fun gone() {
        px = -99f
        py = -99f
    }

    /** `place`, with its answer in [px] and [py]. */
    private fun place(hanger: Int, x: Float, y: Float, s0: Float) {
        px = x
        py = y
        if (hanger == SheetCuts.STILL) return
        var h = hanger
        var s = s0
        val a = hang[h]
        val po = a[9].toInt()
        if (po > 0 && po - 1 != pose) return gone()
        when (a[0].toInt()) {
            // Eyes, drops, flakes, and what creeps: at the marked moment they are where they were cut.
            7, 8, 10, 12, 14 -> return
            // Torn off by the first gust.
            9 -> return if (hasFirst) Unit else gone()
            // A lump that has fallen too far already is gone.
            13 -> return if (a[3] >= .5f && a[2] > 546 - a[2] * .02f) gone() else Unit
            11 -> {
                val r = Chance.hc(h, 3, 4)
                px += ((3 + 9 * r) * (wind.markedSlow(a[1].toDouble(), .1 + .5 * r) - 1)).toFloat()
                return
            }
        }
        repeat(4) {
            swing(h, s)
            val q = hang[h]
            if (q[5] < 0) return
            h = q[5].toInt()
            s = q[6]
        }
    }

    /** `swing`: turns [px], [py] about the root of the hanger, its end more than its root. */
    private fun swing(h: Int, s: Float) {
        val q = hang[h]
        val x = q[1].toDouble()
        val middle = x + q[3] * .5
        val angle = when (q[0].toInt()) {
            1 -> q[4] * s.toDouble().pow(1.25) * .40 * (wind.marked(x, 0.0) - 1)
            2 -> q[4] * s * s * .055 * wind.dir * (wind.marked(middle, .3) - 1)
            3 -> {
                val w = max(wind.marked(middle, .40), wind.markedSlow(middle, .40 + back(h, middle.toFloat())))
                val r2 = Chance.hc(h, 7, 2)
                q[4] * s.toDouble().pow(1.2) * ((if (q[7] != 0f) q[7].toDouble() else 1.05 * Chance.hc(h, 7, 4) - .58) * (w - 1) + if (Chance.hc(h, 7, 1) < .3) .09 * max(0.0, 1 - w) * sin(3.4 * SheetWind.TM + r2 * 6) else 0.0)
            }
            4 -> q[7] * s * (wind.marked(middle, .14 + .30 * s) - 1)
            5 -> {
                val w = wind.marked(200.0, .15) - 1
                val far = sin(3.14159 * s) * w
                px += (1.6 * far).toFloat()
                py -= (1.9 * far).toFloat()
                return
            }
            6 -> s * .034 * (wind.marked(x, .3) - 1)
            else -> return
        }
        val c = cos(angle).toFloat()
        val n = sin(angle).toFloat()
        val dx = px - q[1]
        val dy = py - q[2]
        px = q[1] + dx * c - dy * n
        py = q[2] + dx * n + dy * c
    }

    companion object {
        private val SHAPE = floatArrayOf(-.75f, .05f, -.35f, -.55f, .35f, -.40f, 1.35f, .05f, .3f, .46f, -.4f, .50f)
        /** Four triangles, and round them twelve in which the ink runs out. */
        val LEAF = IntArray(48).also { o ->
            var n = 0
            for (f in 0..3) for (i in intArrayOf(0, f + 1, f + 2)) o[n++] = i
            for (e in 0..5) ((e + 1) % 6).let { f -> for (i in intArrayOf(e, f, e + 6, f, f + 6, e + 6)) o[n++] = i }
        }
    }
}

/** What an ink of the cuts does to a dot of the picture: CUT_F of [SheetShaders], with its way of laying it on. The answer stands in [red], [green], [blue]. */
internal class CutInk(private val head: SheetCuts.Head, private val land: SheetLand, takes: Pair<Dots, FloatArray>?, tone: Dots?, private val nk: FloatArray, private val night: Float) {
    var mode = SheetCuts.Mode.Solid
        private set
    /** Number of the ink. */
    var k = 0
    var red = 0f
        private set
    var green = 0f
        private set
    var blue = 0f
        private set

    private var isTop = false
    private var isBehind = false
    private val takesAt = takes?.second
    private val takesIn = takes?.first?.let { SheetFile.Soft(it) to it }
    private val toneIn = tone?.let { SheetFile.Soft(it) to it }
    private val four = FloatArray(4)
    private val tiles = SheetGrain.tiles
    private val under = FloatArray(3)
    private val load = FloatArray(3)

    fun begin(d: SheetCuts.Draw) {
        mode = d.mode
        isTop = d.isTop
        isBehind = d.isBehind
    }

    private fun un8(tile: Int, x: Float, y: Float): Float =
        ((tiles[tile][(floor(y).toInt() and 511) * SheetGrain.SIDE + (floor(x).toInt() and 511)].toInt() and 255) / 255f - .50196f) * 8

    /** How much ink the ground takes there. */
    private fun take(x: Float, y: Float): Float {
        val at = takesAt ?: return 0f
        val u = (x - at[0]) / at[2]
        val v = (y - at[1]) / at[3]
        if (u !in 0f..1f || v !in 0f..1f) return 0f
        val (soft, d) = checkNotNull(takesIn)
        soft.at(u * d.width, v * d.height, four)
        return four[0] / 255
    }

    /** At [x], [y] of the land, [cover] of a dot, over a dot of [r], [g], [b]. False: nothing is printed there. */
    fun print(x: Float, y: Float, cover: Float, r: Float, g: Float, b: Float): Boolean {
        val ink = head.inks[k].first
        when (mode) {
            SheetCuts.Mode.Wet, SheetCuts.Mode.Water -> {
                val l = take(x, y) * if (mode == SheetCuts.Mode.Water) ink[3] else (.74 + .16 * ss(-10.0, 60.0, -34 + (y - 546) * 1.16 - x)).toFloat()
                return through(ink, l, cover, r, g, b)
            }
            // The foot of a gust on the water is no sheet of the still picture; the press prints it.
            SheetCuts.Mode.Ripples, SheetCuts.Mode.Edge -> return false
            else -> Unit
        }
        val grain = head.inks[k].second
        val u = x * 3
        val v = y * 3
        var a = ink[3] * (1 - grain[0] * un8(0, v + 7, u + 31) - grain[1] * un8(1, u + k * 37, v + 11) - grain[2] * un8(2, u + 5, v + k * 53))
        val sx = ((x + 8) / 16).coerceIn(0f, 38.99f)
        val slope = head.slope[sx.toInt()].let { it + (head.slope[sx.toInt() + 1] - it) * (sx - floor(sx)) }
        if (isBehind && y > slope) return false
        if (mode == SheetCuts.Mode.Over) return through(ink, a * (1 - .85f * ss(715.0, 745.0, y.toDouble()).toFloat()), cover, r, g, b)
        if (a > .85f) a = .85f + .3f * (1 - exp((.85f - a) / .3f))
        val onSlope = if (isTop || isBehind || y < slope + 8) 0f else .95f * ss(-10.0, 34.0, (y - slope).toDouble()).toFloat()
        val f = head.foot
        val atFoot = 1.05f * ss(f[0].toDouble(), f[1].toDouble(), y.toDouble()).toFloat()
        val lower = .62f * ss(f[2].toDouble(), f[3].toDouble(), y.toDouble()).toFloat()
        for (c in 0..2) {
            under[c] = onSlope * head.slopeWash[c] + atFoot * head.footWash[c] + lower * head.pull[c]
            load[c] = ink[c] * a
        }
        val un = light(under)
        var cap = 1.07f
        val isBlack = grain[0] < .013f
        if (isBlack) {
            // Black over colour is one step darker.
            for (c in 0..2) load[c] += under[c] * .26f
            val by = 1 + .48f * min(.6f, un) / max(.3f, light(load))
            for (c in 0..2) load[c] *= by
            cap += .11f * min(.7f, un)
        } else for (c in 0..2) load[c] += under[c]
        val d = light(load)
        if (d > cap) ((cap + .215f * (1 - exp((cap - d) / .215f)) + .03f * (d - cap)) / d).let { for (c in 0..2) load[c] *= it }
        if (isBlack) for (c in 0..2) load[c] *= 1 + head.low * min(1f, un)
        val tone = toneIn
        if (tone == null) four.fill(128f) else tone.first.at(turned(x / land.width) * tone.second.width, turned(y / land.height) * tone.second.height, four)
        // What lies under an ink shows through it a little: black over leaves is darker than black over paper.
        val shows = 1 - cover * (1 - grain[3])
        fun one(c: Int, behind: Float): Float {
            val paper = head.paper[c] / 255 * (1 + (four[c] / 255 - .50196f) * .4f)
            val ground = paper * exp(-load[c])
            val dark = if (night <= 0) 1f else 1 + (max(ground, .02f).pow(nk[3] - 1) * nk[c] - 1) * night
            return max(ground - grain[3] * paper * exp(-under[c]), 0f) * dark * cover + behind * shows
        }
        red = one(0, r)
        green = one(1, g)
        blue = one(2, b)
        return true
    }

    /** An ink that lets what lies under it through. */
    private fun through(ink: FloatArray, l: Float, cover: Float, r: Float, g: Float, b: Float): Boolean {
        red = r * (1 + (exp(-ink[0] * l) - 1) * cover)
        green = g * (1 + (exp(-ink[1] * l) - 1) * cover)
        blue = b * (1 + (exp(-ink[2] * l) - 1) * cover)
        return true
    }

    private fun light(v: FloatArray) = v[0] * .3f + v[1] * .55f + v[2] * .15f

    private fun turned(u: Float): Float = (abs(u) % 2).let { if (it > 1) 2 - it else it }
}

/** Fills triangles dot by dot, by the chip's own rule: a dot belongs to the one in which its middle lies, and two that touch never both have it. */
internal class Raster(private val width: Int, private val height: Int) {
    interface Dot {
        /** [cover], [u] and [v] as they lie between the three corners. */
        fun at(x: Int, y: Int, cover: Float, u: Float, v: Float)
    }

    private val x = FloatArray(3)
    private val y = FloatArray(3)
    private val c = FloatArray(3)
    private val u = FloatArray(3)
    private val v = FloatArray(3)

    /** One of the three, in dots. */
    fun corner(i: Int, x: Float, y: Float, cover: Float, u: Float, v: Float) {
        this.x[i] = x
        this.y[i] = y
        c[i] = cover
        this.u[i] = u
        this.v[i] = v
    }

    fun print(dot: Dot) {
        val area = (x[1] - x[0]) * (y[2] - y[0]) - (y[1] - y[0]) * (x[2] - x[0])
        if (area == 0f || !area.isFinite()) return
        // Both ways round are printed; q is the second corner of the one that goes round to the right.
        val p = if (area > 0) 1 else 2
        val q = 3 - p
        val by = 1 / abs(area)
        val left = max(0, ceil(min(x[0], min(x[1], x[2])) - .5f).toInt())
        val right = min(width - 1, floor(max(x[0], max(x[1], x[2])) - .5f).toInt())
        val top = max(0, ceil(min(y[0], min(y[1], y[2])) - .5f).toInt())
        val bottom = min(height - 1, floor(max(y[0], max(y[1], y[2])) - .5f).toInt())
        for (j in top..bottom) for (i in left..right) {
            val a = edge(p, q, i + .5f, j + .5f)
            if (a < 0) continue
            val b = edge(q, 0, i + .5f, j + .5f)
            if (b < 0) continue
            val e = edge(0, p, i + .5f, j + .5f)
            if (e < 0) continue
            val ka = a * by
            val kb = b * by
            val ke = e * by
            dot.at(i, j, c[0] * ka + c[p] * kb + c[q] * ke, u[0] * ka + u[p] * kb + u[q] * ke, v[0] * ka + v[p] * kb + v[q] * ke)
        }
    }

    /** Twice the area between an edge and a dot; below 0 outside, and also on an edge that belongs to the neighbour. */
    private fun edge(a: Int, b: Int, px: Float, py: Float): Float {
        val dx = x[b] - x[a]
        val dy = y[b] - y[a]
        val s = dx * (py - y[a]) - dy * (px - x[a])
        if (s != 0f) return s
        return if (dy < 0 || dy == 0f && dx > 0) 0f else -1f
    }
}
