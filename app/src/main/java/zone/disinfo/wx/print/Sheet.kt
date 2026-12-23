package zone.disinfo.wx.print

/**
 * One finished picture before it is printed: every block, and every cut in the order it was made. It holds no pixels
 * and no Android objects, so both ways of printing ([PressGl], [PressCpu]) work from the same list. Sizes are in dp.
 */
class Sheet(
    val width: Int,
    val height: Int,
    val seed: Int,
    /** How dry the key block is: 0 full of ink, 1.5 tired. */
    val thirst: Float,
    val blocks: List<Block>,
    val steps: List<Step>,
)

/** What a plank leaves in a flat colour, all as parts of the load. */
class Plank(
    val name: String,
    val grain: Float, val pitch: Float, val hairs: Float,
    val flecks: Float, val fleckAngle: Float,
    val felt: Float, val teeth: Float, val uneven: Float, val figure: Float,
    val breaks: Float, val pricks: Float, val arcs: Float, val feltSize: Float,
)

/** One ink on one piece of wood. [plank] is null for a key block, which prints lines. */
class Block(
    val name: String,
    /** Density of red, green and blue at full load: the natural logarithm of paper over ink. */
    val ink: FloatArray,
    val plank: Plank?,
    val slipX: Float, val slipY: Float, val turn: Float, val slant: Float,
    val shift: Float, val ringX: Float, val ringY: Float, val flat: Float,
    val offsets: IntArray,
    val strength: Float,
    val flaws: Float,
) {
    val isKey get() = plank == null
}

/** Outlines as x, y, x, y ... Shapes are shared between cuts, so keep one object per outline. */
class Shape(val lines: List<Line>) {
    class Line(val points: FloatArray, val closed: Boolean)

    var left = Float.MAX_VALUE; private set
    var top = Float.MAX_VALUE; private set
    var right = -Float.MAX_VALUE; private set
    var bottom = -Float.MAX_VALUE; private set

    init {
        for (l in lines) for (i in 0 until l.points.size - 1 step 2) {
            left = minOf(left, l.points[i]); right = maxOf(right, l.points[i])
            top = minOf(top, l.points[i + 1]); bottom = maxOf(bottom, l.points[i + 1])
        }
    }
}

/** One stroke of work on a block: a filled shape, or its outline when [stroke] is above 0; [erase] takes wood away. */
class Cut(val shape: Shape, val stroke: Float = 0f, val erase: Boolean = false, val alpha: Float = 1f)

sealed class Step(val cuts: List<Cut>) {
    /** Adds [cuts] to a block. [rough] is the unsteadiness of the knife in dp. A [wash] replaces the even [load]. */
    class Print(val block: Int, cuts: List<Cut>, val rough: Float, val load: Float, val wash: Wash? = null) : Step(cuts)

    /** Cuts the shape out of every block made so far. */
    class Reserve(cuts: List<Cut>, val spareKey: Boolean = false) : Step(cuts)
}

/**
 * Ink put on by hand and wiped. [load] says how much was put where, on a grid of 1 dp whose row j, column i lies at
 * x = [left] + i, y = [top] + j + [path] (i): the brush goes along [path]. [on] marks where there is wood under the brush.
 */
class Wash(
    val left: Int, val top: Int, val columns: Int, val rows: Int,
    val path: FloatArray, val load: FloatArray, val on: BooleanArray,
    /** How far the brush drags, dp. */
    val drag: Float,
    /** 0 a damp fade, 1 single hairs. */
    val streaks: Float,
    /** Above 0 the tone is cut into this many flats. */
    val flats: Int,
    /** Rows of hair per dp. */
    val hair: Float,
)

/** Coverage of a cut inside its own box, in page pixels. [from] and [to] bound the ink of every row. */
class Mask(val x: Int, val y: Int, val w: Int, val h: Int, val data: ByteArray) {
    val from = IntArray(h)
    val to = IntArray(h)

    init {
        for (j in 0 until h) {
            var a = j * w
            var b = a + w
            while (a < b && data[a].toInt() == 0) a++
            while (b > a && data[b - 1].toInt() == 0) b--
            from[j] = x + a - j * w
            to[j] = x + b - j * w
        }
    }

    /** Coverage of a page pixel, 0 to 1. */
    fun at(px: Int, py: Int): Float {
        val i = px - x
        val j = py - y
        return if (i < 0 || j < 0 || i >= w || j >= h) 0f else (data[j * w + i].toInt() and 255) / 255f
    }
}

/** Turns cuts into coverage. One object serves one thread at a time. [close] gives back what it kept between cuts. */
fun interface Cutter : AutoCloseable {
    /** Fills [out], [w] by [h], with the part of the page that begins at pixel ([x], [y]) at [scale] px per dp. */
    fun cut(cuts: List<Cut>, scale: Float, x: Int, y: Int, w: Int, h: Int, out: ByteArray)

    override fun close() {}
}

/** The box a list of cuts can print in, limited to a part of the page. Null if nothing falls inside. */
internal fun boxOf(cuts: List<Cut>, scale: Float, left: Int, top: Int, right: Int, bottom: Int): IntArray? {
    var a = Float.MAX_VALUE
    var b = Float.MAX_VALUE
    var c = -Float.MAX_VALUE
    var d = -Float.MAX_VALUE
    for (k in cuts) if (!k.erase) {
        val e = k.stroke / 2 + .7f
        a = minOf(a, k.shape.left - e); b = minOf(b, k.shape.top - e)
        c = maxOf(c, k.shape.right + e); d = maxOf(d, k.shape.bottom + e)
    }
    if (a > c) return null
    val box = intArrayOf(
        maxOf(left, kotlin.math.floor(a * scale).toInt() - 1), maxOf(top, kotlin.math.floor(b * scale).toInt() - 1),
        minOf(right, kotlin.math.ceil(c * scale).toInt() + 1), minOf(bottom, kotlin.math.ceil(d * scale).toInt() + 1),
    )
    return box.takeIf { it[0] < it[2] && it[1] < it[3] }
}
