package zone.disinfo.wx.ui.city

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import zone.disinfo.wx.data.WeatherDay

/**
 * Watercolour: rain in green, a total of snow in blue, wind in thinned ink, a temperature in the colour of its warmth. It is reckoned dot by dot into a small picture, [STEP] dots to a dp, which is laid down soft: pigment that is thin where it runs out, gathers at its shores
 * and is never quite even. All lengths are in dp. The dots are colours with their strength, as Android keeps them.
 */
internal object Wash {
    /** Where the water stands at one place of the axis: its upper and lower shore, and the middle around which the pigment is deepest; from [high] to [low] if that is known. */
    class Column(val top: Float, val foot: Float, val middle: Float, val high: Float = Float.NaN, val low: Float = Float.NaN)

    const val STEP = 1f

    /** The colours of the brush, by day and by night, each from thin to thick. */
    enum class Pigment(val day: Pair<Int, Int>, val night: Pair<Int, Int>) {
        Rain(0x9bbf98 to 0x154727, 0x5f8f74 to 0x98c8a6),
        Snow(0x9dbbd2 to 0x1c4a7e, 0x5f82ad to 0xa6c6ea),
        /** Thinned ink. */
        Wind(0xa9afba to 0x2c3448, 0x69748c to 0xc4cddd),
    }

    /** Degrees Fahrenheit and the pigment there, by day and by night: violet and blue in the cold, ochre where it is mild, vermilion in the heat. */
    private val WARMTH = listOf(
        5f to ((0xa3a4cc to 0x34347c) to (0x6a6cae to 0xb4b6ea)),
        32f to ((0x93b3d0 to 0x1d4a82) to (0x5f82ad to 0xa6c6ea)),
        49f to ((0x9cc0bd to 0x1f6068) to (0x4f8f90 to 0xa3d6d0)),
        65f to ((0xdccb8e to 0x9a7420) to (0xa08a4a to 0xe8d08a)),
        80f to ((0xe3a877 to 0xb0481f) to (0xb0703f to 0xf0b080)),
        96f to ((0xdb8470 to 0x94201c) to (0xa8503f to 0xf09a84)),
    )

    /** The pigment of a temperature, in degrees Fahrenheit. */
    fun warmth(f: Float, night: Boolean): Pair<Int, Int> {
        fun of(i: Int) = WARMTH[i].second.let { if (night) it.second else it.first }
        val i = WARMTH.indexOfLast { it.first <= f }
        if (i < 0) return of(0)
        if (i == WARMTH.lastIndex) return of(i)
        val t = (f - WARMTH[i].first) / (WARMTH[i + 1].first - WARMTH[i].first)
        fun mix(a: Int, b: Int) = listOf(16, 8, 0).sumOf { shift -> ((a shr shift and 255) + ((b shr shift and 255) - (a shr shift and 255)) * t).roundToInt() shl shift }
        return mix(of(i).first, of(i + 1).first) to mix(of(i).second, of(i + 1).second)
    }

    /** The range of a total [width] by [height]; [at] is asked for every place along it, and answers null where no rain is yet. */
    fun range(width: Int, height: Int, pigment: Pigment, night: Boolean, at: (Float) -> Column?): IntArray = (if (night) pigment.night else pigment.day).let { colours -> range(width, height, { colours }, night, at = at) }

