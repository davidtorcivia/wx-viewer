package zone.disinfo.wx.sheet.press

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import zone.disinfo.wx.city.press.Grey
import zone.disinfo.wx.city.press.Pixels
import zone.disinfo.wx.print.inBands

/**
 * One finished picture without a chip: what [SheetPress] prints at the marked moment, step for step the same reckoning, but nothing falls in it. It stands on the page until the press is ready, on a phone whose chip cannot
 * print, and in small on the wall of days. For a worker: it reads the plates of its hour.
 */
internal class SheetStill(private val file: SheetFile, private val m: SheetMix) {
    private val land = file.table
    private val place = m.place
    private var w = 0
    private var h = 0
    private var out = IntArray(0)
    private lateinit var steps: ByteArray
    private var stepsWide = 0
    private var stepsHigh = 0
    /** Units to a dot. */
    private var ux = 0f
    private var uy = 0f

    /** A picture as bytes, read as the chip reads it: softly, and beyond its edge turned over. */
    private class Wood(d: Dots) {
        val w = d.width
        val h = d.height
        private val b = ByteArray(w * h * 4).also { d.bytes.duplicate().get(it) }

        /** u and v from 0 to 1 over the picture. [out] gets red, green, blue, alpha, 0..1. */
        fun at(u: Float, v: Float, out: FloatArray, from: Int = 0) {
            val x = (turned(u) * w - .5f).coerceIn(0f, w - 1f)
            val y = (turned(v) * h - .5f).coerceIn(0f, h - 1f)
            val i = x.toInt()
            val j = y.toInt()
            val p = x - i
            val q = y - j
            val o = (j * w + i) * 4
            val r = if (i + 1 < w) 4 else 0
            val s = if (j + 1 < h) w * 4 else 0
            for (c in 0..3) {
                val above = (b[o + c].toInt() and 255) * (1 - p) + (b[o + r + c].toInt() and 255) * p
                val below = (b[o + s + c].toInt() and 255) * (1 - p) + (b[o + s + r + c].toInt() and 255) * p
                out[from + c] = (above + (below - above) * q) * (1 / 255f)
            }
        }

        private fun turned(u: Float): Float {
            val a = abs(u) % 2
            return if (a > 1) 2 - a else a
        }
    }

    /** A light with its night, by a table: to raise each dot to a power would take longer than everything else. */
    private class Inked(val wood: Wood, val share: Float, private val night: Float, nk: FloatArray, private val wash: FloatArray?) {
        private val dark = if (night <= 0) null else Array(3) { c -> FloatArray(STEPS + 1) { ((it / STEPS.toDouble()).pow(nk[3].toDouble()) * nk[c]).toFloat() } }

        /** `nite`: c by night, where g is a lamp. */
        fun at(u: Float, v: Float, g: Float, out: FloatArray) {
            wood.at(u, v, out)
            if (wash != null) {
                val grey = out[0] * .299f + out[1] * .587f + out[2] * .114f
                for (c in 0..2) out[c] += (grey * wash[c] - out[c]) * wash[3]
            }
            val d = dark ?: return
            for (c in 0..2) {
                val x = out[c]
                // A wash may make a light dot a little lighter than white.
                val n = d[c][(x * STEPS + .5f).toInt().coerceIn(0, STEPS)]
                out[c] = x + (n + (min(1f, x * LAMP[c]) - n) * g - x) * night
            }
        }

        private companion object {
            const val STEPS = 1024
            val LAMP = floatArrayOf(1.08f, 1f, .86f)
        }
    }

    fun print(width: Int, height: Int): Pixels {
        w = width
        h = height
        ux = place.width / w
        uy = place.height / h
        out = IntArray(w * h)
        val map = m.steps?.let { file.grey(it) } ?: Grey(1, 1, ByteArray(1))
        steps = map.bytes
        stepsWide = map.width
        stepsHigh = map.height
        ground()
        shadows()
        heaven()
        if (m.robe != null) company(0)
        company(1)
        m.cuts?.let { light -> light.cuts(m.isTall)?.let { cuts(light, file.cuts(it)) } }
        company(2)
        company(3)
        return Pixels(w, h, out)
    }

