package zone.disinfo.wx.ui.city

import android.content.Context
import androidx.compose.ui.graphics.Path
import kotlin.math.hypot
import org.json.JSONObject

/** The drawn figures of the big number, as the web page has them. Everything is told in shares of their height. */
internal class Numeral(text: String) {
    private class Contour(val startX: Float, val startY: Float, val curves: FloatArray)
    private class Figure(val width: Float, val outlines: List<Contour>)

    private val figures: Map<Char, Figure>
    private val gaps: Map<String, Float>

    init {
        val all = JSONObject(text)
        val g = all.getJSONObject("g")
        figures = g.keys().asSequence().associate { name ->
            val a = g.getJSONArray(name)
            name[0] to Figure(
                a.getDouble(0).toFloat() / HIGH,
                List(a.length() - 1) { i ->
                    val o = a.getString(i + 1).split(' ', ',').map { it.toFloat() / 10 / HIGH }.toFloatArray()
                    Contour(o[0], o[1], curves(o))
                },
            )
        }
        val k = all.getJSONObject("k")
        gaps = k.keys().asSequence().associateWith { k.getDouble(it).toFloat() / HIGH }
    }

    /** Calls [put] for every figure of [text] and the degree sign, if it has one, with its left edge; gives the width of all. */
    private fun lay(text: String, degrees: Boolean = true, put: (Figure, Float) -> Unit = { _, _ -> }): Float {
        var x = 0f
        text.forEachIndexed { i, c ->
            if (c == '.') {
                put(POINT, x + 5 / HIGH)
                x += 25.5f / HIGH
                return@forEachIndexed
            }
            if (i > 0 && text[i - 1] != '.') x += gaps[text.substring(i - 1, i + 1)] ?: 0f
            val f = figures.getValue(c)
            put(f, x)
            x += f.width
        }
        if (!degrees) return x
        x += (DEGREE[text.last()] ?: 6f) / HIGH
        val degree = figures.getValue('°')
        put(degree, x)
        return x + degree.width
    }

    fun width(value: Int): Float = lay(value.toString())

    fun width(text: String, degrees: Boolean): Float = lay(text, degrees)

    /** [value] with its upper left corner at 0, 0 and figures so [high], in pixels. */
    fun path(value: Int, high: Float): Path = path(value.toString(), true, high)

    fun path(text: String, degrees: Boolean, high: Float): Path = Path().also { path ->
        lay(text, degrees) { f, x ->
            for (o in f.outlines) {
                path.moveTo((x + o.startX) * high, o.startY * high)
                val c = o.curves
                for (i in c.indices step 6) path.cubicTo((x + c[i]) * high, c[i + 1] * high, (x + c[i + 2]) * high, c[i + 3] * high, (x + c[i + 4]) * high, c[i + 5] * high)
                path.close()
            }
        }
    }

    companion object {
        private const val HIGH = 100f
        /** The point was never cut with the figures: a small leaning lozenge of the same knife. */
        private val POINT = floatArrayOf(7f, 82.5f, 14.5f, 90.5f, 7.5f, 100.6f, 0f, 92.4f).map { it / HIGH }.toFloatArray().let { o ->
            Figure(14.5f / HIGH, listOf(Contour(o[0], o[1], curves(o))))
        }
        /** The cosine of the bend from which on a point is a corner. */
        private const val CORNER = .91f
        /** So many times longer than its neighbour a side is a straight stroke. */
        private const val STRAIGHT = 2.6f

        /**
         * The outline through these points (x, y, x, y ..) as curves, six numbers each: two handles and the end. The points stand close enough for a number of 70 dp; a larger one would
         * show their sides. Corners stay corners and straight strokes straight.
         */
        fun curves(o: FloatArray): FloatArray {
            val n = o.size / 2
            val long = FloatArray(n)
            val dx = FloatArray(n)
            val dy = FloatArray(n)
            // Side i goes from point i to the next one.
            for (i in 0 until n) {
                val j = (i + 1) % n
                val x = o[2 * j] - o[2 * i]
                val y = o[2 * j + 1] - o[2 * i + 1]
                long[i] = hypot(x, y).coerceAtLeast(1e-6f)
                dx[i] = x / long[i]
                dy[i] = y / long[i]
            }
            /** The way of the outline at point i, as side [side] sees it. */
            fun way(i: Int, side: Int): Pair<Float, Float> {
                val a = (i + n - 1) % n
                if (dx[a] * dx[i] + dy[a] * dy[i] < CORNER) return dx[side] to dy[side]
                if (long[a] > STRAIGHT * long[i]) return dx[a] to dy[a]
                if (long[i] > STRAIGHT * long[a]) return dx[i] to dy[i]
                // That of a circle through the point and its two neighbours.
                val x = dx[a] * long[i] + dx[i] * long[a]
                val y = dy[a] * long[i] + dy[i] * long[a]
                return hypot(x, y).let { x / it to y / it }
            }
            val out = FloatArray(n * 6)
            for (i in 0 until n) {
                val j = (i + 1) % n
                val (ax, ay) = way(i, i)
                val (bx, by) = way(j, i)
                val h = long[i] / 3
                floatArrayOf(o[2 * i] + ax * h, o[2 * i + 1] + ay * h, o[2 * j] - bx * h, o[2 * j + 1] - by * h, o[2 * j], o[2 * j + 1]).copyInto(out, i * 6)
            }
            return out
        }

        /** The room before the degree sign, by the figure it follows. */
        private val DEGREE = mapOf('0' to 4f, '1' to 7f, '2' to 6f, '3' to 6f, '4' to 6f, '5' to 7f, '6' to 9f, '7' to 6.5f, '8' to 5.5f, '9' to 4.5f)

        @Volatile private var cached: Numeral? = null

        fun of(context: Context): Numeral = cached ?: synchronized(this) {
            cached ?: Numeral(context.applicationContext.assets.open("page/digits.json").use { String(it.readBytes()) }).also { cached = it }
        }
    }
}
