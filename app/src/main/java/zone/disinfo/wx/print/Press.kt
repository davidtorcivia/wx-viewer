package zone.disinfo.wx.print

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.LinearGradient
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import java.nio.ByteBuffer
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import zone.disinfo.wx.R

/** A pigment in OKLCH, as it looks printed at full strength on the paper. */
data class Ink(val l: Double, val c: Double, val h: Double) {
    fun rgb(): DoubleArray {
        val a = c * cos(h * PI / 180)
        val b = c * sin(h * PI / 180)
        val x = (l + .3963377774 * a + .2158037573 * b).pow(3)
        val y = (l - .1055613458 * a - .0638541728 * b).pow(3)
        val z = (l - .0894841775 * a - 1.291485548 * b).pow(3)
        fun g(v: Double) =
            255 * (if (v <= .0031308) 12.92 * max(v, 0.0) else 1.055 * v.pow(1 / 2.4) - .055).coerceIn(0.0, 1.0)
        return doubleArrayOf(
            g(4.0767416621 * x - 3.3077115913 * y + .2309699292 * z),
            g(-1.2684380046 * x + 2.6097574011 * y - .3413193965 * z),
            g(-.0041960863 * x - .7034186147 * y + 1.707614701 * z),
        )
    }

    fun argb(): Int = rgb().let { Color.rgb(it[0].roundToInt(), it[1].roundToInt(), it[2].roundToInt()) }

    companion object {
        // Measured from public-domain scans of Hokusai and Hiroshige prints.
        val Paper = Ink(.885, .040, 90.0)
        val Prussian = Ink(.335, .068, 250.0)
        val Blue = Ink(.475, .072, 236.0)
        val Mid = Ink(.600, .060, 222.0)
        val Pale = Ink(.735, .042, 205.0)
        val Sumi = Ink(.285, .014, 80.0)
        val Grey = Ink(.52, .018, 92.0)
        val Brick = Ink(.525, .098, 32.0)
        val Beni = Ink(.565, .150, 20.0)
        val Red = Ink(.600, .165, 30.0)
        val Fuji = Ink(.690, .095, 50.0)
        val Moss = Ink(.475, .045, 165.0)
        val Green = Ink(.60, .060, 140.0)
        val Ochre = Ink(.780, .085, 88.0)
        val Brown = Ink(.44, .055, 40.0)
        val Rose = Ink(.80, .060, 45.0)
    }
}

/** How much ink the block carries at a point of the page, in dp. 0 leaves the paper bare. */
fun interface Grade {
    fun at(x: Float, y: Float): Float
}

/** The same small generator everywhere, so one forecast always prints one picture. */
class PrintRandom(seed: Int) {
    private var z = ((seed * 7919L) % 2147483647L).let { if (it <= 0) 1L else it }
    fun next(): Double = whole() / 2147483647.0

    /** The same number before it is divided. */
    internal fun whole(): Long {
        // The rest of a division by 2^31 - 1, without a division.
        val v = z * 16807
        val rest = (v and 2147483647) + (v shr 31)
        z = if (rest >= 2147483647) rest - 2147483647 else rest
        return z
    }

    /** One that goes on from here, while this one goes on after the next [many] numbers: so several can make their part at once. */
    internal fun ahead(many: Int): PrintRandom {
        val mine = PrintRandom(1).also { it.z = z }
        var leap = 1L
        var square = 16807L
        var left = many
        while (left > 0) {
            if (left and 1 == 1) leap = leap * square % 2147483647
            square = square * square % 2147483647
            left = left shr 1
        }
        z = z * leap % 2147483647
        return mine
    }
}

/** Smooth value noise in 0..1. Used for drawing, where few samples are needed. */
fun noise(x: Double, y: Double): Double {
    val i = floor(x)
    val j = floor(y)
    val u = (x - i).let { it * it * (3 - 2 * it) }
    val v = (y - j).let { it * it * (3 - 2 * it) }
    fun h(a: Double, b: Double) = (sin(a * 127.1 + b * 311.7) * 43758.5453).let { it - floor(it) }
    return (h(i, j) * (1 - u) + h(i + 1, j) * u) * (1 - v) + (h(i, j + 1) * (1 - u) + h(i + 1, j + 1) * u) * v
}

