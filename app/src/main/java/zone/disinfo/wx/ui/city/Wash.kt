package zone.disinfo.wx.ui.city

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import zone.disinfo.wx.data.WeatherDay

/**
 * Rain as green watercolour. It is reckoned dot by dot into a small picture, [STEP] dots to a dp, which is laid down soft: pigment that is thin where it runs out, gathers at its shores
 * and is never quite even. All lengths are in dp. The dots are colours with their strength, as Android keeps them.
 */
internal object Wash {
    /** Where the water stands at one place of the axis: its upper and lower shore, and the middle around which the pigment is deepest. */
    class Column(val top: Float, val foot: Float, val middle: Float)

    const val STEP = 1f

    /** The range of a total [width] by [height]; [at] is asked for every place along it, and answers null where no rain is yet. */
    fun range(width: Int, height: Int, night: Boolean, at: (Float) -> Column?): IntArray {
        val dots = IntArray(width * height)
        // From where to where there is water: it is brushed out at its end.
        val columns = Array(width) { at(it.toFloat()) }
        val last = columns.indexOfLast { it != null }
        for (x in 0 until width) {
            val c = columns[x] ?: continue
            for (y in 0 until height) {
                val sway = (cloud(x * .045f, y * .02f, 3) - .5f) * 5 + (cloud(x * .3f, y * .3f, 5) - .5f) * 1.6f
                val room = c.foot - c.top
                // Thin water keeps its shores: it would be swayed away.
                val inside = minOf(y - c.top, c.foot - y) + sway * (room / 40).coerceAtMost(1f)
                if (inside <= -.5f) continue
                val shore = (inside + .5f).coerceAtMost(1f)
                val half = (if (y < c.middle) c.middle - c.top else c.foot - c.middle).coerceAtLeast(1f)
                val far = abs(y - c.middle) / half
                val deep = exp(-(far / .34f).pow(2))
                val rim = exp(-inside.coerceAtLeast(0f) / 1.6f)
                var strength = .36f + .52f * deep + .16f * rim
                strength *= 1 + (cloud(x * .035f, y * .05f, 7) - .5f) * .5f + (cloud(x * .8f, y * .8f, 9) - .5f) * .3f
                // The brush leaves the paper in streaks.
                val end = (last - x + (cloud(3f, y * .2f, 11) - .5f) * 22) / 16f
                dots[y * width + x] = green(strength.coerceIn(.12f, 1f) * shore * smooth(end), night)
            }
        }
        return dots
    }

    /** The rain of a day hanging from the sky of its print: [inches] make it broad and long, [chance] makes it strong. [seed]: no two days are alike. */
    fun shower(width: Int, height: Int, inches: Double, chance: Double, seed: Int): IntArray {
        val dots = IntArray(width * height)
        val strong = strength(chance)
        if (inches <= 0 || strong <= 0) return dots
        val size = size(inches)
        val half = maxOf(5f, width * .42f * size)
        // Under a broad one there is no room to stand aside.
        val middle = width * (.5f + (hash(seed, 1, 2) - .5f) * .4f * (1 - size))
        val foot = height * (.5f + .32f * size)
        for (x in 0 until width) {
            val streak = cloud(x * .22f, 0f, seed + 3)
            val side = half - abs(x - middle)
            for (y in 0 until height) {
                val edge = side + (cloud(x * .1f, y * .06f, seed + 5) - .5f) * minOf(9f, half)
                val low = foot + (streak - .5f) * height * .3f - y
                if (edge <= 0 || low <= 0) continue
                val soft = smooth(edge / 6) * smooth(low / (height * .22f))
                val body = .72f + (streak - .5f) * .5f + (cloud(x * .3f, y * .05f, seed + 8) - .5f) * .5f
                dots[y * width + x] = green((body * soft).coerceIn(0f, 1f) * (.35f + .65f * strong), false, strong)
            }
        }
        return dots
    }

    /** How broad the rain of so many inches hangs, 0 to 1. */
    fun size(inches: Double): Float = sqrt(inches / 1.1).coerceIn(0.0, 1.0).toFloat()

    /** How strong a chance of so many in a hundred is painted, 0 to 1. */
    fun strength(chance: Double): Float = (chance / 100).coerceIn(0.0, 1.0).pow(1.7).toFloat()

    /** Thin pigment is light and lets the paper through, thick is deep; by night it is a pale body colour that lies on the dark. [cover]: how much of it holds at most. */
    private fun green(strength: Float, night: Boolean, cover: Float = 1f): Int {
        if (strength <= 0) return 0
        val s = strength.coerceAtMost(1f)
        val (from, to) = if (night) NIGHT else DAY
        val a = ((if (night) .75f * s else 1 - (1 - s).pow(2.4f)) * (.4f + .6f * cover) * 255).roundToInt()
        fun mix(shift: Int) = ((from shr shift and 255) + ((to shr shift and 255) - (from shr shift and 255)) * s).roundToInt() shl shift
        return a shl 24 or mix(16) or mix(8) or mix(0)
    }

    private val DAY = 0x9bbf98 to 0x154727
    private val NIGHT = 0x5f8f74 to 0x98c8a6

    private fun smooth(x: Float) = x.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    private fun hash(x: Int, y: Int, seed: Int): Float {
        var h = x * 374761393 + y * 668265263 + seed * 1274126177
        h = (h xor (h ushr 13)) * 1103515245
        return ((h xor (h ushr 16)) and 0xffff) / 65535f
    }

    /** Soft unevenness, 0 to 1. */
    private fun cloud(x: Float, y: Float, seed: Int): Float {
        val i = floor(x).toInt()
        val j = floor(y).toInt()
        val f = smooth(x - i)
        val g = smooth(y - j)
        val upper = hash(i, j, seed) * (1 - f) + hash(i + 1, j, seed) * f
        val lower = hash(i, j + 1, seed) * (1 - f) + hash(i + 1, j + 1, seed) * f
        return upper * (1 - g) + lower * g
    }
}

/** A wash that has been painted once and is laid down again as long as nothing changes: painting takes longer than a frame may. */
internal class WashSheet {
    private var key: Any? = null
    private var sheet: ImageBitmap? = null

    /** Lays the wash of [key] over [place]; [paint] gets its size in dots. */
    fun DrawScope.lay(key: Any, place: Rect, paint: (Int, Int) -> IntArray) {
        val width = (place.width / density * Wash.STEP).roundToInt()
        val height = (place.height / density * Wash.STEP).roundToInt()
        if (width < 1 || height < 1) return
        val whole = Triple(key, width, height)
        val made = sheet?.takeIf { this@WashSheet.key == whole } ?: Bitmap.createBitmap(paint(width, height), width, height, Bitmap.Config.ARGB_8888).asImageBitmap().also {
            sheet = it
            this@WashSheet.key = whole
        }
        drawImage(made, dstOffset = IntOffset(place.left.roundToInt(), place.top.roundToInt()), dstSize = IntSize(place.width.roundToInt(), place.height.roundToInt()), filterQuality = FilterQuality.Medium)
    }
}

/** What rains on a day of Ten days. Null in [PageDay] on a dry day, and on one whose fall is not rain. */
internal class DayRain(val inches: Double, val chance: Double)

internal fun dayRain(d: WeatherDay): DayRain? {
    val inches = d.precipIn ?: return null
    val chance = d.pop ?: return null
    return DayRain(inches, chance).takeIf { inches >= .01 && chance >= 20 && !SkyRule.snow(d) && d.precipType != "ice" }
}
