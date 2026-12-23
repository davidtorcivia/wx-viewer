package zone.disinfo.wx.ui.land

import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.exp

private const val HOUR = 3_600_000L

/** Where the hour of printing stands, in land units: 1/892 of the land's height. */
private const val NOW_U = 384.0
/** Even pace, in units an hour, for this many hours. */
private const val PACE = 28.0
private const val EVEN_HOURS = 48.0
/** After that the pace falls towards [FAR_PACE], by a factor e every [EASE_HOURS]. */
private const val FAR_PACE = 5.6
private const val EASE_HOURS = 22.0

/** The ruler gives each stretch this share of its width per hour from now: near days get more room. */
private val rulerShare =
    MonotoneCurve(
        doubleArrayOf(-14.0, 0.0, 10.0, 34.0, 58.0, 82.0, 106.0),
        doubleArrayOf(0.0, .5, 2.05, 4.45, 5.95, 6.9, 7.85),
    )

/**
 * The one map between time and place on the sideways page. All of it is elapsed time, so a day of
 * 23 or 25 hours is simply narrower or wider.
 *
 * [origin] is the start of the forecast hour that was current when the land was laid out, and the
 * hours ahead that one can stop at are whole [step]s from it. Forecast hours are whole hours of UTC,
 * so in a zone of half hours a stop reads 5:30 and not a 5 o'clock nobody forecast.
 *
 * What is known runs from [start] up to, and not including, [end]; hour by hour only up to
 * [hourlyEnd].
 */
internal class LandAxis(
    val origin: Long,
    start: Long,
    end: Long,
    private val zone: ZoneId,
    hourlyEnd: Long = end,
    private val step: Long = HOUR,
) {
    val start = minOf(start, origin)
    val end = maxOf(end, origin + 1)
    private val hourlyEnd = hourlyEnd.coerceIn(origin + 1, this.end)

    /** Land units from the left; not limited to what is known, for the paper margins beyond it. */
    fun x(time: Long): Double {
        val hours = (time - origin) / HOUR.toDouble()
        if (hours <= EVEN_HOURS) return NOW_U + PACE * hours
        return NOW_U + PACE * EVEN_HOURS + farX(hours - EVEN_HOURS)
    }

    fun time(x: Double): Long {
        val even = (x - NOW_U) / PACE
        if (even <= EVEN_HOURS) return origin + Math.round(even * HOUR)
        val far = x - NOW_U - PACE * EVEN_HOURS
        val most = far / FAR_PACE
        val least = (most - (PACE - FAR_PACE) * EASE_HOURS / FAR_PACE).coerceAtLeast(0.0)
        return origin + Math.round((EVEN_HOURS + invert(far, least, most, ::farX)) * HOUR)
    }

    /** 0 at the first known moment, 1 at the last. */
    fun rulerX(time: Long): Double {
        val left = share(start)
        return ((share(time) - left) / (share(end) - left)).coerceIn(0.0, 1.0)
    }

    fun timeAtRuler(x: Double): Long {
        val left = share(start)
        val target = left + x.coerceIn(0.0, 1.0) * (share(end) - left)
        return Math.round(invert(target, start.toDouble(), end.toDouble()) { share(it.toLong()) })
    }

    /**
     * Where the land may come to rest: on each hour for two days, then on the noon of each day,
     * because far days are read as days. Never empty, always ascending.
     */
    val stops: List<Long> = buildList {
        val lastHour = minOf(this@LandAxis.hourlyEnd - 1, origin + EVEN_HOURS.toLong() * HOUR)
        // Stations report by the hour whatever the step of the forecast.
        for (k in (origin - this@LandAxis.start) / HOUR downTo 1) add(origin - k * HOUR)
        for (k in 0..(lastHour - origin) / step) add(origin + k * step)
        var day = Instant.ofEpochMilli(last()).atZone(zone).toLocalDate()
        while (true) {
            val noon = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
            if (noon >= this@LandAxis.end) break
            if (noon > last()) add(noon)
            day = day.plusDays(1)
        }
    }

    /** The stop nearest to [time]; halfway between two, the later. */
    fun settle(time: Long): Long {
        val found = stops.binarySearch(time)
        if (found >= 0) return time
        val next = -found - 1
        if (next == 0) return stops.first()
        if (next == stops.size) return stops.last()
        return if (abs(time - stops[next - 1]) < abs(stops[next] - time)) stops[next - 1] else stops[next]
    }

    private fun share(time: Long) = rulerShare((time - origin) / HOUR.toDouble())
}

/** Units past the even stretch, [hours] after it. Begins at [PACE] exactly, so there is no kink. */
private fun farX(hours: Double) =
    FAR_PACE * hours + (PACE - FAR_PACE) * EASE_HOURS * (1 - exp(-hours / EASE_HOURS))

private inline fun invert(target: Double, from: Double, to: Double, value: (Double) -> Double): Double {
    var low = from
    var high = to
    repeat(60) {
        val middle = (low + high) / 2
        if (value(middle) < target) low = middle else high = middle
    }
    return (low + high) / 2
}

/** Fritsch-Butland cubic through rising points, straight beyond them: no overshoot, no kinks. */
private class MonotoneCurve(private val xs: DoubleArray, private val ys: DoubleArray) {
    private val slopes: DoubleArray

    init {
        val last = xs.lastIndex
        val widths = DoubleArray(last) { xs[it + 1] - xs[it] }
        val rises = DoubleArray(last) { (ys[it + 1] - ys[it]) / widths[it] }
        slopes =
            DoubleArray(xs.size) { i ->
                if (i == 0) rises.first()
                else if (i == last) rises.last()
                else {
                    val before = widths[i - 1]
                    val after = widths[i]
                    3 * (before + after) /
                        ((2 * after + before) / rises[i - 1] + (after + 2 * before) / rises[i])
                }
            }
    }

    operator fun invoke(x: Double): Double {
        if (x <= xs.first()) return ys.first() + slopes.first() * (x - xs.first())
        if (x >= xs.last()) return ys.last() + slopes.last() * (x - xs.last())
        val i = xs.indexOfLast { it <= x }
        val width = xs[i + 1] - xs[i]
        val t = (x - xs[i]) / width
        return ys[i] * (1 + 2 * t) * (1 - t) * (1 - t) +
            width * slopes[i] * t * (1 - t) * (1 - t) +
            ys[i + 1] * t * t * (3 - 2 * t) +
            width * slopes[i + 1] * t * t * (t - 1)
    }
}