fun smoothstep(a: Double, b: Double, x: Double): Double =
    ((x - a) / (b - a)).coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }

/** Scanned grain, one byte per pixel, centred on 128 with a spread of 28, tiling in both directions. */
class Grain(val size: Int, private val data: ByteArray) {
    fun at(x: Int, y: Int): Float =
        ((data[(y % size) * size + x % size].toInt() and 255) - 128) / 28f

    companion object {
        fun load(context: Context, id: Int): Grain {
            val b = checkNotNull(
                context.resources.openRawResource(id).use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inScaled = false })
                },
            )
            val px = IntArray(b.width * b.height)
            b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
            return Grain(b.width, ByteArray(px.size) { (px[it] and 255).toByte() }).also { b.recycle() }
        }
    }
}

class PrintGrains(val paper: Grain, val ink: Grain, val sumi: Grain) {
    companion object {
        @Volatile
        private var shared: PrintGrains? = null

        fun get(context: Context): PrintGrains = shared ?: PrintGrains(
            Grain.load(context, R.raw.print_paper),
            Grain.load(context, R.raw.print_ink),
            Grain.load(context, R.raw.print_sumi),
        ).also { shared = it }
    }
}

/**
 * A small woodblock press. Colour blocks are transparent pigment, so each one multiplies what is already on the page;
 * white is always paper that no block touched. Sizes are in dp.
 *
 * Blocks are only recorded by [layer], [reserve] and [key]. [print] then works through the page in horizontal bands,
 * one mask at a time, which keeps memory small and lets the bands run in parallel. The draw functions are therefore
 * called several times, from several threads: they must build their paths beforehand and draw nothing random.
 */
class Press(val width: Int, val height: Int, private val seed: Int) {
    val random = PrintRandom(seed)

    private class Block(
        val ink: Ink?,
        val draw: Stencil.() -> Unit,
        val cut: (Stencil.() -> Unit)?,
        val grade: Grade?,
        val dx: Float,
        val dy: Float,
        val rough: Float,
        val grain: Float,
        val sumi: Boolean,
        val edge: Float,
        val shift: Float,
        val gx: Int,
        val gy: Int,
        val fine: Boolean,
    )

    private val blocks = ArrayList<Block>()

    fun layer(
        ink: Ink,
        grade: Grade? = null,
        cut: (Stencil.() -> Unit)? = null,
        offset: Pair<Float, Float>? = null,
        rough: Float = .35f,
        grain: Float = 1f,
        sumi: Boolean = false,
        edge: Float = .10f,
        /** Read [grade] at every pixel instead of every fourth: only for texture finer than about 3 dp. */
        fine: Boolean = false,
        draw: Stencil.() -> Unit,
    ) {
        // The blocks never line up perfectly; that sliver of paper beside an outline is part of the look.
        val off = offset ?: Pair(((random.next() - .5) * 1.1).toFloat(), ((random.next() - .5) * .9).toFloat())
        blocks += Block(
            ink, draw, cut, grade, off.first, off.second, rough, grain, sumi, edge,
            (random.next() * 997).toFloat(), (random.next() * 300).toInt(), (random.next() * 300).toInt(), fine,
        )
    }

    /** Return an area to bare paper: foam, snow, cloud. */
    fun reserve(cut: (Stencil.() -> Unit)? = null, draw: Stencil.() -> Unit) {
        blocks += Block(null, draw, cut, null, 0f, 0f, 0f, 0f, false, 0f, 0f, 0, 0, false)
    }

    /** The key block: hand-cut outlines. */
    fun key(
        lines: List<CutLine>,
        ink: Ink = Ink.Prussian,
        grade: Grade? = null,
        cut: (Stencil.() -> Unit)? = null,
        offset: Pair<Float, Float> = Pair(0f, 0f),
        rough: Float = .18f,
        grain: Float = .7f,
        fine: Boolean = false,
    ) {
        val path = Path()
        for (l in lines) l.addTo(path, random.next() * 999)
        layer(ink, grade, cut, offset, rough, grain, sumi = true, edge = 0f, fine = fine) { fill(path) }
    }

