package zone.disinfo.wx.print

import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.min

/** Cuts the bounding box of every shape, with even coverage where a pixel is only partly inside. No Android needed. */
internal class BoxCutter : Cutter {
    override fun cut(cuts: List<Cut>, scale: Float, x: Int, y: Int, w: Int, h: Int, out: ByteArray) {
        out.fill(0)
        for (k in cuts) {
            val e = k.stroke / 2
            fun part(a: Float, b: Float, p: Int) = max(0f, min((b + e) * scale, p + 1f) - max((a - e) * scale, p.toFloat()))
            val rows = max(0, ((k.shape.top - e) * scale).toInt() - 1 - y)..min(h - 1, ((k.shape.bottom + e) * scale).toInt() + 1 - y)
            val columns = max(0, ((k.shape.left - e) * scale).toInt() - 1 - x)..min(w - 1, ((k.shape.right + e) * scale).toInt() + 1 - x)
            for (j in rows) for (i in columns) {
                val c = part(k.shape.left, k.shape.right, x + i) * part(k.shape.top, k.shape.bottom, y + j) * k.alpha
                val had = (out[j * w + i].toInt() and 255) / 255f
                out[j * w + i] = (255 * if (k.erase) had * (1 - c) else had + c * (1 - had)).toInt().toByte()
            }
        }
    }
}

/** Makes [BoxCutter]s and counts them. [before] runs ahead of every cut. */
internal class CountedCutters(private val before: () -> Unit = {}) : () -> Cutter {
    val made = AtomicInteger()
    val closed = AtomicInteger()
    /** The most rows ever cut at once. */
    val rows = AtomicInteger()

    override fun invoke(): Cutter {
        made.incrementAndGet()
        val boxes = BoxCutter()
        return object : Cutter {
            override fun cut(cuts: List<Cut>, scale: Float, x: Int, y: Int, w: Int, h: Int, out: ByteArray) {
                before()
                rows.accumulateAndGet(h, ::max)
                boxes.cut(cuts, scale, x, y, w, h, out)
            }

            override fun close() {
                closed.incrementAndGet()
            }
        }
    }
}

internal fun box(left: Float, top: Float, right: Float, bottom: Float) =
    Cut(Shape(listOf(Shape.Line(floatArrayOf(left, top, right, top, right, bottom, left, bottom), true))))

internal val PLANK = Plank("test", .1f, 1f, .1f, .05f, 20f, .05f, .05f, .1f, .05f, .1f, .1f, .05f, 1f)

internal fun block(ink: FloatArray, key: Boolean = false, slip: Float = 0f, seed: Int = 5) = Block(
    "test", ink, PLANK.takeIf { !key }, slip, -slip, 0f, 0f, 3.3f, 10f, 20f, 0f, intArrayOf(seed, seed * 2, seed * 3, seed * 4), 1f, 0f,
)

/** 60 x 70 dp: a wiped sky, two blocks that overlap, a hole cut in both, and a line. */
internal fun smallSheet(): Sheet {
    val wash = Wash(
        0, 0, 60, 30, FloatArray(60), FloatArray(60 * 30) { 1 - it / 60 / 30f }, BooleanArray(60 * 30) { true }, 8f, .5f, 0, 1f,
    )
    return Sheet(
        60, 70, 7, .5f,
        listOf(
            block(floatArrayOf(.9f, .5f, .2f)), block(floatArrayOf(.1f, .6f, .8f), slip = .4f, seed = 9),
            block(floatArrayOf(1.3f, 1.3f, 1.2f), key = true), block(floatArrayOf(.5f, .5f, .5f), seed = 13),
        ),
        listOf(
            Step.Print(3, listOf(box(0f, 0f, 60f, 30f)), .2f, 1f, wash),
            Step.Print(0, listOf(box(5f, 35f, 40f, 60f)), .3f, 1f),
            Step.Print(1, listOf(box(25f, 35f, 55f, 60f)), .3f, 1f),
            Step.Reserve(listOf(box(28f, 42f, 36f, 50f))),
            Step.Print(2, listOf(box(4f, 64f, 56f, 66f)), 0f, 1f),
        ),
    )
}

/** Average of red, green and blue over a part of a picture that is [w] pixels wide. */
internal fun IntArray.mean(w: Int, x: IntRange, y: IntRange): Double {
    var sum = 0.0
    for (j in y) for (i in x) this[j * w + i].let { sum += (it shr 16 and 255) + (it shr 8 and 255) + (it and 255) }
    return sum / 3 / x.count() / y.count()
}