    private fun x(i: Int) = place.left + (i + .5f) * ux
    private fun y(j: Int) = place.top + (j + .5f) * uy

    /** The map of steps as it stands there, 0 to 255; a picture is three times as deep. */
    private fun step(x: Float, y: Float): Int =
        steps[(y / land.height * stepsHigh).toInt().coerceIn(0, stepsHigh - 1) * stepsWide + (x / land.width * stepsWide).toInt().coerceIn(0, stepsWide - 1)].toInt() and 255

    /** [SheetMix.side], but quick where the edge is far away. */
    private fun side(x: Float, y: Float, step: Float): Float {
        val fr = m.fr
        if (fr[2] < .5f) return 0f
        if (step <= 2.5f) {
            val e = (fr[0] + fr[3] * (y - 380) - x) * fr[1]
            if (e > FAR + 140) return if (fr[2] > 1.5f) 0f else 1f
            if (e < -FAR) return if (fr[2] > 1.5f) 1f else 0f
        }
        return m.side(x.toDouble(), y.toDouble(), step.toDouble()).toFloat()
    }

    private fun put(at: Int, r: Float, g: Float, b: Float) {
        out[at] = 255 shl 24 or (byte(r) shl 16) or (byte(g) shl 8) or byte(b)
    }

    private fun byte(v: Float) = (v * 255 + .5f).toInt().coerceIn(0, 255)

    /* ------------------------------------------------------------ the land: MIX_F */

    private fun ground() {
        // No more dots than are wanted: a small picture for the wall of days must not unpack the large ones.
        val fine = file.size(m.weights[0].light.plate).toFloat() / (land.width * land.height) * ux * uy
        val shrink = if (fine >= 12) 4 else if (fine >= 3) 2 else 1
        val woods = HashMap<Int, Wood>()
        fun wood(part: Int) = woods.getOrPut(part) { Wood(file.plate(part, m.isTall, shrink)) }
        val lights = m.weights.map { Inked(wood(it.light.plate), it.share.toFloat(), it.night.toFloat(), SheetMix.nk(it.light), it.light.wash) }
        val first = m.weights[0]
        val open = m.open?.let { Inked(wood(it), 1f, first.night.toFloat(), SheetMix.nk(first.light), first.light.wash) }
        val front = m.front?.let { Inked(wood(it.light.plate), 1f, it.night.toFloat(), SheetMix.nk(it.light), it.light.wash) }
        val bare = m.front?.let { f -> m.pair?.let { Inked(wood(it.second), 1f, f.night.toFloat(), SheetMix.nk(f.light), f.light.wash) } }
        val dark = m.weights.any { it.night > 0 } || (m.front?.night ?: 0.0) > 0
        val glow = if (dark) m.glow?.let { Wood(file.dots(it)) } else null
        val og = m.og.toFloat()
        // Each row stands for itself, so all cores print.
        inBands(h) { from, to ->
            val c = FloatArray(4)
            val d = FloatArray(4)
            for (j in from until to) {
                val y = y(j)
                val v = SheetMix.fold(y) / land.height
                for (i in 0 until w) {
                    val x = x(i)
                    val u = x / land.width
                    val g = if (glow == null) 0f else { glow.at(u, v, d); d[0] }
                    val depth = step(x, y)
                    if (bare != null && depth >= NEAREST) {
                        // Two lands with a different tree each: 0 both trees stand here, 1 only the old one, 2 only the new one, 3 a narrow ring round both. No tree shows before its time or after it.
                        val who = (255 - depth) / 3
                        val e = side(x, y, 2f - (255 - depth - 3 * who))
                        if (m.stage == 2) {
                            checkNotNull(front).at(u, v, g, c)
                            if (e < 1 && (who == 1 || who == 3)) {
                                checkNotNull(open).at(u, v, g, d)
                                for (k in 0..2) c[k] = d[k] + (c[k] - d[k]) * e
                            }
                        } else {
                            c.fill(0f)
                            for (l in lights) {
                                l.at(u, v, g, d)
                                for (k in 0..2) c[k] += l.share * d[k]
                            }
                            if (e > 0 && who >= 2) {
                                bare.at(u, v, g, d)
                                for (k in 0..2) c[k] += (d[k] - c[k]) * e
                            }
                        }
                        put(j * w + i, c[0], c[1], c[2])
                        continue
                    }
                    var s = 0f
                    var gone = false
                    if (front != null) {
                        // Where the still tree stood and it has turned one sees the land behind it, at the depth of that.
                        gone = depth >= NEAREST && m.stage > 0
                        s = side(x, y, if (gone) (depth - 253).coerceIn(0, 2).toFloat() else depth / 85f)
                    }
                    c[0] = 0f
                    c[1] = 0f
                    c[2] = 0f
                    if (gone && open != null) open.at(u, v, g, c)
                    else if (gone) s = 1f
                    else if (s < 1) {
                        for (l in lights) {
                            l.at(u, v, g, d)
                            for (k in 0..2) c[k] += l.share * d[k]
                        }
                        if (og > 0 && depth < NEAREST) {
                            checkNotNull(open).at(u, v, g, d)
                            for (k in 0..2) c[k] += (d[k] - c[k]) * og
                        }
                    }
                    if (s > 0) {
                        checkNotNull(front).at(u, v, g, d)
                        for (k in 0..2) c[k] += (d[k] - c[k]) * s
                    }
                    put(j * w + i, c[0], c[1], c[2])
                }
            }
        }
    }