    /** One finished number, the largest thing on the page. Returns its right edge without the degree ring. */
    fun numeral(
        type: PrintType,
        text: String,
        x: Float,
        base: Float,
        size: Float,
        ink: Ink = Ink.Prussian,
        grade: Grade? = null,
        cut: (Stencil.() -> Unit)? = null,
        offset: Pair<Float, Float> = Pair(0f, 0f),
        rough: Float = .22f,
        grain: Float = .9f,
        edge: Float = .04f,
    ): Float {
        val digits = type.outline(text, x, base, size)
        val right = x + type.width(text, size)
        val r = size * .044f
        val ring = Path().apply { addCircle(right + r + size * .022f, base - size * .695f + r, r, Path.Direction.CW) }
        layer(ink, grade, cut, offset, rough, grain, edge = edge) {
            fill(digits)
            stroke(ring, size * .0195f)
        }
        return right
    }

    /** Blocking. Returns an opaque picture of the page at [scale] pixels per dp. */
    fun print(grains: PrintGrains, scale: Float, pool: ExecutorService?): Bitmap {
        val w = (width * scale).roundToInt()
        val h = (height * scale).roundToInt()
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val jobs = (0 until h step BAND).map { top ->
            Callable {
                val rows = min(BAND, h - top)
                val px = Band(grains, scale, w, h, top, rows).run()
                synchronized(out) { out.setPixels(px, 0, w, 0, top, w, rows) }
            }
        }
        if (pool == null) jobs.forEach { it.call() } else pool.invokeAll(jobs).forEach { it.get() }
        return out
    }

