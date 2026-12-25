package zone.disinfo.wx.city.press

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A picture as whole numbers, ARGB. */
internal class Pixels(val width: Int, val height: Int, val dots: IntArray) {
    init {
        require(dots.size == width * height) { "$width x $height is not ${dots.size}" }
    }
}

/** Pictures of the system. */
internal interface PictureCase {
    fun read(file: ByteArray): Pixels?
    fun bitmap(file: ByteArray): Bitmap?
    fun bitmap(picture: Pixels): Bitmap
    fun file(picture: Pixels): ByteArray

    object System : PictureCase {
        override fun read(file: ByteArray): Pixels? = bitmap(file)?.let { b ->
            Pixels(b.width, b.height, IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }).also { b.recycle() }
        }

        override fun bitmap(file: ByteArray): Bitmap? = BitmapFactory.decodeByteArray(file, 0, file.size)

        override fun bitmap(picture: Pixels): Bitmap = Bitmap.createBitmap(picture.dots, picture.width, picture.height, Bitmap.Config.ARGB_8888)

        override fun file(picture: Pixels): ByteArray = ByteArrayOutputStream().also { out ->
            bitmap(picture).apply { compress(Bitmap.CompressFormat.JPEG, 94, out) }.recycle()
        }.toByteArray()
    }
}

internal object FirstPicture {
    private const val COLUMNS = 12
    private const val ROWS = 26
    /** So far beyond its edge, in parts of its width, the picture still goes on; from there on there is only soft colour. */
    private const val EDGE = .03
    private const val SOFT = .12
    private const val WIDEST = 1600

    /**
     * [picture] as it lies in a window of [width] x [height] dp, at [place] (left, top, right, bottom in dp), for the whole window. The old page
     * of a city is narrower than a wide window: beside it its own colours go on softly.
     */
    fun fill(picture: Pixels, width: Double, height: Double, place: FloatArray, /** Only its colours, nothing that stands anywhere. */ isSoft: Boolean = false): Pixels {
        val dots = min(picture.width / (place[2] - place[0]).toDouble(), WIDEST / max(width, height))
        val w = max(1, (width * dots).roundToInt())
        val h = max(1, (height * dots).roundToInt())
        val out = IntArray(w * h)
        val blots = blots(picture)
        val dx = picture.width / ((place[2] - place[0]) * dots)
        val dy = picture.height / ((place[3] - place[1]) * dots)
        for (y in 0 until h) for (x in 0 until w) {
            // The place in the picture, 0..1 across it.
            val u = (x + .5) * dx - place[0] * dots * dx
            val v = (y + .5) * dy - place[1] * dots * dy
            val beyond = max(max(-u, u - picture.width), max(-v, v - picture.height)) / picture.width
            val soft = if (isSoft) 1.0 else clamp((beyond - EDGE) / SOFT, 0.0, 1.0)
            var c = 255 shl 24
            for (j in 0..2) {
                val near = if (soft < 1) at(picture.width, picture.height, u - .5, v - .5) { (picture.dots[it] shr (16 - 8 * j) and 255).toDouble() } else 0.0
                val far = if (soft > 0) at(COLUMNS, ROWS, u * COLUMNS / picture.width - .5, v * ROWS / picture.height - .5) { blots[it * 3 + j].toDouble() } else 0.0
                c = c or ((near + (far - near) * soft).roundToInt().coerceIn(0, 255) shl (16 - 8 * j))
            }
            out[y * w + x] = c
        }
        return Pixels(w, h, out)
    }

    /** Between four dots; beyond the edge the outermost goes on. */
    private inline fun at(w: Int, h: Int, x: Double, y: Double, of: (Int) -> Double): Double {
        val cx = clamp(x, 0.0, w - 1.0)
        val cy = clamp(y, 0.0, h - 1.0)
        val x0 = floor(cx).toInt()
        val y0 = floor(cy).toInt()
        val x1 = min(w - 1, x0 + 1)
        val y1 = min(h - 1, y0 + 1)
        val top = of(y0 * w + x0).let { it + (of(y0 * w + x1) - it) * (cx - x0) }
        val low = of(y1 * w + x0).let { it + (of(y1 * w + x1) - it) * (cx - x0) }
        return top + (low - top) * (cy - y0)
    }

    private fun blots(p: Pixels): FloatArray {
        val sum = FloatArray(COLUMNS * ROWS * 3)
        val count = IntArray(COLUMNS * ROWS)
        for (y in 0 until p.height) for (x in 0 until p.width) {
            val k = y * ROWS / p.height * COLUMNS + x * COLUMNS / p.width
            count[k]++
            for (j in 0..2) sum[k * 3 + j] += (p.dots[y * p.width + x] shr (16 - 8 * j) and 255).toFloat()
        }
        for (i in sum.indices) sum[i] = sum[i] / max(1, count[i / 3])
        return sum
    }

    /** What a chip gives: four bytes a dot, red first, from the lowest row up. */
    fun upright(bytes: ByteBuffer, w: Int, h: Int): Pixels {
        val row = ByteArray(w * 4)
        val out = IntArray(w * h)
        for (y in 0 until h) {
            bytes.position((h - 1 - y) * w * 4)
            bytes.get(row)
            for (x in 0 until w) out[y * w + x] = 255 shl 24 or (row[x * 4].toInt() and 255 shl 16) or (row[x * 4 + 1].toInt() and 255 shl 8) or (row[x * 4 + 2].toInt() and 255)
        }
        return Pixels(w, h, out)
    }
}
