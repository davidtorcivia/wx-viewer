package zone.disinfo.wx.ui.city

import zone.disinfo.wx.city.press.DayLight
import zone.disinfo.wx.city.press.MoonNight
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.ui.webMoonAltitude
import zone.disinfo.wx.ui.webMoonPhase
import zone.disinfo.wx.ui.webSunAltitude

/** Sunrise and sunset of the days of the axis, for the press. */
internal object SunDays {
    /** The upper edge of the sun, bent up by the air. */
    private const val EDGE = -.833
    private const val STEP = 1 / 6.0

    /**
     * [many] days from the one on which [origin] lies, which is [clock] o'clock. By a clock that runs on through the change to summer time, as that of the press does.
     */
    fun of(lat: Double, lon: Double, origin: Long, clock: Double, many: Int): List<DayLight> = List(many) { day ->
        fun height(c: Double) = webSunAltitude(origin + ((c + 24 * day - clock) * 3_600_000).toLong(), lat, lon) - EDGE
        val (rise, set) = crossings(0.0, 24.0, STEP, ::height)
        val up = rise.firstOrNull()
        val down = set.lastOrNull()
        when {
            up != null && down != null && up < down -> DayLight(up, down)
            height(12.0) > 0 -> DayLight.ALWAYS
            else -> DayLight.NEVER
        }
    }

    /** The moon of the nights that begin on [days], by the same clock: the true one, for a moon that is not there would be told by nobody. */
    fun moons(place: Place, origin: Long, clock: Double, days: List<DayLight>): List<MoonNight> {
        fun time(c: Double) = origin + ((c - clock) * 3_600_000).toLong()
        fun height(c: Double) = webMoonAltitude(time(c), place) - .125
        val end = 24.0 * (days.size + 1)
        val (rise, set) = crossings(0.0, end, .5, ::height)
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

    /** Where [height] goes up through 0 and where it goes down, between [from] and [to] o'clock. */
    private fun crossings(from: Double, to: Double, step: Double, height: (Double) -> Double): Pair<List<Double>, List<Double>> {
        val rise = ArrayList<Double>()
        val set = ArrayList<Double>()
        var before = height(from)
        for (i in 1..((to - from) / step).toInt()) {
            val now = height(from + i * step)
            val at = from + (i - 1 + if (now == before) 0.0 else before / (before - now)) * step
            if (before <= 0 && now > 0) rise += at
            if (before > 0 && now <= 0) set += at
            before = now
        }
        return rise to set
    }
}