    private inner class Band(val grains: PrintGrains, val s: Float, val w: Int, val h: Int, val top: Int, val rows: Int) {
        private val pad = (6 * s).roundToInt() + 8
        private val mh = rows + 2 * pad
        private val color = FloatArray(w * rows * 3)

        /** The columns of every mask row that hold any coverage: from [begin] up to, but without, [end]. */
        private val begin = IntArray(mh)
        private val end = IntArray(mh)

        fun run(): IntArray {
            val paper = Ink.Paper.rgb()
            for (i in 0 until w * rows) for (k in 0..2) color[i * 3 + k] = paper[k].toFloat()
            val mask = Bitmap.createBitmap(w, mh, Bitmap.Config.ALPHA_8)
            val stride = mask.rowBytes
            val buffer = ByteBuffer.allocate(stride * mh)
            for (b in blocks) {
                mask.eraseColor(0)
                val c = Canvas(mask)
                c.translate(0f, (pad - top).toFloat())
                c.scale(s, s)
                // Path objects are shared between bands, and reading one can fill caches inside it.
                synchronized(blocks) {
                    b.draw(Stencil(c, false))
                    b.cut?.invoke(Stencil(c, true))
                }
                buffer.rewind()
                mask.copyPixelsToBuffer(buffer)
                val m = buffer.array()
                if (!measure(m, stride)) continue
                if (b.ink == null) lift(m, stride, paper) else ink(b, b.ink, m, stride, paper)
            }
            mask.recycle()
            return finish()
        }

        /** False if the block has nothing in this band. */
        private fun measure(m: ByteArray, stride: Int): Boolean {
            var any = false
            for (y in 0 until mh) {
                var a = y * stride
                var z = a + w
                while (a < z && m[a].toInt() == 0) a++
                while (z > a && m[z - 1].toInt() == 0) z--
                begin[y] = a - y * stride
                end[y] = z - y * stride
                any = any || a < z
            }
            return any
        }

        private fun lift(m: ByteArray, stride: Int, paper: DoubleArray) {
            for (y in 0 until rows) for (x in begin[y + pad] until end[y + pad]) {
                val a = (m[(y + pad) * stride + x].toInt() and 255) / 255f
                if (a > 0f) {
                    val i = (y * w + x) * 3
                    for (k in 0..2) color[i + k] += (paper[k].toFloat() - color[i + k]) * a
                }
            }
        }

        private fun ink(b: Block, ink: Ink, m: ByteArray, stride: Int, paper: DoubleArray) {
            val pigment = ink.rgb()
            // pigment^load for loads of 0 to 2, looked up instead of computed for every pixel
            val table = Array(3) { k ->
                val t = ln(max(pigment[k], 1.0) / paper[k])
                FloatArray(LOADS + 1) { exp(t * it * 2.0 / LOADS).toFloat() }
            }
            val ox = (b.dx * s).roundToInt()
            val oy = (b.dy * s).roundToInt()
            val near = max(1, (1.33f * s).roundToInt())
            val wide = max(1, (2f * s).roundToInt())
            val reach = b.rough * s * 2
            val tex = if (b.sumi) grains.sumi else grains.ink
            val longGrain = RowNoise(w, .018f / s, b.shift)
            val fineGrain = RowNoise(w, .05f / s, 0f)
            val u1 = RowNoise(w, .9f / s, b.shift)
            val u2 = RowNoise(w, .23f / s, b.shift)
            val v1 = RowNoise(w, .9f / s, 0f)
            val v2 = RowNoise(w, .27f / s, 0f)
            // Texture is drawn for a page of 3 px per dp; keep its size on other screens.
            val ts = 3f / s
            fun at(x: Int, y: Int): Int {
                val yy = min(max(y, 0), h - 1) - top + pad
                return m[min(max(yy, 0), mh - 1) * stride + min(max(x, 0), w - 1)].toInt() and 255
            }
            val wipe = b.grade?.let { FloatArray(w + STEP) }
            val step = if (b.fine) 1 else STEP
            // A worn edge fetches its ink from up to this far away; nothing further off can print here.
            val far = if (reach > 0) ceil(reach / 2).toInt() + 1 else 0
            for (y in 0 until rows) {
                val py = y + top
                val sy = py / s
                var from = w
                var to = 0
                for (yy in py - oy - far..py - oy + far) {
                    val r = min(max(min(max(yy, 0), h - 1) - top + pad, 0), mh - 1)
                    if (begin[r] < end[r]) {
                        from = min(from, begin[r])
                        to = max(to, end[r])
                    }
                }
                if (from >= to) continue
                // The outermost columns stand for everything beyond the page.
                from = if (from == 0) 0 else max(0, from + ox - far)
                to = if (to == w) w else min(w, to + ox + far)
                if (from >= to) continue
                // Gradations change slowly along a row, so read every fourth pixel and join the readings.
                if (wipe != null) {
                    val first = from / step * step
                    var last = b.grade.at(first / s, sy)
                    for (x in first until to step step) {
                        val next = b.grade.at((x + step) / s, sy)
                        for (k in 0 until step) wipe[x + k] = last + (next - last) * k / step
                        last = next
                    }
                }
                longGrain.row(sy * .35f, from, to)
                fineGrain.row(sy * .9f + b.shift, from, to)
                // Few rows and few pixels lie on an edge: these are read one by one.
                u1.row(sy * .9f)
                u2.row(sy * .27f)
                v1.row(sy * .9f + b.shift)
                v2.row(sy * .23f + b.shift)
                for (x in from until to) {
                    val mx = x - ox
                    val my = py - oy
                    var a = at(mx, my)
                    if (reach > 0) {
                        val around = at(mx - wide, my) + at(mx + wide, my) + at(mx, my - wide) + at(mx, my + wide)
                        if (around in 1..1019) {
                            val u = (u1.at(x) * .45f + u2.at(x) * .55f - .5f) * reach
                            val v = (v1.at(x) * .45f + v2.at(x) * .55f - .5f) * reach
                            a = at((mx + u).roundToInt(), (my + v).roundToInt())
                        }
                    }
                    if (a == 0) continue
                    var load = wipe?.get(x) ?: 1f
                    if (load <= .002f) continue
                    if (b.edge > 0) {
                        val around = at(mx - near, my) + at(mx + near, my) + at(mx, my - near) + at(mx, my + near)
                        if (around < 1020) load *= 1 + b.edge
                    }
                    val t = tex.at((x * ts).toInt() + b.gx, (py * ts).toInt() + b.gy)
                    val f = longGrain[x] * .6f + fineGrain[x] * .4f
                    load *= (1 - b.grain * (.055f * t + .16f * (f - .5f))) * a / 255f
                    val n = (load * (LOADS / 2)).toInt().coerceIn(0, LOADS)
                    val i = (y * w + x) * 3
                    color[i] *= table[0][n]
                    color[i + 1] *= table[1][n]
                    color[i + 2] *= table[2][n]
                }
            }
        }

        private fun finish(): IntArray {
            val px = IntArray(w * rows)
            val slow = RowNoise(w, .012f / s, 5f)
            val ts = 3f / s
            for (y in 0 until rows) {
                val py = y + top
                slow.row(py / s * .012f, 0, w)
                for (x in 0 until w) {
                    val tooth = 1 + .011f * grains.paper.at((x * ts).toInt() + (py * ts).toInt() / grains.paper.size * 149, (py * ts).toInt()) + (slow[x] - .5f) * .045f
                    val i = (y * w + x) * 3
                    fun c(k: Int) = (color[i + k] * tooth).roundToInt().coerceIn(0, 255)
                    px[y * w + x] = (255 shl 24) or (c(0) shl 16) or (c(1) shl 8) or c(2)
                }
            }
            return px
        }
    }

