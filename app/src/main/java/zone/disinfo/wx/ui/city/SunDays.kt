package zone.disinfo.wx.ui.city

import zone.disinfo.wx.city.press.DayLight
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
        var rise: Double? = null
        var set: Double? = null
        var before = height(0.0)
        for (i in 1..(24 / STEP).toInt()) {
            val now = height(i * STEP)
            val at = (i - 1 + if (now == before) 0.0 else before / (before - now)) * STEP
            if (before <= 0 && now > 0 && rise == null) rise = at
            if (before > 0 && now <= 0) set = at
            before = now
        }
        val up = rise
        val down = set
        when {
            up != null && down != null && up < down -> DayLight(up, down)
            height(12.0) > 0 -> DayLight.ALWAYS
            else -> DayLight.NEVER
        }
    }
}