    /** The same with colours of its own at every height, each from thin to thick. */
    fun range(width: Int, height: Int, pigment: (Int) -> Pair<Int, Int>, night: Boolean, /** How far the brush tears where it leaves the paper. */ tear: Float = 1f, at: (Float) -> Column?): IntArray {
        val colours = Array(height, pigment)
        val dots = IntArray(width * height)
        // From where to where there is water: it is brushed out at its end.
        val columns = Array(width) { at(it.toFloat()) }
        val last = columns.indexOfLast { it != null }
        for (x in 0 until width) {
            val c = columns[x] ?: continue
            // On a steep shore the water is as far from it as it is straight across, not downwards.
            val upper = slant(columns, x, last) { it.top }
            val lower = slant(columns, x, last) { it.foot }
            for (y in 0 until height) {
                val sway = (cloud(x * .045f, y * .02f, 3) - .5f) * 5 + (cloud(x * .3f, y * .3f, 5) - .5f) * 1.6f
                val room = c.foot - c.top
                // Thin water keeps its shores: it would be swayed away.
                val inside = minOf((y - c.top) * upper, (c.foot - y) * lower) + sway * (room / 40).coerceAtMost(1f)
                if (inside <= -.5f) continue
                val shore = (inside + .5f).coerceAtMost(1f)
                val half = (if (y < c.middle) c.middle - c.top else c.foot - c.middle).coerceAtLeast(1f)
                val far = abs(y - c.middle) / half
                val core = if (c.high.isNaN()) .34f else ((if (y < c.middle) c.middle - c.high else c.low - c.middle) * 1.15f / half).coerceIn(.2f, .8f)
                val deep = exp(-(far / core).pow(2))
                val rim = exp(-inside.coerceAtLeast(0f) / 1.6f)
                var strength = .36f + .52f * deep + .16f * rim
                strength *= 1 + (cloud(x * .035f, y * .05f, 7) - .5f) * .5f + (cloud(x * .8f, y * .8f, 9) - .5f) * .3f
                // The brush leaves the paper unevenly: long tears, short ones in them, and grains of dry paper between.
                val torn = (cloud(3f, y * .043f, 11) - .5f) * 26 + (cloud(5f, y * .13f, 13) - .5f) * 11 + (cloud(x * .12f, y * .55f, 15) - .5f) * 9
                val end = (last - x - 4 + torn * tear) / 24f
                dots[y * width + x] = dot(colours[y], strength.coerceIn(.12f, 1f) * shore * smooth(end) * smooth((last - x) / 7f), night)
            }
        }
        return dots
    }

    /**
     * The rain of a day hanging from the sky of its print, right of the middle and a little aslant: [inches] make it broad, [chance] makes it strong. It falls in threads of unequal length that thin out before the ground, and the
     * picture stays to be seen through it. [seed]: no two days are alike.
     */
    fun shower(width: Int, height: Int, inches: Double, chance: Double, seed: Int): IntArray {
        val dots = IntArray(width * height)
        val strong = strength(chance)
        if (inches <= 0 || strong <= 0) return dots
        val broad = width * size(inches)
        val right = minOf(width * .64f + broad / 2, width * .9f)
        val left = right - broad
        val soft = minOf(9f, broad * .36f)
        for (y in 0 until height) for (x in 0 until width) {
            // Along a thread, which leans; its shore wanders like that of water.
            val along = x + y * .13f
            val at = x + (y - height * .2f) * .13f + (cloud(y * .07f, x * .03f, seed) - .5f) * minOf(18f, broad * .42f) + (cloud(y * .3f, x * .12f, seed + 1) - .5f) * minOf(7f, broad * .2f)
            val side = smooth((at - left + soft / 2) / (soft * 1.5f)) * smooth((right + soft / 2 - at) / (soft * 1.5f))
            if (side <= 0) continue
            val thread = cloud(along * .6f, y * .018f, seed + 3)
            val fine = cloud(along * 1.7f, y * .04f, seed + 4)
            val foot = height * (.64f + .08f * minOf(1f, inches.toFloat() / .8f) + (thread - .5f) * .34f + (fine - .5f) * .12f)
            val fall = smooth((foot - y) / (foot - height * .1f)).pow(.85f)
            var deep = side * fall * (.26f + .86f * strong) * (.3f + .75f * thread + .55f * fine) * (.45f + .55f * smooth(y / (height * .12f)))
            deep *= 1 + (cloud(x * .06f, y * .05f, seed + 5) - .5f) * .8f + (cloud(x * .9f, y * .9f, seed + 6) - .5f) * .25f
            dots[y * width + x] = thin(deep.coerceIn(0f, .9f))
        }
        return dots
    }

