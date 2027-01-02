package zone.disinfo.wx.ui.city

import kotlin.math.ceil
import kotlin.math.floor
import zone.disinfo.wx.city.press.DayLight
import zone.disinfo.wx.city.press.MoonNight
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.ui.webMoonAltitude
import zone.disinfo.wx.ui.webMoonPhase
import zone.disinfo.wx.ui.webSunAltitude
import zone.disinfo.wx.ui.webSunHourAngle

/** Sunrise and sunset of the days of the axis, for the press. */
internal object SunDays {
    /** The upper edge of the sun, bent up by the air. */
    private const val EDGE = -.833
    private const val STEP = 1 / 6.0

    /** So low over the edge at noon is a sun that comes up for less than a [STEP]; degrees. */
    private const val LOW = 1.0

    /**
     * [many] days, the [first] of them so many after the one on which [origin] lies, which is [clock] o'clock. By a clock that runs on through the change to summer time, as that of the press does.
     *
     * The sun of a day is looked for in the twelve hours before and after it stands highest, and not from midnight to midnight: in Fairbanks it stands highest at two, and in June
     * goes down after the clock's midnight. So a sunset can be 24.8, and by the clock of a far zone a sunrise can lie under 0.
     *
     * On the first day of the midnight sun it rises and does not set any more, and on the last one it sets and has not risen. Both are taken for days without an end, so one sunrise in spring
     * and one sunset in summer are told by nobody.
     */
    fun of(lat: Double, lon: Double, origin: Long, clock: Double, many: Int, first: Int = 0): List<DayLight> {
        var highest = 12.0
        return List(many) { i ->
            val day = first + i
            fun time(c: Double) = origin + ((c + 24 * day - clock) * 3_600_000).toLong()
            fun height(c: Double) = webSunAltitude(time(c), lat, lon) - EDGE
            // From twelve o'clock the first time, then from the noon before: so no day is lost or comes twice where the clock is half a day off. The second step is within a second.
            repeat(2) { highest -= webSunHourAngle(time(highest), lon) / 15 }
            val noon = highest
            // The steps are whole sixths of the clock's hour; only the day that they span moves.
            val (rise, set) = crossings(floor((noon - 12) / STEP).toInt(), ceil((noon + 12) / STEP).toInt(), STEP, ::height)
            val up = rise.lastOrNull { it < noon }
            val down = set.firstOrNull { it > noon }
            when {
                up != null && down != null && down - up < 24 -> DayLight(up, down)
                // A sun that looks over the edge for less than a step is not seen either. One that dips under it for less than a step, at the edge of the midnight sun, stands high at noon.
                height(noon) <= 0 || height(noon) < LOW && height(noon - 12) <= 0 && height(noon + 12) <= 0 -> DayLight.never(noon)
                else -> DayLight.always(noon)
            }
        }
    }

    /** The moon of the nights that begin on [days], by the same clock: the true one, for a moon that is not there would be told by nobody. */
    fun moons(place: Place, origin: Long, clock: Double, days: List<DayLight>): List<MoonNight> {
        fun time(c: Double) = origin + ((c - clock) * 3_600_000).toLong()
        fun height(c: Double) = webMoonAltitude(time(c), place) - .125
        val end = 24.0 * (days.size + 1)
        val (rise, set) = crossings(0, (end / .5).toInt(), .5, ::height)
        val ups = (if (height(0.0) > 0) listOf(0.0) + rise else rise).map { r -> r to (set.firstOrNull { it > r } ?: end) }
        return days.mapIndexed { day, sun ->
            val zero = 24.0 * day
            val dusk = zero + sun.sunset
            val dawn = zero + 24 + (days.getOrNull(day + 1) ?: sun).sunrise
            fun dark(up: Pair<Double, Double>) = minOf(up.second, dawn) - maxOf(up.first, dusk)
            val up = ups.maxByOrNull(::dark)
            val age = webMoonPhase(time(zero + 24)).phase
            // A moon next to the sun is not seen, and one that is up by day only is not of the night.
            if (up == null || dark(up) <= 0 || age < .04 || age > .96) MoonNight(age, 36.0, 36.5) else MoonNight(age, up.first - zero, up.second - zero)
        }
    }

    /** Where [height] goes up through 0 and where it goes down, between the steps [from] and [to]; step 0 is 0 o'clock. */
    private fun crossings(from: Int, to: Int, step: Double, height: (Double) -> Double): Pair<List<Double>, List<Double>> {
        val rise = ArrayList<Double>()
        val set = ArrayList<Double>()
        var before = height(from * step)
        for (i in from + 1..to) {
            val now = height(i * step)
            val at = (i - 1 + if (now == before) 0.0 else before / (before - now)) * step
            if (before <= 0 && now > 0) rise += at
            if (before > 0 && now <= 0) set += at
            before = now
        }
        return rise to set
    }
}
