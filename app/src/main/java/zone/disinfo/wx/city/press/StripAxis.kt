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

    fun x(hour: Float): Float = (PIN + FAR * hour + (NEAR - FAR) * (hour - SOFT * (ln(1 + exp((hour - TURN) / SOFT)) - ln(1 + exp(-TURN / SOFT))))).toFloat()

    /** The hour at [x]; the other way round. */
    fun hour(x: Float): Float {
        var low = 0f
        var high = 400f
        repeat(24) { ((low + high) / 2).let { if (x(it) < x) low = it else high = it } }
        return (low + high) / 2
    }
}
