package zone.disinfo.wx.print

import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * The press on the processor: the reference for [PressGl], and what prints when a phone's graphics cannot.
 *
 * The page is worked through in bands, and a block takes memory and time only where it prints. Nothing but the finished
 * pixels is as large as the page: a mask is cut for one band, when its step comes, and dropped after it.
 */
internal class PressCpu(
    private val tiles: Tiles,
    private val cutters: () -> Cutter,
    private val pool: ExecutorService? = null,
    /** Bytes that all bands being printed at the same time may take together. One band is always printed. */
    private val memory: () -> Long = ::spareMemory,
) {
    /** Blocking. Opaque ARGB pixels of the part of the page that begins at pixel ([left], [top]). */
    fun print(plates: Plates, scale: Float, left: Int, top: Int, width: Int, height: Int): IntArray {
        val job = Job(plates, scale, left, width)
        val out = IntArray(width * height)
        val bands = (0 until height step BAND).map { y -> Layout(job, top + y, min(BAND, height - y)) }
        val most = bands.maxOf { it.bytes }
        val hands = if (pool == null) 1 else (memory() / most).coerceIn(1, bands.size.toLong()).toInt()
        val next = AtomicInteger()
        pool.all(List(hands) {
            {
                cutters().use { cutter ->
                    while (true) {
                        val band = bands.getOrNull(next.getAndIncrement()) ?: break
                        Band(band, cutter).print(out, (band.top - top) * width)
                    }
                }
            }
        })
        return out
    }

    private class Job(val plates: Plates, val scale: Float, val left: Int, val width: Int) {
        val pageW = (plates.sheet.width * scale).roundToInt()
        val pageH = (plates.sheet.height * scale).roundToInt()
        val pad = margin(plates.sheet, scale)
        val x0 = max(0, left - pad)
        val x1 = min(pageW, left + width + pad)
        /** Rows beyond a band whose coverage is read inside it: five for the corners, or as far as the knife shakes. */
        val reach = max(5, plates.sheet.steps.maxOfOrNull { if (it is Step.Print) (it.rough * scale).toInt() + 3 else 0 } ?: 0)
    }

    /** Where everything lies in one band, worked out from the outlines alone. Boxes are left, top, right, bottom. */
    private class Layout(val job: Job, val top: Int, val rows: Int) {
        val y0 = max(0, top - job.pad)
        val y1 = min(job.pageH, top + rows + job.pad)
        val w = job.x1 - job.x0
        val h = y1 - y0
        val cuts: List<IntArray?>
        /** The box of every block, with a rim of two pixels for the wobble and the trap. */
        val blocks = arrayOfNulls<IntArray>(job.plates.sheet.blocks.size)
        /** What printing this band takes at its fullest, all else being small. */
        val bytes: Long

        init {
            val steps = job.plates.sheet.steps
            cuts = steps.map { boxOf(it.cuts, job.scale, job.x0, max(0, y0 - job.reach), job.x1, min(job.pageH, y1 + job.reach)) }
            steps.forEachIndexed { i, step ->
                val m = cuts[i]
                if (step !is Step.Print || m == null) return@forEachIndexed
                val e = (step.rough * job.scale).toInt() + 3
                val b = intArrayOf(max(job.x0, m[0] - e), max(y0, m[1] - e), min(job.x1, m[2] + e), min(y1, m[3] + e))
                if (b[0] >= b[2] || b[1] >= b[3]) return@forEachIndexed
                val o = blocks[step.block]
                blocks[step.block] = if (o == null) b else intArrayOf(min(o[0], b[0]), min(o[1], b[1]), max(o[2], b[2]), max(o[3], b[3]))
            }
            fun size(b: IntArray?) = if (b == null) 0L else (b[2] - b[0]).toLong() * (b[3] - b[1])
            // Seven numbers for every pixel of the band, one for every pixel of a block, and one mask with its cutter.
            bytes = 4 * (7L * w * h + blocks.sumOf(::size)) + 3 * (cuts.maxOfOrNull(::size) ?: 0)
        }
    }

    /** The load of one block inside a band. */
    private class Plate(val x: Int, val y: Int, val w: Int, val h: Int) {
        val d = FloatArray(w * h)
        val x1 = x + w
        val y1 = y + h
        fun at(px: Int, py: Int): Float = if (px < x || py < y || px >= x1 || py >= y1) 0f else d[(py - y) * w + px - x]
    }

    private inner class Band(val layout: Layout, val cutter: Cutter) {
        val job = layout.job
        val top = layout.top
        val rows = layout.rows
        val s = job.scale
        val q = 3 / s
        val pageW = job.pageW
        val pageH = job.pageH
        val x0 = job.x0
        val y0 = layout.y0
        val y1 = layout.y1
        val w = layout.w
        val h = layout.h
        val sheet = job.plates.sheet
        /** Made when a block is first printed, dropped when it lies on the paper. */
        val plates = arrayOfNulls<Plate>(sheet.blocks.size)
        val under = FloatArray(w * h)
        val over = FloatArray(w * h)
        val cover = FloatArray(w * h)
        val whole = FloatArray(w * h)
        val inks = FloatArray(w * h * 3)

        fun print(out: IntArray, from: Int) {
            sheet.steps.forEachIndexed { i, step ->
                val c = layout.cuts[i] ?: return@forEachIndexed
                if (c[1] >= y1 || c[3] <= y0) return@forEachIndexed
                when (step) {
                    is Step.Reserve -> {
                        val hit = plates.filterIndexed { b, p ->
                            p != null && !(step.spareKey && sheet.blocks[b].isKey) && p.x < c[2] && c[0] < p.x1 && p.y < c[3] && c[1] < p.y1
                        }
                        if (hit.isEmpty()) return@forEachIndexed
                        val m = cut(step.cuts, c)
                        for (p in hit) reserve(checkNotNull(p), m)
                    }
                    is Step.Print -> {
                        val b = layout.blocks[step.block] ?: return@forEachIndexed
                        val p = plates[step.block] ?: Plate(b[0], b[1], b[2] - b[0], b[3] - b[1]).also { plates[step.block] = it }
                        val m = cut(step.cuts, c)
                        if (sheet.blocks[step.block].isKey) key(p, step, m) else colour(p, step, m)
                    }
                }
            }
            for (b in job.plates.keys) plates[b]?.let {
                squeeze(b, it)
                plates[b] = null
            }
            for (b in job.plates.colours) plates[b]?.let { p ->
                for (y in p.y until p.y1) {
                    var c = (y - y0) * w + p.x - x0
                    val a = (y - p.y) * p.w
                    for (i in a until a + p.w) cover[c++] += p.d[i]
                }
            }
            for (b in job.plates.colours) plates[b]?.let {
                trap(it)
                lay(b, it)
                plates[b] = null
            }
            paper(out, from)
        }

        fun cut(cuts: List<Cut>, box: IntArray): Mask {
            val w = box[2] - box[0]
            val h = box[3] - box[1]
            val data = ByteArray(w * h)
            cutter.cut(cuts, s, box[0], box[1], w, h, data)
            return Mask(box[0], box[1], w, h, data)
        }

        fun reserve(p: Plate, m: Mask) {
            for (y in max(p.y, m.y) until min(p.y1, m.y + m.h)) {
                val a = (y - m.y) * m.w - m.x
                val b = (y - p.y) * p.w - p.x
                for (x in max(p.x, m.from[y - m.y]) until min(p.x1, m.to[y - m.y])) {
                    val v = m.data[a + x].toInt() and 255
                    if (v != 0) p.d[b + x] *= 1 - v / 255f
                }
            }
        }

        fun key(p: Plate, step: Step.Print, m: Mask) {
            val wash = step.wash?.let { Wiper(checkNotNull(job.plates.washes[it]), sheet.blocks[step.block]) }
            for (y in max(p.y, m.y) until min(p.y1, m.y + m.h)) {
                val b = (y - p.y) * p.w - p.x
                wash?.row(y)
                for (x in max(p.x, m.from[y - m.y]) until min(p.x1, m.to[y - m.y])) {
                    var v = (m.data[(y - m.y) * m.w + x - m.x].toInt() and 255) / 255f
                    if (v == 0f) continue
                    if (wash != null) {
                        val g = wash.at(x)
                        if (g < .42f) v *= step(.12f, .22f, g + .03f * tile(tiles.fleck, x * q, y * q))
                    } else if (step.load < .2f) v *= step.load * 4
                    if (v > p.d[b + x]) p.d[b + x] = v
                }
            }
        }

        fun colour(p: Plate, step: Step.Print, m: Mask) {
            val wash = step.wash?.let { Wiper(checkNotNull(job.plates.washes[it]), sheet.blocks[step.block]) }
            val rough = step.rough * s
            val e = rough.toInt() + 2
            val knife = job.plates.knife
            // Rows y - 5, y and y + 5 of the mask; off the page counts as less than nothing.
            val left = max(p.x, m.x - e)
            val right = min(p.x1, m.x + m.w + e)
            val n = right - left + 10
            val mid = IntArray(n)
            val up = IntArray(n)
            val down = IntArray(n)
            fun load(line: IntArray, y: Int) {
                if (y < 0 || y >= pageH) return line.fill(-1)
                line.fill(0)
                val j = y - m.y
                if (j in 0 until m.h) for (x in max(left - 5, m.from[j]) until min(right + 5, m.to[j])) line[x - left + 5] = m.data[j * m.w + x - m.x].toInt() and 255
                for (i in 0 until min(n, 5 - left)) line[i] = -1
                for (i in max(0, pageW - left + 5) until n) line[i] = -1
            }
            fun mask(x: Int, y: Int): Int {
                val i = x - m.x
                val j = y - m.y
                return if (i < 0 || j < 0 || i >= m.w || j >= m.h) 0 else m.data[j * m.w + i].toInt() and 255
            }
            for (y in max(p.y, m.y - e) until min(p.y1, m.y + m.h + e)) {
                load(mid, y)
                load(up, y - 5)
                load(down, y + 5)
                wash?.row(y)
                val out = (y - p.y) * p.w - p.x
                for (x in left until right) {
                    val i = x - left + 5
                    val raw = mid[i]
                    val l = mid[i - 5]
                    val r = mid[i + 5]
                    val t = up[i]
                    val b = down[i]
                    var c: Float
                    if (raw == 255 && ((l and r and t and b) and 255) == 255) c = 1f
                    else if (raw == 0 && l <= 0 && r <= 0 && t <= 0 && b <= 0) continue
                    else {
                        var a = raw.toFloat()
                        if (rough > 0) {
                            val u = x / s
                            val v = y / s
                            val j = u.toInt()
                            val k = v.toInt()
                            val f = u - j
                            val g = v - k
                            val at = (k * knife.w + j) * 2
                            val under = at + knife.w * 2
                            val d = knife.data
                            val dx = (d[at] * (1 - f) + d[at + 2] * f) * (1 - g) + (d[under] * (1 - f) + d[under + 2] * f) * g
                            val dy = (d[at + 1] * (1 - f) + d[at + 3] * f) * (1 - g) + (d[under + 1] * (1 - f) + d[under + 3] * f) * g
                            val px = (x + dx * rough).coerceIn(0f, pageW - 1.01f)
                            val py = (y + dy * rough).coerceIn(0f, pageH - 1.01f)
                            val ix = px.toInt()
                            val iy = py.toInt()
                            val fx = px - ix
                            val fy = py - iy
                            a = (mask(ix, iy) * (1 - fx) + mask(ix + 1, iy) * fx) * (1 - fy) + (mask(ix, iy + 1) * (1 - fx) + mask(ix + 1, iy + 1) * fx) * fy
                        }
                        if (a <= 0) continue
                        c = min(1f, a / 255)
                        // A block has one strength, so half strength inside a shape breaks into two flats.
                        if (a < 250 && a > 5 && (l > 5 && r > 5 || t > 5 && b > 5) && (l < 250 || r < 250) && (t < 250 || b < 250)) {
                            val v = c + .05f * tile(tiles.teeth, x * q, y * q)
                            c = .52f * step(.17f, .27f, v) + .48f * step(.64f, .74f, v)
                        }
                    }
                    p.d[out + x] += c * (wash?.at(x) ?: step.load)
                }
            }
        }

        /** The end of a wipe, read back row by row. Call [row], then [at] for pixels of that row. */
        inner class Wiper(val plate: WashPlate, block: Block) {
            val wash = plate.wash
            val gw = wash.columns
            val gh = wash.rows
            val g = plate.grid
            val n0 = block.offsets[0].toFloat()
            val n1 = block.offsets[1] * 7f
            val n2 = block.offsets[2].toFloat()
            val n3 = block.offsets[3].toFloat()
            val top = plate.top
            var yy = 0f

            fun row(y: Int) {
                yy = y / s
            }

            fun put(i: Int, j: Int) = g[(j * gw + i) * 2]

            fun raw(z: Float, j: Int) = g[(j * gw + z.toInt().coerceIn(0, gw - 1)) * 2 + 1]

            fun at(px: Int): Float {
                val x = px / s
                val z = x - wash.left
                val ci = z.toInt().coerceIn(0, gw - 2)
                val fc = (z - ci).coerceIn(0f, 1f)
                val v0 = yy - (wash.path[ci] * (1 - fc) + wash.path[ci + 1] * fc)
                val r0 = v0 - wash.top
                val cj = r0.toInt().coerceIn(4, gh - 6)
                val here = put(ci, cj)
                val fall = abs(put(ci, cj + 4) - put(ci, cj - 4)) / 8
                var xx = x
                var vt = 1f
                if (plate.varies) xx += plate.pull[(r0 * 3).toInt().coerceIn(0, plate.pull.size - 1)]
                if (wash.flats > 0) {
                    val c = ci.coerceIn(5, gw - 6)
                    val side = abs(put(c + 5, cj) - put(c - 5, cj)) / 10
                    vt = step(.42f, .86f, fall / (fall + side * 1.35f + 1e-5f))
                    xx += plate.steps[(r0 * 2).toInt().coerceIn(0, plate.steps.size - 1)] * (1 - vt)
                }
                var streaks = 0f
                var v = r0
                // Flat ink shows no streaks, so none are looked up.
                if (fall >= .0004f) {
                    val a = (x + 40) / 10
                    val ai = a.toInt().coerceIn(0, 46)
                    val af = a - ai
                    val b = max(0f, r0 / 12)
                    val bj = min(b.toInt(), plate.waverRows - 1)
                    val bk = min(bj + 1, plate.waverRows - 1)
                    val bf = b - bj
                    val wv = plate.waver
                    val w = (wv[bj * 48 + ai] * (1 - af) + wv[bj * 48 + ai + 1] * af) * (1 - bf) + (wv[bk * 48 + ai] * (1 - af) + wv[bk * 48 + ai + 1] * af) * bf
                    val kv = v0 * 3 + n2
                    val ku = px * q + n0
                    streaks = (streak(x / 1.5f + n0, (v0 + w * .35f) * wash.hair + n1) * .80f + .66f * tile(tiles.fleck, ku, kv)) * wash.streaks
                    if (plate.softness > 0) streaks += plate.softness * (tile(tiles.felt, px * q + n3, kv) * .8f + tile(tiles.teeth, ku, kv) * .6f)
                    streaks = streaks.coerceIn(-1.9f, 1.9f)
                    v += vt * vt * step(.004f, .09f, here / (if (top == 0f) 1f else top)) * min(6f, plate.push / fall) * plate.unrest[cj] * streaks +
                        min(1f, .0125f / fall) * w * .6f
                }
                val fx = (xx - wash.left).coerceIn(0f, gw - 1.01f)
                val fy = v.coerceIn(0f, gh - 1.01f)
                val i = fx.toInt()
                val j = fy.toInt()
                val e = fx - i
                val f = fy - j
                val k = (j * gw + i) * 2
                var r = (g[k] * (1 - e) + g[k + 2] * e) * (1 - f) + (g[k + gw * 2] * (1 - e) + g[k + gw * 2 + 2] * e) * f
                if (plate.varies) {
                    val o = abs(xx - x) * .3f
                    r *= step(0f, .16f, min(raw(z - o, j), raw(z + o, j)))
                }
                if (wash.flats > 0 && r > 0) {
                    val n = wash.flats
                    val wide = (.035f + (.55f - .035f) * vt) / n * top
                    var t = 0f
                    for (l in 0 until n) {
                        val th = (l + .5f) / n * top
                        t += step(th - wide, th + wide, r)
                    }
                    return t / n * top
                }
                if (r <= .004f) return 0f
                val thin = 1 - r / plate.dry
                if (thin > 0 && fall > .0006f) {
                    r *= 1 + thin * (.42f * streaks - .06f) * wash.streaks
                    if (r < .03f) r *= max(0f, r) / .03f
                }
                return max(0f, r)
            }
        }

        fun squeeze(at: Int, p: Plate) {
            val block = sheet.blocks[at]
            val dry = checkNotNull(job.plates.dry[at])
            val reach = max(1, (.62f * s).roundToInt())
            val area = 1f / ((2 * reach + 1) * (2 * reach + 1))
            val (n0, n1, n2, n3) = block.offsets
            val (k0, k1, k2) = block.ink
            val density = k0 * .30f + k1 * .55f + k2 * .15f
            val thirst = sheet.thirst
            for (y in max(1, max(y0, p.y - 1)) until min(pageH - 1, min(y1, p.y1 + 1))) {
                val v = (y * q).toInt()
                val cy = y / (5 * s)
                val b0 = cy.toInt()
                val bf = cy - b0
                for (x in max(1, max(x0, p.x - 1)) until min(pageW - 1, min(job.x1, p.x1 + 1))) {
                    val c = p.at(x, y)
                    val e = p.at(x - 1, y) + p.at(x + 1, y) + p.at(x, y - 1) + p.at(x, y + 1)
                    val f = p.at(x - 1, y - 1) + p.at(x + 1, y - 1) + p.at(x - 1, y + 1) + p.at(x + 1, y + 1)
                    if (c + e + f == 0f) continue
                    var wide = 0f
                    for (j in y - reach..y + reach) for (i in x - reach..x + reach) wide += p.at(i, j)
                    wide *= area
                    val u = (x * q).toInt()
                    val k = tiles.teeth[((v + n1 and 511) shl 9) + (u + n0 and 511)]
                    val kk = tiles.fleck[((v + n2 and 511) shl 9) + (u + n3 and 511)]
                    val mq = tiles.felt[((v + n0 and 511) shl 9) + (u + n2 and 511)]
                    val cx = x / (5 * s)
                    val a0 = cx.toInt()
                    val af = cx - a0
                    val m = b0 * dry.w + a0
                    val pad = (dry.data[m] * (1 - af) + dry.data[m + 1] * af) * (1 - bf) + (dry.data[m + dry.w] * (1 - af) + dry.data[m + dry.w + 1] * af) * bf
                    val d = thirst * step(.37f, .60f, pad)
                    val d2 = thirst * step(.60f, .72f, pad)
                    val thin = 1 - step(.30f, .62f, wide)
                    val t = .36f - .07f * thin + (.034f * k + .05f * d + .034f * d * k) * (1 - .65f * thin)
                    val wt = .17f + .05f * d
                    var a = step(t - wt, t + wt, c * .25f + e * .125f + f * .0625f)
                    // A hairline is not sharpened, or it would beat against the pixels.
                    if (thin > 0) a += (min(1f, 1.32f * (c * .45f + e * .10f + f * .0375f)) * (1 - .12f * d) - a) * thin
                    if (a < .01f) continue
                    val g = k * .7f + kk * .7f
                    val core = step(.62f, 1f, wide)
                    var z = 1 + .05f * (1 - core) * (1 - d) - core * (.035f + .030f * mq + d * (.12f + .10f * mq)) - d * (.36f + .09f * g) -
                        .03f * max(-1f, g) - .40f * (1 - .5f * d) * step(1.9f, 3f, g)
                    if (d2 > 0) z *= 1 - d2 * (.52f - .30f * thin) * step(.4f, 1.7f, k * .55f + mq * .75f)
                    val ink = a * max(0f, z)
                    if (ink <= 0) continue
                    val i = (y - y0) * w + x - x0
                    val bare = 1 - min(1f, under[i])
                    val load = ink * block.strength * bare
                    val warm = if (ink < 1) 1 + .20f * (1 - ink) else 1f
                    cover[i] += ink
                    under[i] = max(under[i], ink)
                    whole[i] += load * density
                    inks[i * 3] += load * k0 * (2 - warm)
                    inks[i * 3 + 1] += load * k1
                    inks[i * 3 + 2] += load * k2 * warm
                }
            }
        }

        fun trap(p: Plate) {
            var n = 0
            var at = IntArray(256)
            var by = FloatArray(256)
            for (y in max(p.y, 1) until min(p.y1, pageH - 1)) for (x in max(p.x, 1) until min(p.x1, pageW - 1)) {
                val c = p.d[(y - p.y) * p.w + x - p.x]
                val i = (y - y0) * w + x - x0
                val o = cover[i] - c
                if (o < .12f) continue
                var m = p.at(x - 1, y)
                var k = i - 1
                p.at(x + 1, y).let { if (it > m) { m = it; k = i + 1 } }
                p.at(x, y - 1).let { if (it > m) { m = it; k = i - w } }
                p.at(x, y + 1).let { if (it > m) { m = it; k = i + w } }
                if (m <= .06f || c >= m * .55f || cover[k] - m >= o * .5f) continue
                if (n == at.size) {
                    at = at.copyOf(n * 2)
                    by = by.copyOf(n * 2)
                }
                at[n] = (y - p.y) * p.w + x - p.x
                by[n++] = m * .92f
            }
            for (i in 0 until n) p.d[at[i]] = by[i]
        }

        fun lay(at: Int, p: Plate) {
            val block = sheet.blocks[at]
            val c = checkNotNull(block.plank)
            val lean = checkNotNull(job.plates.leans[at])
            val sx = block.slipX * s
            val sy = block.slipY * s
            val turn = block.turn
            val slant = tan(block.slant.coerceIn(-.05f, .05f))
            val (n0, n1, n2, n3) = block.offsets
            val (k0, k1, k2) = block.ink
            val density = k0 * .30f + k1 * .55f + k2 * .15f
            val ca = cos(Plates.radians(c.fleckAngle)).toFloat()
            val sa = sin(Plates.radians(c.fleckAngle)).toFloat()
            val across = n1 * 3 + block.shift
            val felt = 1 / c.feltSize
            val (rimX, rimY) = rim(block, s)
            val e = kotlin.math.ceil(kotlin.math.hypot(sx, sy) + abs(turn) * pageH / 2).toInt() + 2
            for (y in max(p.y - e, y0) until min(p.y1 + e, y1)) {
                val v = y * q
                val lift = turn * (y - pageH / 2f)
                val my = y / s / 8
                val m0 = my.toInt()
                val mf = my - m0
                for (x in max(p.x - e, x0) until min(p.x1 + e, job.x1)) {
                    val px = floor(x - sx - lift + .5f).toInt().coerceIn(0, pageW - 1)
                    val py = floor(y - sy + turn * (x - pageW / 2f) + .5f).toInt().coerceIn(0, pageH - 1)
                    val g1 = p.at(px, py)
                    if (g1 < .004f) continue
                    val o = (y - y0) * w + x - x0
                    val un = min(1f, under[o])
                    if (un > 0) {
                        over[o] += g1 * density
                        if (un > .97f) continue
                    }
                    var g = if (g1 < .85f) g1 else .85f + .3f * (1 - exp((.85f - g1) / .3f))
                    val mid = if (g < 1) 4 * g * (1 - g) else 0f
                    val mx = x / s / 8
                    val a = mx.toInt()
                    val f = mx - a
                    val k = (m0 * lean.w + a) * 2
                    val l = lean.w * 2
                    val d = lean.data
                    val mo = (d[k] * (1 - f) + d[k + 2] * f) * (1 - mf) + (d[k + l] * (1 - f) + d[k + l + 2] * f) * mf
                    val wv = (d[k + 1] * (1 - f) + d[k + 3] * f) * (1 - mf) + (d[k + l + 1] * (1 - f) + d[k + l + 3] * f) * mf
                    val u = x * q
                    val kf = tile(tiles.fleck, u * ca + v * sa + n3, v * ca - u * sa + n2)
                    val ff = tile(tiles.teeth, u + n2, v + n3)
                    var t = mo + (c.flecks * kf + c.teeth * ff) * (1 + .9f * mid)
                    if (c.grain > 0) t += c.grain * streak(u * .2222f + n0, (v + wv * 1.5f - (u - 618) * slant) * c.pitch + across) * (1 + .35f * mid)
                    if (c.hairs > 0) t += c.hairs * streak(u * .31f + n2, (v + wv * .8f - (u - 618) * slant) * 1.9f + across * 3) * (1 + .6f * mid)
                    if (c.felt > 0) t += c.felt * tile(tiles.felt, u * felt + n0, v * felt + n1)
                    if (c.arcs > 0) t += c.arcs * tile(tiles.arcs, u * .5f + n1, v * .5f + n2)
                    if (c.figure > 0) {
                        val i = (u - block.ringX * 3) * block.flat * .9f
                        val j = v - block.ringY * 3
                        t += c.figure * streak(u * .05f + n3, sqrt(i * i + j * j) * .34f + n0 * 5)
                    }
                    whole[o] += g * density * (1 - un)
                    g *= 1 - t
                    if (c.breaks > 0) g *= 1 - block.flaws * c.breaks * tiles.breaks[(((v + n0 * 2).toInt() and 1023) shl 10) + ((u + n1 * 2).toInt() and 1023)] * (.8f + .4f * mid)
                    if (c.pricks > 0) g *= 1 - c.pricks * (.3f + .7f * block.flaws) * tile(tiles.pricks, u + n0, v + n2)
                    // One side of every shape prints a little starved.
                    val jx = px + floor(rimX * (1 + .45f * ff) + .5f).toInt()
                    val jy = py + floor(rimY * (1 + .45f * ff) + .5f).toInt()
                    if (jx in 0 until pageW && jy in 0 until pageH && p.at(jx, jy) < g1 * .3f) g *= 1 - .30f * (.35f + wv * .5f).coerceIn(0f, 1f) * (1 + .5f * kf)
                    else {
                        val kx = px - (rimX shr 1)
                        val ky = py - (rimY shr 1)
                        if (kx in 0 until pageW && ky in 0 until pageH && p.at(kx, ky) < g1 * .3f) g *= 1.07f
                    }
                    if (g <= 0) continue
                    g *= 1 - un * .74f
                    inks[o * 3] += g * k0
                    inks[o * 3 + 1] += g * k1
                    inks[o * 3 + 2] += g * k2
                }
            }
        }

        fun paper(out: IntArray, from: Int) {
            val tone = job.plates.tone
            val d = tone.data
            val (p0, p1, p2) = job.plates.paper
            val hairs = boxOf(job.plates.hairs, s, x0, top, job.x1, top + rows)?.let { cut(job.plates.hairs, it) }
            for (row in 0 until rows) {
                val y = top + row
                val v = y * q
                val my = y / s / 8
                val m0 = my.toInt()
                val mf = my - m0
                for (col in 0 until job.width) {
                    val x = job.left + col
                    val i = (y - y0) * w + x - x0
                    val u = x * q
                    val mx = x / s / 8
                    val a = mx.toInt()
                    val e = mx - a
                    val k = (m0 * tone.w + a) * 2
                    val l = tone.w * 2
                    val to = (d[k] * (1 - e) + d[k + 2] * e) * (1 - mf) + (d[k + l] * (1 - e) + d[k + l + 2] * e) * mf
                    val warm = (d[k + 1] * (1 - e) + d[k + 3] * e) * (1 - mf) + (d[k + l + 1] * (1 - e) + d[k + l + 3] * e) * mf
                    var m = 1 + to + .0085f * tile(tiles.teeth, u + 31, v + 7) + .0052f * tile(tiles.felt, u * .7f + 31, v * .7f + 7) +
                        .0078f * tile(tiles.fleck, v * .7f + 5, u + 211) * (1 + 14 * warm).coerceIn(0f, 2f)
                    val hair = hairs?.at(x, y) ?: 0f
                    m -= hair * .075f
                    var t = whole[i]
                    var many = 1f
                    var full = 1.07f
                    if (over[i] > 0 && under[i] > 0) {
                        // Black over colour is one step darker, whatever the colour.
                        many = 1 + .30f * min(.6f, over[i]) * min(1f, under[i]) / max(.3f, t) * 1.6f
                        t *= many
                        full += .11f * min(.7f, over[i]) * under[i]
                    }
                    if (t > full) many *= (full + .215f * (1 - exp((full - t) / .215f)) + .03f * (t - full)) / t
                    val r = p0 * exp(-inks[i * 3] * many) * m
                    val g = p1 * exp(-inks[i * 3 + 1] * many) * (m - hair * .02f - warm * .12f)
                    val b = p2 * exp(-inks[i * 3 + 2] * many) * (m - hair * .05f + warm * .75f)
                    out[from + row * job.width + col] = (255 shl 24) or (level(r) shl 16) or (level(g) shl 8) or level(b)
                }
            }
        }

        private fun level(v: Float) = (v + .5f).toInt().coerceIn(0, 255)

        private fun tile(t: FloatArray, u: Float, v: Float) = t[((v.toInt() and 511) shl 9) + (u.toInt() and 511)]

        private fun streak(x: Float, v: Float): Float {
            val c = floor(x).toInt()
            val f = x - c
            val r = (floor(v).toInt() and 4095) shl 9
            return tiles.streak[r + (c and 511)] * (1 - f) + tiles.streak[r + (c + 1 and 511)] * f
        }

        private fun step(a: Float, b: Float, x: Float): Float {
            val t = (x - a) / (b - a)
            return if (t <= 0) 0f else if (t >= 1) 1f else t * t * (3 - 2 * t)
        }
    }

    companion object {
        private const val BAND = 128

        /** Half of what this process may still take, because the app goes on working meanwhile. */
        fun spareMemory(): Long = Runtime.getRuntime().run { maxMemory() - totalMemory() + freeMemory() } / 2

        /** Pixels beyond a window that can still reach into it: slip, turn, wobble, rim. */
        fun margin(sheet: Sheet, scale: Float): Int {
            val slip = sheet.blocks.maxOfOrNull { kotlin.math.hypot(it.slipX, it.slipY) + abs(it.turn) * sheet.height / 2 } ?: 0f
            return kotlin.math.ceil((slip + 4) * scale).toInt()
        }

        /** Which way, in pixels, a block prints starved along its edge. */
        fun rim(block: Block, scale: Float): IntArray {
            val a = block.shift * 7.7
            fun near(v: Double) = floor(v + .5).toInt()
            return intArrayOf(near(cos(a) * 1.05 * scale).let { if (it == 0) 1 else it }, near(sin(a) * 1.05 * scale))
        }
    }
}
