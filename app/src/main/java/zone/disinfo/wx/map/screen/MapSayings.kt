package zone.disinfo.wx.map.screen

import kotlin.math.abs
import zone.disinfo.wx.map.words.Camera
import zone.disinfo.wx.map.words.PlaceClock
import zone.disinfo.wx.map.words.RainOverTime

/** What the page says of itself. All of it is about the map; nothing here speaks of the weather at a place. */
internal object MapSayings {
    /** The time over the knob: the minute the map shows. An old scan says there how old it is. */
    fun time(shown: Double, span: MapSpan, at: PlaceClock): String {
        val clock = at.full((shown * 1000).toLong())
        val old = span.scan != null && !span.fresh && span.now > span.scan && abs(shown - span.scan) < 60
        return if (old) "$clock, ${age(span.now - span.scan!!)} old" else clock
    }

    /** The same for the ear, with what is seen and what is told. [minute] in whole minutes. */
    fun spoken(live: Boolean, minute: Long, span: MapSpan, at: PlaceClock): String {
        val clock = at.full(minute * 1000)
        return when {
            span.scan == null -> if (live) "Now, no radar" else "$clock, no radar"
            live && span.fresh -> "Now, $clock"
            live -> "Radar at ${at.full(span.scan.toLong() * 1000)}, ${age(span.now - span.scan, true)} old"
            minute > span.scan -> "$clock, forecast"
            else -> "$clock, radar"
        }
    }

    fun age(seconds: Double, long: Boolean = false): String {
        val minutes = (seconds / 60).toInt()
        fun of(n: Int, short: String, word: String) = "$n ${if (!long) short else if (n == 1) word else word + "s"}"
        return when {
            minutes < 90 -> of(minutes, "min", "minute")
            minutes < 48 * 60 -> of((minutes + 30) / 60, "h", "hour")
            else -> of((minutes + 720) / 1440, "days", "day")
        }
    }

    enum class Sight { WHOLE, BLIND, COMING }

    /** Whether most of the glass lies beyond every radar, or on ground that is still being fetched. Neither is dry. */
    fun sight(rain: RainOverTime, camera: Camera, at: Long): Sight {
        var blind = 0
        var coming = 0
        for (j in 0 until SIDE) for (i in 0 until SIDE) {
            val sx = camera.width * (i + .5f) / SIDE
            val sy = camera.height * (j + .5f) / SIDE
            val x = camera.worldX(sx, sy)
            val y = camera.worldY(sx, sy)
            if (!rain.strength(x, y, at).isNaN()) continue
            if (rain.asked(x, y, at)) blind++ else coming++
        }
        val half = SIDE * SIDE / 2
        return if (blind > half) Sight.BLIND else if (blind + coming > half) Sight.COMING else Sight.WHOLE
    }

    private const val SIDE = 9

    /** All that may be wrong with the map. */
    data class Trouble(
        val offline: Boolean = false,
        /** The clock of the saved pictures, null when there are none. */
        val saved: String? = null,
        val server: MapRain.Trouble = MapRain.Trouble.NONE,
        /** The land could not be had. */
        val bare: Boolean = false,
        /** There is no scan at all, and whether some may still come. */
        val empty: Boolean = false,
        val waiting: Boolean = false,
        val sight: Sight = Sight.WHOLE,
        val span: MapSpan,
        /** The warnings on the map are old: of this time, empty when they never came. */
        val warnings: String? = null,
        val frost: Boolean = false,
    )

    /** The gravest of it in one short line, null when all is well. The age of the radar stands over the knob. */
    fun notice(t: Trouble): String? = when {
        t.offline && t.saved != null -> "Offline, saved ${t.saved}"
        t.offline -> "Offline, no radar saved here"
        t.server == MapRain.Trouble.OUT_OF_REACH -> "The radar cannot be reached"
        t.server == MapRain.Trouble.OTHER_SOURCE -> "Only the plain radar can be had, under \u00a9"
        t.empty -> if (t.waiting) "The radar is on its way" else "No radar picture"
        t.bare -> "The land could not be loaded"
        t.sight == Sight.BLIND -> "No radar here"
        t.sight == Sight.COMING -> "The radar is on its way"
        t.span.fresh && !t.span.moves -> "No movement known yet, so no forecast"
        t.warnings != null -> if (t.warnings.isEmpty()) "Warnings cannot be had now" else "Warnings as of ${t.warnings}"
        t.frost -> "Some of this may be sleet or freezing rain"
        else -> null
    }
}