    /** Value noise read along pixel rows: the lattice is hashed once per cell instead of four times per pixel. */
    private class RowNoise(w: Int, private val step: Float, private val x0: Float) {
        private val line = FloatArray(w)
        private var j = 0
        private var v = 0f
        private var cell = Int.MIN_VALUE
        private var a = 0f
        private var b = 0f

        operator fun get(x: Int) = line[x]

        /** Goes to a row; [at] then reads single pixels of it. */
        fun row(y: Float) {
            j = floor(y).toInt()
            v = (y - j).let { it * it * (3 - 2 * it) }
            cell = Int.MIN_VALUE
        }

        /** Goes to a row and works out the pixels [from] until [to], to be read with [get]. */
        fun row(y: Float, from: Int, to: Int) {
            row(y)
            for (x in from until to) line[x] = at(x)
        }

        fun at(x: Int): Float {
            val p = x * step + x0
            val i = floor(p).toInt()
            if (i != cell) {
                a = hash(i, j) * (1 - v) + hash(i, j + 1) * v
                b = hash(i + 1, j) * (1 - v) + hash(i + 1, j + 1) * v
                cell = i
            }
            val u = (p - i).let { it * it * (3 - 2 * it) }
            return a + (b - a) * u
        }

        private fun hash(x: Int, y: Int): Float {
            var n = x * 374761393 + y * 668265263
            n = (n xor (n ushr 13)) * 1274126177
            return ((n xor (n ushr 16)) and 0xffffff) / 16777216f
        }
    }

    private companion object {
        const val BAND = 160
        const val STEP = 4
        const val LOADS = 2048

    }
}

/**
 * Cuts one block, in dp. [fill] is where the block prints and [erase] takes wood away again; inside a `cut` the two
 * mean the same, because everything drawn there is taken away.
 */
class Stencil(val canvas: Canvas, private val removing: Boolean) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private fun prepare(alpha: Float, erase: Boolean): Paint = paint.apply {
        shader = null
        color = Color.argb((alpha.coerceIn(0f, 1f) * 255).roundToInt(), 0, 0, 0)
        style = Paint.Style.FILL
        xfermode = if (removing || erase) REMOVE else null
    }

    fun fill(path: Path, alpha: Float = 1f) = canvas.drawPath(path, prepare(alpha, false))

    fun erase(path: Path, alpha: Float = 1f) = canvas.drawPath(path, prepare(alpha, true))

    fun stroke(path: Path, width: Float, alpha: Float = 1f, erase: Boolean = false) =
        canvas.drawPath(path, prepare(alpha, erase).apply {
            style = Paint.Style.STROKE
            strokeWidth = width
        })

    fun rect(left: Float, top: Float, right: Float, bottom: Float, alpha: Float = 1f, erase: Boolean = false) =
        canvas.drawRect(left, top, right, bottom, prepare(alpha, erase))

    /** A rectangle whose coverage runs evenly from [from] at its top to [to] at its bottom. */
    fun fade(left: Float, top: Float, right: Float, bottom: Float, from: Float, to: Float, erase: Boolean = false) {
        fun shade(a: Float) = Color.argb((a * 255).roundToInt(), 0, 0, 0)
        canvas.drawRect(left, top, right, bottom, prepare(1f, erase).apply {
            shader = LinearGradient(0f, top, 0f, bottom, shade(from), shade(to), Shader.TileMode.CLAMP)
        })
    }

    private companion object {
        val REMOVE = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }
}