    /* ------------------------------------------------------------ what is laid on it: LAY_F */

    private inline fun over(at: FloatArray, lean: Float = 0f, dot: (index: Int, x: Float, y: Float) -> Unit) {
        val left = floor((at[0] - lean - place.left) / ux).toInt().coerceIn(0, w)
        val right = ceil((at[0] + at[2] + lean - place.left) / ux).toInt().coerceIn(0, w)
        val top = floor((at[1] - place.top) / uy).toInt().coerceIn(0, h)
        val bottom = ceil((at[1] + at[3] - place.top) / uy).toInt().coerceIn(0, h)
        for (j in top until bottom) for (i in left until right) dot(j * w + i, x(i), y(j))
    }

    /** [ink] multiplies where the mask is, as far as step [upTo]. */
    private fun shade(sheet: Laid, strength: Float, ink: FloatArray, upTo: Int, shear: FloatArray?) {
        val wood = Wood(file.dots(sheet.part))
        val at = sheet.at
        val c = FloatArray(4)
        val lean = if (shear == null) 0f else abs(shear[1]) * max(abs(at[1] - shear[0]), abs(at[1] + at[3] - shear[0]))
        over(at, lean) { i, x, y ->
            val u = (x - at[0] - if (shear == null) 0f else (y - shear[0]) * shear[1]) / at[2]
            val v = (y - at[1]) / at[3]
            val depth = step(x, y) / 85f
            if (u in 0f..1f && v in 0f..1f && depth <= upTo + .5f) {
                wood.at(u, v, c)
                val k = c[0] * strength * (1 - side(x, y, depth))
                if (k > 0) put(i, red(i) * (1 + (ink[0] - 1) * k), green(i) * (1 + (ink[1] - 1) * k), blue(i) * (1 + (ink[2] - 1) * k))
            }
        }
    }

    private fun red(i: Int) = (out[i] shr 16 and 255) / 255f
    private fun green(i: Int) = (out[i] shr 8 and 255) / 255f
    private fun blue(i: Int) = (out[i] and 255) / 255f

    /** [a] of an ink over what lies there; the ink is multiplied by it already. */
    private fun cover(i: Int, r: Float, g: Float, b: Float, a: Float) = put(i, r + red(i) * (1 - a), g + green(i) * (1 - a), b + blue(i) * (1 - a))

    private val there by lazy { m.wants().values.associateBy { it.id } }

    private fun shadows() {
        for ((s, k) in m.shadows { it in there }) shade(s.sheet, k.toFloat(), s.ink, 9, m.shear(s))
        // The yard stays wet after the rain: so much ink as the ground takes.
        if (m.hour.wet > .01) (land.wet ?: land.cutLight?.takes(m.isTall))?.let { shade(it, min(1.0, m.hour.wet).toFloat(), land.wetInk, 2, null) }
    }