    private inline fun slant(columns: Array<Column?>, x: Int, last: Int, of: (Column) -> Float): Float {
        val a = columns[maxOf(0, x - 1)]
        val b = columns[minOf(last, x + 1)]
        if (a == null || b == null) return 1f
        val rise = (of(b) - of(a)) / 2
        return 1 / sqrt(1 + rise * rise)
    }

    /** How much of the breadth of a print the rain of so many inches takes, 0 to 1. */
    fun size(inches: Double): Float = (.75 * (inches / 1.3).pow(.68)).coerceIn(.08, .8).toFloat()

    /** How strong a chance of so many in a hundred is painted, 0 to 1. */
    fun strength(chance: Double): Float = (chance / 100).coerceIn(0.0, 1.0).pow(1.25).toFloat()

    /** Thin pigment is light and lets the paper through, thick is deep; by night it is a pale body colour that lies on the dark. */
    private fun dot(colours: Pair<Int, Int>, strength: Float, night: Boolean): Int {
        if (strength <= 0) return 0
        val s = strength.coerceAtMost(1f)
        val (from, to) = colours
        val a = ((if (night) .75f * s else 1 - (1 - s).pow(2.4f)) * 255).roundToInt()
        fun mix(shift: Int) = ((from shr shift and 255) + ((to shr shift and 255) - (from shr shift and 255)) * s).roundToInt() shl shift
        return a shl 24 or mix(16) or mix(8) or mix(0)
    }

    /** Green water, pale where it is thin, and never so deep that nothing is seen through it. */
    private fun thin(deep: Float): Int {
        val a = (255 * .84f * (1 - exp(-1.9f * deep))).roundToInt()
        if (a <= 0) return 0
        fun mix(from: Int, to: Int) = (from + (to - from) * deep).roundToInt()
        return a shl 24 or (mix(0x6f, 0x16) shl 16) or (mix(0x9c, 0x4c) shl 8) or mix(0x7a, 0x2c)
    }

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

/** A wash that has been painted once and is laid down again as long as nothing changes. Painting takes longer than a frame may, so it is done aside, in [scope], and the wash is there a moment later. */
internal class WashSheet(private val scope: CoroutineScope) {
    private var asked: Any? = null
    private var work: Job? = null
    private var sheet by mutableStateOf<Pair<Any, ImageBitmap>?>(null)

    /** Lays the wash of [key] over [place]; [paint] gets its size in dots, and is asked by a worker. */
    fun DrawScope.lay(key: Any, place: Rect, paint: (Int, Int) -> IntArray) {
        val width = (place.width / density * Wash.STEP).roundToInt()
        val height = (place.height / density * Wash.STEP).roundToInt()
        if (width < 1 || height < 1) return
        val whole = Triple(key, width, height)
        if (asked != whole) {
            asked = whole
            work?.cancel()
            work = scope.launch {
                sheet = whole to withContext(Dispatchers.Default) { Bitmap.createBitmap(paint(width, height), width, height, Bitmap.Config.ARGB_8888).asImageBitmap() }
            }
        }
        val made = sheet?.takeIf { it.first == whole }?.second ?: return
        drawImage(made, dstOffset = IntOffset(place.left.roundToInt(), place.top.roundToInt()), dstSize = IntSize(place.width.roundToInt(), place.height.roundToInt()), filterQuality = FilterQuality.Medium)
    }
}

/** What rains on a day of Ten days. Null in [PageDay] on a day whose words tell no rain ([DayWords]), and on one whose fall is not rain. */
internal class DayRain(val inches: Double, val chance: Double)

internal fun dayRain(d: WeatherDay): DayRain? {
    val inches = d.precipIn ?: return null
    val chance = d.pop ?: return null
    return DayRain(inches, chance).takeIf { inches >= .01 && (chance.roundToInt() >= DayWords.MAYBE || SkyRule.day(d).weather in SkyRule.FALLS) && !SkyRule.snow(d) && d.precipType != "ice" }
}
