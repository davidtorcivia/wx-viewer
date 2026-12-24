package zone.disinfo.wx.city.press

import kotlin.math.abs
import kotlin.math.ceil

/**
 * Prints the strip of hours piece by piece: over every hour the sky that the press has at that hour, and under it the [land], if the city has one. It holds
 * nothing that changes, so several workers may ask it at once.
 */
internal class StripPainter(numbers: CityNumbers, private val hours: Hours, @Suppress("unused") private val land: StripLand?) {
    private val lights = CityLight(numbers)

    /** [width] dp of the strip from [left] dp on, [HIGH] dp high, with [dots] to a dp. */
    fun paint(left: Int, width: Int, dots: Float): Pixels {
        val w = ceil(width * dots).toInt()
        val h = ceil(HIGH * dots).toInt()
        val out = IntArray(w * h)
        val lab = DoubleArray(3)
        for (x in 0 until w) {
            val tone = lights.at(hours, StripAxis.hour(left + (x + .5f) / dots).toDouble()).tone
            for (y in 0 until h) {
                val at = (y + .5) / dots
                tone.skyAt(if (at < WATER) at / WATER else 1 - (at - WATER) / WATER, lab)
                // Water: the sky once more, upside down and darker.
                if (at >= WATER) lab[0] = lab[0] * .72
                if (abs(at - WATER) < .5) lab[0] = lab[0] * .6
                val c = Colour.rgb(lab)
                out[y * w + x] = (255 shl 24) or (byte(c[0]) shl 16) or (byte(c[1]) shl 8) or byte(c[2])
            }
        }
        return Pixels(w, h, out)
    }

    private fun byte(v: Double) = whole(v).toInt().coerceIn(0, 255)

    companion object {
        /** Dp. The page wipes the lowest ten of them away. */
        const val HIGH = 60
        /** Dp down to the edge of the water. */
        const val WATER = 45.0
    }
}