    private fun company(step: Int) {
        // What moves stands as it does at the marked moment.
        for (c in m.robe?.let { land.company + it.company } ?: land.company) {
            if (c.step != step || c.id !in there) continue
            val sheet = (if (c.turns != null) c.turns.at(0) else c.sheet) ?: continue
            val at = sheet.at
            val wood = Wood(file.dots(sheet.part))
            val d = FloatArray(4)
            val lit = m.lit(c, sheet)
            val ink = if (c.ownInk) ONE else lit.tint
            val night = if (c.ownInk) 0f else lit.night.toFloat()
            val grow = c.grows?.let { min(1.0, it.of(m.hour)).toFloat() }
            val upTo = if (c.isOver) 9f else step + .5f
            over(at) { i, x, y ->
                val u = (x - at[0]) / at[2]
                val v = (y - at[1]) / at[3]
                if (u in 0f..1f && v in 0f..1f && step(x, y) / 85f <= upTo) {
                    wood.at(u, v, d)
                    val a = if (grow == null) d[3] else if (d[3] < .02f) 0f else ss(-.05, .05, d[3] - 1.0 + grow).toFloat()
                    if (a > 0) {
                        for (e in 0..2) d[e] *= ink[e]
                        if (night > 0) for (e in 0..2) d[e] *= dark(d[e], lit.nk, e, night)
                        cover(i, d[0] * a, d[1] * a, d[2] * a, a)
                    }
                }
            }
        }
    }

    /** `dark`: by how much a colour is multiplied at night. */
    private fun dark(c: Float, nk: FloatArray, e: Int, night: Float) = 1 + (max(c, .02f).pow(nk[3] - 1) * nk[e] - 1) * night

    /* ------------------------------------------------------------ sun, moon and stars: BODY_F */

    private fun heaven() {
        val sky = land.heaven
        sky.stars?.let { s ->
            val k = m.stars.toFloat()
            if (k < FAINT) return@let
            val clock = m.hour.clock
            val turn = (-(if (clock > 12) clock - 24 else clock) * .2618).toFloat()
            for (i in 0 until s.count * 4) {
                val qx = 700 * (Chance.hc(i, 1, 61).toFloat() - .5f)
                val qy = 900 * (Chance.hc(i, 2, 61).toFloat() - .5f)
                val x = 206 + qx * cos(turn) - qy * sin(turn)
                val y = 120 + qx * sin(turn) + qy * cos(turn)
                if (y < s.top || y > s.bottom || m.boxes().any { b -> hypot(max(max(b[0] - x, x - b[2]), 0f), max(max(b[1] - y, y - b[3]), 0f)) < 24 }) continue
                val z = Chance.hc(i, 3, 61)
                body(x, y, if (z < .62) .42f else if (z < .90) .68f else 1.05f, .7f, null, s.ink, k * (.45f + .55f * Chance.hc(i, 4, 61).toFloat()))
            }
        }
        m.sun?.let { s ->
            val b = checkNotNull(sky.sun)
            body(s.x.toFloat(), s.y.toFloat(), b.radius, b.radius, null, b.ink, s.strength.toFloat())
            water(sky.sunPath, s.onWater)
        }
        m.moon?.let { s ->
            val b = checkNotNull(sky.moon)
            body(s.x.toFloat(), s.y.toFloat(), b.radius, b.radius, m.hour.moon!!.lit, b.ink, s.strength.toFloat())
            water(sky.path, s.onWater)
        }
    }

    private fun water(path: LightPath?, strength: Double) {
        if (path == null || strength < FAINT) return
        val wood = Wood(file.dots(path.sheet.part))
        val at = path.sheet.at
        val d = FloatArray(4)
        over(at) { i, x, y ->
            val u = (x - at[0]) / at[2]
            val v = (y - at[1]) / at[3]
            if (u in 0f..1f && v in 0f..1f) {
                wood.at(u, v, d)
                val k = d[0] * strength.toFloat() * (1 - if (m.hidesHeaven) side(x, y, step(x, y) / 85f) else 0f)
                cover(i, path.ink[0] * k, path.ink[1] * k, path.ink[2] * k, k)
            }
        }
    }