/**
 * A knife-cut line of [width] dp through [points]: it swells mid-stroke, tapers by [start] and [end] (0..1) where the
 * blade enters and lifts, and is never perfectly even.
 */
class CutLine(
    private val points: List<DoubleArray>,
    private val width: Double,
    private val start: Double = .8,
    private val end: Double = .8,
    private val swell: Double = .45,
) {
    fun addTo(path: Path, seed: Double) {
        val p = smooth(points)
        val n = p.size
        if (n < 2) return
        val left = Array(n) { DoubleArray(2) }
        val right = Array(n) { DoubleArray(2) }
        for (i in 0 until n) {
            val t = i / (n - 1.0)
            val a = p[max(0, i - 1)]
            val z = p[min(n - 1, i + 1)]
            val len = sqrt((z[0] - a[0]).pow(2) + (z[1] - a[1]).pow(2)).let { if (it == 0.0) 1.0 else it }
            val dx = (z[0] - a[0]) / len
            val dy = (z[1] - a[1]) / len
            var w = width * (1 - swell * (1 - sin(PI * t))) * (.78 + .44 * noise(p[i][0] * .12 + seed, p[i][1] * .12))
            w *= 1 - start * (1 - smoothstep(0.0, .22, t))
            w *= 1 - end * smoothstep(.72, 1.0, t)
            val j = (noise(i * .35 + seed, 2.0) - .5) * .35 * min(1.0, width)
            left[i] = doubleArrayOf(p[i][0] - dy * (w / 2 + j), p[i][1] + dx * (w / 2 + j))
            right[i] = doubleArrayOf(p[i][0] + dy * (w / 2 - j), p[i][1] - dx * (w / 2 - j))
        }
        path.polygon(left.asList() + right.asList().asReversed())
    }
}

/** Catmull-Rom curve through [p], about one point per 1.2 dp. */
fun smooth(p: List<DoubleArray>): List<DoubleArray> {
    if (p.size < 2) return p
    if (p.size == 2) return List(13) { i ->
        doubleArrayOf(p[0][0] + (p[1][0] - p[0][0]) * i / 12, p[0][1] + (p[1][1] - p[0][1]) * i / 12)
    }
    val out = ArrayList<DoubleArray>()
    for (i in 0 until p.size - 1) {
        val a = p[max(0, i - 1)]
        val b = p[i]
        val c = p[i + 1]
        val d = p[min(p.size - 1, i + 2)]
        val n = max(1, ceil(kotlin.math.hypot(c[0] - b[0], c[1] - b[1]) / 1.2).toInt())
        for (k in 0 until n) {
            val t = k / n.toDouble()
            fun f(j: Int) = .5 * (
                2 * b[j] + (c[j] - a[j]) * t + (2 * a[j] - 5 * b[j] + 4 * c[j] - d[j]) * t * t +
                    (3 * b[j] - a[j] - 3 * c[j] + d[j]) * t * t * t
                )
            out += doubleArrayOf(f(0), f(1))
        }
    }
    out += p.last()
    return out
}

fun Path.polygon(points: List<DoubleArray>) {
    points.forEachIndexed { i, v ->
        if (i == 0) moveTo(v[0].toFloat(), v[1].toFloat()) else lineTo(v[0].toFloat(), v[1].toFloat())
    }
    close()
}

/** Bokashi: ink wiped from load [a] at [y0] to load [b] at [y1], with the level streaks of a damp brush. */
fun bokashi(y0: Double, y1: Double, a: Double = 1.0, b: Double = 0.0, seed: Double = 1.0) = Grade { x, y ->
    val span = if (y1 == y0) 1.0 else y1 - y0
    val streak = (noise(x * .012 + seed, y * .22 + seed) - .5) * .16 + (noise(x * .004 + seed, 3.0) - .5) * .10
    val t = (y - y0) / span + streak * min(1.0, 4 * max(0.0, 1 - abs((y - (y0 + y1) / 2) / span)))
    (a + (b - a) * smoothstep(0.0, 1.0, t)).toFloat()
}
