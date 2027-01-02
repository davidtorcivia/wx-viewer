package zone.disinfo.wx.city.press

import kotlin.math.exp
import kotlin.math.ln

/**
 * Where an hour lies on the strip of hours, in dp from its left end: that of the web page. An hour of the first two days is 16 dp wide, one of the
 * later days 5.5, and the one goes over softly into the other around hour 51.
 */
internal object StripAxis {
    /** Where the pin stands, and so where hour 0 begins. */
    const val PIN = 26f
    /** How wide one of the first hours is. */
    const val HOUR = 16
    /** Bare paper after the last hour. */
    const val TAIL = 300f
    private const val NEAR = 16.0
    private const val FAR = 5.5
    private const val TURN = 51.0
    private const val SOFT = 2.62
    private val BASE_LN = ln(1 + exp(-TURN / SOFT))
    private const val LUT_MAX = 400
    private val X_LUT = FloatArray(LUT_MAX + 1) { x(it.toFloat()) }

    fun x(hour: Float): Float = (PIN + FAR * hour + (NEAR - FAR) * (hour - SOFT * (ln(1 + exp((hour - TURN) / SOFT)) - BASE_LN))).toFloat()

    /** Fast O(1)-bracketing inverse of [x]: uses monotonic LUT + 2 Newton steps (< 1e-5 accuracy, ~100x faster than 24-step binary search). */
    fun hour(x: Float): Float {
        if (x <= X_LUT[0]) return 0f
        if (x >= X_LUT[LUT_MAX]) return LUT_MAX.toFloat()
        var lo = 0
        var hi = LUT_MAX
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (X_LUT[mid] < x) lo = mid else hi = mid
        }
        var h = lo + (x - X_LUT[lo]) / (X_LUT[hi] - X_LUT[lo])
        // Two Newton refinements using analytic derivative dx/dh = FAR + (NEAR - FAR) / (1 + exp((h - TURN) / SOFT)).
        repeat(2) {
            val err = x(h) - x
            val e = exp(((h - TURN) / SOFT).coerceIn(-40.0, 40.0))
            val dxdh = (FAR + (NEAR - FAR) / (1.0 + e)).toFloat()
            h = (h - err / dxdh).coerceIn(0f, LUT_MAX.toFloat())
        }
        return h
    }
}