    /** [soft]: the radius by which its edge is reckoned. */
    private fun body(cx: Float, cy: Float, r: Float, soft: Float, lit: Float?, ink: FloatArray, k: Float) {
        if (k < FAINT) return
        val e = r + ux
        over(floatArrayOf(cx - e, cy - e, 2 * e, 2 * e)) { i, x, y ->
            val qx = (x - cx) / r
            val qy = (y - cy) / r
            if (abs(qx) <= e / r && abs(qy) <= e / r && step(x, y) <= 43) {
                val rim = ux / soft
                var c = ((1 - hypot(qx, qy)) / rim + .5f).coerceIn(0f, 1f)
                if (lit != null && lit < .99f) c *= ((qx - sqrt(max(0f, 1 - qy * qy)) * (1 - 2 * lit)) / rim + .5f).coerceIn(0f, 1f)
                c *= k * (1 - if (m.hidesHeaven) side(x, y, 0f) else 0f)
                if (c > 0) cover(i, ink[0] * c, ink[1] * c, ink[2] * c, c)
            }
        }
    }

    /* ------------------------------------------------------------ cuts at rest */

    private fun cuts(light: Light, cuts: SheetCuts) {
        val rest = CutsAtRest(cuts, SheetWind(land, pose = cuts.head.pose, gap = cuts.head.gap).also { it.strength = m.hour.wind }, ux)
        val ink = CutInk(cuts.head, land, light.takes(m.isTall)?.let { file.dots(it.part) to it.at }, land.tone?.let { file.dots(it) }, SheetMix.nk(light), checkNotNull(m.front).night.toFloat())
        val raster = Raster(w, h)
        // The land before any cut lies on it: an edge that grows takes its colour from there.
        val behind = if (cuts.draws.any { it.mode == SheetCuts.Mode.Edge }) out.copyOf() else out
        val dot = object : Raster.Dot {
            override fun at(x: Int, y: Int, cover: Float, u: Float, v: Float) {
                val at = y * w + x
                val lx = x(x)
                val ly = y(y)
                val isInk = ink.mode == SheetCuts.Mode.Solid || ink.mode == SheetCuts.Mode.Over || ink.mode == SheetCuts.Mode.Leaf
                val s = cover * side(lx, ly, if (isInk) 3f else step(lx, ly) / 85f)
                if (s <= 0) return
                if (ink.mode == SheetCuts.Mode.Edge) {
                    // Turned over: no seam, and the grain goes on.
                    if (u * u + v * v < .02f || side(lx, ly, 0f) < .5f) return
                    out[at] = behind[sy(ly - 2 * v - 3).toInt().coerceIn(0, h - 1) * w + sx(lx - 2 * u - 1.5f).toInt().coerceIn(0, w - 1)]
                } else if (ink.print(lx, ly, s, red(at), green(at), blue(at))) put(at, ink.red, ink.green, ink.blue)
            }
        }
        for (d in cuts.draws) {
            // What falls is left to the living press.
            if (d.count == 0 || d.flakes != null || d.who != null && d.who !in there) continue
            ink.begin(d)
            if (d.mode == SheetCuts.Mode.Leaf) {
                for (i in d.from until d.from + d.count) {
                    ink.k = rest.leaf(i)
                    for (t in CutsAtRest.LEAF.indices step 3) {
                        for (e in 0..2) CutsAtRest.LEAF[t + e].let { raster.corner(e, sx(rest.leafX[it]), sy(rest.leafY[it]), if (it < 6) 1f else 0f, 0f, 0f) }
                        raster.print(dot)
                    }
                }
                continue
            }
            for (i in d.from until d.from + d.count step 3) {
                for (e in 0..2) cuts.triangles[i + e].let { raster.corner(e, sx(rest.x[it]), sy(rest.y[it]), rest.cover[it], rest.movedX[it], rest.movedY[it]) }
                ink.k = rest.ink(cuts.triangles[i + 2])
                raster.print(dot)
            }
        }
    }

    private fun sx(x: Float) = (x - place.left) / ux
    private fun sy(y: Float) = (y - place.top) / uy

    private companion object {
        /** From here on the map means step 3. */
        const val NEAREST = 213
        /** What is weaker is not printed. */
        const val FAINT = .004f
        /** So far from the edge its noise never reaches. */
        const val FAR = 125f
        val ONE = floatArrayOf(1f, 1f, 1f)
    }
}
