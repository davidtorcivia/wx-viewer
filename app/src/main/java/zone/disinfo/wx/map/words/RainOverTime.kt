package zone.disinfo.wx.map.words

import kotlin.math.ln
import zone.disinfo.wx.data.PrecipKind
import zone.disinfo.wx.data.WET_RATE_MMH

/**
 * The rain as the map paints it, at any place and any minute. Words and lines are read from the
 * very field the paint is made of, so that they cannot say anything else.
 *
 * Places are web mercator, 0..1, x east and y south. Times are epoch milliseconds.
 */
interface RainOverTime {
    /** First minute that is known. */
    val from: Long
    /** The newest scan. Later minutes are carried on by motion and are a forecast. */
    val lastScan: Long
    /** Last minute that may be spoken of: at most an hour past [lastScan]. */
    val until: Long
    /** Another number for another picture of the same minutes (a new scan, another place). */
    val revision: Long

    /** Strength on the scale of [RainSteps]: 0 dry, 1 light ... 4 very heavy. NaN: no radar. */
    fun strength(x: Double, y: Double, at: Long): Float

    fun kind(x: Double, y: Double, at: Long): PrecipKind = PrecipKind.RAIN

    /** False: this ground was not fetched yet, which is neither dry nor without radar. */
    fun asked(x: Double, y: Double, at: Long): Boolean = true
}

/**
 * The steps of strength in liquid mm an hour. Light, steady and heavy are those of
 * [zone.disinfo.wx.data.rainIntensity], by which the alerts speak; very heavy is an inch an hour.
 */
object RainSteps {
    const val DRY = 0
    const val LIGHT = 1
    const val STEADY = 2
    const val HEAVY = 3
    const val VERY_HEAVY = 4

    private val rain = doubleArrayOf(WET_RATE_MMH, 2.5, 7.6, 25.4)
    private val snow = doubleArrayOf(WET_RATE_MMH, 1.0, 2.5, 5.0)

    /** Where step 1..4 of [kind] begins, liquid mm an hour. */
    fun rate(step: Int, kind: PrecipKind = PrecipKind.RAIN): Double =
        (if (kind.isSnow) snow else rain)[step - 1]

    /** Even between the steps in the logarithm of the rate; exactly n where step n begins. */
    fun strength(rateMmH: Double, kind: PrecipKind = PrecipKind.RAIN): Float {
        if (!rateMmH.isFinite()) return Float.NaN
        val steps = if (kind.isSnow) snow else rain
        if (rateMmH <= 0.05) return 0f
        if (rateMmH < steps[0]) return (ln(rateMmH / 0.05) / ln(steps[0] / 0.05)).toFloat()
        for (i in 1..3) if (rateMmH < steps[i])
            return (i + ln(rateMmH / steps[i - 1]) / ln(steps[i] / steps[i - 1])).toFloat()
        return (4 + ln(rateMmH / steps[3]) / ln(4.0)).toFloat().coerceAtMost(5f)
    }

    /**
     * How many minutes past the last scan the coming of a step may still be promised. Held against
     * the storm of January 9, 2024: of the places promised rain 60 minutes ahead three in four got
     * it within six minutes; of those promised heavy rain 24 minutes ahead six in ten; of those
     * promised very heavy rain six in ten at 20 minutes, and one in two at 30.
     */
    fun reachMinutes(step: Int): Int =
        when {
            step >= VERY_HEAVY -> 20
            step == HEAVY -> 24
            else -> 60
        }
}
