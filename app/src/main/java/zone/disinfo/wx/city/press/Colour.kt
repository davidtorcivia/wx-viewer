package zone.disinfo.wx.city.press

import kotlin.math.cbrt
import kotlin.math.ln
import kotlin.math.pow

/**
 * The three spaces a colour goes through: as it is written (red, green, blue, 0..255), OKLab, where colours are mixed and moved to another
 * hour, and densities of ink over the paper, which is what the press adds up. In doubles, like the kit.
 */
internal object Colour {
    /** The bare paper. */
    val PAPER = doubleArrayOf(241.0, 227.0, 193.0)

    /** How light a colour may be: ink on paper, and what may be lighter and colder than our yellow paper (snow, ice, the moon by day). */
    const val INK = 1.0
    const val PURE = 1.26

    private fun linear(v: Double): Double = (v / 255).let { if (it <= .04045) it / 12.92 else ((it + .055) / 1.055).pow(2.4) }

    private fun written(v: Double): Double = 255 * (if (v <= 0) 0.0 else if (v <= .0031308) 12.92 * v else 1.055 * v.pow(1 / 2.4) - .055)

    /** The colour `#rrggbb` or `#rgb`; null if it is none. */
    fun written(text: String): DoubleArray? {
        if (text.length == 4) return written(text.flatMap { listOf(it, it) }.drop(1).joinToString(""))
        if (text.length != 7 || text[0] != '#' || (1..6).any { text[it].digitToIntOrNull(16) == null }) return null
        return DoubleArray(3) { text.substring(it * 2 + 1, it * 2 + 3).toInt(16).toDouble() }
    }

    fun lab(rgb: DoubleArray): DoubleArray {
        val r = linear(rgb[0])
        val g = linear(rgb[1])
        val b = linear(rgb[2])
        val l = cbrt(.4122214708 * r + .5363325363 * g + .0514459929 * b)
        val m = cbrt(.2119034982 * r + .6806995451 * g + .1073969566 * b)
        val s = cbrt(.0883024619 * r + .2817188376 * g + .6299787005 * b)
        return doubleArrayOf(
            .2104542553 * l + .793617785 * m - .0040720468 * s,
            1.9779984951 * l - 2.428592205 * m + .4505937099 * s,
            .0259040371 * l + .7827717662 * m - .808675766 * s,
        )
    }

    /** For the colours that stand in the program itself. */
    fun lab(text: String): DoubleArray = lab(checkNotNull(written(text)) { text })

    fun rgb(lab: DoubleArray): DoubleArray {
        val l = cube(lab[0] + .3963377774 * lab[1] + .2158037573 * lab[2])
        val m = cube(lab[0] - .1055613458 * lab[1] - .0638541728 * lab[2])
        val s = cube(lab[0] - .0894841775 * lab[1] - 1.291485548 * lab[2])
        return doubleArrayOf(
            written(4.0767416621 * l - 3.3077115913 * m + .2309699292 * s).coerceIn(0.0, 255.0),
            written(-1.2684380046 * l + 2.6097574011 * m - .3413193965 * s).coerceIn(0.0, 255.0),
            written(-.0041960863 * l - .7034186147 * m + 1.707614701 * s).coerceIn(0.0, 255.0),
        )
    }

    private fun cube(v: Double) = v * v * v

    /** How bright, 0..1, to the eye. */
    fun brightness(rgb: DoubleArray): Double = .2126 * linear(rgb[0]) + .7152 * linear(rgb[1]) + .0722 * linear(rgb[2])

    fun mix(a: DoubleArray, b: DoubleArray, t: Double): DoubleArray = DoubleArray(3) { mix(a[it], b[it], t) }

    /** The ink that prints [lab], laid into [out] from [at] on. */
    fun density(lab: DoubleArray, out: FloatArray, at: Int = 0, lightest: Double = INK) {
        val c = rgb(lab)
        for (i in 0..2) out[at + i] = -ln(clamp(c[i] / PAPER[i], .012, lightest)).toFloat()
    }

    fun density(lab: DoubleArray, lightest: Double = INK): FloatArray = FloatArray(3).also { density(lab, it, 0, lightest) }
}

internal fun mix(a: Double, b: Double, t: Double): Double = a + (b - a) * t

internal fun clamp(x: Double, from: Double = 0.0, to: Double = 1.0): Double = if (x < from) from else if (x > to) to else x

/** 0 up to [a], 1 from [b] on, and softly between them. */
internal fun soft(a: Double, b: Double, x: Double): Double = clamp((x - a) / (b - a)).let { it * it * (3 - 2 * it) }

/** The kit's chance: always the same row for the same [seed]. Needs 64 bits. */
internal class Chance(seed: Long) {
    private var z = (seed * 7919 % 2147483647).let { if (it == 0L) 1 else it }

    fun next(): Double {
        z = z * 16807 % 2147483647
        return z / 2147483647.0
    }
}
